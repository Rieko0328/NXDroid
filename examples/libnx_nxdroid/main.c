// SPDX-License-Identifier: MIT
/*
 * libnx_nxdroid: the NXDroid touch demo. Draws with libnx's console (a vi frame
 * -> the app's SurfaceView) and reads player 1 from the hid shared memory that
 * the Android UI feeds through hos_pad_external_set: drag on the picture = left
 * stick, the A/B/X/Y/Plus buttons below it = the pad's buttons. Plus leaves the
 * loop.
 *
 * Build: scripts/build_libnx.sh nxdroid
 */
#include <stdio.h>
#include <string.h>
#include <switch.h>

int main(int argc, char **argv) {
    (void)argc;
    (void)argv;
    consoleInit(NULL);
    padConfigureInput(1, HidNpadStyleSet_NpadStandard);
    PadState pad;
    padInitializeDefault(&pad);

    printf("NXDroid touch demo (libnx)\n\n");
    printf("Drag on the picture: left stick.\n");
    printf("Buttons below the picture: A B X Y Plus.\n");
    printf("Plus leaves the loop.\n\n");
    consoleUpdate(NULL);

    u64 lastDown = 0;
    int lastLx = 0, lastLy = 0;
    int frames = 0;
    for (;;) {
        padUpdate(&pad);
        u64 down = padGetButtonsDown(&pad);
        HidAnalogStickState s = padGetStickPos(&pad, 0);
        if (down != lastDown || s.x != lastLx || s.y != lastLy) {
            lastDown = down;
            lastLx = s.x;
            lastLy = s.y;
            printf("down=%#llx  stick=(%d,%d)  frame %d\n", (unsigned long long)down, s.x, s.y,
                   frames);
            consoleUpdate(NULL);
        }
        frames++;
        if (down & HidNpadButton_Plus) {
            printf("\nPlus pressed -> leaving loop\n");
            consoleUpdate(NULL);
            break;
        }
        svcSleepThread(16666666);
    }
    consoleExit(NULL);
    return 0;
}
