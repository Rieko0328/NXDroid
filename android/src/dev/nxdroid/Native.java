// SPDX-License-Identifier: MIT
package dev.nxdroid;

import android.view.Surface;

/** The native half of NXDroid: libnxdroid.so is the switch2pc loader as a JNI library. */
final class Native {
    static {
        System.loadLibrary("nxdroid");
    }

    private Native() {
    }

    /**
     * Run one Horizon module (argv as hosrun takes it) on this Java thread. stdout/stderr go to
     * logPath. Returns when the guest exits (svcExitProcess / applet Exit unwind through
     * hos_exit_hook).
     */
    static native int run(String logPath, String[] argv);

    /**
     * Give libhos_gpu the SurfaceView's Surface (ANativeWindow) so vi presents frames into it;
     * null detaches. Called from the SurfaceHolder callbacks.
     */
    static native void setSurface(Surface surface);
}
