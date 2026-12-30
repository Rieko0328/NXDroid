// SPDX-License-Identifier: MIT
//
// NXDroid's JNI entry: run the switch2pc loader (hosrun's main, renamed nxdroid_main) inside
// the Android app process.
//
// - stdout/stderr are pointed at a log file the Activity polls and shows; unbuffered so it is live.
// - svcExitProcess reaches libhos_cpu's hos_exit_hook, which returns here with siglongjmp
//   instead of calling exit(0) and taking the whole app process down.
// - the Java side calls this on its own thread and reopens the app to run again.

#include <jni.h>
#include <setjmp.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <fcntl.h>

#include "hos_cpu.h"
#include "hos_ipc.h"
#include <android/native_window_jni.h>

#include "display_android.h"

extern int nxdroid_main(int argc, char **argv);  /* src/loader/main.c, compiled -Dmain=nxdroid_main */

static sigjmp_buf g_exit_jmp;
static volatile sig_atomic_t g_exit_armed;
static volatile int g_exit_status;

static void nxdroid_exit_hook(int status) {
    g_exit_status = status;
    if (g_exit_armed) siglongjmp(g_exit_jmp, 1);
    _exit(status);
}

JNIEXPORT jint JNICALL Java_dev_nxdroid_Native_run(JNIEnv *env, jclass cls, jstring jlog,
                                                  jobjectArray jargs) {
    (void)cls;
    if (!jlog || !jargs) return -1;
    const char *log_path = (*env)->GetStringUTFChars(env, jlog, NULL);
    if (!log_path) return -1;
    int log_fd = open(log_path, O_WRONLY | O_CREAT | O_TRUNC | O_CLOEXEC, 0600);
    if (log_fd >= 0) {
        if (dup2(log_fd, STDOUT_FILENO) < 0 || dup2(log_fd, STDERR_FILENO) < 0) {
            /* the log will be empty; the run still goes ahead */
        }
        if (log_fd > STDERR_FILENO) close(log_fd);
    }
    (*env)->ReleaseStringUTFChars(env, jlog, log_path);
    setvbuf(stdout, NULL, _IONBF, 0);
    setvbuf(stderr, NULL, _IONBF, 0);

    jsize argc = (*env)->GetArrayLength(env, jargs);
    char **argv = (char **)calloc((size_t)argc + 1, sizeof(char *));
    if (!argv) return -1;
    jint n = 0;
    for (jsize i = 0; i < argc; ++i) {
        jstring js = (jstring)(*env)->GetObjectArrayElement(env, jargs, i);
        const char *s = js ? (*env)->GetStringUTFChars(env, js, NULL) : NULL;
        if (s) {
            argv[n] = strdup(s);
            if (argv[n]) ++n;
            (*env)->ReleaseStringUTFChars(env, js, s);
        }
        if (js) (*env)->DeleteLocalRef(env, js);
    }
    argv[n] = NULL;

    setenv("HOS_AUDIO", "auto", 0); /* unset only: AAudio on Android; the CLI can override */
    hos_exit_hook = nxdroid_exit_hook;
    g_exit_armed = 1;
    jint result;
    if (sigsetjmp(g_exit_jmp, 1) == 0) {
        result = nxdroid_main((int)n, argv);
    } else {
        result = g_exit_status;
    }
    g_exit_armed = 0;
    hos_exit_hook = NULL;
    fflush(stdout);
    fflush(stderr);
    for (jint i = 0; i < n; ++i) free(argv[i]);
    free(argv);
    return result;
}


/* Called from the Activity's SurfaceHolder callbacks: hand the SurfaceView's Surface to
 * libhos_gpu (display_android.c) where vi presents every frame, or detach with null. */
JNIEXPORT void JNICALL Java_dev_nxdroid_Native_setSurface(JNIEnv *env, jclass cls, jobject surface) {
    (void)cls;
    ANativeWindow *win = surface ? ANativeWindow_fromSurface(env, surface) : NULL;
    display_android_set_window(win);
    if (win) ANativeWindow_release(win);
}


/* Touch and the on-screen buttons reach the Horizon pad path: libhos_cpu publishes the
 * external pad state, and libhos_input's writer thread copies it into the hid shared memory
 * every frame (the same API the X11 window uses for its keyboard). */
JNIEXPORT void JNICALL Java_dev_nxdroid_Native_padSet(JNIEnv *env, jclass cls, jlong buttons,
                                                     jint lx, jint ly) {
    (void)env;
    (void)cls;
    hos_pad_external_set((uint64_t)buttons, (int32_t)lx, (int32_t)ly, 0, 0);
}


/* Keyboard and mouse: the Android UI feeds the external state in libhos_cpu; the hid writer
 * thread in libhos_input publishes it to the keyboard / mouse LIFOs of the hid shared memory,
 * which SDL's switch keyboard and mouse drivers poll (hidGetKeyboardStates / hidGetMouseStates). */
JNIEXPORT void JNICALL Java_dev_nxdroid_Native_keyEvent(JNIEnv *env, jclass cls, jint code,
                                                       jboolean down) {
    (void)env;
    (void)cls;
    hos_keyboard_external_key((uint32_t)code, down ? 1 : 0);
}

JNIEXPORT void JNICALL Java_dev_nxdroid_Native_mouseMove(JNIEnv *env, jclass cls, jint dx, jint dy) {
    (void)env;
    (void)cls;
    hos_mouse_external_move((int32_t)dx, (int32_t)dy);
}

JNIEXPORT void JNICALL Java_dev_nxdroid_Native_mouseButton(JNIEnv *env, jclass cls, jint mask,
                                                          jboolean down) {
    (void)env;
    (void)cls;
    hos_mouse_external_button((uint32_t)mask, down ? 1 : 0);
}
