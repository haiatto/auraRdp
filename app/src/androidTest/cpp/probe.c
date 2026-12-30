// Only linked into the instrumentation APK. The host build validates the test patterns.
#include <freerdp/codec/h264.h>
#include <freerdp/codec/color.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include "fixture.h"

static long long micros(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC,&ts);
    return (long long)ts.tv_sec * 1000000 + ts.tv_nsec / 1000;
}

static void probe(char* report, size_t size) {
    const RECTANGLE_16 rect = { 0, 0, 1920, 1080 };
    H264_CONTEXT* decoder = h264_context_new(FALSE);
    BYTE* rgb = calloc(1920U * 1080U,4);
    if (!rgb || !decoder || !h264_context_reset(decoder,1920,1080)) {
        snprintf(report,size,"FAIL decoder initialization");
        goto done;
    }
    long long us = 0;
    const char* backend = "unknown";
    for (int i = 0; i < 8; ++i) {
        memset(rgb,0,1920U*1080U*4);
        long long start = micros();
        int rc = avc420_decompress(decoder,frames[i],sizes[i],rgb,PIXEL_FORMAT_RGBX32,
                                   1920*4,1920,1080,&rect,1);
        us += micros() - start;
        FREERDP_DECODE_RESULT output = {0};
        if (rc < 0 || !h264_context_get_last_decode(decoder,&output) ||
                output.status != FREERDP_DECODE_PICTURE) {
            snprintf(report,size,"FAIL no picture for frame %d rc=%d status=%d",i+1,rc,(int)output.status);
            goto done;
        }
        if (output.backend) backend = output.backend;
        for (int y = 16; y < 1080; y += 260) {
            for (int x = 160; x < 1920; x += 192) {
                BYTE* c = rgb + 4*(y*1920+x);
                int red = x < 256 + i * 192;
                if (c[red ? 0 : 1] < 150 || c[red ? 1 : 0] > 100 || c[2] > 100) {
                    snprintf(report,size,"FAIL %s frame %d (%d,%d) RGB %u,%u,%u",
                             backend,i+1,x,y,c[0],c[1],c[2]);
                    goto done;
                }
            }
        }
    }
    snprintf(report,size,"PASS %s AVC420 1920x1080 8/8 frames, mean %lld us",backend,us/8);
done:
    free(rgb);
    h264_context_free(decoder);
}

#ifdef __ANDROID__
#include <jni.h>
JNIEXPORT jstring JNICALL Java_dev_aurardp_DecoderProbe_decode(JNIEnv* env, jclass cls) {
    char report[256];
    probe(report,sizeof(report));
    return (*env)->NewStringUTF(env,report);
}
#else
int main(void) {
    char report[256];
    probe(report,sizeof(report));
    puts(report);
    return strncmp(report,"PASS ",5) == 0 ? 0 : 1;
}
#endif
