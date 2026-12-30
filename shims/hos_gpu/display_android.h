#ifndef HOS_GPU_DISPLAY_ANDROID_H
#define HOS_GPU_DISPLAY_ANDROID_H

#include <stdint.h>

/*
 * Android surface for the vi null compositor: the same role display_x11.c has on a
 * desktop. The app hands over an ANativeWindow (from a SurfaceView) through JNI with
 * display_android_set_window; while one is attached, vi.c decodes each frame and
 * display_android_present copies it into the window (WINDOW_FORMAT_RGBA_8888,
 * buffers set to the frame's size; the view scales it to its bounds).
 */

/* hos_gpu is built with hidden visibility: the JNI library calls the setter through this. */
#define HOS_DISPLAY_ANDROID_API __attribute__((visibility("default")))

/** Attach a window (ANativeWindow*, owned by the caller) or detach with NULL. */
HOS_DISPLAY_ANDROID_API void display_android_set_window(void *window);

/** Whether a window is attached, so frames are worth decoding. */
HOS_DISPLAY_ANDROID_API int display_android_wanted(void);

/** Present one 8-bit RGB frame. Returns 0 if shown. */
HOS_DISPLAY_ANDROID_API int display_android_present(const uint8_t *rgb, uint32_t width, uint32_t height);

#endif /* HOS_GPU_DISPLAY_ANDROID_H */
