// Generate a test-only AVC420 stream with a moving color boundary.
#include <freerdp/codec/h264.h>
#include <freerdp/codec/color.h>
#include <stdio.h>
#include <stdlib.h>

int main(void) {
    const RECTANGLE_16 rect = { 0, 0, 1920, 1080 };
    H264_CONTEXT* encoder = h264_context_new(TRUE);
    BYTE* rgb = calloc(1920U * 1080U, 4);
    if (!rgb || !encoder || !h264_context_reset(encoder,1920,1080)) return 1;
    printf("static const unsigned char* const frames[] = {\n");
    UINT32 sizes[8] = {0};
    for (int i = 0; i < 8; ++i) {
        for (int y = 0; y < 1080; ++y) {
            for (int x = 0; x < 1920; ++x) {
                int p = 4 * (1920 * y + x);
                int red = x < 256 + i * 192;
                rgb[p] = red ? 224 : 24;
                rgb[p+1] = red ? 24 : 224;
                rgb[p+2] = 24;
                rgb[p+3] = 255;
            }
        }
        BYTE* payload = NULL;
        RDPGFX_H264_METABLOCK meta = {0};
        int result = avc420_compress(encoder,rgb,PIXEL_FORMAT_RGBX32,1920*4,1920,1080,
                                     &rect,&payload,&sizes[i],&meta);
        if (result != 1 || !sizes[i]) return 2;
        printf("(const unsigned char[]){");
        for (UINT32 n = 0; n < sizes[i]; ++n) {
            if (!(n % 32)) putchar('\n');
            printf("%u,",payload[n]);
        }
        printf("},\n");
        free_h264_metablock(&meta);
    }
    printf("};\nstatic const unsigned sizes[] = {");
    for (int i = 0; i < 8; ++i) printf("%u,",sizes[i]);
    printf("};\n");
    h264_context_free(encoder);
    free(rgb);
    return ferror(stdout) ? 3 : 0;
}
