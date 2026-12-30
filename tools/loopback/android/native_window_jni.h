#pragma once
// Linux-only stand-in for Android's Surface. Exercise the real JNI bridge and row copies.
#include <stdlib.h>
#include <stdio.h>
#include <stdint.h>
enum { WINDOW_FORMAT_RGBX_8888 = 2 };
typedef struct { int left, top, right, bottom; } ARect;
typedef struct { int width,height,stride,format; void* bits; } ANativeWindow_Buffer;
typedef ANativeWindow_Buffer ANativeWindow;
static ANativeWindow* ANativeWindow_fromSurface(JNIEnv* env, jobject surface) {
    return calloc(1, sizeof(ANativeWindow));
}
static void ANativeWindow_release(ANativeWindow* w) { free(w->bits); free(w); }
static int ANativeWindow_setBuffersGeometry(ANativeWindow* w,int width,int height,int fmt) {
    free(w->bits);
    *w=(ANativeWindow){width,height,width+8,fmt,calloc((width+8)*height,4)};
    return w->bits ? 0 : -1;
}
static int ANativeWindow_lock(ANativeWindow* w, ANativeWindow_Buffer* b, ARect* rect) {
    *b=*w;
    return 0;
}
static int ANativeWindow_unlockAndPost(ANativeWindow* w) {
    const uint32_t* data=w->bits;
    for (int y=0;y<w->height;y++) {
        if (data[y*w->stride + w->width] != 0) abort();
    }
    if (data[0] & 0xffffff) fprintf(stderr, "FRAME_RGB_OK %d x %d\n", w->width, w->height);
    if (w->width == 1024 && w->height == 768) {
        const uint8_t* l = (const uint8_t*)&data[384 * w->stride + 256];
        const uint8_t* r = (const uint8_t*)&data[384 * w->stride + 768];
        const uint8_t* outer = (const uint8_t*)&data[384 * w->stride + 800];
        if (l[1]>155 && r[1]>155 && r[0]<85 && r[2]<85 && outer[0]>155 && outer[1]<85)
            fprintf(stderr,"CACHE_PIXELS_OK\n");
        if (l[0]>155 && l[1]<85 && l[2]<85 && r[1]>155 && r[0]<85 && r[2]<85)
            fprintf(stderr,"PATTERN red-green\n");
        if (r[0]>155 && r[1]<85 && r[2]<85 && l[1]>155 && l[0]<85 && l[2]<85)
            fprintf(stderr,"PATTERN green-red\n");
    }
    return 0;
}
