// Compiled only into the Linux loopback server. Exercise advertised capabilities,
// AVC frame transport and client rendering with known red and green patches.
#include <freerdp/codec/h264.h>
#include <freerdp/codec/color.h>
#include <freerdp/server/rdpgfx.h>

static BOOL aura_pump_probe(testPeerContext* ctx)
{
    HANDLE channel=ctx->auraProbe;
    if (!channel || ctx->probeStep==15) return TRUE;
    DWORD length=0;
    UINT32 op=2;
    if (!ctx->probeStep || ctx->probeStep==4 || ctx->probeStep==10) {
        PVOID state=NULL;
        if (!WTSVirtualChannelQuery(channel,WTSVirtualChannelReady,&state,&length)) return TRUE;
        BOOL ready=*(BOOL*)state;
        WTSFreeMemory(state);
        if (!ready) return TRUE;
        if (!ctx->probeStep) ctx->probeStep=1;
        else if (ctx->probeStep==10) { ctx->probeStep=11; op=6; }
        else { ctx->probeStep=5; op=7; }
    } else {
        UINT32 reply[9]={0};
        if (!WTSVirtualChannelRead(channel,0,(PCHAR)reply,sizeof(reply),&length)) return TRUE;
        if (length!=sizeof(reply) || memcmp(reply,"AR01",4)!=0) return FALSE;
        if (ctx->probeStep==1) {
            if (!reply[3]) op=1;
            else { op=3; ctx->probeStep=2; }
        } else if (ctx->probeStep==2) {
            UINT32 sum=2166136261u;
            for (size_t n=0;n<1440;n++) sum=(sum^(BYTE)n)*16777619u;
            if (reply[1]!=3 || !reply[3] || reply[4]!=1 || reply[5]!=sum) return FALSE;
            op=4;
            ctx->probeStep=3;
        } else if (ctx->probeStep==5) {
            if (reply[1]==8 && reply[8]==6 && (reply[3]&0x100)) {
                // DVC framing and JNI callback only. The AVC suffix is a sentinel.
                UINT32 region[10+24+1]={0x31305241,11,1,384,256,1,1024,768,
                                        320|(160u<<16),384|(256u<<16)};
                region[10+5]=1u<<10;
                region[34]=0x65010000;
                // Out-of-bounds and truncated packets must not enter the decoder.
                region[8]=950|(160u<<16);
                if (!WTSVirtualChannelWrite(channel,(PCHAR)region,sizeof(region),&length)) return FALSE;
                region[8]=320|(160u<<16);
                if (!WTSVirtualChannelWrite(channel,(PCHAR)region,41,&length)) return FALSE;
                if (!WTSVirtualChannelWrite(channel,(PCHAR)region,sizeof(region),&length)) return FALSE;
                ctx->probeStep=6; op=6;
            } else op=8;
        } else if (ctx->probeStep==6) {
            if (reply[4]!=1 || reply[8]!=0) return FALSE;
            UINT32 idle[3]={0x31305241,10,1};
            if (!WTSVirtualChannelWrite(channel,(PCHAR)idle,sizeof(idle),&length)) return FALSE;
            ctx->probeStep=7; op=8;
        } else if (ctx->probeStep==7) {
            if (reply[8]!=6 || reply[7]) return FALSE;
            fprintf(stderr,"AURA_REGION_OK valid=1 rejected=2 idle=1\n");
            // Inject a decoder fault via the second JNI callback, after idle.
            UINT32 next[35]={0x31305241,11,2,384,256,1,1024,768,
                             320|(160u<<16),384|(256u<<16)};
            next[15]=1u<<10;
            next[34]=0x65010000;
            if (!WTSVirtualChannelWrite(channel,(PCHAR)next,sizeof(next),&length)) return FALSE;
            op=6; ctx->probeStep=8;
        } else if (ctx->probeStep==8) {
            if (reply[4]!=2 || reply[8]!=21) return FALSE;
            op=4; ctx->probeStep=9;
        } else if (ctx->probeStep==11) {
            if (reply[1]!=6 || reply[3] || reply[8]!=0) return FALSE;
            op=7; ctx->probeStep=12;
        } else if (ctx->probeStep==12) {
            if (reply[1]==8 && reply[8]==6) {
                if ((reply[3]&0x300)!=0x200) return FALSE;
                UINT32 full[33]={0x31305241,9,3,1024,768,1,1024,768};
                full[13]=1u<<10;
                full[32]=0x65010000;
                if (!WTSVirtualChannelWrite(channel,(PCHAR)full,sizeof(full),&length)) return FALSE;
                op=6; ctx->probeStep=13;
            } else op=8;
        } else if (ctx->probeStep==13) {
            if (reply[4]!=3 || reply[8]!=0) return FALSE;
            op=4; ctx->probeStep=14;
        } else if (reply[3]) op=1;
        else if (ctx->probeStep==14) {
            fprintf(stderr,"AURA_RECOVERY_OK error=21 retried=1 cropped=0 resumed=1\n");
            ctx->probeStep=15;
            return TRUE;
        }
        else {
            if (ctx->probeStep==3) fprintf(stderr,"AURA_DVC_OK suspended=1 payload=1440 resumed=1\n");
            WTSVirtualChannelClose(channel);
            ctx->auraProbe=NULL;
            LPSTR id=NULL;
            if (!WTSQuerySessionInformationA(ctx->vcm,WTS_CURRENT_SESSION,WTSSessionId,&id,&length)) return FALSE;
            ctx->auraProbe=WTSVirtualChannelOpenEx(*(DWORD*)id,"AuraProbe1",WTS_CHANNEL_OPTION_DYNAMIC);
            WTSFreeMemory(id);
            if (!ctx->auraProbe) return FALSE;
            ctx->probeStep++;
            return TRUE;
        }
    }
    BYTE packet[1452]={0};
    memcpy(packet,"AR01",4);
    packet[4]=(BYTE)op;
    for (size_t n=0;n<1440;n++) packet[n+12]=(BYTE)n;
    if(op==7) {
        UINT32 interval=0x80000000u|5000u;
        memcpy(packet+12,&interval,4);
    }
    return WTSVirtualChannelWrite(channel,(PCHAR)packet,op==3 ? sizeof(packet) : op==7 ? 16 : 12,&length);
}

static UINT aura_send_frame(RdpgfxServerContext* gfx, H264_CONTEXT* encoder, BOOL use444,
                            UINT32 frame, BYTE* pixels)
{
    BOOL bench = getenv("AURA_COMPARE") != NULL;
    const UINT16 w = bench ? 1920 : 1024;
    const UINT16 h = bench ? 1080 : 768;
    const RECTANGLE_16 rect = { 0, 0, w, h };
    for (unsigned y = 0; y < h; ++y) {
        for (unsigned x = 0; x < w; ++x) {
            const size_t p = (y * w + x) * 4U;
            const BOOL red = (x < w / 2U) == ((frame % 2U) != 0);
            pixels[p] = red ? 224 : 24;
            pixels[p + 1] = red ? 24 : 224;
            pixels[p + 2] = 24;
            pixels[p + 3] = 255;
            if (bench && y < 480) {
                // Reproducible scrolling tiles and lines, with color markers below.
                unsigned row = y + 6 * frame;
                BYTE shade = (BYTE)((x/48*17 + row/48*33) % 180 + 36);
                pixels[p] = (row%24 < 4 && x%160 < 115) ? 20 : shade;
                pixels[p+1] = (BYTE)(240 - shade);
                pixels[p+2] = (BYTE)(30 + (x/32 + row/32)%6*34);
            }
        }
    }
    RDPGFX_AVC444_BITMAP_STREAM streams = { 0 };
    RDPGFX_AVC420_BITMAP_STREAM* a = &streams.bitstream[0];
    RDPGFX_AVC420_BITMAP_STREAM* b = &streams.bitstream[1];
    RDPGFX_SURFACE_COMMAND cmd = {
        .surfaceId = 1, .format = PIXEL_FORMAT_BGRX32, .width = w, .height = h,
        .right = w, .bottom = h
    };
    INT32 encoded;
    if (use444) {
        cmd.codecId = RDPGFX_CODECID_AVC444v2;
        encoded = avc444_compress(encoder, pixels, PIXEL_FORMAT_RGBX32, w * 4U, w, h, 2,
            &rect, &streams.LC, &a->data, &a->length, &b->data, &b->length, &a->meta, &b->meta);
        streams.cbAvc420EncodedBitstream1 = 4U + a->meta.numRegionRects * 10U + a->length;
        cmd.extra = &streams;
    } else {
        cmd.codecId = RDPGFX_CODECID_AVC420;
        encoded = avc420_compress(encoder, pixels, PIXEL_FORMAT_RGBX32, w * 4U, w, h,
            &rect, &a->data, &a->length, &a->meta);
        cmd.extra = a;
    }
    RDPGFX_START_FRAME_PDU start = { .frameId = frame, .timestamp = frame * 40U };
    RDPGFX_END_FRAME_PDU end = { .frameId = frame };
    UINT rc = encoded == 1 ? gfx->SurfaceFrameCommand(gfx, &cmd, &start, &end) : ERROR_INTERNAL_ERROR;
    free_h264_metablock(&a->meta);
    free_h264_metablock(&b->meta);
    fprintf(stderr, "AVC frame %u codec=%u result=%u\n", frame, cmd.codecId, rc);
    return rc;
}

static UINT aura_ack(RdpgfxServerContext* gfx, const RDPGFX_FRAME_ACKNOWLEDGE_PDU* ack)
{
    if (getenv("AURA_COMPARE"))
        fprintf(stderr,"AURA_ACK %u %u depth=%u\n",ack->frameId,ack->totalFramesDecoded,ack->queueDepth);
    return CHANNEL_RC_OK;
}
static UINT aura_offer(RdpgfxServerContext* gfx, const RDPGFX_CACHE_IMPORT_OFFER_PDU* offer)
{
    if (offer->cacheEntriesCount != 1 || offer->cacheEntries[0].cacheKey != 123456) return ERROR_INVALID_DATA;
    fprintf(stderr,"AURA_IMPORT key=123456 count=1\n");
    RDPGFX_CACHE_IMPORT_REPLY_PDU reply = { .importedEntriesCount = 1, .cacheSlots = {5001} };
    UINT rc = gfx->CacheImportReply(gfx,&reply);
    if (rc != CHANNEL_RC_OK) return rc;
    // The second session's last AVC frame has a red right side. Paint a
    // green square on it using only the slot imported from session one.
    RDPGFX_POINT16 dest = { .x=752, .y=368 };
    RDPGFX_CACHE_TO_SURFACE_PDU copy = { .cacheSlot=5001, .surfaceId=1, .destPtsCount=1, .destPts=&dest };
    RDPGFX_START_FRAME_PDU begin = { .frameId=5, .timestamp=200 };
    RDPGFX_END_FRAME_PDU end = { .frameId=5 };
    rc = gfx->StartFrame(gfx,&begin);
    if (rc==CHANNEL_RC_OK) rc = gfx->CacheToSurface(gfx,&copy);
    if (rc==CHANNEL_RC_OK) rc = gfx->EndFrame(gfx,&end);
    return rc;
}
static UINT aura_caps(RdpgfxServerContext* gfx, const RDPGFX_CAPS_ADVERTISE_PDU* offered)
{
    // The comparison harness runs a fresh process per connection. Some clients
    // advertise twice. Do not send another sequence on the second notification.
    static BOOL played = FALSE;
    if (getenv("AURA_COMPARE") && played) return CHANNEL_RC_OK;
    RDPGFX_CAPSET *standard = NULL, *quality = NULL;
    for (UINT16 i = 0; i < offered->capsSetCount; ++i) {
        RDPGFX_CAPSET* cap = &offered->capsSets[i];
        if (cap->version == RDPGFX_CAPVERSION_81 && (cap->flags & RDPGFX_CAPS_FLAG_AVC420_ENABLED))
            standard = cap;
        if (cap->version >= RDPGFX_CAPVERSION_10 && cap->version <= RDPGFX_CAPVERSION_104 &&
            !(cap->flags & RDPGFX_CAPS_FLAG_AVC_DISABLED) && (!quality || cap->version > quality->version))
            quality = cap;
    }
    fprintf(stderr, "AURA_CAPS 420=%d 444=%d\n", standard != NULL, quality != NULL);
    POINTER_POSITION_UPDATE pos = { .xPos = 700, .yPos = 375 };
    if (!gfx->rdpcontext->update->pointer->PointerPosition(gfx->rdpcontext, &pos))
        return ERROR_INTERNAL_ERROR;
    // The compatibility case continues to use the Sample server's NSCodec updates.
    if (!standard && !quality) return CHANNEL_RC_OK;
    RDPGFX_CAPS_CONFIRM_PDU confirm = { .capsSet = quality ? quality : standard };
    BOOL bench = getenv("AURA_COMPARE") != NULL;
    if (bench) {
        played=TRUE;
        fprintf(stderr,"AURA_VERSION %x\n",confirm.capsSet->version);
    }
    UINT16 w = bench ? 1920 : 1024, h = bench ? 1080 : 768;
    MONITOR_DEF monitor = { .right=w-1, .bottom=h-1, .flags=MONITOR_PRIMARY };
    RDPGFX_RESET_GRAPHICS_PDU reset = {
        .width=w, .height=h, .monitorCount=1, .monitorDefArray=&monitor
    };
    RDPGFX_CREATE_SURFACE_PDU create = {
        .surfaceId=1, .width=w, .height=h, .pixelFormat=GFX_PIXEL_FORMAT_XRGB_8888
    };
    RDPGFX_MAP_SURFACE_TO_OUTPUT_PDU map = { .surfaceId=1 };
    if (gfx->CapsConfirm(gfx,&confirm) || gfx->ResetGraphics(gfx,&reset) ||
        gfx->CreateSurface(gfx,&create) || gfx->MapSurfaceToOutput(gfx,&map))
        return ERROR_INTERNAL_ERROR;
    H264_CONTEXT* encoder = h264_context_new(TRUE);
    BYTE* pixels = calloc((size_t)w * h, 4);
    UINT rc = ERROR_INTERNAL_ERROR;
    if (encoder && pixels && h264_context_reset(encoder,w,h)) {
        if (bench) {
            Sleep(1000);
            fprintf(stderr,"AURA_BEGIN\n");
        }
        for (UINT32 i = 1; i <= (bench ? 60 : 4); ++i) {
            if (bench && i>1 && !h264_context_reset(encoder,w,h)) {
                rc=ERROR_INTERNAL_ERROR;
                break;
            }
            rc = aura_send_frame(gfx,encoder,!bench && quality != NULL,i,pixels);
            if (rc) break;
            Sleep(bench ? 80 : 40);
        }
        if (bench) fprintf(stderr,"AURA_END\n");
        else if (getenv("AURA_CACHE_TEST") && !quality && rc == CHANNEL_RC_OK) {
            RDPGFX_SURFACE_TO_CACHE_PDU bitmap = { .surfaceId=1, .cacheKey=123456, .cacheSlot=5000,
                .rectSrc={0,0,32,32} };
            rc = gfx->SurfaceToCache(gfx,&bitmap);
        }
    }
    if (quality && getenv("AURA_CACHE_TEST") && rc==CHANNEL_RC_OK) {
        testPeerContext* ctx=(testPeerContext*)gfx->rdpcontext;
        DWORD size=0;
        LPSTR ptr=NULL;
        if (!WTSQuerySessionInformationA(ctx->vcm,WTS_CURRENT_SESSION,WTSSessionId,&ptr,&size))
            return ERROR_INTERNAL_ERROR;
        ctx->auraProbe=WTSVirtualChannelOpenEx(*(DWORD*)ptr,"AuraProbe1",WTS_CHANNEL_OPTION_DYNAMIC);
        WTSFreeMemory(ptr);
        if (!ctx->auraProbe) return ERROR_INTERNAL_ERROR;
    }
    free(pixels);
    h264_context_free(encoder);
    return rc;
}

static UINT aura_layout(DispServerContext* disp, const DISPLAY_CONTROL_MONITOR_LAYOUT_PDU* pdu)
{
    testPeerContext* ctx = (testPeerContext*)disp->rdpcontext;
    if (pdu->NumMonitors != 1 || !pdu->Monitors) return ERROR_INVALID_DATA;
    const DISPLAY_CONTROL_MONITOR_LAYOUT* m = pdu->Monitors;
    if (m->Width != 800 || m->Height != 600 || m->Flags != DISPLAY_CONTROL_MONITOR_PRIMARY)
        return ERROR_INVALID_DATA;
    fprintf(stderr,"AURA_LAYOUT %ux%u scale=%u\n",m->Width,m->Height,m->DesktopScaleFactor);
    if (!freerdp_settings_set_uint32(ctx->_p.settings,FreeRDP_DesktopWidth,m->Width) ||
        !freerdp_settings_set_uint32(ctx->_p.settings,FreeRDP_DesktopHeight,m->Height) ||
        !rfx_context_reset(ctx->rfx_context,m->Width,m->Height) ||
        !ctx->_p.update->DesktopResize(&ctx->_p)) return ERROR_INTERNAL_ERROR;
    ctx->activated = FALSE;
    return CHANNEL_RC_OK;
}

static BOOL aura_bitmap(freerdp_peer* peer)
{
    rdpSettings* cfg = peer->context->settings;
    UINT32 depth = freerdp_settings_get_uint32(cfg, FreeRDP_ColorDepth);
    fprintf(stderr,"AURA_CLASSIC depth=%u scale=%u flags=%x\n",depth,
            freerdp_settings_get_uint32(cfg, FreeRDP_DesktopScaleFactor),
            freerdp_settings_get_uint32(cfg, FreeRDP_PerformanceFlags));
    BYTE data[16*16*3];
    memset(data,0xff,sizeof(data));
    BITMAP_DATA rect = { .width=16, .height=16, .destRight=15, .destBottom=15,
        .bitsPerPixel=depth, .bitmapLength=16*16*(depth/8), .bitmapDataStream=data };
    BITMAP_UPDATE update = { .number=1, .rectangles=&rect };
    return peer->context->update->BitmapUpdate(peer->context, &update);
}

static BOOL aura_open_gfx(testPeerContext* ctx)
{
    DispServerContext* disp = disp_server_context_new(ctx->vcm);
    if (!disp) return FALSE;
    ctx->auraDisp = disp;
    disp->rdpcontext = &ctx->_p;
    disp->MaxNumMonitors = 1;
    disp->MaxMonitorAreaFactorA = disp->MaxMonitorAreaFactorB = 4096;
    disp->DispMonitorLayout = aura_layout;
    if (disp->Open(disp) != CHANNEL_RC_OK) return FALSE;
    RdpgfxServerContext* gfx = rdpgfx_server_context_new(ctx->vcm);
    if (!gfx) return FALSE;
    ctx->auraGfx = gfx;
    gfx->rdpcontext = &ctx->_p;
    gfx->CapsAdvertise = aura_caps;
    gfx->FrameAcknowledge = aura_ack;
    if (getenv("AURA_CACHE_TEST")) gfx->CacheImportOffer = aura_offer;
    return gfx->Open(gfx);
}
