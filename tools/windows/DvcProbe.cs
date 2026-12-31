// Diagnostic for a user-started RDP session only. Nothing is installed on
// Windows. Only matched samples from this form's pattern can enter the DVC.
using System;
using System.Drawing;
using System.Windows.Forms;
using System.Threading;
using System.Diagnostics;
using System.ComponentModel;
using System.Runtime.InteropServices;

public sealed partial class AuraDvcProbe : Form {
    [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr value);
    [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(Point p);
    [DllImport("wtsapi32.dll")] static extern bool WTSQuerySessionInformation(
        IntPtr server,int session,int field,out IntPtr buffer,out int length);
    [DllImport("wtsapi32.dll")] static extern void WTSFreeMemory(IntPtr buffer);
    [DllImport("wtsapi32.dll",SetLastError=true,CharSet=CharSet.Ansi,ExactSpelling=true)]
    static extern IntPtr WTSVirtualChannelOpenEx(int session,string name,uint flags);
    [DllImport("wtsapi32.dll",SetLastError=true)]
    static extern bool WTSVirtualChannelWrite(IntPtr channel,byte[] data,int length,out int sent);
    [DllImport("wtsapi32.dll",SetLastError=true)]
    static extern bool WTSVirtualChannelRead(IntPtr channel,uint timeout,[Out] byte[] data,int cap,out int received);
    [DllImport("wtsapi32.dll")] static extern bool WTSVirtualChannelClose(IntPtr channel);
    const int W=48,H=30,S=8,TopY=50;
    const uint Ping=1, Pause=2, Frame=3, Resume=4, Magic=0x31305241;
    public static bool UseGpu,UseMonitor,UseCadence;
    readonly IntPtr channel;
    readonly GpuProbe gpu=new GpuProbe();
    int matchedDesktop,matchedWindow,dxErrors,wgcErrors;
    readonly byte[] expected=new byte[W*H];
    uint serial;
    bool abort;
    int pattern;
    long trialTimeout=27000;
    string liveLabel=null;
    Bitmap scrollPage=null;
    string trialCaption="Test pattern only";
    readonly Stopwatch time=Stopwatch.StartNew();
    static int SessionValue(int field) {
        IntPtr buffer; int length;
        using(var process=Process.GetCurrentProcess())
            if(!WTSQuerySessionInformation(IntPtr.Zero,process.SessionId,field,out buffer,out length)) return -1;
        try { return length>=2 ? Marshal.ReadInt16(buffer) : -1; }
        finally { WTSFreeMemory(buffer); }
    }
    static bool Remote() { return SessionValue(16)==2 && SessionValue(8)==0; }
    AuraDvcProbe(IntPtr handle) {
        channel=handle;
        AutoScaleMode=AutoScaleMode.None;
        StartPosition=FormStartPosition.CenterScreen;
        FormBorderStyle=FormBorderStyle.None;
        ClientSize=new Size(W*S+32,H*S+TopY+40);
        Text="Aura RDP - DVC test";
        BackColor=Color.FromArgb(13,27,43);
        DoubleBuffered=true;
        ShowInTaskbar=false;
        TopMost=true;
        KeyPreview=true;
        KeyDown+=(o,e)=>{ if(e.KeyCode==Keys.Escape) abort=true; };
    }
    static byte Grey(int x,int y,int t) {
        int stripe=(x+W-(t%W))%W;
        if(stripe<3) return 238;
        if(y==6+(t/2)%18) return 186;
        return (byte)(32+((x/6+y/5)%2)*45+((t/6)%4)*6);
    }
    void Draw(Graphics g,int top,int left,int index) {
        for(int y=0;y<H;y++) for(int x=0;x<W;x++) {
            int c=expected[y*W+x]=Grey(x,y,index);
            using(var b=new SolidBrush(Color.FromArgb(c,c,c)))
                g.FillRectangle(b,x*S+left,y*S+top,S,S);
        }
    }
    protected override void OnPaint(PaintEventArgs ev) {
        var g=ev.Graphics;
        if(scrollPage!=null) {
            g.DrawImageUnscaled(scrollPage,0,-(pattern*9 % ClientSize.Height));
            return;
        }
        if(liveLabel!=null) {
            g.FillRectangle((pattern&1)==0 ? Brushes.Aquamarine : Brushes.Teal,8,8,6,10);
            g.DrawString(liveLabel,SystemFonts.MessageBoxFont,Brushes.White,19,4);
            return;
        }
        g.DrawString("AURA   /   DVC TEST     "+pattern, SystemFonts.MessageBoxFont, Brushes.Aquamarine,16,17);
        Draw(g,TopY,16,pattern);
        g.DrawString(trialCaption+"     /     Esc to stop",SystemFonts.MessageBoxFont,Brushes.White,16,TopY+S*H+10);
    }
    // The sender cannot substitute the generated frame for a frozen capture.
    // Discard the entire sample unless all 1440 grid centers match the visible pattern.
    byte[] Sample(Bitmap b) {
        var pixels=new byte[W*H];
        for(int y=0;y<H;y++) for(int x=0;x<W;x++) {
            var c=b.GetPixel(x*S+S/2,y*S+S/2);
            int pos=y*W+x;
            if(c.R!=c.G || c.G!=c.B || c.R!=expected[pos]) return null;
            pixels[pos]=c.R;
        }
        return pixels;
    }
    byte[] CapturePattern() {
        if(!Visible || !Remote()) throw new OperationCanceledException("Test form not visible.");
        Point at=PointToScreen(new Point(16,TopY));
        // In a host-launched process the client may retain keyboard focus.
        // Check ownership over the sampled rectangle independent of focus.
        foreach(int y in new int[]{0,H/2,H-1}) foreach(int x in new int[]{0,W/2,W-1})
            if(WindowFromPoint(new Point(at.X+x*S+S/2,at.Y+y*S+S/2))!=Handle)
                throw new OperationCanceledException("Test pattern covered by another window.");
        if(UseGpu) {
            byte[] dx=null,window=null;
            try { dx=gpu.ReadDesktop(at,expected); }
            catch(Exception e) { if(dxErrors++==0) Console.WriteLine("DXGI read 0x{0:X8} {1}",e.HResult,e.Message); }
            try { window=gpu.ReadWindow(at,expected); }
            catch(Exception e) { if(wgcErrors++==0) Console.WriteLine("WGC read 0x{0:X8} {1}",e.HResult,e.Message); }
            if(dx!=null) matchedDesktop++;
            if(window!=null) matchedWindow++;
            return dx ?? window;
        }
        using(var b=new Bitmap(W*S,H*S)) {
            using(var g=Graphics.FromImage(b))
                g.CopyFromScreen(at,Point.Empty,b.Size,CopyPixelOperation.SourceCopy);
            return Sample(b);
        }
    }
    void Delay(int ms) {
        long until=time.ElapsedMilliseconds+ms;
        do {
            Application.DoEvents();
            if(abort || IsDisposed || !Visible || time.ElapsedMilliseconds>trialTimeout)
                throw new OperationCanceledException("Test cancelled or timed out.");
            Thread.Sleep(4);
        } while(time.ElapsedMilliseconds<until);
    }
    static uint Hash(byte[] data) {
        uint sum=2166136261;
        foreach(byte b in data) sum=unchecked((sum^b)*16777619u);
        return sum;
    }
    static void Put(byte[] data,int pos,uint n) { Buffer.BlockCopy(BitConverter.GetBytes(n),0,data,pos,4); }
    uint[] Request(uint op,byte[] data=null) {
        WriteRequest(op,data);
        return ReadReply(op,1600,data);
    }
    void WriteRequest(uint op,byte[] data=null) {
        var packet=new byte[12+(data==null?0:data.Length)];
        Put(packet,0,Magic); Put(packet,4,op); Put(packet,8,++serial);
        if(data!=null) Buffer.BlockCopy(data,0,packet,12,data.Length);
        int written;
        if(!WTSVirtualChannelWrite(channel,packet,packet.Length,out written) || written!=packet.Length)
            throw new Win32Exception(Marshal.GetLastWin32Error(),"DVC write failed");
    }
    readonly byte[] bytes=new byte[4096];
    uint[] ReadReply(uint op,uint timeout,byte[] data=null) {
        int received;
        if(!WTSVirtualChannelRead(channel,timeout,bytes,bytes.Length,out received)) {
            int code=Marshal.GetLastWin32Error();
            if(timeout==0 && (code==0 || code==232 || code==258 || code==1460)) return null;
            throw new Win32Exception(code,"DVC read failed: "+code);
        }
        if(timeout==0 && received==0) return null;
        int offset=received==44 ? 8 : 0; // Windows DVC reads include CHANNEL_PDU_HEADER
        if(received!=36+offset) throw new Exception("Unexpected DVC response length "+received);
        var ack=new uint[9];
        Buffer.BlockCopy(bytes,offset,ack,0,36);
        if(ack[0]!=Magic || ack[1]!=op || ack[2]!=serial || (op==Frame && data!=null && ack[5]!=Hash(data)))
            throw new Exception("DVC response mismatch");
        return ack;
    }

    uint[] Switch(bool pause) {
        uint[] ack=Request(pause?Pause:Resume);
        for(int i=0;i<20 && (ack[3]!=0)!=pause;i++) { Delay(50); ack=Request(Ping); }
        if((ack[3]!=0)!=pause) throw new Exception("Suppress Output transition failed");
        return ack;
    }
    bool Phase(string label,int count,bool paused) {
        uint[] a=Request(Ping);
        int good=0,failed=0,unique=0;
        uint hash=0;
        int controls=0,errors=0;
        matchedDesktop=matchedWindow=dxErrors=wgcErrors=0;
        long start=time.ElapsedMilliseconds;
        uint[] b=a;
        for(int i=0;i<count;i++) {
            pattern++;
            Refresh();
            Delay(45);
            byte[] data=null;
            try {
                data=CapturePattern();
                for(int retry=0;data==null && retry<(UseMonitor?4:1);retry++) {
                    Delay(35);
                    data=CapturePattern();
                }
            } catch(Win32Exception ex) {
                if(errors++==0) Console.WriteLine("CopyFromScreen error={0} {1}",ex.NativeErrorCode,ex.StackTrace);
            }
            if(data==null) {
                failed++;
                // Explicit synthetic control, never counted as a capture.
                var control=new byte[W*H];
                for(int j=0;j<control.Length;j++) control[j]=(byte)((j/48+pattern)%20*9);
                b=Request(Frame,control);
                controls++;
            } else {
                b=Request(Frame,data);
                if(hash!=b[5]) unique++;
                hash=b[5]; good++;
            }
            if((b[3]!=0)!=paused) throw new Exception("Unexpected change of suppression");
            Delay(50);
        }
        Delay(220);
        b=Request(Ping);
        long elapsed=time.ElapsedMilliseconds-start;
        uint gfx=b[6]-a[6],paint=b[7]-a[7],received=b[4]-a[4],shown=b[8]-a[8];
        Console.WriteLine("{0} ms={1} matches={2}/{3} rejected={4} changed={5} acknowledged={6} bytes={7} preview={8} normalGfx={9} normalPaint={10} suspended={11}",
            label,elapsed,good,count,failed,unique,received,received*W*H,shown,gfx,paint,b[3]);
        Console.WriteLine("captureErrors={0} syntheticControls={1}",errors,controls);
        if(UseMonitor) Console.WriteLine("WGC monitor matches={0} errors={1}",matchedWindow,wgcErrors);
        else if(UseGpu) Console.WriteLine("DXGI desktop matches={0} errors={1}, WGC window matches={2} errors={3}",matchedDesktop,dxErrors,matchedWindow,wgcErrors);
        return good==count && unique==count && received==count && (b[3]!=0)==paused &&
            (paused ? gfx==0 && paint==0 && shown>0 : gfx>0 || paint>0);
    }
    // Capture independently of the stop-and-wait DVC checksum round trip.
    // Only a fully matched, new pattern can reach the transport worker.
    bool Cadence(string label,int duration,bool paused) {
        uint[] a=Request(Ping);
        int first=pattern+1,last=pattern,found=0,submitted=0,draws=0;
        int captureErrors=wgcErrors;
        gpu.CheckRecent=delegate(byte[] data) {
            for(int t=pattern;t>=first && t>last && t>pattern-20;t--) {
                int j=0;
                while(j<data.Length && data[j]==Grey(j%W,j/W,t)) j++;
                if(j==data.Length) { last=t; return true; }
            }
            return false;
        };
        System.Threading.Tasks.Task<uint[]> sending=null;
        byte[] latest=null;
        long start=time.ElapsedMilliseconds,heartbeat=start;
        try {
            while(time.ElapsedMilliseconds-start<duration) {
                long target=start+(draws+1)*1000/30;
                pattern++; draws++; Refresh();
                Delay(17);
                var sample=CapturePattern();
                if(sample!=null) { found++; latest=sample; }
                if(sending!=null && sending.IsCompleted) {
                    if((sending.Result[3]!=0)!=paused) throw new Exception("Unexpected change of suppression");
                    sending=null;
                }
                if(sending==null && (latest!=null || time.ElapsedMilliseconds-heartbeat>400)) {
                    byte[] pixels=latest;
                    latest=null;
                    if(pixels!=null) submitted++;
                    heartbeat=time.ElapsedMilliseconds;
                    sending=System.Threading.Tasks.Task.Run(()=>Request(pixels==null ? Ping : Frame,pixels));
                }
                if(target>time.ElapsedMilliseconds) Delay((int)(target-time.ElapsedMilliseconds));
            }
        } finally {
            gpu.CheckRecent=null;
            if(sending!=null) sending.Wait();
        }
        long ms=time.ElapsedMilliseconds-start;
        Delay(200);
        var b=Request(Ping);
        Console.WriteLine("{0} ms={1} draws={2} freshCapture={3} submitted={4} acknowledged={5} preview={6} normalGfx={7} normalPaint={8} suspended={9} errors={10}",
            label,ms,draws,found,submitted,b[4]-a[4],b[8]-a[8],b[6]-a[6],b[7]-a[7],b[3],wgcErrors-captureErrors);
        return found>1 && submitted>1 && submitted==b[4]-a[4] && (b[3]!=0)==paused &&
            (paused ? b[6]==a[6] && b[7]==a[7] && b[8]>a[8] : b[6]>a[6] || b[7]>a[7]);
    }
    void Test() {
        Request(Ping);
        Console.WriteLine("DVC open and echo OK");
        Show(); Activate(); BringToFront(); Refresh(); Delay(700);
        if(UseGpu) {
            if(!UseMonitor) {
                try { gpu.Desktop(PointToScreen(new Point(16,TopY))); Console.WriteLine("DXGI ready"); }
                catch(Exception e) { Console.WriteLine("DXGI unavailable 0x{0:X8} {1}",e.HResult,e.Message); }
            }
            try { gpu.Window(Handle,UseMonitor); Console.WriteLine(UseMonitor ? "WGC monitor ready" : "WGC window ready"); }
            catch(Exception e) { Console.WriteLine("WGC unavailable 0x{0:X8} {1}",e.HResult,e.Message); }
            Delay(500);
        }
        bool before=UseCadence ? Cadence("before",2000,false) : Phase("before",10,false);
        if(!before) throw new Exception("Normal RDP control phase failed; no suppression attempted.");
        bool during=false;
        try {
            Switch(true);
            Console.WriteLine("Suppression requested and sent");
            Delay(600);
            Request(Ping);
            Delay(400);
            during=UseCadence ? Cadence("suppressed",4500,true) : Phase("suppressed",UseMonitor ? 24 : UseGpu ? 32 : 48,true);
        } finally {
            Switch(false);
            Console.WriteLine("Resume requested and sent");
        }
        Delay(600);
        bool after=UseCadence ? Cadence("after",2000,false) : Phase("after",10,false);
        if(!during || !after) throw new Exception("See phase counts; all criteria were not met.");
        Console.WriteLine("PASS Windows display capture + DVC under Suppress Output + resume");
    }
    public static void Check() {
        using(var f=new AuraDvcProbe(IntPtr.Zero))
        using(var b=new Bitmap(W*S,H*S))
        using(var g=Graphics.FromImage(b)) {
            uint last=0;
            for(int i=1;i<=68;i++) {
                f.Draw(g,0,0,i);
                var pixels=f.Sample(b);
                if(pixels==null || Hash(pixels)==last) throw new Exception("Offscreen pattern test failed");
                last=Hash(pixels);
                b.SetPixel(4,4,Color.Red);
                if(f.Sample(b)!=null) throw new Exception("Invalid sample accepted");
            }
            Console.WriteLine("PASS offscreen 68 frames and foreign-pixel rejection");
        }
    }
    public static void Run() {
        if(!Remote()) throw new Exception("Interactive Windows RDP session required.");
        IntPtr old=SetThreadDpiAwarenessContext(new IntPtr(-4));
        int id=Process.GetCurrentProcess().SessionId;
        IntPtr ch=WTSVirtualChannelOpenEx(id,"AuraProbe1",1);
        if(ch==IntPtr.Zero || ch==new IntPtr(-1)) throw new Win32Exception(Marshal.GetLastWin32Error());
        try { using(var f=new AuraDvcProbe(ch)) using(f.gpu) f.Test(); }
        finally { WTSVirtualChannelClose(ch); SetThreadDpiAwarenessContext(old); }
    }
}
