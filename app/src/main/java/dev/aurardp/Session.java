package dev.aurardp;

import android.os.Handler;
import android.os.Looper;
import android.view.Surface;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

final class Session implements RemoteInput.Sink {
    static { System.loadLibrary("aura"); }
    record Options(String host, int port, String username, String domain, int w, int h,
                   int video, boolean jis, boolean audio, int profile, int depth, int effects, int scale,
                   BitmapStore cache) {
        Options(String host, int port, String username, String domain, int w, int h,
                int video, boolean jis, boolean audio) {
            this(host,port,username,domain,w,h,video,jis,audio,1,32,31,100,null);
        }
    }
    interface Listener {
        void prompt(Session s, String fp, String old);
        void cursor(Session s, int[] pixels, int width, int hotX, int hotY);
        void cursorPosition(Session s, int x, int y);
        void ended(Session s, String error);
    }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Listener listener;
    final Options options;
    private long handle;
    private Surface display;
    private boolean hidden;
    boolean gpuStream;
    volatile StreamView video;
    // Called by the FreeRDP DVC thread. No MediaCodec work on that thread.
    private void videoPacket(byte[] bytes,int width,int height,int key,int sw,int sh,boolean cropped) {
        StreamView view=video;
        if (view!=null) view.offer(bytes,width,height,key!=0,sw,sh,cropped);
    }
    synchronized boolean reportVideo(int decoded,int shown,int error) {
        return handle!=0 && !stopped && videoStatus(handle,decoded,shown,error);
    }
    private native boolean videoStatus(long handle,int decoded,int shown,int error);
    private volatile boolean stopped;
    private volatile CountDownLatch decision;
    private volatile int answer;
    volatile AvcDecoders decoders = AvcDecoders.AUTO;
    private volatile PasswordStore.Pending pending;

    boolean saveAfterConnect(PasswordStore store) {
        PasswordStore.Pending value = pending;
        if (value == null || stopped) return false;
        pending = null;
        store.save(value);
        return true;
    }

    Session(Options options, Listener listener) {
        this.options = options;
        this.listener = listener;
    }

    void start(String home, char[] password) {
        start(home,password,null);
    }

    void start(String home, char[] supplied, PasswordStore store) {
        new Thread(() -> {
            String message = "";
            char[] password = supplied;
            try {
                Options o = options;
                if (store != null) {
                    String id = PasswordStore.id(o.host,o.port,o.domain,o.username);
                    try {
                        if (password.length == 0) password = store.load(id);
                        else pending = store.prepare(id,password);
                    } catch (java.security.GeneralSecurityException | RuntimeException e) {
                        message = password.length == 0 ? "VAULT_READ" : "VAULT_WRITE";
                        return;
                    }
                }
                if (o.video != 0 && o.depth==32) decoders = AvcDecoders.find(o.w, o.h);
                long id = create(home);
                if (id == 0) throw new IllegalStateException("FreeRDP initialization");
                synchronized (this) {
                    handle = id;
                    surface(id,visibleSurface());
                }
                if (!stopped) message = runSession(id, o.host, o.port, o.username, o.domain, password,
                        o.w, o.h, o.video, decoders.hardware(), decoders.software(), o.jis, o.audio,
                        o.profile, o.depth, o.effects, o.scale,
                        o.cache==null || o.depth!=32 ? "" : o.cache.path(o.host,o.port,o.domain,o.username),gpuStream);
            } catch (RuntimeException ex) {
                message = ex.getClass().getSimpleName();
            } finally {
                Arrays.fill(password, '\0');
                long id;
                synchronized (this) {
                    id = handle;
                    handle = 0;
                }
                if (id != 0) destroy(id);
                if (options.cache!=null) options.cache.trim();
                String result = stopped ? "" : message;
                main.post(() -> listener.ended(this, result));
            }
        }, "Aura-RDP").start();
    }

    private Surface visibleSurface() {
        return !hidden && display!=null && display.isValid() ? display : null;
    }
    synchronized void hide(boolean value) {
        if (hidden==value) return;
        hidden=value;
        if (handle!=0) surface(handle,visibleSurface());
    }
    synchronized void display(Surface surface) {
        display = surface;
        if (handle != 0) surface(handle,visibleSurface());
    }
    @Override public synchronized void send(int kind, int a, int b, int c) {
        if (handle != 0 && !stopped) input(handle, kind, a, b, c);
    }
    synchronized void poll(int[] result) { if (handle != 0) stats(handle, result); }
    synchronized void disconnect() {
        stopped = true;
        decide(0);
        if (handle != 0) stop(handle);
    }
    void decide(int value) {
        CountDownLatch latch = decision;
        if (latch != null) {
            answer = value;
            latch.countDown();
        }
    }
    // Called by FreeRDP on a worker. Never block the UI while verifying a certificate.
    private int certificate(String fp, String old) {
        answer = 0;
        CountDownLatch latch = new CountDownLatch(1);
        decision = latch;
        main.post(() -> { if (!stopped && decision == latch) listener.prompt(this, fp, old); });
        try {
            if (stopped || !latch.await(90, TimeUnit.SECONDS)) return 0;
            return stopped ? 0 : answer;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        } finally { decision = null; }
    }
    private void cursor(int[] pixels, int width, int x, int y) {
        main.post(() -> { if (!stopped) listener.cursor(this, pixels, width, x, y); });
    }
    private void cursorPosition(int x, int y) {
        main.post(() -> { if (!stopped) listener.cursorPosition(this, x, y); });
    }

    synchronized String pcName() { return handle==0 ? "" : pcName(handle); }
    synchronized int probeFrame(byte[] data,boolean cancel) {
        return handle==0 || stopped ? 0 : probe(handle,data,cancel);
    }
    private native int probe(long handle,byte[] data,boolean cancel);
    private native String pcName(long handle);
    private native long create(String home);
    private native String runSession(long handle, String host, int port, String user, String domain,
            char[] secret, int w, int h, int video, String hardware, String software, boolean jis, boolean audio,
            int profile, int depth, int effects, int scale, String cachePath,boolean gpuStream);
    private native void input(long handle, int kind, int a, int b, int c);
    private native void surface(long handle, Surface surface);
    private native void stats(long handle, int[] result);
    private native void stop(long handle);
    private native void destroy(long handle);
}
