// GPU readback is limited to the compressed bitstream and per-tile change counts.
// Created on the same thread as the capture loop. Input and output are BGRA8.
#define COBJMACROS
#include <windows.h>
#include <d3d11.h>
#include <d3dcompiler.h>
#include <stdint.h>
#include <stdlib.h>
#include "nvEncodeAPI.h"

#define API __declspec(dllexport)
#define COM_FREE(p) do { if(p) IUnknown_Release((IUnknown*)(p)); } while(0)
#define HR(expr) do { HRESULT h_=(expr); if(FAILED(h_)) return h_; } while(0)
#define NV(expr) do { NVENCSTATUS e_=(expr); if(e_!=NV_ENC_SUCCESS) return 1000*__LINE__+e_; } while(0)
typedef struct {
    ID3D11Device* dev;
    ID3D11DeviceContext* ctx;
    ID3D11VertexShader* vs;
    ID3D11PixelShader* ps;
    ID3D11SamplerState* sampler;
    ID3D11Texture2D *source,*scaled;
    ID3D11ShaderResourceView* input;
    ID3D11RenderTargetView* output;
    UINT w,h,sw,sh,maxW,maxH,flags;
    NV_ENC_CONFIG config;
    NV_ENC_INITIALIZE_PARAMS init;
    ID3D11Buffer* params;
    ID3D11Texture2D* tiles;
    ID3D11ShaderResourceView* tileView;
    int8_t* qp;
    BOOL regionReady;
    ID3D11ComputeShader* diff;
    ID3D11Texture2D* previous;
    ID3D11ShaderResourceView* previousView;
    ID3D11Buffer *counts,*readback;
    ID3D11UnorderedAccessView* countsView;
    BOOL validPrevious;
    HMODULE dll;
    NV_ENCODE_API_FUNCTION_LIST nv;
    void* encoder;
    NV_ENC_REGISTERED_PTR registered;
    NV_ENC_OUTPUT_PTR bitstream;
} Encoder;

static const char shader[] =
    "struct P {float4 p:SV_Position;float2 uv:TEXCOORD;};"
    "P vertex(uint id:SV_VertexID){P o;o.uv=float2((id<<1)&2,id&2);"
    "o.p=float4(o.uv.x*2-1,1-2*o.uv.y,0,1);return o;}"
    "Texture2D source:register(t0);SamplerState samp:register(s0);"
    "Texture2D<uint> tiles:register(t1);"
    "cbuffer Control:register(b0){float4 rect;float2 invSize;float sharp;float maskOn;};"
    "float4 pixel(P i):SV_Target {"
    "if(maskOn==0) return source.SampleLevel(samp,i.uv,0);"
    "float2 p=rect.xy+i.uv*rect.zw; int2 t=int2(p)/32;"
    "uint kind=tiles[t];"
    // Two-pixel guard at visible boundaries keeps the neutral fill out of 4:2:0 edges.
    "if(!kind){int2 a=int2(max(p-3,0))/32,b=int2(p+3)/32;"
    "if(!(tiles[a]|tiles[b]|tiles[int2(a.x,b.y)]|tiles[int2(b.x,a.y)]))return float4(.125,.125,.125,1);}"
    "float2 uv=p*invSize;float4 c=source.SampleLevel(samp,uv,0);"
    "if(sharp>0 && kind==2){float2 x=float2(invSize.x,0), y=float2(0,invSize.y);"
    "float3 n=source.SampleLevel(samp,uv-x,0).rgb+source.SampleLevel(samp,uv+x,0).rgb"
    "+source.SampleLevel(samp,uv-y,0).rgb+source.SampleLevel(samp,uv+y,0).rgb;"
    "float edge=dot(c.rgb-n*.25,float3(.299,.587,.114));"
    "c.rgb=saturate(c.rgb+clamp(edge*sharp,-.045,.045));}return c;}";

static int shaders(Encoder* e) {
    ID3DBlob* blob=NULL;
    HR(D3DCompile(shader,sizeof(shader)-1,NULL,NULL,NULL,"vertex","vs_5_0",0,0,&blob,NULL));
    HRESULT result=ID3D11Device_CreateVertexShader(e->dev,ID3D10Blob_GetBufferPointer(blob),
        ID3D10Blob_GetBufferSize(blob),NULL,&e->vs);
    COM_FREE(blob);
    if(FAILED(result)) return result;
    HR(D3DCompile(shader,sizeof(shader)-1,NULL,NULL,NULL,"pixel","ps_5_0",0,0,&blob,NULL));
    result=ID3D11Device_CreatePixelShader(e->dev,ID3D10Blob_GetBufferPointer(blob),
        ID3D10Blob_GetBufferSize(blob),NULL,&e->ps);
    COM_FREE(blob);
    if(FAILED(result)) return result;
    D3D11_SAMPLER_DESC sd={.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR,
        .AddressU=D3D11_TEXTURE_ADDRESS_CLAMP,.AddressV=D3D11_TEXTURE_ADDRESS_CLAMP,
        .AddressW=D3D11_TEXTURE_ADDRESS_CLAMP,.MaxLOD=D3D11_FLOAT32_MAX,.ComparisonFunc=D3D11_COMPARISON_NEVER};
    HR(ID3D11Device_CreateSamplerState(e->dev,&sd,&e->sampler));
    return 0;
}

API void aura_free(Encoder* e) {
    if(!e) return;
    if(e->encoder) {
        if(e->bitstream) e->nv.nvEncDestroyBitstreamBuffer(e->encoder,e->bitstream);
        if(e->registered) e->nv.nvEncUnregisterResource(e->encoder,e->registered);
        e->nv.nvEncDestroyEncoder(e->encoder);
    }
    free(e->qp); COM_FREE(e->params); COM_FREE(e->tileView); COM_FREE(e->tiles);
    COM_FREE(e->diff); COM_FREE(e->previousView); COM_FREE(e->previous);
    COM_FREE(e->countsView); COM_FREE(e->counts); COM_FREE(e->readback);
    COM_FREE(e->vs); COM_FREE(e->ps); COM_FREE(e->sampler);
    COM_FREE(e->input); COM_FREE(e->output); COM_FREE(e->source); COM_FREE(e->scaled);
    COM_FREE(e->ctx); COM_FREE(e->dev);
    if(e->dll) FreeLibrary(e->dll);
    free(e);
}

API int aura_device(Encoder** result, ID3D11Device** device) {
    Encoder* e=calloc(1,sizeof(Encoder));
    if(!e) return E_OUTOFMEMORY;
    *result=e;
    IDXGIFactory1* factory=NULL;
    const GUID factoryId={0x770aae78,0xf26f,0x4dba,{0xa8,0x29,0x25,0x3c,0x83,0xd1,0xb3,0x87}};
    HR(CreateDXGIFactory1(&factoryId,(void**)&factory));
    IDXGIAdapter1* a=NULL;
    HRESULT status=DXGI_ERROR_NOT_FOUND;
    for(UINT i=0;SUCCEEDED(IDXGIFactory1_EnumAdapters1(factory,i,&a));i++) {
        DXGI_ADAPTER_DESC1 desc={0};
        IDXGIAdapter1_GetDesc1(a,&desc);
        if(desc.VendorId==0x10de && !(desc.Flags&DXGI_ADAPTER_FLAG_SOFTWARE))
            status=D3D11CreateDevice((IDXGIAdapter*)a,D3D_DRIVER_TYPE_UNKNOWN,NULL,
                D3D11_CREATE_DEVICE_BGRA_SUPPORT,NULL,0,D3D11_SDK_VERSION,&e->dev,NULL,&e->ctx);
        COM_FREE(a);
        if(SUCCEEDED(status)) break;
    }
    COM_FREE(factory);
    HR(status);
    ID3D11Device_AddRef(e->dev);
    *device=e->dev;
    return 0;
}

API int aura_init(Encoder* e,UINT sw,UINT sh,UINT w,UINT h,UINT fps,UINT bitrate,UINT flags) {
    if(!e || !w || !h || !fps || (w&1) || (h&1) || w>sw || h>sh) return E_INVALIDARG;
    e->sw=sw;e->sh=sh;e->w=w;e->h=h;
    e->maxW=w;e->maxH=h;e->flags=flags;
    HR(shaders(e));
    D3D11_TEXTURE2D_DESC td={.Width=sw,.Height=sh,.MipLevels=1,.ArraySize=1,
        .Format=DXGI_FORMAT_B8G8R8A8_UNORM,.SampleDesc={1,0},.Usage=D3D11_USAGE_DEFAULT,
        .BindFlags=D3D11_BIND_SHADER_RESOURCE};
    HR(ID3D11Device_CreateTexture2D(e->dev,&td,NULL,&e->source));
    HR(ID3D11Device_CreateShaderResourceView(e->dev,(ID3D11Resource*)e->source,NULL,&e->input));
    td.Width=w;td.Height=h;td.BindFlags|=D3D11_BIND_RENDER_TARGET;
    HR(ID3D11Device_CreateTexture2D(e->dev,&td,NULL,&e->scaled));
    HR(ID3D11Device_CreateRenderTargetView(e->dev,(ID3D11Resource*)e->scaled,NULL,&e->output));
    D3D11_BUFFER_DESC paramDesc={.ByteWidth=32,.BindFlags=D3D11_BIND_CONSTANT_BUFFER};
    HR(ID3D11Device_CreateBuffer(e->dev,&paramDesc,NULL,&e->params));
    const float zeros[8]={0};
    ID3D11DeviceContext_UpdateSubresource(e->ctx,(ID3D11Resource*)e->params,0,NULL,zeros,0,0);
    td.Width=(sw+31)/32;td.Height=(sh+31)/32;td.Format=DXGI_FORMAT_R8_UINT;
    td.BindFlags=D3D11_BIND_SHADER_RESOURCE;
    HR(ID3D11Device_CreateTexture2D(e->dev,&td,NULL,&e->tiles));
    HR(ID3D11Device_CreateShaderResourceView(e->dev,(ID3D11Resource*)e->tiles,NULL,&e->tileView));
    if(flags&2) {
        e->qp=calloc(((w+15)/16)*((h+15)/16),1);
        if(!e->qp) return E_OUTOFMEMORY;
    }
    e->dll=LoadLibraryExW(L"nvEncodeAPI64.dll",NULL,LOAD_LIBRARY_SEARCH_SYSTEM32);
    if(!e->dll) return E_NOINTERFACE;
    typedef NVENCSTATUS (NVENCAPI *create_fn)(NV_ENCODE_API_FUNCTION_LIST*);
    create_fn create=(create_fn)GetProcAddress(e->dll,"NvEncodeAPICreateInstance");
    if(!create) return E_NOTIMPL;
    e->nv.version=NV_ENCODE_API_FUNCTION_LIST_VER;
    NV(create(&e->nv));
    NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS open={.version=NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS_VER,
        .deviceType=NV_ENC_DEVICE_TYPE_DIRECTX,.device=e->dev,.apiVersion=NVENCAPI_VERSION};
    NV(e->nv.nvEncOpenEncodeSessionEx(&open,&e->encoder));
    NV_ENC_PRESET_CONFIG preset={.version=NV_ENC_PRESET_CONFIG_VER};
    preset.presetCfg.version=NV_ENC_CONFIG_VER;
    GUID presetId=(flags&8)?NV_ENC_PRESET_P5_GUID:NV_ENC_PRESET_P3_GUID;
    NV(e->nv.nvEncGetEncodePresetConfigEx(e->encoder,NV_ENC_CODEC_H264_GUID,presetId,
        NV_ENC_TUNING_INFO_ULTRA_LOW_LATENCY,&preset));
    NV_ENC_CONFIG* c=&preset.presetCfg;
    c->profileGUID=NV_ENC_H264_PROFILE_HIGH_GUID;
    c->gopLength=fps*2;c->frameIntervalP=1;
    c->rcParams.rateControlMode=NV_ENC_PARAMS_RC_CBR;
    if(flags&2) {
        c->rcParams.enableAQ=0;c->rcParams.enableTemporalAQ=0;
        c->rcParams.qpMapMode=NV_ENC_QP_MAP_DELTA;
    }
    if(flags&16) c->rcParams.multiPass=NV_ENC_TWO_PASS_FULL_RESOLUTION;
    c->rcParams.averageBitRate=bitrate;c->rcParams.maxBitRate=bitrate;
    c->rcParams.enableLookahead=0;c->rcParams.zeroReorderDelay=1;
    c->rcParams.vbvBufferSize=bitrate*3/fps;c->rcParams.vbvInitialDelay=bitrate/fps;
    c->encodeCodecConfig.h264Config.repeatSPSPPS=1;
    c->encodeCodecConfig.h264Config.idrPeriod=c->gopLength;
    c->encodeCodecConfig.h264Config.chromaFormatIDC=1;
    NV_ENC_INITIALIZE_PARAMS init={.version=NV_ENC_INITIALIZE_PARAMS_VER,.encodeGUID=NV_ENC_CODEC_H264_GUID,
        .presetGUID=presetId,.tuningInfo=NV_ENC_TUNING_INFO_ULTRA_LOW_LATENCY,
        .encodeWidth=w,.encodeHeight=h,.darWidth=w,.darHeight=h,.frameRateNum=fps,.frameRateDen=1,
        .enablePTD=1,.encodeConfig=c,.maxEncodeWidth=w,.maxEncodeHeight=h,.bufferFormat=NV_ENC_BUFFER_FORMAT_ARGB};
    NV(e->nv.nvEncInitializeEncoder(e->encoder,&init));
    e->config=*c;e->init=init;e->init.encodeConfig=&e->config;
    NV_ENC_REGISTER_RESOURCE rr={.version=NV_ENC_REGISTER_RESOURCE_VER,
        .resourceType=NV_ENC_INPUT_RESOURCE_TYPE_DIRECTX,.width=w,.height=h,.resourceToRegister=e->scaled,
        .bufferFormat=NV_ENC_BUFFER_FORMAT_ARGB,.bufferUsage=NV_ENC_INPUT_IMAGE};
    NV(e->nv.nvEncRegisterResource(e->encoder,&rr));
    e->registered=rr.registeredResource;
    NV_ENC_CREATE_BITSTREAM_BUFFER buf={.version=NV_ENC_CREATE_BITSTREAM_BUFFER_VER};
    NV(e->nv.nvEncCreateBitstreamBuffer(e->encoder,&buf));
    e->bitstream=buf.bitstreamBuffer;
    return 0;
}

// Compare before scaling. Each group covers 32x32 pixels including partial edges.
static const char diffShader[] =
    "Texture2D<float4> curr:register(t0);Texture2D<float4> prev:register(t1);"
    "RWBuffer<uint> counts:register(u0);groupshared uint changed;"
    "[numthreads(16,16,1)] void main(uint3 gid:SV_GroupID,uint3 tid:SV_GroupThreadID,uint i:SV_GroupIndex){"
    "uint w,h;curr.GetDimensions(w,h); if(i==0) changed=0;GroupMemoryBarrierWithGroupSync();"
    "uint n=0; [unroll]for(uint k=0;k<4;k++){uint2 p=gid.xy*32+tid.xy*2+uint2(k&1,k>>1);"
    "if(p.x<w && p.y<h){float3 v=curr[p].rgb;"
    "if(any(v!=prev[p].rgb)) n++;"
    "float3 dx=v-curr[uint2(min(p.x+1,w-1),p.y)].rgb;"
    "float3 dy=v-curr[uint2(p.x,min(p.y+1,h-1))].rgb;"
    "float3 l=float3(.299,.587,.114);"
    "if(max(abs(dot(dx,l)),abs(dot(dy,l)))>.22)n+=65536;}}"
    "if(n>0) InterlockedAdd(changed,n);GroupMemoryBarrierWithGroupSync();"
    "if(i==0)counts[gid.y*((w+31)/32)+gid.x]=changed;}";

static int motion_init(Encoder* e,UINT count) {
    D3D11_TEXTURE2D_DESC td={0};
    ID3D11Texture2D_GetDesc(e->source,&td);
    HR(ID3D11Device_CreateTexture2D(e->dev,&td,NULL,&e->previous));
    HR(ID3D11Device_CreateShaderResourceView(e->dev,(ID3D11Resource*)e->previous,NULL,&e->previousView));
    D3D11_BUFFER_DESC bd={.ByteWidth=count*4,.BindFlags=D3D11_BIND_UNORDERED_ACCESS};
    HR(ID3D11Device_CreateBuffer(e->dev,&bd,NULL,&e->counts));
    D3D11_UNORDERED_ACCESS_VIEW_DESC vd={.Format=DXGI_FORMAT_R32_UINT,.ViewDimension=D3D11_UAV_DIMENSION_BUFFER};
    vd.Buffer.NumElements=count;
    HR(ID3D11Device_CreateUnorderedAccessView(e->dev,(ID3D11Resource*)e->counts,&vd,&e->countsView));
    bd.BindFlags=0;bd.Usage=D3D11_USAGE_STAGING;bd.CPUAccessFlags=D3D11_CPU_ACCESS_READ;
    HR(ID3D11Device_CreateBuffer(e->dev,&bd,NULL,&e->readback));
    ID3DBlob* blob=NULL;
    HR(D3DCompile(diffShader,sizeof(diffShader)-1,NULL,NULL,NULL,"main","cs_5_0",0,0,&blob,NULL));
    HRESULT rc=ID3D11Device_CreateComputeShader(e->dev,ID3D10Blob_GetBufferPointer(blob),
        ID3D10Blob_GetBufferSize(blob),NULL,&e->diff);
    COM_FREE(blob);
    return rc;
}

API int aura_motion(Encoder* e,ID3D11Texture2D* tex,UINT* output,UINT count) {
    UINT cols=(e->sw+31)/32,rows=(e->sh+31)/32;
    if(!output || count!=cols*rows) return E_INVALIDARG;
    if(!e->diff) HR(motion_init(e,count));
    ID3D11DeviceContext* c=e->ctx;
    if(tex) {
        D3D11_TEXTURE2D_DESC d;
        ID3D11Texture2D_GetDesc(tex,&d);
        if(d.Width!=e->sw || d.Height!=e->sh || d.Format!=DXGI_FORMAT_B8G8R8A8_UNORM) return E_INVALIDARG;
        ID3D11DeviceContext_CopyResource(c,(ID3D11Resource*)e->source,(ID3D11Resource*)tex);
    }
    if(e->validPrevious) {
        ID3D11ShaderResourceView* views[]={e->input,e->previousView};
        ID3D11DeviceContext_CSSetShader(c,e->diff,NULL,0);
        ID3D11DeviceContext_CSSetShaderResources(c,0,2,views);
        ID3D11DeviceContext_CSSetUnorderedAccessViews(c,0,1,&e->countsView,NULL);
        ID3D11DeviceContext_Dispatch(c,cols,rows,1);
        ID3D11DeviceContext_ClearState(c);
        ID3D11DeviceContext_CopyResource(c,(ID3D11Resource*)e->readback,(ID3D11Resource*)e->counts);
    }
    ID3D11DeviceContext_CopyResource(c,(ID3D11Resource*)e->previous,(ID3D11Resource*)e->source);
    if(e->validPrevious) {
        D3D11_MAPPED_SUBRESOURCE m;
        HR(ID3D11DeviceContext_Map(c,(ID3D11Resource*)e->readback,0,D3D11_MAP_READ,0, &m));
        memcpy(output,m.pData,count*4);
        ID3D11DeviceContext_Unmap(c,(ID3D11Resource*)e->readback,0);
    } else memset(output,0,count*4);
    e->validPrevious=TRUE;
    return 0;
}

// Source rectangle in original desktop coordinates. Use a smaller viewport on
// the registered texture, keeping a single NVENC session and D3D11 allocation.
API int aura_region(Encoder* e,UINT x,UINT y,UINT rw,UINT rh,UINT w,UINT h,
                    const BYTE* kinds,UINT count) {
    UINT cols=(e->sw+31)/32,rows=(e->sh+31)/32;
    if(!kinds || count!=cols*rows || !rw || !rh || rw>e->sw || rh>e->sh ||
       x>e->sw-rw || y>e->sh-rh || w<160 || h<120 || w>e->maxW || h>e->maxH ||
       ((w|h)&1)) return E_INVALIDARG;
    if(w!=e->w || h!=e->h) {
        NV_ENC_RECONFIGURE_PARAMS r={.version=NV_ENC_RECONFIGURE_PARAMS_VER,
            .reInitEncodeParams=e->init,.resetEncoder=1,.forceIDR=1};
        r.reInitEncodeParams.encodeWidth=r.reInitEncodeParams.darWidth=w;
        r.reInitEncodeParams.encodeHeight=r.reInitEncodeParams.darHeight=h;
        NV(e->nv.nvEncReconfigureEncoder(e->encoder,&r));
        e->w=w;e->h=h;
    }
    float params[8]={(float)x,(float)y,(float)rw,(float)rh,1.f/e->sw,1.f/e->sh,
                     (e->flags&4) ? .32f : 0.f,1.f};
    ID3D11DeviceContext_UpdateSubresource(e->ctx,(ID3D11Resource*)e->params,0,NULL,params,0,0);
    ID3D11DeviceContext_UpdateSubresource(e->ctx,(ID3D11Resource*)e->tiles,0,NULL,kinds,cols,0);
    if(e->qp) {
        UINT pos=0;
        for(UINT j=0;j<h;j+=16) for(UINT i=0;i<w;i+=16) {
            UINT u=x+((i+8<w ? i+8 : w-1)*rw)/w, v=y+((j+8<h ? j+8 : h-1)*rh)/h;
            BYTE k=kinds[(v/32)*cols+u/32];
            e->qp[pos++]=(k==2 ? -2 : k==1 ? 1 : 5);
        }
    }
    e->regionReady=TRUE;
    return 0;
}

// Only used by the offline quality benchmark with synthetic BGRA patterns.
API int aura_fixture(Encoder* e,const BYTE* data,UINT length) {
    if(!data || length!=4*e->sw*e->sh) return E_INVALIDARG;
    ID3D11DeviceContext_UpdateSubresource(e->ctx,(ID3D11Resource*)e->source,0,NULL,data,e->sw*4,0);
    e->regionReady=TRUE;
    return 0;
}

API int aura_encode(Encoder* e,ID3D11Texture2D* texture,UINT frame,UINT key,
                    BYTE* dst,UINT capacity,UINT* bytes) {
    *bytes=0;
    if(e->regionReady) {
        // aura_motion has already copied this exact WGC frame on this device.
        e->regionReady=FALSE;
    } else if(texture) {
        D3D11_TEXTURE2D_DESC td={0};
        ID3D11Texture2D_GetDesc(texture,&td);
        if(td.Width!=e->sw || td.Height!=e->sh || td.Format!=DXGI_FORMAT_B8G8R8A8_UNORM)
            return E_INVALIDARG;
        ID3D11DeviceContext_CopyResource(e->ctx,(ID3D11Resource*)e->source,(ID3D11Resource*)texture);
    } else {
        // Offscreen smoke test uses generated stripes only.
        UINT32* p=malloc((size_t)e->sw*e->sh*4);
        if(!p) return E_OUTOFMEMORY;
        for(UINT y=0;y<e->sh;y++) for(UINT x=0;x<e->sw;x++)
            p[y*e->sw+x]=((x+frame*12)%e->sw<e->sw/2)?0xffe01818:0xff18e018;
        ID3D11DeviceContext_UpdateSubresource(e->ctx,(ID3D11Resource*)e->source,0,NULL,p,e->sw*4,0);
        free(p);
    }
    D3D11_VIEWPORT vp={0,0,(FLOAT)e->w,(FLOAT)e->h,0,1};
    ID3D11DeviceContext_RSSetViewports(e->ctx,1,&vp);
    ID3D11DeviceContext_OMSetRenderTargets(e->ctx,1,&e->output,NULL);
    ID3D11DeviceContext_IASetPrimitiveTopology(e->ctx,D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
    ID3D11DeviceContext_VSSetShader(e->ctx,e->vs,NULL,0);
    ID3D11DeviceContext_PSSetShader(e->ctx,e->ps,NULL,0);
    ID3D11DeviceContext_PSSetSamplers(e->ctx,0,1,&e->sampler);
    ID3D11DeviceContext_PSSetShaderResources(e->ctx,0,1,&e->input);
    ID3D11DeviceContext_PSSetShaderResources(e->ctx,1,1,&e->tileView);
    ID3D11DeviceContext_PSSetConstantBuffers(e->ctx,0,1,&e->params);
    ID3D11DeviceContext_Draw(e->ctx,3,0);
    ID3D11DeviceContext_ClearState(e->ctx);
    NV_ENC_MAP_INPUT_RESOURCE map={.version=NV_ENC_MAP_INPUT_RESOURCE_VER,.registeredResource=e->registered};
    NV(e->nv.nvEncMapInputResource(e->encoder,&map));
    NV_ENC_PIC_PARAMS pic={.version=NV_ENC_PIC_PARAMS_VER,.inputWidth=e->w,.inputHeight=e->h,
        .qpDeltaMap=e->qp,.qpDeltaMapSize=e->qp?((e->w+15)/16)*((e->h+15)/16):0,
        .inputTimeStamp=frame,.inputBuffer=map.mappedResource,.outputBitstream=e->bitstream,
        .bufferFmt=map.mappedBufferFmt,.pictureStruct=NV_ENC_PIC_STRUCT_FRAME,
        .encodePicFlags=key ? NV_ENC_PIC_FLAG_FORCEIDR|NV_ENC_PIC_FLAG_OUTPUT_SPSPPS : 0};
    NVENCSTATUS rc=e->nv.nvEncEncodePicture(e->encoder,&pic);
    NV_ENC_LOCK_BITSTREAM lock={.version=NV_ENC_LOCK_BITSTREAM_VER,.outputBitstream=e->bitstream};
    if(!rc) rc=e->nv.nvEncLockBitstream(e->encoder,&lock);
    if(!rc) {
        if(lock.bitstreamSizeInBytes<=capacity) {
            *bytes=lock.bitstreamSizeInBytes;
            memcpy(dst,lock.bitstreamBufferPtr,*bytes);
        }
        e->nv.nvEncUnlockBitstream(e->encoder,e->bitstream);
    }
    e->nv.nvEncUnmapInputResource(e->encoder,map.mappedResource);
    NV(rc);
    return *bytes ? 0 : E_FAIL;
}
