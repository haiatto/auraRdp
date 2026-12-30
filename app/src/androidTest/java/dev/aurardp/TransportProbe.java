package dev.aurardp;

import android.graphics.PixelFormat;
import android.media.Image;
import android.media.ImageReader;
import android.os.Handler;
import android.os.Looper;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** Receives only the synthetic server over a temporary ADB reverse tunnel. */
final class TransportProbe implements Session.Listener {
    private final CountDownLatch closed = new CountDownLatch(1);
    private final String expected;
    private volatile boolean verified, repositioned;
    private volatile String error = "";
    private volatile int pictures;
    private volatile String problem;
    private boolean compare;
    private volatile int transitions;
    private int color;

    TransportProbe(String expected) {
        this.expected = expected;
    }
    @Override public void prompt(Session session, String fp, String previous) {
        verified = previous == null && expected.equalsIgnoreCase(fp);
        session.decide(verified ? 2 : 0);
    }
    @Override public void cursor(Session session, int[] data, int width, int hx, int hy) {}
    @Override public void cursorPosition(Session session, int x, int y) {
        if (x == 700 && y == 375) repositioned = true;
    }
    @Override public void ended(Session session, String message) {
        error = message;
        closed.countDown();
    }

    private static boolean patch(ByteBuffer b, int offset, boolean red) {
        return (b.get(offset+(red ? 0 : 1))&255)>155 &&
                (b.get(offset+(red ? 1 : 0))&255)<85 && (b.get(offset+2)&255)<85;
    }
    private void image(ImageReader reader) {
        try (Image image = reader.acquireNextImage()) {
            if (image == null) return;
            Image.Plane plane = image.getPlanes()[0];
            ByteBuffer b = plane.getBuffer();
            int l = (compare ? 720 : 384) * plane.getRowStride() + 256 * plane.getPixelStride();
            int r = l + (compare ? 1200 : 512) * plane.getPixelStride();
            boolean red = patch(b,l,true) && patch(b,r,false);
            boolean green = patch(b,l,false) && patch(b,r,true);
            if (!red && !green) return; // initial non-AVC desktop
            if (red != ((pictures & 1) == 0) && !compare) problem = "unexpected color at frame " + (pictures+1);
            int next=red ? 1 : 2;
            if (color!=next) transitions++;
            color=next;
            pictures++;
        } catch (RuntimeException ex) { problem = ex.toString(); }
    }

    String run(String home, int port, int mode, char[] synthetic) throws Exception {
        compare = mode==3;
        int frames = compare ? 60 : 4;
        int w=compare ? 1920 : 1024, h=compare ? 1080 : 768;
        if (port < 1 || port > 65535 || !expected.matches("(?i)([0-9a-f]{2}:){31}[0-9a-f]{2}"))
            throw new IllegalArgumentException("invalid test endpoint");
        Session.Options options = new Session.Options("127.0.0.1",port,"auratest","",
                w,h,compare ? 2 : mode,true,false);
        Session session = new Session(options,this);
        int codec = mode == 2 ? 15 : 11;
        int[] state = new int[13];
        SessionTraffic baseline=SessionTraffic.now();
        try (ImageReader reader = ImageReader.newInstance(w,h,PixelFormat.RGBX_8888,6)) {
            reader.setOnImageAvailableListener(this::image,new Handler(Looper.getMainLooper()));
            session.display(reader.getSurface());
            session.start(home,synthetic);
            try {
                for (int i=0; i<300 && !closed.await(50,TimeUnit.MILLISECONDS); ++i) {
                    session.poll(state);
                    if (problem != null) throw new IllegalStateException(problem);
                    if (compare && state[7]>=frames) break;
                    if (!compare && pictures == frames && state[3] == codec && repositioned && state[7]==frames) break;
                }
                if (compare && verified && state[3]==codec && state[7]==frames && closed.getCount()!=0) {
                    if (closed.await(1200,TimeUnit.MILLISECONDS)) throw new IllegalStateException(error);
                    if (pictures!=frames || transitions!=frames)
                        throw new IllegalStateException("marker mismatch "+pictures+" / "+transitions);
                    return state[7]+"/60 AVC420 "+session.decoders.label(state[5])+" rendered="+pictures+
                            " colorChanges="+transitions+" state="+Arrays.toString(state);
                }
                if (!verified || !repositioned || state[3]!=codec || pictures!=frames || state[7]!=frames ||
                        state[8]!=0 || state[9]!=0 || closed.getCount()==0)
                    throw new IllegalStateException("mode="+mode+" verified="+verified+" pointer="+
                            repositioned+" frames="+pictures+" "+Arrays.toString(state)+" "+error);
                RemoteInput input = new RemoteInput(session);
                input.chord(0x1d,0x1e);
                input.text("日");
                input.pointer(300,200,1);
                input.release();
                input.scroll(0,1);
                if (closed.await(400,TimeUnit.MILLISECONDS)) throw new IllegalStateException(error);
                String decoded=(mode==1 ? "AVC420" : "AVC444v2")+" 4/4 "+session.decoders.label(state[5]);
                if (state[6]!=1) throw new IllegalStateException("No Display Control");
                session.hide(true);
                for (int i=0;i<30 && !closed.await(40,TimeUnit.MILLISECONDS);i++) {
                    session.poll(state);
                    if (state[12]==1) break;
                }
                if (state[12]!=1) throw new IllegalStateException("No suppression");
                session.hide(false);
                for (int i=0;i<30 && !closed.await(40,TimeUnit.MILLISECONDS);i++) {
                    session.poll(state);
                    if (state[12]==0) break;
                }
                if (state[12]!=0) throw new IllegalStateException("No restore");
                session.display(null);
                if (!"localhost".equals(session.pcName())) throw new IllegalStateException("Missing PC name");
                session.send(5,800,600,150);
                for (int i=0;i<100 && !closed.await(50,TimeUnit.MILLISECONDS);++i) {
                    session.poll(state);
                    if (state[0]==800 && state[1]==600) break;
                }
                if (state[0]!=800 || state[1]!=600) throw new IllegalStateException("No resize "+Arrays.toString(state));
                SessionTraffic used=SessionTraffic.now().since(baseline);
                if (used==null || used.rx()<=0 || used.tx()<=0)
                    throw new IllegalStateException("Traffic counter unavailable "+used);
                return decoded+" resized 800x600 "+used;
            } finally {
                session.disconnect();
                if (!closed.await(5,TimeUnit.SECONDS)) throw new IllegalStateException("disconnect timeout");
            }
        }
    }
}
