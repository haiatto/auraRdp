// One-session, explicitly enabled full-desktop test. The only video sink is
// the DVC inside this interactive RDP session. No socket, file or raw frame dump.
using System;
using System.Diagnostics;
using System.Drawing;
using System.Windows.Forms;
using System.Runtime.InteropServices;
using System.Threading;
using System.Collections.Generic;
using System.ComponentModel;

internal sealed partial class GpuProbe {
    delegate int GetTime(IntPtr obj,out long ticks);
    delegate int SetTime(IntPtr obj,long ticks);
    public void UseDevice(IntPtr d3d) { device=d3d; }
    public Size Dimensions { get { return sourceSize; } }
    public void Interval(bool fast) {
        IntPtr it=IntPtr.Zero;
        try {
            it=As(session,"67c0ea62-1f85-5061-925a-239be0ac09cb");
            long ticks;
            if(fast) Ok(Method<SetTime>(it,7)(it,166667));
            Ok(Method<GetTime>(it,6)(it,out ticks));
            Console.WriteLine("WGC min update interval={0:F3} ms",ticks/10000.0);
        } catch(Exception e) { Console.WriteLine("WGC interval unavailable 0x{0:X8}",e.HResult); }
        finally { Release(ref it); }
    }
    // Poll the free-threaded WGC pool. In timing-only mode the texture is
    // never opened, copied or mapped. SystemRelativeTime is the capture clock.
    public bool Next(NvStream encoder,int seq,bool key,double due,out long clock,out int size,out double cost) {
        IntPtr frame=IntPtr.Zero,surface=IntPtr.Zero,access=IntPtr.Zero,tex=IntPtr.Zero;
        clock=0; size=0; cost=0;
        try {
            Ok(Method<Get>(pool,7)(pool,out frame));
            if(frame==IntPtr.Zero) return false;
            Ok(Method<GetTime>(frame,7)(frame,out clock));
            Size dimensions;
            Ok(Method<GetSize>(frame,8)(frame,out dimensions));
            if(dimensions!=sourceSize) throw new Exception("Display changed; resume standard RDP");
            if(encoder==null || clock/10000.0<due) return true;
            long start=Stopwatch.GetTimestamp();
            Ok(Method<Get>(frame,6)(frame,out surface));
            access=As(surface,"a9b3d012-3df2-4ee3-b8d1-8695f457d3c1");
            Guid iid=new Guid(texIID);
            Ok(Method<Access>(access,3)(access,ref iid,out tex));
            size=encoder.Encode(tex,seq,key);
            cost=(Stopwatch.GetTimestamp()-start)*1000.0/Stopwatch.Frequency;
            return true;
        } finally {
            Release(ref tex); Release(ref access); Release(ref surface); Close(ref frame);
        }
    }
}

public sealed partial class AuraDvcProbe {
    [DllImport("winmm.dll")] static extern uint timeBeginPeriod(uint msec);
    [DllImport("winmm.dll")] static extern uint timeEndPeriod(uint msec);
    GpuProbe windowTiming;
    const uint Video=5, Stats=6, Pace=7, Meter=8;
    int ackMs;
    bool interactive,adaptive,classic,fixedScale,continuous;
    const uint ContinuousCap=0x400u;
    static uint PaceOptions(int interval,bool hybrid,bool unlimited,uint capabilities) {
        if(unlimited && (!hybrid || (capabilities&ContinuousCap)==0))
            throw new InvalidOperationException("この Aura RDP は連続転送に未対応です。Aura 側を更新するか、自動停止時間を指定してください。");
        return (uint)interval | (hybrid ? 0x80000000u : 0u) | (unlimited ? 0x40000000u : 0u);
    }
    static long GraphicsDelta(uint[] first,uint[] last) {
        if((first[3]&ContinuousCap)==0) return unchecked(last[4]-first[4]);
        return (((long)last[6]<<32) | last[4])-(((long)first[6]<<32) | first[4]);
    }
    static bool Running(int duration,long elapsed) { return duration==0 || elapsed<duration; }
    internal static Action<long,uint,int> Progress=null;
    internal static bool StopRequested;
    internal static long VideoBytes,GraphicsBytes;
    internal static uint DecodedFrames;
    int returns;
    void EndMotion() {
        byte[] idle=new byte[12];
        Put(idle,0,Magic); Put(idle,4,10); Put(idle,8,(uint)seq);
        int sent;
        if(!WTSVirtualChannelWrite(channel,idle,idle.Length,out sent) || sent!=idle.Length)
            throw new Win32Exception(Marshal.GetLastWin32Error(),"DVC idle failed");
        returns++;
        // Force a desktop update after releasing queued standard frames.
        pattern++;
        Refresh();
    }
    void BeginPace() {
        uint options=PaceOptions(ackMs,adaptive,continuous,continuous ? Request(Meter)[3] : 0u);
        var ack=Request(Pace,BitConverter.GetBytes(options));
        for(int i=0;i<20 && ack[3]==0;i++) { Delay(50); ack=Request(Ping); }
        if(ack[3]==0 || Request(Meter)[8]!=(adaptive ? 6u : 1u))
            throw new Exception("ACK pacing unavailable. Use Aura 0.1.9+ and 32-bit RDPGFX.");
    }
    int seq,rate;
    bool forceIdr=true;
    readonly byte[] videoPacket=new byte[1024*1024+40+8192];
    void SendVideo(NvStream enc,int length,bool key) {
        Put(videoPacket,0,Magic); Put(videoPacket,4,enc.Cropped ? 11u : enc.Adaptive ? 9u : Video); Put(videoPacket,8,(uint)seq);
        Put(videoPacket,12,(uint)enc.Width); Put(videoPacket,16,(uint)enc.Height);
        Put(videoPacket,20,key ? 1u : 0u);
        int offset=24;
        if(enc.Adaptive) {
            Put(videoPacket,24,(uint)enc.SourceWidth);
            Put(videoPacket,28,(uint)enc.SourceHeight);
            offset=32;
            if(enc.Cropped) {
                Put(videoPacket,32,(uint)(enc.Left | enc.Top<<16));
                Put(videoPacket,36,(uint)(enc.RegionWidth | enc.RegionHeight<<16));
                offset+=8;
            }
            Buffer.BlockCopy(enc.Mask,0,videoPacket,offset,enc.Mask.Length);
            offset+=enc.Mask.Length;
        }
        Buffer.BlockCopy(enc.Payload,0,videoPacket,offset,length);
        int sent;
        if(!WTSVirtualChannelWrite(channel,videoPacket,length+offset,out sent) || sent!=length+offset)
            throw new Win32Exception(Marshal.GetLastWin32Error(),"AVC DVC write failed");
    }
    uint[] Counters(bool paused) {
        return ValidateStats(Request(Stats),paused);
    }
    uint[] ValidateStats(uint[] ack,bool paused) {
        if(ack[8]>=20 && ack[8]<=24) {
            string[] stages={"初期化","入力バッファ待ち","データ入力","復号出力","表示更新待ち"};
            throw new InvalidOperationException("Aura の動画復号が停止しました（"+stages[ack[8]-20]+"、"+ack[8]+"）。\n標準表示に戻しました。もう一度「転送を開始」を押すと、この接続では切り出しを使わずに再試行します。");
        }
        if(ack[8]==2) throw new InvalidOperationException("Aura の動画復号が停止しました。0.1.10 では再接続が必要です。");
        if(ack[8]==99) throw new OperationCanceledException("Aura 側で転送を停止しました。");
        if(ack[8]!=0 || (ack[3]!=0)!=paused)
            throw new Exception("Client stopped or lost graphics. Status "+ack[8]);
        return ack;
    }
    // Timing-only tests use the same moving window in each phase. No readback,
    // image comparison, Sleep-per-frame, or video packets enter that test.
    void Stage(string label,int duration,bool paused,NvStream enc) {
        if(scroll) { pattern=0; Refresh(); }
        Delay(250);
        uint[] a=Counters(paused);
        uint[] m0=ackMs>0 ? Request(Meter) : null;
        if(enc!=null && enc.Optimized && m0!=null) enc.CanCrop=(m0[3]&0x100)!=0;
        List<double> intervals=new List<double>();
        int draws=0,frames=0,encoded=0,polls=0;
        long bytes=0,prev=0;
        double nextDraw=0,nextEncode=0,encodeMs=0,writeMs=0;
        int windowCount=0;
        long windowPrev=0;
        var windowIntervals=new List<double>();
        // Drop stale samples queued during warm-up and status negotiation.
        for(int i=0;i<3;i++) {
            long stamp; int length; double ms;
            if(!gpu.Next(null,0,false,0,out stamp,out length,out ms)) break;
        }
        var watch=Stopwatch.StartNew();
        int statusPeriod=enc!=null && enc.Optimized ? 300 : 600;
        long nextStatus=statusPeriod,pendingAt=-1;
        int sentAtRequest=0,recoveries=0;
        uint lastRx=a[4],lastDecoded=a[5];
        double firstStamp=-1;
        int[] cadence=continuous ? null : new int[duration/1000+1];
        while(Running(duration,watch.ElapsedMilliseconds)) {
            Application.DoEvents();
            if(interactive && paused && (abort || StopRequested)) {
                abort=false;
                break;
            }
            if(abort || IsDisposed || !Visible || time.ElapsedMilliseconds>trialTimeout)
                throw new OperationCanceledException("Trial cancelled");
            double now=watch.Elapsed.TotalMilliseconds;
            if(adaptive && paused && enc.Idle(Stopwatch.GetTimestamp()*1000/Stopwatch.Frequency)) EndMotion();
            // Keep our own status badge from becoming a second distant motion region.
            if(now>=nextDraw && !(interactive && paused && enc.Optimized && enc.Tracking)) {
                bool still=adaptive && scroll && (int)(now/1000)%5>=3;
                draws++; if(!still && !continuous) pattern++;
                if(continuous) liveLabel="GPU   |   STOP";
                else if(interactive) liveLabel=paused ? String.Format("{0}  |  {1}s  |  STOP",
                    enc.Optimized ? "AUTO" : adaptive && !enc.Active ? "RDP" : "AVC "+(enc.Width==enc.RegionWidth ? 100 : scalePercent)+"%",
                    (int)Math.Ceiling((duration-now)/1000)) : "Aura   |   Standard RDP";
                Refresh();
                nextDraw=continuous ? double.PositiveInfinity : Math.Max(nextDraw+(interactive ? 400 : 1000.0/(ackMs>0 ? 60 : rate)),now+2);
            }
            // Poll WTS on the same thread. Continue capture during the round trip.
            if(now>=nextStatus && pendingAt<0) {
                if(!Remote()) throw new OperationCanceledException("Remote desktop ended");
                WriteRequest(Stats);
                sentAtRequest=seq;
                pendingAt=watch.ElapsedMilliseconds;
            }
            if(pendingAt>=0) {
                var live=ReadReply(Stats,0);
                if(live!=null) {
                    ValidateStats(live,paused);
                    // This reply can only include packets sent before its request.
                    if(enc!=null && sentAtRequest>live[4]-initial[4]+10) throw new Exception("DVC falling behind");
                    if(enc!=null && enc.Optimized && NvStream.NeedsIdr(live[4]-lastRx,live[5]-lastDecoded)) {
                        forceIdr=true;
                        recoveries++;
                    }
                    lastRx=live[4]; lastDecoded=live[5];
                    if(interactive && paused && Progress!=null)
                        Progress(bytes,live[5]-a[5],continuous ? (int)(now/1000) : (int)Math.Ceiling((duration-now)/1000));
                    pendingAt=-1;
                    nextStatus=watch.ElapsedMilliseconds+statusPeriod;
                } else if(now-pendingAt>1500) throw new Exception("DVC status timeout");
            }
            long stamp; int length; double ms;
            bool key=forceIdr || (seq%(enc!=null && enc.Optimized ? 2*rate : rate)==0);
            polls++;
            if(windowTiming!=null && windowTiming.Next(null,0,false,0,out stamp,out length,out ms)) {
                windowCount++;
                if(windowPrev!=0) windowIntervals.Add((stamp-windowPrev)/10000.0);
                windowPrev=stamp;
            }
            if(gpu.Next(enc,seq,key,nextEncode,out stamp,out length,out ms)) {
                frames++;
                if(!continuous && prev!=0) intervals.Add((stamp-prev)/10000.0);
                prev=stamp;
                if(length!=0) {
                    double t=watch.Elapsed.TotalMilliseconds;
                    SendVideo(enc,length,enc.Key);
                    writeMs+=watch.Elapsed.TotalMilliseconds-t;
                    seq++; encoded++; bytes+=length; encodeMs+=ms;
                    if(cadence!=null) cadence[Math.Min(cadence.Length-1,(int)(t/1000))]++;
                    forceIdr=false;
                    // Use a fixed clock. Allow one frame of jitter without building
                    // a backlog on a static desktop. Never synthesize extra frames.
                    double period=1000.0/rate;
                    if(firstStamp<0) firstStamp=stamp/10000.0;
                    firstStamp=Math.Max(firstStamp,stamp/10000.0-encoded*period);
                    nextEncode=firstStamp+(encoded-0.85)*period;
                }
            } else Thread.Sleep(1);
        }
        double sec=Math.Max(0.001,watch.Elapsed.TotalSeconds);
        if(pendingAt>=0) ValidateStats(ReadReply(Stats,1600),paused);
        if(windowTiming!=null) {
            windowIntervals.Sort();
            Console.WriteLine("Window WGC={0} fps={1:F1} medianMs={2:F2}",windowCount,windowCount/sec,
                windowIntervals.Count==0 ? 0 : windowIntervals[windowIntervals.Count/2]);
        }
        double gfxMbps=0;
        if(m0!=null) {
            var m=Request(Meter);
            long gfx=GraphicsDelta(m0,m);
            if(interactive && paused) GraphicsBytes=gfx;
            gfxMbps=gfx*8e-6/sec;
            Console.WriteLine("RDPGFX bytes={0} Mbps={1:F3} sentACK={2} held={3} pacing={4} combinedMbps={5:F3}",
                gfx,gfx*8e-6/sec,m[5]-m0[5],m[7],m[8],(bytes+gfx)*8e-6/sec);
            if((m[8]!=0)!=paused || (!paused && m[7]!=0)) throw new Exception("ACK pacing state mismatch");
            if(paused && adaptive) {
                Console.WriteLine("Recovery IDR requests={0}",recoveries);
                Console.WriteLine("Optimized={0} cropCap={1} cropped={2} cropHeaderBytes={3} native={4}",
                    enc.Optimized,enc.CanCrop,enc.CroppedFrames,8*enc.CroppedFrames,enc.NativeFrames);
                Console.WriteLine("Hybrid bursts={0} idle={1} peakTiles={2}/{3} maskBytes={4} idleNow={5}",
                    enc.Bursts,returns,enc.PeakTiles,((enc.SourceWidth+31)/32)*((enc.SourceHeight+31)/32),
                    enc.Mask.Length*encoded,m[8]==6);
                if(!enc.Active && (m[8]!=6 || m[7]!=0)) throw new Exception("Standard frame ACKs not restored");
            }
        }
        Delay(220);
        uint[] b=Counters(paused);
        if(interactive && paused) { VideoBytes=bytes; DecodedFrames=b[5]-a[5]; }
        intervals.Sort();
        Console.WriteLine("{0}: sec={1:F3} draws={2} polls={3} WGC={4} fps={5:F1} medianMs={6:F2} normalGfx={7}",
            label,sec,draws,polls,frames,frames/sec,intervals.Count==0 ? 0 : intervals[intervals.Count/2],b[6]-a[6]);
        if(enc!=null) {
            Console.WriteLine("H264 count={0} bytes={1} Mbps={2:F2} scaleEncodeMs={3:F2} sendMs={4:F2} DVC={5} HW={6} texture={7} totals={8}/{9}/{10}/{11}",
                encoded,bytes,bytes*8e-6/sec,encodeMs/Math.Max(1,encoded),writeMs/Math.Max(1,encoded),
                b[4]-a[4],b[5]-a[5],b[7]-a[7],seq,b[4]-initial[4],b[5]-initial[5],b[7]-initial[7]);
            Console.WriteLine("fps encoded={0:F2} decoded={1:F2} textureUpdates={2:F2} frames/s={3}",
                encoded/sec,(b[5]-a[5])/sec,(b[7]-a[7])/sec,cadence==null ? "live" : String.Join(",",Array.ConvertAll(cadence,i=>i.ToString()),0,duration/1000));
            if(interactive && paused && adaptive)
                lastResult=String.Format("動画 {0} 枚   /   切り出し {1} 枚   /   等倍 {2} 枚\n標準映像 {3:F3} Mbps   /   H.264 {4:F3} Mbps",b[5]-a[5],enc.CroppedFrames,enc.NativeFrames,gfxMbps,bytes*8e-6/sec);
            else if(interactive && paused)
                lastResult=String.Format("復号 {0:F1} fps   /   表示更新 {1:F1} 回/秒\n標準映像 {2:F3} Mbps   /   H.264 {3:F2} Mbps",
                    (b[5]-a[5])/sec,(b[7]-a[7])/sec,gfxMbps,bytes*8e-6/sec);
            if((encoded<1 && (!adaptive || scroll)) || b[4]-a[4]!=encoded ||
                    (encoded>0 && (b[5]<=a[5] || b[7]<=a[7])))
                throw new Exception("Hardware presentation not confirmed");
        }
        if((!interactive && frames<1) || (paused && ackMs==0 && b[6]!=a[6])) throw new Exception("Unexpected WGC or standard graphics state");
        if(!interactive && ackMs>0 && !paused && b[6]==a[6]) throw new Exception("Standard RDPGFX not updating");
    }
    uint[] initial;
    int scalePercent;

    // Deterministic local scroll surface. Identical starting phase in each measurement.
    void MakeScroll(Rectangle work) {
        ClientSize=new Size(Math.Min(1280,work.Width-24),Math.Min(800,work.Height-24));
        scrollPage=new Bitmap(ClientSize.Width,2*ClientSize.Height);
        using(var g=Graphics.FromImage(scrollPage))
        using(var font=new Font("Consolas",15,FontStyle.Regular,GraphicsUnit.Pixel)) {
            g.Clear(BackColor);
            int rows=Math.Max(1,ClientSize.Height/25);
            var random=new Random(318);
            for(int i=0;i<rows;i++) {
                string line=String.Format(" {0:D4}    Aura RDP    Frame {1:D5}    {2:X8}     H.264  /  D3D11   |   {3:D5} bytes",
                    i,random.Next(99999),random.Next(),random.Next(99999));
                int bar=random.Next(10,350);
                for(int copy=0;copy<2;copy++) {
                    int y=copy*ClientSize.Height+i*25;
                    g.DrawString(line,font,i%4==0 ? Brushes.Aquamarine : Brushes.White,12,y+3);
                    g.FillRectangle(i%2==0 ? Brushes.Teal : Brushes.SteelBlue,800,y+4,bar,15);
                }
            }
        }
    }
    bool scroll;
    void DesktopTest(NvStream enc,int percent,int fps,int kbps,int seconds) {
        trialCaption=enc==null ? "Monitor timing only" : "Full desktop to Aura via RDP";
        rate=fps;
        scalePercent=percent;
        int baselineSeconds=scroll ? seconds : Math.Min(seconds,7);
        continuous=seconds==0;
        trialTimeout=continuous ? long.MaxValue : (seconds+baselineSeconds)*1000L+25000;
        initial=Counters(false);
        if(Screen.AllScreens.Length!=1) throw new Exception("Use a single RDP display");
        StartPosition=FormStartPosition.Manual;
        var work=Screen.PrimaryScreen.WorkingArea;
        Location=new Point(work.Left+12,work.Top+12);
        if(scroll) MakeScroll(work);
        if(interactive) {
            Text="Aura RDP Companion";
            liveLabel="Aura   |   Starting";
            MouseClick+=(o,e)=>{abort=true;};
            ClientSize=new Size(180,26);
            Location=new Point(work.Left+4,work.Bottom-30);
        }
        Show(); if(!interactive) Activate(); Refresh(); Delay(250);
        if(enc!=null) gpu.UseDevice(enc.Device());
        gpu.Window(Handle,true);
        gpu.Interval(false);
        if(windowTiming!=null) windowTiming.Window(Handle,false);
        if(enc!=null) {
            var size=gpu.Dimensions;
            enc.Adaptive=adaptive; enc.Classic=classic; enc.FixedScale=fixedScale;
            enc.Start(size.Width,size.Height,percent,fps,kbps);

        }
        if(ackMs>0 && !interactive) Stage("baseline",baselineSeconds*1000,false,null);
        if(!adaptive && (enc!=null || ackMs==0)) Stage("normal",enc==null ? 2500 : 1800,false,enc);
        try {
            if(ackMs>0) BeginPace(); else Switch(true);
            if(ackMs==0) Delay(400);
            forceIdr=true;
            if(ackMs>0) Stage("paced "+ackMs+"ms",seconds*1000,true,enc);
            else if(enc==null) {
                Stage("suppressed raw",3000,true,null);
                gpu.Interval(true);
                Stage("suppressed 16ms request",3000,true,null);
            } else Stage("suppressed full desktop",seconds*1000,true,enc);
        } finally {
            abort=false;
            Switch(false);
            Console.WriteLine("Standard RDP output enabled");
        }
        if(!interactive) Stage("restored",1800,false,null);
        Console.WriteLine(enc==null ? "PASS capture timing" : "PASS full desktop NVENC + DVC + MediaCodec");
    }
    public static void RunDesktop(bool timing,int scale,int fps,int kbps,int seconds,bool compareWindow,int interval,bool live,bool scrollTest,bool hybrid,bool baseline=false,bool fixedPixels=false) {
        if(seconds<0 || seconds>300 || (seconds==0 && (!live || !hybrid || timing || scrollTest || interval<100)))
            throw new ArgumentOutOfRangeException("seconds");
        if(!Remote()) throw new Exception("Interactive Windows RDP session required");
        StopRequested=false;
        VideoBytes=GraphicsBytes=0; DecodedFrames=0; lastResult="";
        IntPtr old=SetThreadDpiAwarenessContext(new IntPtr(-4));
        IntPtr ch=IntPtr.Zero;
        bool timer=false;
        try {
            using(var process=Process.GetCurrentProcess())
                ch=WTSVirtualChannelOpenEx(process.SessionId,"AuraProbe1",1);
            if(ch==IntPtr.Zero || ch==new IntPtr(-1)) throw new Win32Exception(Marshal.GetLastWin32Error());
            timer=timeBeginPeriod(1)==0;
            using(var f=new AuraDvcProbe(ch)) using(var enc=timing ? null : new NvStream()) using(f.gpu)
            using(var window=timing && compareWindow ? new GpuProbe() : null) {
                f.ackMs=interval;
                f.interactive=live;
                f.windowTiming=window;
                f.scroll=scrollTest;
                f.adaptive=hybrid; f.classic=baseline; f.fixedScale=fixedPixels;
                try { f.DesktopTest(enc,scale,fps,kbps,seconds); }
                finally { if(f.scrollPage!=null) f.scrollPage.Dispose(); }
            }
        } finally {
            if(timer) timeEndPeriod(1);
            if(ch!=IntPtr.Zero && ch!=new IntPtr(-1)) WTSVirtualChannelClose(ch);
            if(old!=IntPtr.Zero) SetThreadDpiAwarenessContext(old);
        }
    }
}
