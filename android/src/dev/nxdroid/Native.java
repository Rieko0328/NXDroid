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

    /**
     * Publish player 1's pad state to libhos_input (hid shared memory): Switch button bit mask
     * (A=1<<0, B=1<<1, X=1<<2, Y=1<<3, Plus=1<<10) and the left stick (-32767..32767).
     */
    static native void padSet(long buttons, int lx, int ly);
}
