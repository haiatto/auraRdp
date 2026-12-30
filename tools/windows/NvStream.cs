using System;
using System.Runtime.InteropServices;
using System.Diagnostics;
internal sealed class NvStream:IDisposable {
    [DllImport("AuraScale.dll")] static extern int aura_device(out IntPtr e,out IntPtr device);
    [DllImport("AuraScale.dll")] static extern int aura_init(IntPtr e,int sw,int sh,int w,int h,int fps,int bitrate,int flags);
    [DllImport("AuraScale.dll")] static extern int aura_region(IntPtr e,int x,int y,int rw,int rh,
        int w,int h,byte[] priorities,int count);
    [DllImport("AuraScale.dll")] static extern int aura_encode(IntPtr e,IntPtr tex,int frame,int force,
        [Out] byte[] dest,int capacity,out int written);
    [DllImport("AuraScale.dll")] static extern void aura_free(IntPtr e);
    [DllImport("AuraScale.dll")] static extern int aura_motion(IntPtr e,IntPtr texture,[Out] int[] output,int count);
    IntPtr encoder;
    public int SourceWidth,SourceHeight;
    public bool CanCrop,Classic,FixedScale;
    public int NativeFrames;
    public bool Optimized { get { return Adaptive && !Classic; } }
    // A six-packet queue overflow leaves the receiver waiting for an IDR.
    // Use interval counts: lifetime totals include losses from older trials.
    internal static bool NeedsIdr(uint received,uint decoded) {
        return received>=6 && decoded<=received-6;
    }
    public int Left,Top,RegionWidth,RegionHeight,CroppedFrames;
    public bool Cropped { get { return RegionWidth!=SourceWidth || RegionHeight!=SourceHeight; } }
    int scale,maxWidth,maxHeight;
    byte[] priorities;
    bool selectRegion;
    int[] counts;
    public byte[] Mask;
    public bool Adaptive,Active,Key;
    public int Bursts,PeakTiles;
    int streak;
    public bool Tracking { get { return Active ||
        (streak>0 && Stopwatch.GetTimestamp()*1000/Stopwatch.Frequency-lastMotion<120); } }
    long lastMotion;
    public bool Idle(long now) {
        if(!Active || now-lastMotion<(Optimized ? 230 : 420)) return false;
        Active=false;
        streak=0;
        return true;
    }
    public bool Motion(long now) {
        int total=0,tiles=0;
        foreach(int measure in counts) { int pixels=measure&65535; total+=pixels; if(pixels>0) tiles++; }
        if(!Active && now-lastMotion>120) streak=0;
        if(total>=Math.Max(2048,SourceWidth*SourceHeight/512) && tiles>=8) {
            lastMotion=now;
            if(!Active && streak==0) Array.Clear(Mask,0,Mask.Length);
            if(!Active && ++streak>=3) {
                Active=true; Bursts++; selectRegion=true;
                Key=true;
            }
        }
        if(!Active && streak==0) return false;
        // Keep the union until the standard RDP frame has caught up.
        int covered=0;
        for(int i=0;i<counts.Length;i++) {
            int changed=counts[i]&65535;
            if(changed>0) Mask[i/8]|=(byte)(1<<(i%8));
            // High-contrast edges with moderate motion are common on scrolling text.
            priorities[i]=(byte)(((Mask[i/8] & (1<<(i%8)))==0) ? 0 :
                ((counts[i]>>16)>=48 && changed<900 ? 2 : 1));
            if((Mask[i/8] & (1<<(i%8)))!=0) covered++;
        }
        if(Active) PeakTiles=Math.Max(PeakTiles,covered);
        return Active && total>0;
    }
    void FullRegion() {
        Left=Top=0;
        RegionWidth=SourceWidth; RegionHeight=SourceHeight;
        Width=maxWidth; Height=maxHeight;
    }
    // Freeze the crop for one burst. Expand only once, to the entire desktop,
    // if a new change leaves the guard band. This bounds MediaCodec restarts.
    void ChooseRegion() {
        int cols=(SourceWidth+31)/32;
        int l=SourceWidth,t=SourceHeight,r=0,b=0;
        for(int i=0;i<priorities.Length;i++) if(priorities[i]!=0) {
            int x=i%cols*32,y=i/cols*32;
            l=Math.Min(l,x); t=Math.Min(t,y);
            r=Math.Max(r,x+32); b=Math.Max(b,y+32);
        }
        r=Math.Min(SourceWidth,r); b=Math.Min(SourceHeight,b);
        if(selectRegion) {
            selectRegion=false;
            FullRegion();
            if(!CanCrop || r<=l || b<=t) return;
            l=Math.Max(0,(l-32)/128*128); t=Math.Max(0,(t-32)/128*128);
            r=Math.Min(SourceWidth,((r+159)/128)*128);
            b=Math.Min(SourceHeight,((b+159)/128)*128);
            l=Math.Max(0,Math.Min(l,r-384)); t=Math.Max(0,Math.Min(t,b-256));
            r=Math.Min(SourceWidth,Math.Max(r,l+384)); b=Math.Min(SourceHeight,Math.Max(b,t+256));
            if((long)(r-l)*(b-t)*5 >= (long)SourceWidth*SourceHeight*4) return;
            int w=(int)Math.Round((r-l)*scale/200.0)*2;
            int h=(int)Math.Round((b-t)*scale/200.0)*2;
            // A small crop can carry 1:1 text within the requested full-frame pixel budget.
            if(!FixedScale && r-l<=maxWidth && b-t<=maxHeight && ((r-l|b-t)&1)==0) {
                w=r-l; h=b-t;
            }
            if(w<160 || h<120) return;
            Left=l; Top=t; RegionWidth=r-l; RegionHeight=b-t;
            Width=w; Height=h;
            Key=true;
        } else if(l<Left || t<Top || r>Left+RegionWidth || b>Top+RegionHeight) {
            FullRegion();
            Key=true;
        }
    }
    int ConfigureRegion() {
        return aura_region(encoder,Left,Top,RegionWidth,RegionHeight,Width,Height,priorities,priorities.Length);
    }
    public void Compare(IntPtr tex) {
        Check("tile comparison",aura_motion(encoder,tex,counts,counts.Length));
    }
    public int Width,Height;
    public readonly byte[] Payload=new byte[1024*1024];
    static void Check(string where,int result) {
        if(result!=0) throw new Exception(String.Format("{0} failed, status {1} (0x{1:X8})",where,result));
    }
    public IntPtr Device() {
        IntPtr dev; Check("D3D11",aura_device(out encoder,out dev)); return dev;
    }
    public void Start(int w,int h,int percent,int fps,int kbps) {
        SourceWidth=w; SourceHeight=h;
        counts=new int[((w+31)/32)*((h+31)/32)];
        Mask=new byte[(counts.Length+7)/8];
        scale=percent;
        priorities=new byte[counts.Length];
        Width=(int)Math.Round(w*percent/200.0)*2;
        Height=(int)Math.Round(h*percent/200.0)*2;
        if(Width<160 || Height<120 || Width>3840 || Height>3840 || (long)Width*Height>3840*2160)
            throw new Exception("Unsupported output dimensions");
        maxWidth=Width; maxHeight=Height;
        FullRegion();
        // Reserve headroom for IDR bursts, tile metadata and the DVC envelope.
        int flags=Optimized ? 31 : 0;
        int target=kbps*(Optimized ? 900 : 1000);
        Check("NVENC init",aura_init(encoder,w,h,Width,Height,fps,target,flags));
        Console.WriteLine("NVIDIA D3D11 {0}x{1} -> NVENC H.264 {2}x{3} {4} fps {5} kbps",w,h,Width,Height,fps,kbps);
    }
    public int Encode(IntPtr texture,int seq,bool key) {
        Key=key;
        if(Adaptive) {
            Compare(texture);
            if(!Motion(Stopwatch.GetTimestamp()*1000/Stopwatch.Frequency)) return 0;
            if(Optimized) {
                ChooseRegion();
                int rc=ConfigureRegion();
                if(rc!=0 && Cropped) {
                    CanCrop=false;
                    FullRegion();
                    Key=true;
                    rc=ConfigureRegion();
                }
                Check("NVENC region",rc);
                if(Cropped) CroppedFrames++;
                if(Width==RegionWidth && Height==RegionHeight) NativeFrames++;
            }
        }
        int size; Check("NVENC encode",aura_encode(encoder,texture,seq,Key?1:0,Payload,Payload.Length,out size));
        return size;
    }
    public void Dispose() { if(encoder!=IntPtr.Zero) { aura_free(encoder); encoder=IntPtr.Zero; } }
    [DllImport("AuraScale.dll")] static extern int aura_fixture(IntPtr e,byte[] data,int length);
    static void RegionSmoke(bool allowCrop,bool fixedPixels) {
        using(var test=new NvStream()) {
            Marshal.Release(test.Device());
            test.Adaptive=true; test.CanCrop=allowCrop; test.FixedScale=fixedPixels;
            test.Start(1920,1040,75,30,2500);
            byte[] frame=new byte[1920*1040*4];
            int seq=0;
            for(int i=0;i<12;i++) {
                // A moving box offset from the origin, followed by a large expansion.
                int x0=i<8 ? 704 : 16;
                for(int y=352;y<608;y++) for(int x=x0;x<1216;x++) {
                    int p=(y*1920+x)*4;
                    frame[p]=frame[p+1]=frame[p+2]=(byte)(((x+i)&1)==0 ? 224 : 8);
                }
                Check("fixture",aura_fixture(test.encoder,frame,frame.Length));
                bool recover=i==6 && NeedsIdr(9,3);
                int n=test.Encode(IntPtr.Zero,seq,recover);
                if(i==6 && !test.Key) throw new Exception("Missing recovery IDR");
                if(i<3) { if(n!=0) throw new Exception("Early burst"); continue; }
                if(n==0 || (i==3 && !test.Key)) throw new Exception("Missing burst");
                seq++;
                if((allowCrop && i<8)!=test.Cropped) throw new Exception("Wrong region");
                if(test.Cropped && (test.Left!=640 || test.Top!=256 || test.RegionWidth!=640 ||
                    test.RegionHeight!=384 || test.Width!=(fixedPixels ? 480 : 640))) throw new Exception("Crop mapping");
                if(i==8 && allowCrop && !test.Key) throw new Exception("Missing restart IDR");
                if(test.Key) {
                    bool idr=false,sps=false;
                    for(int j=0;j+3<n;j++) if(test.Payload[j]==0 && test.Payload[j+1]==0 && test.Payload[j+2]==1) {
                        idr|=(test.Payload[j+3]&31)==5; sps|=(test.Payload[j+3]&31)==7;
                    }
                    if(!idr || !sps) throw new Exception("Missing SPS/IDR");
                }
            }
            if(test.Idle(test.lastMotion+229) || !test.Idle(test.lastMotion+230)) throw new Exception("Idle delay");
            Console.WriteLine("PASS crop={0} fixed={1} cropped={2} native={3} idle=230",allowCrop,fixedPixels,test.CroppedFrames,test.NativeFrames);
        }
    }
    public static void Smoke() {
        if(NeedsIdr(0,0) || NeedsIdr(9,8) || NeedsIdr(7,10) || !NeedsIdr(6,0))
            throw new Exception("Unexpected decoder feedback");
        RegionSmoke(true,false); RegionSmoke(true,true); RegionSmoke(false,false);
        using(var encoder=new NvStream()) {
            var dev=encoder.Device();
            Marshal.Release(dev);
            encoder.Start(1920,1080,75,30,5000);
            var timer=Stopwatch.StartNew();
            int bytes=0,sps=0,idr=0;
            for(int i=0;i<60;i++) {
                int n=encoder.Encode(IntPtr.Zero,i,i%30==0);
                encoder.Compare(IntPtr.Zero);
                int changed=0;
                foreach(int c in encoder.counts) changed+=(c&65535);
                if(changed!=(i==0 ? 0 : 24*1080)) throw new Exception("Unexpected GPU tile delta "+changed);
                bool active=encoder.Motion(1000+i*33);
                if(active!=(i>=3)) throw new Exception("Burst detection");
                byte[] b=encoder.Payload;
                for(int j=0;j<n-4;j++) if(b[j]==0 && b[j+1]==0 && b[j+2]==1) {
                    if((b[j+3]&31)==7) sps++;
                    if((b[j+3]&31)==5) idr++;
                }
                bytes+=n;
            }
            if(sps<2 || idr<2) throw new Exception("H.264 headers missing");
            encoder.Compare(IntPtr.Zero);
            if(encoder.Motion(3000) || !encoder.Idle(3400)) throw new Exception("Still frame did not release");
            for(int i=0;i<10;i++) {
                encoder.counts[0]=1024;
                if(encoder.Motion(4000+i*30)) throw new Exception("Small update triggered video");
            }
            Console.WriteLine("PASS GPU changed pixels, motion threshold and idle fallback");
            Console.WriteLine("PASS 60 generated frames in {0} ms bytes={1} SPS={2} IDR={3}",timer.ElapsedMilliseconds,bytes,sps,idr);
        }
    }
}
public static class NvSmoke {
    public static void Run() { NvStream.Smoke(); }
}
