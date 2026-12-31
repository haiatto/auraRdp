#include <jni.h>
#include <android/native_window_jni.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdlib.h>
#include <string.h>
#include <freerdp/config.h>
#include <freerdp/client.h>
#include <freerdp/client/cmdline.h>
#include <freerdp/client/rdpgfx.h>
#include <freerdp/client/disp.h>
#include <freerdp/constants.h>
#include <freerdp/codecs.h>
#include <freerdp/crypto/certificate.h>
#include <freerdp/cache/persistent.h>
#include <freerdp/gdi/gdi.h>
#include <freerdp/codec/color.h>
#include <freerdp/codec/h264.h>
#include <winpr/synch.h>

#define JNI(name) JNIEXPORT Java_dev_aurardp_Session_##name
#define QUEUE_SIZE 4096
typedef struct { int kind, a, b, c; } InputEvent;
typedef struct {
    rdpClientContext base;
    JavaVM* vm;
    jobject owner;
    jmethodID certificate, cursor, cursorPosition;
    pthread_mutex_t lock;
    pthread_mutex_t dispLock;
    DispClientContext* disp;
    uint64_t maxArea;
    atomic_int displayState, cacheEnabled, suppressed;
    BOOL wantGfxCache;
    char pcName[256];
    atomic_int avcHw, avcSw, avcOther;
    HANDLE wake;
    InputEvent queue[QUEUE_SIZE];
    unsigned head, count;
    ANativeWindow *window, *pending;
    bool changeSurface;
    int bufferWidth, bufferHeight;
    atomic_int width, height, frames, codec, backend, depth;
    atomic_uint_fast64_t decodeSample;
    pcRdpgfxDecodeResult originalDecode;
    atomic_bool stopping, overflow;
    BOOL probeEnabled;
    atomic_int videoRx, videoDecoded, videoShown, videoError;
    atomic_uint_fast64_t videoLast;
    pcRdpgfxEndFrame originalEnd;
    pthread_mutex_t ackLock;
    RdpgfxClientContext* ackGfx;
    pcRdpgfxFrameAcknowledge originalAck;
    RDPGFX_FRAME_ACKNOWLEDGE_PDU held[128];
    unsigned heldCount;
    UINT64 nextAck;
    atomic_uint_fast64_t gfxBytes;
    atomic_uint ackSent,ackPeriod;
    atomic_bool pacing,adaptive,bypass;
    atomic_uint_fast64_t idleAt;
    atomic_bool probeActive,probeCancelled,disableCrop;
    atomic_uint_fast64_t probeUntil,probeHeartbeat;
    atomic_int probeReceived,probeGfx,probePaint,probeShown;
    int probeLast;
    BYTE probePixels[48*30];
} Session;

static JNIEnv* environment(Session* s, bool* attached);
#include "probe_dvc.h"

static JNIEnv* environment(Session* s, bool* attached) {
    JNIEnv* env = NULL;
    *attached = (*s->vm)->GetEnv(s->vm, (void**)&env, JNI_VERSION_1_6) == JNI_EDETACHED;
    if (*attached && (*s->vm)->AttachCurrentThread(s->vm, &env, NULL) != JNI_OK)
        return NULL;
    return env;
}

static DWORD confirm(freerdp* instance, const char* fingerprint, const char* previous) {
    Session* s = (Session*)instance->context;
    if (!fingerprint || !*fingerprint || s->stopping) return 0;
    bool attached;
    JNIEnv* env = environment(s, &attached);
    if (!env) return 0;
    jstring fp = (*env)->NewStringUTF(env, fingerprint);
    jstring old = previous ? (*env)->NewStringUTF(env, previous) : NULL;
    jint result = (*env)->CallIntMethod(env, s->owner, s->certificate, fp, old);
    if ((*env)->ExceptionCheck(env)) {
        (*env)->ExceptionClear(env);
        result = 0;
    }
    (*env)->DeleteLocalRef(env, fp);
    (*env)->DeleteLocalRef(env, old);
    if (attached) (*s->vm)->DetachCurrentThread(s->vm);
    return !s->stopping && (result == 1 || result == 2) ? result : 0;
}

static DWORD verify(freerdp* f, const char* host, UINT16 port, const char* cn,
        const char* subject, const char* issuer, const char* fp, DWORD flags) {
    return confirm(f, fp, NULL);
}
static DWORD changed(freerdp* f, const char* host, UINT16 port, const char* cn,
        const char* subject, const char* issuer, const char* fp,
        const char* oldSubject, const char* oldIssuer, const char* oldFp, DWORD flags) {
    return confirm(f, fp, oldFp);
}

static BOOL cursorImage(rdpContext* ctx, rdpPointer* pointer, int type) {
    Session* s = (Session*)ctx;
    bool attached;
    JNIEnv* env = environment(s, &attached);
    if (!env) return TRUE;
    jintArray pixels = NULL;
    if (pointer && pointer->width && pointer->height &&
            pointer->width <= 384 && pointer->height <= 384) {
        size_t n = pointer->width * pointer->height;
        UINT32* data = calloc(n, 4);
        if (data && freerdp_image_copy_from_pointer_data((BYTE*)data, PIXEL_FORMAT_BGRA32,
                0, 0, 0, pointer->width, pointer->height, pointer->xorMaskData,
                pointer->lengthXorMask, pointer->andMaskData, pointer->lengthAndMask,
                pointer->xorBpp, &ctx->gdi->palette)) {
            pixels = (*env)->NewIntArray(env, n);
            if (pixels) (*env)->SetIntArrayRegion(env, pixels, 0, n, (jint*)data);
        }
        free(data);
    }
    (*env)->CallVoidMethod(env, s->owner, s->cursor, pixels, pointer ? pointer->width : type,
        pointer ? pointer->xPos : 0, pointer ? pointer->yPos : 0);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    (*env)->DeleteLocalRef(env, pixels);
    if (attached) (*s->vm)->DetachCurrentThread(s->vm);
    return TRUE;
}
static BOOL setCursor(rdpContext* c, rdpPointer* p) { return cursorImage(c, p, 0); }
static BOOL hideCursor(rdpContext* c) { return cursorImage(c, NULL, -1); }
static BOOL resetCursor(rdpContext* c) { return cursorImage(c, NULL, 0); }
static BOOL pointerNew(rdpContext* c, rdpPointer* p) { return TRUE; }
static void pointerFree(rdpContext* c, rdpPointer* p) {}
static BOOL position(rdpContext* c, UINT32 x, UINT32 y) {
    Session* s = (Session*)c;
    bool attached;
    JNIEnv* env = environment(s, &attached);
    if (!env) return TRUE;
    (*env)->CallVoidMethod(env, s->owner, s->cursorPosition, (jint)x, (jint)y);
    if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
    if (attached) (*s->vm)->DetachCurrentThread(s->vm);
    return TRUE;
}

static BOOL beginPaint(rdpContext* ctx) {
    ctx->gdi->primary->hdc->hwnd->invalid->null = TRUE;
    return TRUE;
}

// Android may enlarge the damage rectangle when rotating buffers. Copy the returned bounds.
static void present(Session* s, rdpGdi* g, ARect* damage) {
    if (!s->window || !g || !g->primary_buffer || s->stopping) return;
    if (s->bufferWidth != g->width || s->bufferHeight != g->height) {
        if (ANativeWindow_setBuffersGeometry(s->window, g->width, g->height,
                                             WINDOW_FORMAT_RGBX_8888) != 0) return;
        s->bufferWidth = g->width;
        s->bufferHeight = g->height;
        damage = NULL;
    }
    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(s->window, &buf, damage) != 0) return;
    int x = damage && damage->left > 0 ? damage->left : 0;
    int y = damage && damage->top > 0 ? damage->top : 0;
    int right = damage && damage->right < g->width ? damage->right : g->width;
    int bottom = damage && damage->bottom < g->height ? damage->bottom : g->height;
    if (right > buf.width) right = buf.width;
    if (bottom > buf.height) bottom = buf.height;
    if (x < right && buf.format == WINDOW_FORMAT_RGBX_8888) {
        for (; y < bottom; y++)
            memcpy((UINT32*)buf.bits + (size_t)y * buf.stride + x,
                   g->primary_buffer + (size_t)y * g->stride + x * 4, (right - x) * 4);
        s->frames++;
    }
    ANativeWindow_unlockAndPost(s->window);
}

static BOOL endPaint(rdpContext* ctx) {
    Session* s = (Session*)ctx;
    rdpGdi* g = ctx->gdi;
    HGDI_RGN r = g->primary->hdc->hwnd->invalid;
    if (!r || r->null || r->w <= 0 || r->h <= 0) return TRUE;
    ARect rect = { r->x, r->y, r->x + r->w, r->y + r->h };
    s->probePaint++;
    present(s, g, &rect);
    return TRUE;
}

static BOOL resize(rdpContext* ctx) {
    Session* s = (Session*)ctx;
    UINT32 w = freerdp_settings_get_uint32(ctx->settings, FreeRDP_DesktopWidth);
    UINT32 h = freerdp_settings_get_uint32(ctx->settings, FreeRDP_DesktopHeight);
    if (!w || !h || w > 8192 || h > 8192 || !gdi_resize(ctx->gdi, w, h)) return FALSE;
    s->height = h;
    s->width = w;
    return TRUE;
}
// Report successful output pictures only. Negotiating AVC doesn't prove it was used.
static void decoded(RdpgfxClientContext* gfx, UINT16 codec,
        const FREERDP_DECODE_RESULT* result, UINT64 nanos) {
    rdpGdi* g = (rdpGdi*)gfx->custom;
    if (!g) return;
    Session* s = (Session*)g->context;
    if (s->originalDecode) s->originalDecode(gfx,codec,result,nanos);
    if (result && result->status == FREERDP_DECODE_PICTURE) {
        const char* name = result->backend;
        int kind = name && !strcmp(name,"MediaCodec/HW") ? 1 :
                   name && !strcmp(name,"MediaCodec/SW") ? 2 : 0;
        if (codec == RDPGFX_CODECID_AVC420 || codec == RDPGFX_CODECID_AVC444 ||
            codec == RDPGFX_CODECID_AVC444v2) {
            if (kind == 1) s->avcHw++;
            else if (kind == 2) s->avcSw++;
            else s->avcOther++;
        }
        s->backend = kind;
        s->codec = codec;
        // One atomic sample: upper 24 bits count pictures, lower 40 sum microseconds.
        atomic_fetch_add(&s->decodeSample, (UINT64_C(1) << 40) + nanos / 1000);
    }
}
static UINT displayCaps(DispClientContext* disp, UINT32 monitors, UINT32 a, UINT32 b) {
    Session* s = disp->custom;
    if (!s) return CHANNEL_RC_OK;
    pthread_mutex_lock(&s->dispLock);
    if (s->disp == disp) {
        uint64_t area = (uint64_t)a * b;
        s->maxArea = monitors && area > UINT64_MAX / monitors ? UINT64_MAX : area * monitors;
        s->displayState = s->maxArea ? 1 : -1;
    }
    pthread_mutex_unlock(&s->dispLock);
    return CHANNEL_RC_OK;
}

// Only called on the RDP loop. A failed layout must not terminate a usable session.
static void layout(Session* s, int width, int height, int scale) {
    if (!scale) scale = 100;
    if (scale < 100 || scale > 500) return;
    if (width < 320 || height < 240 || width > 3840 || height > 3840 || (width & 1)) return;
    DISPLAY_CONTROL_MONITOR_LAYOUT m = {
        .Flags = DISPLAY_CONTROL_MONITOR_PRIMARY, .Width = width, .Height = height,
        .PhysicalWidth = (UINT32)(width * 254 / 960), .PhysicalHeight = (UINT32)(height * 254 / 960),
        .DesktopScaleFactor = scale, .DeviceScaleFactor = 100
    };
    pthread_mutex_lock(&s->dispLock);
    DispClientContext* disp = s->disp;
    if (disp && s->displayState && disp->SendMonitorLayout) {
        BOOL ok = (uint64_t)width * height <= s->maxArea &&
                  disp->SendMonitorLayout(disp,1,&m) == CHANNEL_RC_OK;
        s->displayState = ok ? 1 : -1;
    }
    pthread_mutex_unlock(&s->dispLock);
}

static void channelConnected(void* ctx, const ChannelConnectedEventArgs* e) {
    freerdp_client_OnChannelConnectedEventHandler(ctx, e);
    if (strcmp(e->name, DISP_DVC_CHANNEL_NAME) == 0 && e->pInterface) {
        Session* s = ctx;
        pthread_mutex_lock(&s->dispLock);
        s->displayState = 0;
        s->disp = e->pInterface;
        s->disp->custom = s;
        s->disp->DisplayControlCaps = displayCaps;
        pthread_mutex_unlock(&s->dispLock);
        return;
    }
    if (strcmp(e->name, RDPGFX_DVC_CHANNEL_NAME) != 0) return;
    Session* s = ctx;
    RdpgfxClientContext* gfx = e->pInterface;
    if (gfx && gfx->custom && gfx->DecodeResult != decoded) {
        // Enable v3 store only on RDPGFX. Legacy bitmap capability exchange
        // expects a separate v2 persistent key list, even for an empty cache.
        if (s->wantGfxCache)
            s->cacheEnabled = freerdp_settings_set_bool(((rdpContext*)ctx)->settings,
                FreeRDP_BitmapCachePersistEnabled, TRUE);
        if (s->probeEnabled && gfx->EndFrame && gfx->EndFrame!=probeEndFrame) {
            pthread_mutex_lock(&s->ackLock);
            s->ackGfx=gfx;
            gfx->AuraMeter=probeMeter;
            s->originalAck=gfx->FrameAcknowledge;
            gfx->FrameAcknowledge=probeAck;
            pthread_mutex_unlock(&s->ackLock);
            s->originalEnd=gfx->EndFrame;
            gfx->EndFrame=probeEndFrame;
        }
        s->originalDecode = gfx->DecodeResult;
        gfx->DecodeResult = decoded;
        s->codec = 1;
    }
}
static void channelDisconnected(void* ctx, const ChannelDisconnectedEventArgs* e) {
    if (strcmp(e->name, RDPGFX_DVC_CHANNEL_NAME)==0) {
        Session* s=ctx;
        pthread_mutex_lock(&s->ackLock);
        s->heldCount=0;
        s->ackGfx=NULL;
        pthread_mutex_unlock(&s->ackLock);
    }
    if (strcmp(e->name, DISP_DVC_CHANNEL_NAME) == 0) {
        Session* s = ctx;
        pthread_mutex_lock(&s->dispLock);
        if (s->disp && s->disp == e->pInterface) {
            s->disp->DisplayControlCaps = NULL;
            s->disp->custom = NULL;
            s->disp = NULL;
            s->displayState = 0;
        }
        pthread_mutex_unlock(&s->dispLock);
    }
    freerdp_client_OnChannelDisconnectedEventHandler(ctx,e);
}
static BOOL beforeConnect(freerdp* f) {
    return PubSub_SubscribeChannelConnected(f->context->pubSub,
               channelConnected) >= 0 &&
           PubSub_SubscribeChannelDisconnected(f->context->pubSub,
               channelDisconnected) >= 0;
}
static BOOL afterConnect(freerdp* f) {
    if (!gdi_init(f, PIXEL_FORMAT_RGBX32)) return FALSE;
    rdpContext* c = f->context;
    rdpPointer pointer = { .size = sizeof(rdpPointer), .New = pointerNew, .Free = pointerFree,
        .Set = setCursor, .SetNull = hideCursor, .SetDefault = resetCursor, .SetPosition = position };
    graphics_register_pointer(c->graphics, &pointer);
    c->update->BeginPaint = beginPaint;
    c->update->EndPaint = endPaint;
    c->update->DesktopResize = resize;
    Session* s = (Session*)c;
    // Display label only. Always reconnect using the original host and port.
    const rdpSettings* remote = freerdp_get_remote_settings(c);
    const rdpCertificate* cert = remote ? freerdp_settings_get_pointer(remote,FreeRDP_RdpServerCertificate) : NULL;
    if (cert) {
        size_t len = 0;
        char* cn = freerdp_certificate_get_common_name(cert,&len);
        if (cn && len && len < sizeof(s->pcName) && strlen(cn) == len &&
            strspn(cn,"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789._-") == len) {
            pthread_mutex_lock(&s->lock);
            memcpy(s->pcName,cn,len+1);
            pthread_mutex_unlock(&s->lock);
        }
        free(cn);
    }
    s->depth = freerdp_settings_get_uint32(c->settings, FreeRDP_ColorDepth);
    s->height = c->gdi->height;
    s->width = c->gdi->width;
    return TRUE;
}
static void disconnected(freerdp* f) { gdi_free(f); }
static void cleanup(freerdp* f) {
    PubSub_UnsubscribeChannelConnected(f->context->pubSub, channelConnected);
    PubSub_UnsubscribeChannelDisconnected(f->context->pubSub, channelDisconnected);
}
static BOOL clientNew(freerdp* f, rdpContext* ctx) {
    f->PreConnect = beforeConnect;
    f->PostConnect = afterConnect;
    f->PostDisconnect = disconnected;
    f->PostFinalDisconnect = cleanup;
    f->VerifyCertificateEx = verify;
    f->VerifyChangedCertificateEx = changed;
    f->AuthenticateEx = NULL;
    f->RetryDialog = NULL;
    return TRUE;
}

jlong JNI(create)(JNIEnv* env, jobject self, jstring home) {
    const char* dir = (*env)->GetStringUTFChars(env, home, NULL);
    if (!dir) return 0;
    int err = setenv("HOME", dir, 1);
    (*env)->ReleaseStringUTFChars(env, home, dir);
    if (err) return 0;
    RDP_CLIENT_ENTRY_POINTS ep = { .Version = RDP_CLIENT_INTERFACE_VERSION,
        .Size = sizeof(RDP_CLIENT_ENTRY_POINTS_V1), .ContextSize = sizeof(Session), .ClientNew = clientNew };
    Session* s = (Session*)freerdp_client_context_new(&ep);
    if (!s) return 0;
    s->wake = CreateEvent(NULL, TRUE, FALSE, NULL);
    if (!s->wake) {
        freerdp_client_context_free((rdpContext*)s);
        return 0;
    }
    pthread_mutex_init(&s->lock, NULL);
    pthread_mutex_init(&s->dispLock, NULL);
    pthread_mutex_init(&s->ackLock, NULL);
    (*env)->GetJavaVM(env, &s->vm);
    s->owner = (*env)->NewGlobalRef(env, self);
    jclass cls = (*env)->GetObjectClass(env, self);
    s->certificate = (*env)->GetMethodID(env, cls, "certificate", "(Ljava/lang/String;Ljava/lang/String;)I");
    s->cursor = (*env)->GetMethodID(env, cls, "cursor", "([IIII)V");
    s->cursorPosition = (*env)->GetMethodID(env, cls, "cursorPosition", "(II)V");
    return (jlong)(intptr_t)s;
}

static BOOL setText(JNIEnv* env, rdpSettings* cfg, FreeRDP_Settings_Keys_String key, jstring value) {
    jsize len = (*env)->GetStringLength(env, value);
    if (!len) return freerdp_settings_set_string(cfg, key, NULL);
    const jchar* chars = (*env)->GetStringChars(env, value, NULL);
    if (!chars) return FALSE;
    BOOL ok = freerdp_settings_set_string_from_utf16N(cfg, key, chars, len);
    (*env)->ReleaseStringChars(env, value, chars);
    return ok;
}

static BOOL dispatch(Session* s, rdpInput* in, InputEvent e) {
    switch (e.kind) {
        case 0: return freerdp_input_send_mouse_event(in, e.a, e.b, e.c);
        case 1: return freerdp_input_send_keyboard_event_ex(in, e.b, e.c, e.a);
        case 2: return freerdp_input_send_unicode_keyboard_event(in, 0, e.a) &&
                       freerdp_input_send_unicode_keyboard_event(in, KBD_FLAGS_RELEASE, e.a);
        case 3: return freerdp_input_send_extended_mouse_event(in, e.a, e.b, e.c);
        case 4: return freerdp_input_send_focus_in_event(in, e.a);
        case 5: layout(s,e.a,e.b,e.c); return TRUE;
        default: return FALSE;
    }
}

// Only the connection loop writes to the transport. Wake on input instead of polling.
static BOOL drain(Session* s) {
    InputEvent batch[128];
    pthread_mutex_lock(&s->lock);
    bool repaint = s->changeSurface;
    ANativeWindow* next = NULL;
    if (repaint) {
        next = s->pending;
        s->pending = NULL;
        s->changeSurface = false;
    }
    unsigned n = s->count > 128 ? 128 : s->count;
    for (unsigned i = 0; i < n; i++) batch[i] = s->queue[(s->head+i) % QUEUE_SIZE];
    s->head = (s->head + n) % QUEUE_SIZE;
    s->count -= n;
    if (!s->count) ResetEvent(s->wake);
    pthread_mutex_unlock(&s->lock);
    rdpContext* ctx = (rdpContext*)s;
    if (repaint) {
        // The GFX channel can paint and resize on a different thread.
        rdp_update_lock(ctx->update);
        if (s->window) ANativeWindow_release(s->window);
        s->window = next;
        s->bufferWidth = 0;
        if (next) present(s, ctx->gdi, NULL);
        rdp_update_unlock(ctx->update);
        // Android can lose focus while the XR window is still visible. Only
        // suppress when its drawing surface has actually been detached.
        if (freerdp_settings_get_bool(ctx->settings, FreeRDP_SuppressOutput)) {
            BOOL hidden = next == NULL;
            if (gdi_send_suppress_output(ctx->gdi, hidden))
                s->suppressed = hidden;
            else
                ctx->gdi->suppressOutput = s->suppressed;
        }
    }
    for (unsigned i = 0; i < n; i++) if (!dispatch(s, ctx->input, batch[i])) return FALSE;
    return TRUE;
}

static bool selectCodec(JNIEnv* env, const char* key, jstring value) {
    const char* name = (*env)->GetStringUTFChars(env, value, NULL);
    if (!name) return false;
    int rc = setenv(key, name, 1);
    (*env)->ReleaseStringUTFChars(env, value, name);
    return rc == 0;
}

// FreeRDP caches its capability probe process-wide at the minimum frame size.
// Recheck the requested dimensions before advertising AVC for a new connection.
static BOOL canDecode(rdpContext* ctx, UINT32 width, UINT32 height) {
    if (!freerdp_codec_supported(ctx, FREERDP_CODEC_AVC420, FALSE)) return FALSE;
    H264_CONTEXT* test = h264_context_new(FALSE);
    if (!test) return FALSE;
    BOOL ok = h264_context_reset(test, width, height);
    h264_context_free(test);
    return ok;
}

// FreeRDP offers the persistent store on CapsConfirm. A missing file is
// treated as an error, so initialize an empty v3 store on the first use.
static BOOL prepareCache(rdpSettings* cfg) {
    const char* path = freerdp_settings_get_string(cfg, FreeRDP_BitmapCachePersistFile);
    if (!path || !*path) return FALSE;
    rdpPersistentCache* cache = persistent_cache_new();
    if (!cache) return FALSE;
    BOOL valid = persistent_cache_open(cache, path, FALSE, 3) > 0 &&
                 persistent_cache_get_version(cache) == 3;
    persistent_cache_free(cache);
    if (valid) return TRUE;
    cache = persistent_cache_new();
    if (!cache) return FALSE;
    valid = persistent_cache_open(cache, path, TRUE, 3) > 0;
    persistent_cache_free(cache);
    return valid;
}

jstring JNI(runSession)(JNIEnv* env, jobject obj, jlong handle, jstring host, jint port,
        jstring user, jstring domain, jcharArray password, jint width, jint height, jint video,
        jstring hardware, jstring software, jboolean jis, jboolean audio, jint profile,
        jint depth, jint effects, jint scale, jstring cachePath, jboolean probeEnabled) {
    Session* s = (Session*)(intptr_t)handle;
    rdpContext* ctx = (rdpContext*)s;
    rdpSettings* cfg = ctx->settings;
    if (!selectCodec(env,"AURARDP_AVC_DECODER",hardware) ||
        !selectCodec(env,"AURARDP_AVC_SOFTWARE",software))
        return (*env)->NewStringUTF(env, "Decoder selection failed");
    jsize len = (*env)->GetArrayLength(env, password);
    jchar* secret = (*env)->GetCharArrayElements(env, password, NULL);
    if (!secret) return NULL;
    BOOL ok = freerdp_settings_set_string_from_utf16N(cfg, FreeRDP_Password, secret, len);
    for (jsize i = 0; i < len; i++) ((volatile jchar*)secret)[i] = 0;
    (*env)->ReleaseCharArrayElements(env, password, secret, 0);
    const BOOL gfx = depth == 32;
    if (!gfx) video = 0;
    BOOL avc = video && canDecode(ctx,width,height);
    if (video && !avc) s->backend = -1;
    // With FreeRDP 3.35, clearing GfxAVC444 alone still advertises unrestricted
    // RDPGFX 10.x. Only 8.1 explicitly advertises 420 without 444. Version 10.1
    // has no AVC_DISABLED bit, so omit it when running without an AVC decoder.
#if defined(WITH_GFX_AV1) || defined(WITH_GFX_AV2)
#error Recheck rdpgfx_is_capability_filtered() ordering before enabling AV1/AV2
#endif
    const UINT32 capsFilter = !avc ? (1u << 3) : video == 1 ? 0xfffffffcu : 0u;
    #define FLAG(key, val) freerdp_settings_set_bool(cfg, FreeRDP_##key, val)
    #define NUMBER(key, val) freerdp_settings_set_uint32(cfg, FreeRDP_##key, val)
    BOOL persistent = gfx && cachePath && (*env)->GetStringLength(env,cachePath) > 0 &&
        setText(env,cfg,FreeRDP_BitmapCachePersistFile,cachePath) && prepareCache(cfg);
    s->wantGfxCache = persistent;
    if (!ok || !setText(env, cfg, FreeRDP_ServerHostname, host) ||
        !setText(env, cfg, FreeRDP_Username, user) || !setText(env, cfg, FreeRDP_Domain, domain) ||
        !freerdp_set_connection_type(cfg, profile == 2 ? CONNECTION_TYPE_BROADBAND_LOW :
                                   profile == 1 ? CONNECTION_TYPE_AUTODETECT : CONNECTION_TYPE_LAN) ||
        !FLAG(NetworkAutoDetect, profile == 1) ||
        !FLAG(CompressionEnabled, TRUE) || !FLAG(SuppressOutput, TRUE) ||
        !FLAG(GfxSmallCache, FALSE) || !FLAG(BitmapCacheEnabled, TRUE) ||
        !FLAG(BitmapCachePersistEnabled, FALSE) ||
        !NUMBER(ServerPort, port) || !NUMBER(DesktopWidth, width) || !NUMBER(DesktopHeight, height) ||
        !NUMBER(DesktopScaleFactor, scale) || !NUMBER(DeviceScaleFactor, 100) ||
        !NUMBER(ColorDepth, depth) || !NUMBER(KeyboardLayout, jis ? 0x411 : 0x409) ||
        !NUMBER(KeyboardType, jis ? 7 : 4) || !NUMBER(KeyboardSubType, jis ? 2 : 0) ||
        !FLAG(RdpSecurity, FALSE) || !FLAG(TlsSecurity, FALSE) || !FLAG(ExtSecurity, FALSE) ||
        !FLAG(NlaSecurity, TRUE) || !FLAG(IgnoreCertificate, FALSE) ||
        !FLAG(CertificateCallbackPreferPEM, FALSE) || !FLAG(RedirectClipboard, FALSE) ||
        !FLAG(RedirectDrives, FALSE) || !FLAG(AudioCapture, FALSE) || !FLAG(AudioPlayback, audio) ||
        !FLAG(SoftwareGdi, TRUE) || !FLAG(FastPathOutput, TRUE) ||
        // Effect bits follow MainActivity.EFFECTS. Apply after the connection preset.
        !FLAG(DisableWallpaper, !(effects & 1)) || !FLAG(DisableFullWindowDrag, !(effects & 2)) ||
        !FLAG(DisableMenuAnims, !(effects & 4)) || !FLAG(DisableThemes, !(effects & 8)) ||
        !FLAG(AllowFontSmoothing, !!(effects & 16)) ||
        !FLAG(SupportGraphicsPipeline, gfx) || !FLAG(NSCodec, gfx) || !FLAG(GfxH264, avc) ||
        (!gfx && !FLAG(RemoteFxCodec, FALSE)) ||
        !FLAG(SupportDisplayControl, TRUE) || !FLAG(DynamicResolutionUpdate, TRUE) ||
        !NUMBER(GfxCapsFilter, capsFilter) ||
        !FLAG(GfxAVC444, avc && video == 2) || !FLAG(GfxAVC444v2, avc && video == 2))
        return (*env)->NewStringUTF(env, "RDP settings failed");

    if (probeEnabled) {
        if (!FLAG(GfxSuspendFrameAck,FALSE) || !FLAG(GfxSendQoeAck,FALSE))
            return (*env)->NewStringUTF(env,"GFX ACK settings failed");
        const char* name=PROBE_NAME;
        if (freerdp_register_addin_provider(probeProvider,0)!=0 ||
            !freerdp_client_add_dynamic_channel(cfg,1,&name))
            return (*env)->NewStringUTF(env,"GPU video channel initialization failed");
        s->probeEnabled=TRUE;
    }
    freerdp_performance_flags_make(cfg);
    const char* error = NULL;
    if (!s->stopping && freerdp_connect(ctx->instance)) {
        while (!s->stopping && !freerdp_shall_disconnect_context(ctx)) {
            HANDLE handles[MAXIMUM_WAIT_OBJECTS];
            handles[0] = s->wake;
            DWORD count = freerdp_get_event_handles(ctx, handles+1, MAXIMUM_WAIT_OBJECTS-1);
            if (!count) { error = "RDP event handles"; break; }
            DWORD result = WaitForMultipleObjects(count+1, handles, FALSE, s->probeActive ? 100 : INFINITE);
            if (result == WAIT_FAILED) { error = "RDP event wait"; break; }
            if (s->stopping) break;
            if (result == WAIT_OBJECT_0 && !drain(s)) { error = "RDP input"; break; }
            tickProbe(s);
            if (result!=WAIT_TIMEOUT && !freerdp_check_event_handles(ctx)) break;
        }
    }
    UINT32 code = freerdp_get_last_error(ctx);
    if (s->overflow) error = "Input queue full";
    else if (code) error = freerdp_get_last_error_name(code);
    freerdp_disconnect(ctx->instance);
    return (*env)->NewStringUTF(env, error ? error : "");
}

void JNI(input)(JNIEnv* env, jobject obj, jlong handle, jint kind, jint a, jint b, jint c) {
    Session* s = (Session*)(intptr_t)handle;
    if (!s->width || s->stopping) return;
    pthread_mutex_lock(&s->lock);
    unsigned tail = (s->head + s->count) % QUEUE_SIZE;
    unsigned prev = (tail + QUEUE_SIZE - 1) % QUEUE_SIZE;
    if (kind == 0 && a == PTR_FLAGS_MOVE && s->count && s->queue[prev].kind == 0 &&
            s->queue[prev].a == PTR_FLAGS_MOVE) {
        tail = prev;
    } else if (s->count == QUEUE_SIZE) {
        s->overflow = true;
        s->stopping = true;
    } else s->count++;
    s->queue[tail] = (InputEvent){kind,a,b,c};
    SetEvent(s->wake);
    pthread_mutex_unlock(&s->lock);
}
void JNI(surface)(JNIEnv* env, jobject obj, jlong handle, jobject surface) {
    Session* s = (Session*)(intptr_t)handle;
    ANativeWindow* window = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
    pthread_mutex_lock(&s->lock);
    if (s->pending) ANativeWindow_release(s->pending);
    s->pending = window;
    s->changeSurface = true;
    SetEvent(s->wake);
    pthread_mutex_unlock(&s->lock);
}
jstring JNI(pcName)(JNIEnv* env, jobject obj, jlong handle) {
    Session* s = (Session*)(intptr_t)handle;
    pthread_mutex_lock(&s->lock);
    jstring name = (*env)->NewStringUTF(env, s->pcName);
    pthread_mutex_unlock(&s->lock);
    return name;
}
void JNI(stats)(JNIEnv* env, jobject obj, jlong handle, jintArray target) {
    Session* s = (Session*)(intptr_t)handle;
    uint64_t sample = atomic_exchange(&s->decodeSample, 0);
    uint64_t n = sample >> 40;
    uint64_t us = sample & ((UINT64_C(1) << 40) - 1);
    jint result[] = { s->width, s->height, s->frames, s->codec, n ? (jint)(us/n) : -1, s->backend,
                      s->displayState, s->avcHw, s->avcSw, s->avcOther, s->depth,
                      s->cacheEnabled, s->suppressed };
    jsize length = (*env)->GetArrayLength(env,target);
    const jsize count = (jsize)(sizeof(result)/sizeof(result[0]));
    (*env)->SetIntArrayRegion(env, target, 0, length < count ? length : count, result);
}
void JNI(stop)(JNIEnv* env, jobject obj, jlong handle) {
    Session* s = (Session*)(intptr_t)handle;
    s->stopping = true;
    SetEvent(s->wake);
    freerdp_abort_connect_context((rdpContext*)s);
}
void JNI(destroy)(JNIEnv* env, jobject obj, jlong handle) {
    Session* s = (Session*)(intptr_t)handle;
    if (s->window) ANativeWindow_release(s->window);
    if (s->pending) ANativeWindow_release(s->pending);
    CloseHandle(s->wake);
    pthread_mutex_destroy(&s->lock);
    pthread_mutex_destroy(&s->dispLock);
    pthread_mutex_destroy(&s->ackLock);
    (*env)->DeleteGlobalRef(env, s->owner);
    freerdp_client_context_free((rdpContext*)s);
}
