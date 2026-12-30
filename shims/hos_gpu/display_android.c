// SPDX-License-Identifier: MIT
//
// Android surface for the vi null compositor (the counterpart of display_x11.c).
// vi.c hands us the deswizzled 8-bit RGB frame; we write it into the ANativeWindow
// the app's SurfaceView gave us. One producer (the guest thread inside the trap
// handler), one window; the lock keeps attach/detach and present apart.

#include <android/native_window.h>
#include <pthread.h>
#include <stddef.h>

#include "common/hos_log.h"
#include "display_android.h"

#define MOD "vi"

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static ANativeWindow *g_window;
static unsigned g_presented;

void display_android_set_window(void *window) {
    pthread_mutex_lock(&g_lock);
    ANativeWindow *old = g_window;
    g_window = (ANativeWindow *)window;
    if (g_window) ANativeWindow_acquire(g_window);
    pthread_mutex_unlock(&g_lock);
    if (old) ANativeWindow_release(old);
    if (window) {
        ANativeWindow *w = (ANativeWindow *)window;
        HOS_LOGI(MOD, "android display: window attached (%dx%d, format %d)", ANativeWindow_getWidth(w),
                 ANativeWindow_getHeight(w), ANativeWindow_getFormat(w));
    } else {
        HOS_LOGI(MOD, "android display: window detached");
    }
}

int display_android_wanted(void) {
    return __atomic_load_n(&g_window, __ATOMIC_RELAXED) != NULL;
}

int display_android_present(const uint8_t *rgb, uint32_t width, uint32_t height) {
    pthread_mutex_lock(&g_lock);
    ANativeWindow *win = g_window;
    if (win) ANativeWindow_acquire(win);
    pthread_mutex_unlock(&g_lock);
    if (!win) return -1;

    int rc = -1;
    if (ANativeWindow_setBuffersGeometry(win, (int32_t)width, (int32_t)height,
                                         WINDOW_FORMAT_RGBA_8888) != 0) {
        HOS_LOGW(MOD, "android display: setBuffersGeometry %ux%u failed", width, height);
        goto out;
    }
    ANativeWindow_Buffer buf;
    if (ANativeWindow_lock(win, &buf, NULL) != 0) {
        HOS_LOGW(MOD, "android display: lock failed");
        goto out;
    }
    uint32_t cw = buf.width > 0 && (uint32_t)buf.width < width ? (uint32_t)buf.width : width;
    uint32_t ch = buf.height > 0 && (uint32_t)buf.height < height ? (uint32_t)buf.height : height;
    uint8_t *base = (uint8_t *)buf.bits;
    size_t stride = (size_t)buf.stride * 4;
    for (uint32_t y = 0; y < ch; ++y) {
        const uint8_t *s = rgb + (size_t)y * width * 3;
        uint32_t *d = (uint32_t *)(base + y * stride);
        for (uint32_t x = 0; x < cw; ++x) {
            uint32_t r = s[x * 3], g = s[x * 3 + 1], b = s[x * 3 + 2];
            /* RGBA_8888 in memory: R G B A (little-endian word = A << 24 | B << 16 | G << 8 | R). */
            d[x] = r | (g << 8) | (b << 16) | (0xFFu << 24);
        }
    }
    if (ANativeWindow_unlockAndPost(win) != 0) {
        HOS_LOGW(MOD, "android display: unlockAndPost failed");
        goto out;
    }
    if (g_presented++ == 0) {
        HOS_LOGI(MOD, "android display: first frame %ux%u presented (buffer %dx%d stride %d)", width,
                 height, buf.width, buf.height, buf.stride);
    }
    rc = 0;
out:
    ANativeWindow_release(win);
    return rc;
}
