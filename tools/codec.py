"""Small, idempotent patch against the pinned FreeRDP MediaCodec backend."""
from pathlib import Path
import sys
import tarfile

source = Path(sys.argv[1])
with tarfile.open(sys.argv[2]) as archive:
    text = archive.extractfile("FreeRDP-3.35.0/libfreerdp/codec/h264_mediacodec.c").read().decode()


def change(before, after):
    global text
    if text.count(before) != 1:
        raise RuntimeError("Review FreeRDP MediaCodec patch: " + before)
    text = text.replace(before, after)


change("BOOL decoderStarted;", "BOOL decoderStarted;\n\tconst char* auraBackend;")
change("static BOOL mediacodec_init(H264_CONTEXT* h264)", """
/* Modified for Aura RDP: retry failed decoder initialization with a fresh context.
 * Each attempt runs the upstream cleanup path, including configure/start failures. */
static BOOL aura_try_codec(H264_CONTEXT* h264, const char* name, const char* backend)""")
change("sys->decoder = AMediaCodec_createDecoderByType(CODEC_NAME);", """
    sys->auraBackend = backend;
    sys->decoder = name ? AMediaCodec_createCodecByName(name)
                        : AMediaCodec_createDecoderByType(CODEC_NAME);""")
# On reset the stream dimensions are already known. The upstream 320x240 probe
# is too small for large input buffers on codecs that cannot adapt in place.
change("/* Updated when given height and width for the first time */\n"
       "\tsys->width = sys->outputWidth = MEDIACODEC_MINIMUM_WIDTH;\n"
       "\tsys->height = sys->outputHeight = MEDIACODEC_MINIMUM_HEIGHT;", """
    sys->width = sys->outputWidth = MEDIACODEC_MINIMUM_WIDTH;
    sys->height = sys->outputHeight = MEDIACODEC_MINIMUM_HEIGHT;
    if (!h264->Compressor && h264->width >= (UINT32)MEDIACODEC_MINIMUM_WIDTH &&
        h264->height >= (UINT32)MEDIACODEC_MINIMUM_HEIGHT &&
        h264->width <= (UINT32)MEDIACODEC_MAXIMUM_DIMENSION &&
        h264->height <= (UINT32)MEDIACODEC_MAXIMUM_DIMENSION) {
        sys->width = sys->outputWidth = (int32_t)h264->width;
        sys->height = sys->outputHeight = (int32_t)h264->height;
    }""")
change("if (!mediacodec_publish(h264, sys, outputBuffer, lumaSize, chromaSize))", """
                h264->lastDecode.backend = sys->auraBackend;
                if (!mediacodec_publish(h264, sys, outputBuffer, lumaSize, chromaSize))""")
subsystem = "const H264_CONTEXT_SUBSYSTEM g_Subsystem_mediacodec ="
change(subsystem, """
static BOOL mediacodec_init(H264_CONTEXT* h264)
{
    if (!h264->Compressor) {
        const char* hw = getenv("AURARDP_AVC_DECODER");
        const char* sw = getenv("AURARDP_AVC_SOFTWARE");
        if (hw && *hw && aura_try_codec(h264, hw, "MediaCodec/HW")) return TRUE;
        if (sw && *sw && aura_try_codec(h264, sw, "MediaCodec/SW")) return TRUE;
    }
    return aura_try_codec(h264, nullptr, "MediaCodec");
}

""" + subsystem)
if text != source.read_text():
    source.write_text(text)

# FreeRDP 3.35's software GDI uses a separate H.264 context per RDPGFX surface.
# Its generic connection and GFX codec pools also eagerly allocate unused decoders.
# Leave those slots empty on this MediaCodec-only build, preserving per-surface decode
# and freerdp_codec_supported()'s independent capability probe.
pool = source.parents[1] / "core" / "codecs.c"
text = pool.read_text()
before = "#ifdef WITH_GFX_H264\n\tif ((flags & (FREERDP_CODEC_AVC420 | FREERDP_CODEC_AVC444)))"
after = """/* Modified for Aura RDP: reserve MediaCodec instances for actual GFX surfaces. */
#if defined(WITH_GFX_H264) && !defined(WITH_MEDIACODEC)
\tif ((flags & (FREERDP_CODEC_AVC420 | FREERDP_CODEC_AVC444)))"""
if after not in text:
    if text.count(before) != 1:
        raise RuntimeError("Review FreeRDP H.264 pool allocation")
    pool.write_text(text.replace(before, after))
