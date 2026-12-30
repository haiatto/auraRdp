// GPU probe scoped to the moving test panel. No full-display readback.
// DXGI desktop duplication and Windows.Graphics.Capture (test form only)
// share the same staging texture. Interfaces use the Windows SDK ABI.
using System;
using System.Runtime.InteropServices;
using System.Drawing;

internal sealed partial class GpuProbe : IDisposable {
    const int width=384,height=240;
    IntPtr device,ctx,staging,dup,pool,session;
    int x0,y0;
    bool runtime,monitor;
    Size sourceSize;
    [DllImport("user32.dll")] static extern IntPtr MonitorFromWindow(IntPtr hwnd,uint flags);
    const string texIID="6f15aaf2-d208-4e89-9ab4-489535d34f9c";
    [DllImport("dxgi.dll")] static extern int CreateDXGIFactory1(ref Guid iid,out IntPtr factory);
    [DllImport("d3d11.dll")] static extern int D3D11CreateDevice(IntPtr adapter,int type,IntPtr sw,int flags,IntPtr list,int n,int ver,out IntPtr dev,out uint level,out IntPtr context);
    [DllImport("d3d11.dll")] static extern int CreateDirect3D11DeviceFromDXGIDevice(IntPtr dxgi,out IntPtr dev);
    [DllImport("combase.dll")] static extern int RoInitialize(int mode);
    [DllImport("combase.dll")] static extern void RoUninitialize();
    [DllImport("combase.dll",CharSet=CharSet.Unicode)] static extern int WindowsCreateString(string text,int n,out IntPtr h);
    [DllImport("combase.dll")] static extern int WindowsDeleteString(IntPtr h);
    [DllImport("combase.dll")] static extern int RoGetActivationFactory(IntPtr h,ref Guid iid,out IntPtr factory);
    delegate int EnumAt(IntPtr self,int n,out IntPtr obj);
    delegate int Describe(IntPtr self,IntPtr data);
    delegate int Create(IntPtr self,IntPtr arg,out IntPtr result);
    delegate int Acquire(IntPtr self,int wait,IntPtr info,out IntPtr resource);
    delegate int Action0(IntPtr self);
    delegate int Get(IntPtr self,out IntPtr obj);
    delegate int GetSize(IntPtr self,out Size sz);
    delegate int CreateItem(IntPtr self,IntPtr wnd,ref Guid iid,out IntPtr item);
    delegate int CreatePool(IntPtr self,IntPtr d3d,int format,int n,Size size,out IntPtr obj);
    delegate int Access(IntPtr self,ref Guid iid,out IntPtr obj);
    delegate int CreateTexture(IntPtr self,[In] int[] desc,IntPtr init,out IntPtr tex);
    delegate void Copy(IntPtr self,IntPtr target,int idx,int x,int y,int z,IntPtr src,int srcIdx,[In] int[] box);
    [StructLayout(LayoutKind.Sequential)] struct MapData { public IntPtr data; public int pitch,depth; }
    delegate int Map(IntPtr self,IntPtr tex,int i,int mode,int flags,out MapData data);
    delegate void Unmap(IntPtr self,IntPtr tex,int i);
    static T Method<T>(IntPtr obj,int index) where T:class {
        if(obj==IntPtr.Zero) throw new InvalidOperationException("Null GPU interface");
        var address=Marshal.ReadIntPtr(Marshal.ReadIntPtr(obj),IntPtr.Size*index);
        return (T)(object)Marshal.GetDelegateForFunctionPointer(address,typeof(T));
    }
    static void Ok(int hr) { if(hr<0) Marshal.ThrowExceptionForHR(hr); }
    static void Release(ref IntPtr obj) {
        if(obj!=IntPtr.Zero) { Marshal.Release(obj); obj=IntPtr.Zero; }
    }
    static IntPtr As(IntPtr obj,string id) {
        IntPtr val; Guid guid=new Guid(id); Ok(Marshal.QueryInterface(obj,ref guid,out val)); return val;
    }
    static void Close(ref IntPtr obj) {
        if(obj==IntPtr.Zero) return;
        var close=As(obj,"30d5a829-7fa4-4026-83bb-d75bae4ea99e");
        Method<Action0>(close,6)(close);
        Release(ref close); Release(ref obj);
    }
    static IntPtr Factory(string name,string id) {
        Guid guid=new Guid(id); IntPtr text,fac;
        Ok(WindowsCreateString(name,name.Length,out text));
        try { Ok(RoGetActivationFactory(text,ref guid,out fac)); return fac; }
        finally { WindowsDeleteString(text); }
    }
    void StartDevice(IntPtr adapter) {
        uint level;
        Ok(D3D11CreateDevice(adapter,adapter==IntPtr.Zero ? 1 : 0,IntPtr.Zero,32,IntPtr.Zero,0,7,out device,out level,out ctx));
        int[] desc={width,height,1,1,87,1,0,3,0,0x20000,0};
        Ok(Method<CreateTexture>(device,5)(device,desc,IntPtr.Zero,out staging));
    }
    public void Desktop(Point p) {
        Guid iid=new Guid("770aae78-f26f-4dba-a829-253c83d1b387");
        IntPtr factory=IntPtr.Zero,adapter=IntPtr.Zero,output=IntPtr.Zero,output1=IntPtr.Zero;
        IntPtr desc=Marshal.AllocHGlobal(256);
        try {
            Ok(CreateDXGIFactory1(ref iid,out factory));
            for(int i=0;Method<EnumAt>(factory,12)(factory,i,out adapter)>=0;i++) {
                for(int j=0;Method<EnumAt>(adapter,7)(adapter,j,out output)>=0;j++) {
                    Ok(Method<Describe>(output,7)(output,desc));
                    int left=Marshal.ReadInt32(desc,64),top=Marshal.ReadInt32(desc,68);
                    if(p.X>=left && p.Y>=top && p.X+width<=Marshal.ReadInt32(desc,72) &&
                        p.Y+height<=Marshal.ReadInt32(desc,76) && Marshal.ReadInt32(desc,80)!=0) {
                        x0=left; y0=top;
                        StartDevice(adapter);
                        output1=As(output,"00cddea8-939b-4b83-a340-a685226666cc");
                        Ok(Method<Create>(output1,22)(output1,device,out dup));
                        return;
                    }
                    Release(ref output);
                }
                Release(ref adapter);
            }
            throw new Exception("No matching DXGI monitor");
        } finally {
            Marshal.FreeHGlobal(desc);
            Release(ref output1); Release(ref output); Release(ref adapter); Release(ref factory);
        }
    }
    public void Window(IntPtr hwnd,bool entireMonitor) {
        monitor=entireMonitor;
        if(monitor) {
            var bounds=System.Windows.Forms.Screen.FromHandle(hwnd).Bounds;
            x0=bounds.Left; y0=bounds.Top;
        }
        runtime=RoInitialize(0)>=0;
        if(device==IntPtr.Zero) StartDevice(IntPtr.Zero);
        IntPtr dxgi=IntPtr.Zero,dev=IntPtr.Zero,factory=IntPtr.Zero,item=IntPtr.Zero,statics=IntPtr.Zero;
        try {
            dxgi=As(device,"54ec77fa-1377-44e6-8c32-88fd5f44c84c");
            Ok(CreateDirect3D11DeviceFromDXGIDevice(dxgi,out dev));
            factory=Factory("Windows.Graphics.Capture.GraphicsCaptureItem","3628e81b-3cac-4c60-b7f4-23ce0e0c3356");
            Guid iid=new Guid("79c3f95b-31f7-4ec2-a464-632ef5d30760");
            IntPtr target=monitor ? MonitorFromWindow(hwnd,2) : hwnd;
            Ok(Method<CreateItem>(factory,monitor ? 4 : 3)(factory,target,ref iid,out item));
            Size size; Ok(Method<GetSize>(item,7)(item,out size));
            if(size.Width<400 || size.Height<290) throw new Exception("Unexpected test form size");
            sourceSize=size;
            statics=Factory("Windows.Graphics.Capture.Direct3D11CaptureFramePool","589b103f-6bbc-5df5-a991-02e28b3b66d5");
            Ok(Method<CreatePool>(statics,6)(statics,dev,87,3,size,out pool));
            Ok(Method<Create>(pool,10)(pool,item,out session));
            Ok(Method<Action0>(session,6)(session));
        } finally {
            Release(ref statics); Release(ref item); Release(ref factory); Release(ref dev); Release(ref dxgi);
        }
    }

    public Func<byte[],bool> CheckRecent;
    byte[] Read(IntPtr src,int x,int y,byte[] match) {
        int[] box={x,y,0,x+width,y+height,1};
        Method<Copy>(ctx,46)(ctx,staging,0,0,0,0,src,0,box);
        MapData m;
        Ok(Method<Map>(ctx,14)(ctx,staging,0,1,0,out m));
        try {
            if(m.pitch<width*4) throw new Exception("Unexpected staging texture pitch");
            byte[] output=new byte[48*30];
            for(int row=0;row<30;row++) for(int col=0;col<48;col++) {
                int value=Marshal.ReadInt32(m.data,(row*8+4)*m.pitch+(col*8+4)*4)&0xffffff;
                int idx=row*48+col;
                if(value!=(value&255)*0x010101) return null;
                if(CheckRecent==null && value!=match[idx]*0x010101) return null;
                output[idx]=(byte)(value&255);
            }
            if(CheckRecent!=null && !CheckRecent(output)) return null;
            return output;
        } finally { Method<Unmap>(ctx,15)(ctx,staging,0); }
    }
    public byte[] ReadDesktop(Point at,byte[] match) {
        if(dup==IntPtr.Zero) return null;
        IntPtr info=Marshal.AllocHGlobal(128),resource=IntPtr.Zero,texture=IntPtr.Zero;
        bool acquired=false;
        try {
            int hr=Method<Acquire>(dup,8)(dup,12,info,out resource);
            if(hr==unchecked((int)0x887a0027)) return null;
            Ok(hr); acquired=true;
            texture=As(resource,texIID);
            return Read(texture,at.X-x0,at.Y-y0,match);
        } finally {
            Release(ref texture); Release(ref resource);
            if(acquired) Method<Action0>(dup,14)(dup);
            Marshal.FreeHGlobal(info);
        }
    }
    public byte[] ReadWindow(Point at,byte[] match) {
        if(session==IntPtr.Zero) return null;
        for(int n=0;n<4;n++) {
            IntPtr frame=IntPtr.Zero,surface=IntPtr.Zero,access=IntPtr.Zero,tex=IntPtr.Zero;
            try {
                Ok(Method<Get>(pool,7)(pool,out frame));
                if(frame==IntPtr.Zero) break;
                Ok(Method<Get>(frame,6)(frame,out surface));
                access=As(surface,"a9b3d012-3df2-4ee3-b8d1-8695f457d3c1");
                Guid iid=new Guid(texIID);
                Ok(Method<Access>(access,3)(access,ref iid,out tex));
                int x=monitor ? at.X-x0 : 16, y=monitor ? at.Y-y0 : 50;
                if(x<0 || y<0 || x+width>sourceSize.Width || y+height>sourceSize.Height)
                    throw new OperationCanceledException("Test pattern out of bounds");
                var data=Read(tex,x,y,match);
                if(data!=null) return data;
            } finally {
                Release(ref tex); Release(ref access); Release(ref surface); Close(ref frame);
            }
        }
        return null;
    }
    public void Dispose() {
        Close(ref session); Close(ref pool);
        Release(ref dup); Release(ref staging); Release(ref ctx); Release(ref device);
        if(runtime) RoUninitialize();
    }
}
