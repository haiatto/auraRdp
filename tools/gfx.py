"""Pinned FreeRDP 3.35.0. Expose compressed GFX bytes and the existing ACK callback."""
import sys
import tarfile
from pathlib import Path

root = Path(sys.argv[1])
with tarfile.open(sys.argv[2]) as archive:
    def patch(name, edits):
        p = root / name
        s = archive.extractfile("FreeRDP-3.35.0/" + name).read().decode()
        for before, after, count in edits:
            if s.count(before) != count:
                raise RuntimeError("Review GFX change: " + before)
            s = s.replace(before, after)
        if p.read_text() != s:
            p.write_text(s)

    patch("include/freerdp/client/rdpgfx.h", [
        ("pcRdpgfxDecodeResult DecodeResult;", """pcRdpgfxDecodeResult DecodeResult;
        /* Modified for Aura RDP: compressed channel payload length, zero on reset. */
#define AURA_GFX_METER 1
        void (*AuraMeter)(RdpgfxClientContext*, size_t);""", 1)])
    patch("channels/rdpgfx/client/rdpgfx_main.h", [
        ("UINT32 UnacknowledgedFrames;", "/* Aura RDP: ACK dispatch can cross threads. */\n\t_Atomic UINT32 UnacknowledgedFrames;", 1)])
    patch("channels/rdpgfx/client/rdpgfx_main.c", [
        ("int status = zgfx_decompress(gfx->zgfx,", """/* Modified for Aura RDP: meter before decompression. */
    if (gfx->context->AuraMeter)
        gfx->context->AuraMeter(gfx->context, Stream_GetRemainingLength(data));
    int status = zgfx_decompress(gfx->zgfx,""", 1),
        ("free(callback);\n\tgfx->capsConfirmed", """if (context && context->AuraMeter)
        context->AuraMeter(context, 0);
    free(callback);
    gfx->capsConfirmed""", 1),
        ("gfx->UnacknowledgedFrames = 0;\n\tgfx->TotalDecodedFrames = 0;\n\n\treturn rdpgfx_send_supported_caps(callback);",
         """if (gfx->context->AuraMeter)
        gfx->context->AuraMeter(gfx->context, 0);
    gfx->UnacknowledgedFrames = 0;
    gfx->TotalDecodedFrames = 0;
    return rdpgfx_send_supported_caps(callback);""", 1),
        ("if ((error = rdpgfx_send_frame_acknowledge_pdu(context, &ack)))",
         "if ((error = context->FrameAcknowledge(context, &ack)))", 2)])
