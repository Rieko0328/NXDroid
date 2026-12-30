// SPDX-License-Identifier: MIT
/*
 * libnx_nxdroid: the NXDroid demo. Draws with libnx's console (a vi frame -> the
 * app's SurfaceView), plays one second of a 440 Hz tone through audout (libhos_audio
 * -> AAudio on Android), and reads player 1 from the hid shared memory that the
 * Android UI feeds through hos_pad_external_set: drag on the picture = left stick,
 * the A/B/X/Y/Plus buttons below it = the pad's buttons. Plus leaves the loop.
 *
 * Build: scripts/build_libnx.sh nxdroid
 */
#include <malloc.h>
#include <math.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <switch.h>

#define SAMPLE_RATE 48000
#define CHANNELS    2
#define SECONDS     1

static void play_tone(void) {
    Result rc = audoutInitialize();
    printf("audoutInitialize rc=%#x rate=%u channels=%u\n", rc, audoutGetSampleRate(),
           audoutGetChannelCount());
    if (R_FAILED(rc)) {
        return;
    }
    size_t samples = SAMPLE_RATE * SECONDS;
    size_t size = (samples * CHANNELS * sizeof(int16_t) + 0xFFF) & ~(size_t)0xFFF;
    int16_t *pcm = memalign(0x1000, size);
    if (!pcm) {
        audoutExit();
        return;
    }
    for (size_t i = 0; i < samples; i++) {
        int16_t v = (int16_t)(sin(2.0 * M_PI * 440.0 * (double)i / SAMPLE_RATE) * 8000.0);
        pcm[i * 2] = v;
        pcm[i * 2 + 1] = v;
    }
    AudioOutBuffer buffer = {
        .next = NULL,
        .buffer = pcm,
        .buffer_size = size,
        .data_size = samples * CHANNELS * sizeof(int16_t),
        .data_offset = 0,
    };
    rc = audoutStartAudioOut();
    printf("audoutStartAudioOut rc=%#x\n", rc);
    rc = audoutAppendAudioOutBuffer(&buffer);
    printf("audoutAppendAudioOutBuffer rc=%#x\n", rc);
    AudioOutBuffer *released = NULL;
    u32 count = 0;
    rc = audoutWaitPlayFinish(&released, &count, 2000000000ull);
    printf("audio released %u buffers rc=%#x (same buffer: %d)\n", count, rc, released == &buffer);
    u64 played = 0;
    audoutGetAudioOutPlayedSampleCount(&played);
    printf("played samples %llu\n", (unsigned long long)played);
    audoutStopAudioOut();
    audoutExit();
    free(pcm);
}

int main(int argc, char **argv) {
    (void)argc;
    (void)argv;
    consoleInit(NULL);
    printf("NXDroid audio + touch demo (libnx)\n\n");
    play_tone();
    printf("\n");

    padConfigureInput(1, HidNpadStyleSet_NpadStandard);
    PadState pad;
    padInitializeDefault(&pad);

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
