package dev.aurardp;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

// JNI test fixture. Uses a disposable server on loopback and no Android framework classes.
public final class Session {
    private native long create(String home);
    private native String pcName(long handle);
    private native String runSession(long id, String host, int port, String user, String domain,
            char[] password, int width, int height, int video, String hw, String sw, boolean jis, boolean audio,int profile,int depth,int effects,int scale,String cache,boolean probe);
    private native void surface(long id, Object surface);
    private native void input(long id, int kind, int a, int b, int c);
    private native void stats(long id, int[] stats);
    private native void stop(long id);
    private native void destroy(long id);
    private native boolean videoStatus(long id,int decoded,int shown,int error);
    private long videoHandle;
    private volatile int regions;
    private void videoPacket(byte[] data,int width,int height,int key,int sw,int sh,boolean crop) {
        if(regions==2 && !crop) {
            var packet=java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if(width!=1024 || height!=768 || key!=1 || sw!=1024 || sh!=768 || data.length!=100 ||
                    packet.getInt(20)!=1024 || packet.getInt(96)!=0x65010000)
                throw new AssertionError("Fallback framing");
            regions++;
            return;
        }
        if(!crop || width!=384 || height!=256 || key!=1 || sw!=1024 || sh!=768 || data.length!=108)
            throw new AssertionError("Region metadata");
        var b=java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        if(b.getShort()!=320 || b.getShort()!=160 || b.getShort()!=384 || b.getShort()!=256 ||
                b.getInt(28)!=1024 || b.getInt(104)!=0x65010000)
            throw new AssertionError("Region framing");
        if(++regions==2) videoStatus(videoHandle,0,0,21);
    }
    private String expected;
    private volatile boolean verified, reject;
    private int certificate(String fp, String old) {
        if (!expected.equalsIgnoreCase(fp) || old!=null) return 0;
        verified=true;
        return reject ? 0 : 2;
    }
    private void cursor(int[] data, int w, int x, int y) {}
    private volatile boolean repositioned;
    private void cursorPosition(int x, int y) {
        if (x == 700 && y == 375) repositioned = true;
    }

    private void test(int port) throws Exception {
        expected=Files.readString(Path.of("fingerprint")).strip();
        long denied=create(System.getProperty("user.dir"));
        if (denied==0) throw new AssertionError("create");
        reject=true;
        try {
            String error=runSession(denied,"127.0.0.1",port,"auratest","",
                    Files.readString(Path.of("secret")).toCharArray(),1024,768,0,"","",true,false,0,32,31,100,"",false);
            int[] state=new int[6];
            stats(denied,state);
            if (!verified || state[0]!=0 || error==null || error.isEmpty())
                throw new AssertionError("Certificate rejection failed");
            System.out.println("Certificate rejection OK");
        } finally { destroy(denied); }
        reject=false;
        connect(port,0);
        connect(port,-1);
        Path bitmap=Path.of("synthetic-"+port+".bin");
        try {
            connect(port,1);
            if (Files.size(bitmap)<1024) throw new AssertionError("No cached bitmap");
            connect(port,2);
        } finally { Files.deleteIfExists(bitmap); }
        connect(port,0,16);
        connect(port,0,24);
    }
    private void connect(int port, int video) throws Exception {
        connect(port,video,32);
    }
    private void connect(int port, int video, int depth) throws Exception {
        System.err.println("VIDEO "+video);
        verified=false;
        repositioned=false;
        long id=create(System.getProperty("user.dir"));
        if (id==0) throw new AssertionError("create");
        videoHandle=id;
        char[] pass=Files.readString(Path.of("secret")).toCharArray();
        surface(id,new Object());
        FutureTask<String> task=new FutureTask<>(()->runSession(id,"127.0.0.1",port,
                "auratest","",pass,1024,768,Math.abs(video),video<0 ? "test-init-failure" : "","",true,false,
                Math.max(0,video),depth,depth==16 ? 0 : 31,125,video>0 ? "synthetic-"+port+".bin" : "",video==2));
        new Thread(task).start();
        int[] state=new int[13];
        try {
            boolean decoded=false;
            int codec = video==1 ? 11 : 15;
            for(int i=0;i<180 && !task.isDone();i++) {
                Thread.sleep(50);
                stats(id,state);
                if (depth<32 && state[2]>0) break;
                if (video<=0 && repositioned && state[2]>=2 && state[3]==1) break;
                if (state[3]==codec && state[4]>=0) decoded=true;
                if (video!=0 && decoded && state[2]>=6) break;
            }
            if (task.isDone()) throw new AssertionError("Early disconnect: "+task.get());
            if (!"localhost".equals(pcName(id))) throw new AssertionError("Missing PC name");
            if (depth<32) {
                if (!verified || state[2]<1 || state[10]!=depth || state[3]>1)
                    throw new AssertionError("Depth "+depth+" "+java.util.Arrays.toString(state));
                System.out.println("Classic bitmap "+depth+" bpp OK");
                return;
            }
            if (!repositioned) throw new AssertionError("Missing remote cursor position");
            if (!verified || state[0]!=1024 || state[1]!=768 || state[2]<2)
                throw new AssertionError(java.util.Arrays.toString(state));
            for(char c:pass) if(c!=0) throw new AssertionError("password was not cleared");
            if (video<0) {
                if (state[3]!=1 || state[5]!=-1) throw new AssertionError("Fallback status");
                Thread.sleep(200);
                System.out.println("Automatic non-AVC fallback OK");
                return;
            }
            if (video>0) {
                if (!decoded || state[3]!=codec || state[2]<6 || state[9]!=4 || state[7]!=0)
                    throw new AssertionError("Missing AVC frames "+video+" "+java.util.Arrays.toString(state));
                if (state[11]!=1) throw new AssertionError("Persistent cache disabled");
                if(video==2) {
                    for(int i=0;i<80 && regions<3 && !task.isDone();i++) Thread.sleep(50);
                    if(regions!=3) throw new AssertionError("Region recovery "+regions);
                }
                Thread.sleep(350);
                if (task.isDone()) throw new AssertionError("Cache transfer interrupted");
                System.out.println("AVC codec "+codec+" and decode timing OK");
                return;
            }
            RemoteInput in=new RemoteInput((k,a,b,c)->input(id,k,a,b,c));
            in.focus(false,true,false);
            in.chord(0x15b); // toolbar Win
            in.key(RemoteInput.scan(126),true);
            in.chord(RemoteInput.scan(105));
            in.key(RemoteInput.scan(126),false);
            in.chord(0x1d,0x1e);
            in.text("日");
            in.pointer(300,200,1);
            in.release();
            in.scroll(0,1);
            in.scroll(1,-1);
            in.key(RemoteInput.scan(97),true); // right Ctrl
            in.chord(RemoteInput.scan(92)); // JIS conversion
            in.pointer(301,201,2|4);
            in.releasePointer();
            in.release();
            in.release();
            Thread.sleep(250);
            if (task.isDone()) throw new AssertionError("Input disconnected: "+task.get());
            stats(id,state);
            if (state[6]!=1) throw new AssertionError("Display Control not negotiated");
            input(id,5,800,600,150);
            for(int i=0;i<60 && !task.isDone();i++) {
                Thread.sleep(50);
                stats(id,state);
                if (state[0]==800 && state[1]==600) break;
            }
            if (task.isDone() || state[0]!=800 || state[1]!=600)
                throw new AssertionError("DesktopResize: "+java.util.Arrays.toString(state));
            int frames=state[2];
            surface(id,null);
            Thread.sleep(200);
            stats(id,state);
            if (state[12]!=1) throw new AssertionError("Suppress Output not sent");
            surface(id,new Object());
            Thread.sleep(300);
            stats(id,state);
            if (state[2]<=frames) throw new AssertionError("No redraw on surface recreation");
            System.out.println("DesktopResize and surface recreation OK");
            System.out.println("NLA + certificate + session + framebuffer OK");
        } finally {
            stop(id);
            task.get(5,TimeUnit.SECONDS);
            destroy(id);
        }
    }
    public static void main(String[] args) throws Exception {
        System.loadLibrary("aura");
        new Session().test(Integer.parseInt(args[0]));
    }
}
