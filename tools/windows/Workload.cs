// Runs in the existing interactive Windows session. Renders generated data only.
// No capture, input injection, network listeners or changes to system settings.
using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Diagnostics;
using System.Management;
using System.Runtime.InteropServices;
using System.Windows.Forms;
using System.Collections.Generic;
using System.Threading;

public sealed class RdpWorkload : Form
{
    [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr value);
    [DllImport("wtsapi32.dll")] static extern bool WTSQuerySessionInformation(
        IntPtr server, int session, int field, out IntPtr buffer, out int length);
    [DllImport("wtsapi32.dll")] static extern void WTSFreeMemory(IntPtr buffer);

    public sealed class Result {
        public string Scene {get;set;}
        public int Width {get;set;}
        public int Height {get;set;}
        public int Presentations {get;set;}
        public long Milliseconds {get;set;}
        public long ClientRx {get;set;}
        public long ClientTx {get;set;}
        public long Bytes {get;set;}
        public long OutputFrames {get;set;}
    }
    sealed class Sample {
        public long rx, tx, frames=-1;
        public string instance;
    }

    static bool IsRemote() {
        IntPtr p; int size;
        if (!WTSQuerySessionInformation(IntPtr.Zero, Process.GetCurrentProcess().SessionId, 16, out p, out size))
            return false;
        try { return size>=2 && Marshal.ReadInt16(p)==2; }
        finally { WTSFreeMemory(p); }
    }
    static Sample Read() {
        if (!IsRemote()) throw new InvalidOperationException("An interactive RDP connection is required.");
        Sample s = new Sample();
        using(var q=new ManagementObjectSearcher("SELECT Name,TotalSentBytes,TotalReceivedBytes FROM Win32_PerfRawData_Counters_RemoteFXNetwork"))
        using(var entries=q.Get()) {
            foreach(ManagementObject x in entries) using(x) {
                string id=Convert.ToString(x["Name"]);
                if(id=="_Total") continue;
                if(s.instance!=null) throw new InvalidOperationException("Ambiguous RDP counters.");
                s.instance=id;
                s.rx=Convert.ToInt64(x["TotalSentBytes"]);
                s.tx=Convert.ToInt64(x["TotalReceivedBytes"]);
            }
        }
        if(s.instance==null) throw new InvalidOperationException("RemoteFX Network not available.");
        using(var q=new ManagementObjectSearcher("SELECT Name,OutputFramesPerSecond FROM Win32_PerfRawData_Counters_RemoteFXGraphics"))
        using(var entries=q.Get()) {
            foreach(ManagementObject x in entries) using(x) {
                if(Convert.ToString(x["Name"])==s.instance)
                    s.frames=Convert.ToInt64(x["OutputFramesPerSecond"]);
            }
        }
        return s;
    }
    public static string Status() {
        IntPtr previous=SetThreadDpiAwarenessContext(new IntPtr(-4));
        try {
            if (!IsRemote()) return "No active RDP on this desktop";
            var b=Screen.PrimaryScreen.Bounds;
            Sample s=Read();
            return String.Format("RDP {0}x{1}, displays={2}, received={3}, sent={4}, frames={5}",
                b.Width,b.Height,Screen.AllScreens.Length,s.rx,s.tx,s.frames);
        } finally { SetThreadDpiAwarenessContext(previous); }
    }
    static readonly string[] names={"Idle","Pages","Scroll","Motion","PagesAgain"};
    static readonly int[] count={1,10,180,240,10};
    static readonly int[] duration={5000,9000,12000,12000,9000};
    readonly Font heading=new Font("Segoe UI",22,FontStyle.Bold,GraphicsUnit.Pixel);
    readonly Font body=new Font("Consolas",17,FontStyle.Regular,GraphicsUnit.Pixel);
    readonly Bitmap[] pages=new Bitmap[5];
    readonly Bitmap report;
    int stage=-1, frame;
    bool interrupted;
    readonly Rectangle bounds;
    RdpWorkload(Rectangle b) {
        bounds=b;
        Text="Aura RDP measurement";
        FormBorderStyle=FormBorderStyle.None;
        StartPosition=FormStartPosition.Manual;
        AutoScaleMode=AutoScaleMode.None;
        Bounds=b;
        DoubleBuffered=true;
        ShowInTaskbar=false;
        KeyPreview=true;
        TopMost=true;
        BackColor=Color.FromArgb(18,30,48);
        for(int i=0;i<5;i++) pages[i]=Page(b.Width,b.Height,i);
        report=Page(b.Width,b.Height+1800,6);
    }
    Bitmap Page(int w,int h,int page) {
        var bitmap=new Bitmap(w,h);
        using(Graphics g=Graphics.FromImage(bitmap)) {
            g.Clear(Color.FromArgb(247,249,252));
            g.FillRectangle(Brushes.MidnightBlue,0,0,w,72);
            g.DrawString("Northline     /     Quarterly inventory     /     "+(page+1),heading,Brushes.White,30,20);
            var random=new Random(100+page);
            for(int i=0,y=80;y<h;i++,y+=34) {
                if(i%2==0) g.FillRectangle(Brushes.AliceBlue,0,y,w,34);
                string line=String.Format("{0:000}     Station {1:000}      Apr {2:00}       {3:0000}   units      {4,4}%",i,random.Next(350),i%28+1,random.Next(5400),random.Next(101));
                g.DrawString(line,body,Brushes.DarkSlateGray,26,y+5);
                g.FillRectangle(i%5==0 ? Brushes.DarkCyan : Brushes.SteelBlue,w/2+30,y+10,
                    random.Next(8,Math.Max(12,w/2-70)),14);
            }
        }
        return bitmap;
    }
    void Render(Graphics g) {
        if (stage==-1) {
            g.Clear(BackColor);
            g.DrawString("RDP   /   Measuring transfer     -     Esc to stop",heading,Brushes.White,40,40);
            return;
        }
        if(stage==2) g.DrawImageUnscaled(report,0,-frame*10);
        else g.DrawImageUnscaled(pages[(stage==1||stage==4) ? frame%pages.Length : 0],0,0);
        if(stage==3) {
            int w=bounds.Width/2,h=bounds.Height/2;
            var area=new Rectangle(bounds.Width/4,bounds.Height/4,w,h);
            g.SetClip(area);
            g.SmoothingMode=SmoothingMode.AntiAlias;
            using(var gradient=new LinearGradientBrush(area,Color.Navy,Color.Teal,35f))
                g.FillRectangle(gradient,area);
            for(int j=0;j<80;j++) {
                int x=(j*157+frame*(4+j%9))%(w+100)-50;
                int y=(int)((0.5+0.43*Math.Sin(j*0.74+frame*0.038))*h);
                int r=16+j%7*10;
                using(var brush=new SolidBrush(Color.FromArgb(170,(j*23)%255,210,(j*67)%255)))
                    g.FillEllipse(brush,x+area.Left-r/2,y+area.Top-r/2,r,r);
            }
            g.ResetClip();
        }
        g.FillRectangle(Brushes.MidnightBlue,0,bounds.Height-42,bounds.Width,42);
        g.DrawString("RDP    /    "+(stage==4 ? "Pages" : names[stage])+"      -      Esc to stop",body,Brushes.White,25,bounds.Height-33);
    }
    protected override void OnPaint(PaintEventArgs e) { Render(e.Graphics); }
    protected override void OnKeyDown(KeyEventArgs e) { if(e.KeyCode==Keys.Escape) interrupted=true; }
    protected override void Dispose(bool disposing) {
        if(disposing) {
            foreach(var page in pages) if(page!=null) page.Dispose();
            if(report!=null) report.Dispose();
            heading.Dispose(); body.Dispose();
        }
        base.Dispose(disposing);
    }
    void Wait(Stopwatch timer,long target) {
        do {
            Application.DoEvents();
            if(interrupted || IsDisposed || !Visible || Bounds!=bounds || Screen.PrimaryScreen.Bounds!=bounds)
                throw new OperationCanceledException("Measurement interrupted or resized");
            long ms=target-timer.ElapsedMilliseconds;
            if(ms<=0) break;
            Thread.Sleep((int)Math.Min(ms,10));
        } while(true);
    }
    Result[] Measure() {
        var results=new List<Result>();
        Show(); Activate(); Refresh();
        Wait(Stopwatch.StartNew(),2200);
        stage=0; Refresh();
        Wait(Stopwatch.StartNew(),2200);
        Sample a=Read();
        for(int i=0;i<names.Length;i++) {
            stage=i;
            var timer=Stopwatch.StartNew();
            for(frame=0;frame<count[i];frame++) {
                Wait(timer,frame*duration[i]/count[i]);
                Refresh();
            }
            Wait(timer,duration[i]+1100);
            Sample b=Read();
            if(a.instance!=b.instance || b.rx<a.rx || b.tx<a.tx)
                throw new InvalidOperationException("Counter changed or reset");
            long rx=b.rx-a.rx,tx=b.tx-a.tx;
            if(i>0 && rx==0) throw new InvalidOperationException("No graphics bytes");
            results.Add(new Result { Scene=names[i], Width=bounds.Width,Height=bounds.Height,
                ClientRx=rx,ClientTx=tx,Bytes=rx+tx,Presentations=count[i],Milliseconds=timer.ElapsedMilliseconds,
                OutputFrames=(a.frames<0 || b.frames<a.frames) ? -1 : b.frames-a.frames });
            a=b;
        }
        return results.ToArray();
    }
    public static Result[] Run(int width,int height) {
        IntPtr previous=SetThreadDpiAwarenessContext(new IntPtr(-4));
        try {
            Read();
            var b=Screen.PrimaryScreen.Bounds;
            if(Screen.AllScreens.Length!=1 || b.Width!=width || b.Height!=height || width>3840 || height>3840)
                throw new InvalidOperationException("Check resolution and monitor count. "+Status());
            using(var form=new RdpWorkload(b)) return form.Measure();
        } finally { SetThreadDpiAwarenessContext(previous); }
    }
    public static string Check() {
        using(var form=new RdpWorkload(new Rectangle(0,0,1920,1080)))
        using(var bitmap=new Bitmap(1920,1080))
        using(var g=Graphics.FromImage(bitmap)) {
            for(int i=0;i<names.Length;i++) {
                form.stage=i;
                form.frame=count[i]-1;
                form.Render(g);
                if(bitmap.GetPixel(5,1075).ToArgb()!=Color.MidnightBlue.ToArgb()) throw new Exception("Render error");
            }
        }
        return "Rendered all five test scenes off-screen";
    }
}
