// Test-only linker wrapper for the bridge's pre-connect decoder probe.
// FreeRDP's internal decoder and the RDP transport run unmodified.
#include <freerdp/config.h>
#include <freerdp/codec/h264.h>
#include <stdlib.h>
#include <string.h>

extern BOOL __real_h264_context_reset(H264_CONTEXT*, UINT32, UINT32);

BOOL __wrap_h264_context_reset(H264_CONTEXT* context, UINT32 width, UINT32 height)
{
    const char* requested = getenv("AURARDP_AVC_DECODER");
    if (requested && !strcmp(requested, "test-init-failure")) return FALSE;
    return __real_h264_context_reset(context, width, height);
}
