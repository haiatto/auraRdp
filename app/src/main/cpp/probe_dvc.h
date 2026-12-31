// Opt-in GPU stream and legacy diagnostics share a little-endian DVC:
// AR01, operation, sequence, then 48x30 grayscale bytes for FRAME only.
// Replies contain counters and a checksum, never desktop pixels or user input.
#include <freerdp/addin.h>
#include <freerdp/client/channels.h>
#include <winpr/cast.h>
#include <winpr/sysinfo.h>
#include "stream_policy.h"

#define PROBE_NAME "AuraProbe1"
enum { PROBE_PING=1, PROBE_PAUSE, PROBE_FRAME, PROBE_RESUME, VIDEO_AVC, VIDEO_STATS, VIDEO_PACE, VIDEO_METER,
       VIDEO_TILES, VIDEO_IDLE, VIDEO_REGION };
typedef struct { GENERIC_DYNVC_PLUGIN base; Session* session; } ProbePlugin;
typedef struct { GENERIC_CHANNEL_CALLBACK base; BOOL armed,started; } ProbeChannel;

static void cancelProbe(Session* s) {
    atomic_store(&s->probeUntil,0);
    SetEvent(s->wake);
}

// Bounded ACK queue. Never stall the DVC worker, which also carries video.
// Keep every real frame ID and decoded count, including at return to standard GFX.
static void probeMeter(RdpgfxClientContext* gfx,size_t n) {
    if (!gfx->custom) return;
    Session* s=(Session*)((rdpGdi*)gfx->custom)->context;
    if (n) { s->gfxBytes+=n; return; }
    pthread_mutex_lock(&s->ackLock);
    s->heldCount=0;
    if (s->pacing) cancelProbe(s);
    pthread_mutex_unlock(&s->ackLock);
}
static UINT releaseAcks(Session* s,unsigned count) {
    while (s->heldCount && count--) {
        UINT error=s->originalAck(s->ackGfx,s->held);
        if (error) { s->videoError=3; cancelProbe(s); return error; }
        s->ackSent++;
        s->heldCount--;
        memmove(s->held,s->held+1,s->heldCount*sizeof(*s->held));
    }
    return CHANNEL_RC_OK;
}
static UINT probeAck(RdpgfxClientContext* gfx,const RDPGFX_FRAME_ACKNOWLEDGE_PDU* ack) {
    Session* s=(Session*)((rdpGdi*)gfx->custom)->context;
    pthread_mutex_lock(&s->ackLock);
    UINT rc=CHANNEL_RC_OK;
    if (s->heldCount>=128) {
        s->videoError=4;
        cancelProbe(s);
        rc=releaseAcks(s,s->heldCount);
    }
    if (!rc) {
        if (s->pacing && !s->bypass && s->probeUntil && gfx==s->ackGfx) s->held[s->heldCount++]=*ack;
        else {
            rc=releaseAcks(s,s->heldCount);
            if (!rc) rc=s->originalAck(gfx,ack);
            if (!rc) s->ackSent++;
        }
    }
    pthread_mutex_unlock(&s->ackLock);
    return rc;
}

// VIDEO_AVC carries a complete Annex B access unit. No synchronous reply:
// the host polls VIDEO_STATS independently of the H.264 delivery path.
static void submitVideo(Session* s,const BYTE* bytes,size_t size,bool tiles,bool cropped) {
    if (size<=24 || s->videoError || s->probeCancelled || s->stopping) return;
    UINT32 src[2]={0};
    size_t offset=24,mask=0;
    if (tiles) {
        if (!s->adaptive || !s->pacing || size<=32) return;
        memcpy(src,bytes+24,sizeof(src));
        if (!src[0] || !src[1] || src[0]>8192 || src[1]>8192 ||
            src[0]!=(UINT32)s->width || src[1]!=(UINT32)s->height) return;
        offset=32;
        mask=(((src[0]+31)/32)*((src[1]+31)/32)+7)/8;
        if(cropped) {
            if(size<40) return;
            UINT16 rect[4];
            memcpy(rect,bytes+32,sizeof(rect));
            if(!rect[2] || !rect[3] || rect[0]+rect[2]>src[0] || rect[1]+rect[3]>src[1]) return;
            mask+=8;
        }
    }
    if(size<=offset+mask || size>offset+mask+1024*1024) return;
    UINT32 info[3];
    memcpy(info,bytes+12,sizeof(info));
    if (info[0]<160 || info[1]<120 || info[0]>3840 || info[1]>3840 ||
        info[0]*info[1]>3840*2160 || ((info[0]|info[1])&1) || info[2]>1) return;
    bool attached=false;
    JNIEnv* env=environment(s,&attached);
    if (!env) return;
    jclass cls=(*env)->GetObjectClass(env,s->owner);
    jmethodID fn=cls ? (*env)->GetMethodID(env,cls,"videoPacket","([BIIIIIZ)V") : NULL;
    jbyteArray packet=fn ? (*env)->NewByteArray(env,(jsize)(size-offset)) : NULL;
    if (packet) {
        (*env)->SetByteArrayRegion(env,packet,0,(jsize)(size-offset),(const jbyte*)bytes+offset);
        (*env)->CallVoidMethod(env,s->owner,fn,packet,(jint)info[0],(jint)info[1],(jint)info[2],(jint)src[0],(jint)src[1],(jboolean)cropped);
        (*env)->DeleteLocalRef(env,packet);
    }
    if (cls) (*env)->DeleteLocalRef(env,cls);
    if (!packet || (*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        s->videoError=1;
        cancelProbe(s);
    } else {
        s->videoLast=GetTickCount64();
        if (tiles) s->bypass=false;
        s->videoRx++;
    }
    if (attached) (*s->vm)->DetachCurrentThread(s->vm);
}

jboolean JNI(videoStatus)(JNIEnv* env,jobject self,jlong handle,jint decoded,jint shown,jint error) {
    Session* s=(Session*)(intptr_t)handle;
    s->videoDecoded=decoded;
    s->videoShown=shown;
    if (error) {
        s->videoError=error;
        if (s->adaptive && error>=20 && error<30) s->disableCrop=true;
        cancelProbe(s);
    }

    UINT64 now=GetTickCount64();
    return s->probeActive && !s->videoError && !s->probeCancelled && now-s->videoLast<1600 &&
           (!s->adaptive || !s->bypass || (s->idleAt && now-s->idleAt<140));
}

static UINT probeData(IWTSVirtualChannelCallback* iface,wStream* stream) {
    ProbeChannel* cb=(ProbeChannel*)iface;
    Session* s=((ProbePlugin*)cb->base.plugin)->session;
    const size_t size=Stream_GetRemainingLength(stream);
    const BYTE* bytes=Stream_ConstPointer(stream);
    UINT32 header[3];
    if (size<sizeof(header) || memcmp(bytes,"AR01",4)!=0) return CHANNEL_RC_OK;
    memcpy(header,bytes,sizeof(header));
    const UINT32 op=header[1];
    if (op==VIDEO_IDLE && size==12 && cb->armed && s->adaptive && s->pacing) {
        s->idleAt=GetTickCount64();
        s->bypass=true;
        SetEvent(s->wake);
        return CHANNEL_RC_OK;
    }
    if (op==VIDEO_AVC || op==VIDEO_TILES || op==VIDEO_REGION) {
        // Legacy non-adaptive measurements include a baseline before pacing.
        if ((cb->armed && s->probeUntil) || (!cb->armed && op==VIDEO_AVC)) {
            submitVideo(s,bytes,size,op!=VIDEO_AVC,op==VIDEO_REGION);
            if (cb->armed) s->probeHeartbeat=GetTickCount64();
        }
        return CHANNEL_RC_OK;
    }
    if (op<PROBE_PING || op>VIDEO_METER ||
        size!=sizeof(header)+(op==PROBE_FRAME ? sizeof(s->probePixels) : op==VIDEO_PACE ? 4 : 0)) return CHANNEL_RC_OK;
    UINT32 sum=0;
    const UINT64 now=GetTickCount64();
    if (op==VIDEO_PACE && !cb->armed && !s->probeCancelled && !s->probeActive && s->ackSent) {
        UINT32 period=0;
        memcpy(&period,bytes+12,4);
        UINT64 deadline=streamDeadline(now,period);
        if (!deadline) return CHANNEL_RC_OK;
        bool adaptive=(period & AURA_ADAPTIVE)!=0;
        period&=~(AURA_ADAPTIVE | AURA_CONTINUOUS);
        s->adaptive=adaptive;
        s->idleAt=0;
        s->bypass=adaptive;
        cb->armed=TRUE;
        s->probeHeartbeat=now;
        s->ackPeriod=period;
        s->probeUntil=deadline;
        SetEvent(s->wake);
    } else if (op==PROBE_PAUSE && !cb->armed && !s->probeCancelled && !s->probeActive) {
        s->ackPeriod=0;
        cb->armed=TRUE;
        s->probeHeartbeat=now;
        s->probeUntil=now+13000;
        SetEvent(s->wake);
    } else if (op==PROBE_RESUME) {
        cancelProbe(s);
    } else if (op==PROBE_FRAME) {
        const BYTE* data=bytes+sizeof(header);
        sum=2166136261u;
        for (size_t i=0;i<sizeof(s->probePixels);i++) sum=(sum^data[i])*16777619u;
        pthread_mutex_lock(&s->lock);
        memcpy(s->probePixels,data,sizeof(s->probePixels));
        s->probeReceived++;
        pthread_mutex_unlock(&s->lock);
    }
    if (cb->armed) s->probeHeartbeat=now;
    UINT32 reply[]={header[0],op,header[2],s->probeActive,s->probeReceived,sum,
                    s->probeGfx,s->probePaint,s->probeShown};
    if (op==VIDEO_METER) {
        // Only the meter advertises support. Older senders read state from VIDEO_STATS.
        if (!s->disableCrop) reply[3]|=0x100u;
        else reply[3]|=0x200u;
        pthread_mutex_lock(&s->ackLock);
        reply[3]|=AURA_CONTINUOUS_CAP; // Also advertises the 64-bit byte counter.
        UINT64 total=s->gfxBytes;
        reply[4]=(UINT32)total;
        reply[6]=(UINT32)(total>>32);
        reply[5]=s->ackSent;
        reply[7]=s->heldCount;
        reply[8]=s->pacing ? (s->adaptive ? (s->bypass ? 6 : 2) : 1) : 0;
        pthread_mutex_unlock(&s->ackLock);
    }
    if (op==VIDEO_STATS) {
        // A new DVC is a new trial. Keep errors visible for the entire failed
        // trial and never clear an explicit user stop or transport failure.
        if (!cb->started && !cb->armed && !s->probeActive && !s->probeCancelled) {
            int error=s->videoError;
            if (error==2 || (error>=20 && error<30)) s->videoError=0;
        }
        cb->started=TRUE;
        reply[4]=s->videoRx;
        reply[5]=s->videoDecoded;
        reply[7]=s->videoShown;
        reply[8]=s->probeCancelled ? 99 : s->videoError;
    }
    // A probe channel failure must not tear down the desktop.
    if (cb->base.channel->Write(cb->base.channel,sizeof(reply),(BYTE*)reply,NULL)!=CHANNEL_RC_OK)
        cancelProbe(s);
    return CHANNEL_RC_OK;
}
static UINT probeClose(IWTSVirtualChannelCallback* iface) {
    ProbeChannel* cb=(ProbeChannel*)iface;
    if (cb->armed) {
        Session* s=((ProbePlugin*)cb->base.plugin)->session;
        cancelProbe(s);
        // A new channel requires an explicit start on the Windows side.
        s->probeCancelled=false;
    }
    free(cb);
    return CHANNEL_RC_OK;
}
static UINT probeInit(GENERIC_DYNVC_PLUGIN* plugin,rdpContext* ctx,rdpSettings* cfg) {
    ((ProbePlugin*)plugin)->session=(Session*)ctx;
    return CHANNEL_RC_OK;
}
static UINT VCAPITYPE probeEntry(IDRDYNVC_ENTRY_POINTS* entry) {
    static const IWTSVirtualChannelCallback callbacks={probeData,NULL,probeClose,NULL};
    return freerdp_generic_DVCPluginEntry(entry,"aura.probe",PROBE_NAME,sizeof(ProbePlugin),
                                         sizeof(ProbeChannel),&callbacks,probeInit,NULL);
}
static PVIRTUALCHANNELENTRY probeProvider(LPCSTR name,LPCSTR sub,LPCSTR type,DWORD flags) {
    if (name && strcmp(name,PROBE_NAME)==0 && (flags & FREERDP_ADDIN_CHANNEL_DYNAMIC))
        return WINPR_FUNC_PTR_CAST(&probeEntry,PVIRTUALCHANNELENTRY);
    return freerdp_channels_load_static_addin_entry(name,sub,type,flags);
}

static UINT probeEndFrame(RdpgfxClientContext* gfx,const RDPGFX_END_FRAME_PDU* end) {
    rdpGdi* gdi=gfx->custom;
    Session* s=(Session*)gdi->context;
    s->probeGfx++;
    return s->originalEnd(gfx,end);
}

// Only the connection thread sends Suppress Output. Do not set the local
// GDI suppress flag for this test: we need to observe unexpected graphics.
static void tickProbe(Session* s) {
    if (!s->probeEnabled) return;
    rdpContext* ctx=(rdpContext*)s;
    UINT64 now=GetTickCount64();
    uint_fast64_t deadline=atomic_load(&s->probeUntil);
    if (deadline && !streamAlive(now,deadline,s->probeHeartbeat,s->window!=NULL,s->probeCancelled))
        atomic_compare_exchange_strong(&s->probeUntil,&deadline,0);
    BOOL want=s->probeUntil!=0;
    if (s->pacing || (want && s->ackPeriod)) {
        pthread_mutex_lock(&s->ackLock);
        if (want && !s->pacing) s->nextAck=now+s->ackPeriod;
        if (!want || s->bypass || now>=s->nextAck) {
            UINT rc=releaseAcks(s,want && !s->bypass ? 1 : s->heldCount);
            if (rc) want=FALSE;
            s->nextAck=now+s->ackPeriod;
        }
        s->probeActive=want;
        s->pacing=want;
        if (!want) { s->adaptive=false; s->bypass=false; }
        pthread_mutex_unlock(&s->ackLock);
        return;
    }
    if (want==s->probeActive) return;
    if (!s->window) { s->probeActive=FALSE; return; } // normal hidden-window handling owns resume
    if (!ctx->update->SuppressOutput || !freerdp_settings_get_bool(ctx->settings,FreeRDP_SuppressOutput)) {
        s->probeUntil=0;
        return;
    }
    RECTANGLE_16 area={0,0,(UINT16)s->width,(UINT16)s->height};
    if (ctx->update->SuppressOutput(ctx,!want,want ? NULL : &area))
        s->probeActive=want;
    else s->probeUntil=0;
}
jint JNI(probe)(JNIEnv* env,jobject self,jlong handle,jbyteArray pixels,jboolean cancel) {
    Session* s=(Session*)(intptr_t)handle;
    if (cancel) {
        if (!s->probeUntil) return 0;
        s->probeCancelled=true;
        cancelProbe(s);
        return 0;
    }
    if (!s->probeActive || s->probeCancelled) return 0;
    if (s->pacing || GetTickCount64()-s->videoLast<1800) return -1;
    if (!pixels || (*env)->GetArrayLength(env,pixels)!=sizeof(s->probePixels))
        return 0;
    pthread_mutex_lock(&s->lock);
    int n=s->probeReceived;
    if (n!=s->probeLast) {
        (*env)->SetByteArrayRegion(env,pixels,0,sizeof(s->probePixels),(jbyte*)s->probePixels);
        s->probeLast=n;
        s->probeShown++;
    }
    pthread_mutex_unlock(&s->lock);
    return n;
}
