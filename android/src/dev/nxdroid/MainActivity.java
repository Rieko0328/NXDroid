// SPDX-License-Identifier: MIT
package dev.nxdroid;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;

/**
 * NXDroid 0.11: title, status, a picker of bundled homebrew, the 16:9/4:3 SurfaceView (the guest's
 * frames go there through libhos_gpu's display_android.c), the pad buttons, and the live log.
 *
 * The app launches no guest by itself: pick one of the six demos and the matching module runs on
 * a JNI thread (one run per process; reopen the app to pick another). Dragging on the picture is
 * the left stick and A/B/X/Y/Plus publish the pad through Native.padSet().
 */
public final class MainActivity extends Activity {
    /** One run per process: hos_cpu's static state is initialized once. */
    private static boolean sStarted = false;

    private static final String[] DEMO_LABELS = {
            "触摸 demo", "deko3d 三角形", "SDL test", "OpenTyrian", "libnx console", "libnx hello"
    };
    private static final String[] DEMO_DONE = {
            "NXDroid 触摸 demo 已退出",
            "deko3d 三角形已绘制 3 帧",
            "sdl_test 跑完 240 帧（画面/音频/SDL 手柄）",
            "OpenTyrian 已退出",
            "libnx_console 已绘制 3 帧",
            "libnx_hello 全部通过"
    };
    /** Frame aspect per demo: console/deko3d 1280x720 = 16:9, SDL/Tyrian 640x480 = 4:3. */
    private static final float[] DEMO_ASPECT = {16f / 9f, 16f / 9f, 4f / 3f, 16f / 10f, 16f / 9f, 16f / 9f};
    /** Guest frame size per demo (pixels): the touch-to-mouse mapping scales into it. */
    private static final int[] DEMO_FRAME_W = {1280, 1280, 640, 640, 1280, 1280};
    private static final int[] DEMO_FRAME_H = {720, 720, 480, 400, 720, 720};

    private TextView statusView;
    private TextView logView;
    private ScrollView scroll;
    private SurfaceView surfaceView;
    private File logFile;
    private final StringBuilder shown = new StringBuilder();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long offset = 0;
    private volatile boolean running = false;
    private boolean startedHere = false;
    private long buttonsDown = 0;
    private int stickX = 0, stickY = 0;
    private int currentDemo = 0;
    private int mouseX = 0, mouseY = 0;
    private boolean mouseDownSent = false;
    /** Left button press, delayed a little: SDL's switch mouse driver sends the button event before
     * it applies the motion of the same poll, so the cursor has to have moved first for the click
     * to carry the new position. */
    private final Runnable mouseDownTask = new Runnable() {
        @Override
        public void run() {
            Native.mouseButton(1, true);
            mouseDownSent = true;
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0E1114"));

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        titleRow.setPadding(28, 30, 20, 4);
        TextView title = new TextView(this);
        title.setText("NXDroid 0.15 · Horizon OS 用户态运行时");
        title.setTextColor(Color.parseColor("#7FD6A0"));
        title.setTextSize(14);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        TextView restart = new TextView(this);
        restart.setText("↻ 重开");
        restart.setTextColor(Color.parseColor("#D8E6DE"));
        restart.setTextSize(13);
        restart.setGravity(Gravity.CENTER);
        restart.setBackgroundColor(Color.parseColor("#1D2C30"));
        restart.setPadding(24, 14, 24, 14);
        restart.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                restartApp();
            }
        });
        titleRow.addView(restart, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        root.addView(titleRow);

        statusView = new TextView(this);
        statusView.setText("准备中…");
        statusView.setTextColor(Color.parseColor("#C8CDD3"));
        statusView.setTextSize(12);
        statusView.setPadding(28, 0, 28, 8);
        root.addView(statusView);

        addPicker(root);

        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = Math.round(sw / DEMO_ASPECT[0]);
        surfaceView = new SurfaceView(this);
        root.addView(surfaceView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, sh));
        surfaceView.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                int action = e.getActionMasked();
                float w = v.getWidth(), h = v.getHeight();
                if ((action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE)
                        && w > 0 && h > 0) {
                    float nx = e.getX() / w * 2f - 1f;
                    float ny = 1f - e.getY() / h * 2f;
                    stickX = Math.max(-32767, Math.min(32767, Math.round(nx * 32767f)));
                    stickY = Math.max(-32767, Math.min(32767, Math.round(ny * 32767f)));
                    // touch -> virtual mouse: move the hid mouse by the frame-space delta
                    int fw = DEMO_FRAME_W[currentDemo], fh = DEMO_FRAME_H[currentDemo];
                    int tx = Math.round(e.getX() / w * fw);
                    int ty = Math.round(e.getY() / h * fh);
                    int mdx = (tx - mouseX) / 2, mdy = (ty - mouseY) / 2;
                    if (mdx != 0 || mdy != 0) {
                        Native.mouseMove(mdx, mdy);
                        mouseX += mdx * 2;
                        mouseY += mdy * 2;
                    }
                    if (action == MotionEvent.ACTION_DOWN) {
                        ui.removeCallbacks(mouseDownTask);
                        ui.postDelayed(mouseDownTask, 35);
                    }
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    stickX = 0;
                    stickY = 0;
                    ui.removeCallbacks(mouseDownTask);
                    if (mouseDownSent) {
                        Native.mouseButton(1, false);
                        mouseDownSent = false;
                    }
                } else {
                    return true;
                }
                pushPad();
                return true;
            }
        });
        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                Native.setSurface(holder.getSurface());
                pushPad();
                // Make the hid mouse source active from the start: SDL's switch mouse driver reads
                // an uninitialised HidMouseState when the mouse LIFO is empty.
                Native.mouseMove(0, 0);
                if (!sStarted) {
                    statusView.setText("点上面的按钮选择一个 homebrew 运行…");
                }
            }

            @Override
            public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
            }

            @Override
            public void surfaceDestroyed(SurfaceHolder holder) {
                Native.setSurface(null);
            }
        });

        addPadButtons(root);

        scroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(10);
        logView.setTextColor(Color.parseColor("#E6E8EB"));
        logView.setPadding(28, 8, 28, 24);
        scroll.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(scroll, lp);
        setContentView(root);

        logFile = new File(getFilesDir(), "run.log");
        try {
            copyAsset("hello.nso");
            copyAsset("kernel_test.nso");
            copyAsset("libnx_hello.nso");
            copyAsset("libnx_console.nso");
            copyAsset("nxdroid.nso");
            copyAsset("romfs.bin");
            copyAsset("deko3d_triangle.nso");
            copyAsset("deko_romfs/shaders/triangle_vsh.dksh");
            copyAsset("deko_romfs/shaders/color_fsh.dksh");
            copyAsset("sdl_test.nso");
            copyAsset("tyrian.nso");
            copyAssetTree("tyrian_romfs/data");
            new File(getFilesDir(), "sdmc").mkdirs();
        } catch (IOException e) {
            statusView.setText("资源复制失败: " + e);
            return;
        }
    }

    /** Start over in a fresh process: the picker is usable again and hos_cpu's state is reset. */
    private void restartApp() {
        Intent i = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK
                    | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
        }
        finish();
        android.os.Process.killProcess(android.os.Process.myPid());
    }

    /** Two rows of three demo buttons: pick what to run. */
    private void addPicker(LinearLayout root) {
        for (int row = 0; row < 2; row++) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setPadding(16, 3, 16, 3);
            for (int col = 0; col < 3; col++) {
                final int index = row * 3 + col;
                TextView b = new TextView(this);
                b.setText(DEMO_LABELS[index]);
                b.setTextSize(12);
                b.setTextColor(Color.parseColor("#D8E6DE"));
                b.setGravity(Gravity.CENTER);
                b.setBackgroundColor(Color.parseColor("#1D2C30"));
                b.setPadding(0, 16, 0, 16);
                b.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (sStarted) {
                            statusView.setText("本次进程已运行过；重新打开 App 可再选一个 demo。");
                            return;
                        }
                        sStarted = true;
                        startedHere = true;
                        startRun(index);
                    }
                });
                LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                        LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                bp.setMargins(4, 0, 4, 0);
                r.addView(b, bp);
            }
            root.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    /**
     * A B X Y ▲ ▼ Plus. Bits of the Switch pad button mask (A=0, B=1, X=2, Y=3, Up=13, Down=15, Plus=10)
     * and the keyboard keys the same buttons type (HID usage): A=Return, B=Escape, X=Left, Y=Right,
     * ▲=Up, ▼=Down, Plus=Space.
     */
    private void addPadButtons(LinearLayout root) {
        String[] names = {"A", "B", "X", "Y", "▲", "▼", "Plus"};
        long[] bits = {1L << 0, 1L << 1, 1L << 2, 1L << 3, 1L << 13, 1L << 15, 1L << 10};
        int[] keyCodes = {40, 41, 80, 79, 82, 81, 44};
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(20, 6, 20, 6);
        for (int i = 0; i < names.length; i++) {
            final long bit = bits[i];
            final int keyCode = keyCodes[i];
            TextView b = new TextView(this);
            b.setText(names[i]);
            b.setTextSize(16);
            b.setTextColor(Color.parseColor("#E6E8EB"));
            b.setGravity(Gravity.CENTER);
            b.setBackgroundColor(Color.parseColor("#243039"));
            b.setPadding(0, 20, 0, 20);
            b.setOnTouchListener(new View.OnTouchListener() {
                @Override
                public boolean onTouch(View v, MotionEvent e) {
                    int action = e.getActionMasked();
                    if (action == MotionEvent.ACTION_DOWN) {
                        buttonsDown |= bit;
                        Native.keyEvent(keyCode, true);
                    } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        buttonsDown &= ~bit;
                        Native.keyEvent(keyCode, false);
                    } else {
                        return true;
                    }
                    pushPad();
                    return true;
                }
            });
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(0,
                    LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            bp.setMargins(6, 0, 6, 0);
            row.addView(b, bp);
        }
        root.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private String[] demoArgs(int index) {
        String dir = getFilesDir().getAbsolutePath();
        switch (index) {
            case 1:
                return new String[]{"hosrun", "--sdmc", dir + "/sdmc", "--romfs", dir + "/deko_romfs",
                        dir + "/deko3d_triangle.nso"};
            case 2:
                return new String[]{"hosrun", "--sdmc", dir + "/sdmc", dir + "/sdl_test.nso"};
            case 3:
                return new String[]{"hosrun", "--sdmc", dir + "/sdmc", "--romfs", dir + "/tyrian_romfs",
                        dir + "/tyrian.nso"};
            case 4:
                return new String[]{"hosrun", "--sdmc", dir + "/sdmc", dir + "/libnx_console.nso"};
            case 5:
                return new String[]{"hosrun", "--sdmc", dir + "/sdmc", dir + "/libnx_hello.nso"};
            default:
                return new String[]{"hosrun", "--sdmc", dir + "/sdmc", dir + "/nxdroid.nso"};
        }
    }

    private void pushPad() {
        // OpenTyrian: keyboard only. Its joystick path would turn A/B (joystick buttons 0/1) into a
        // second Return/Escape on top of our keyboard events, so the pad stays zero for demo 3.
        if (currentDemo == 3) {
            return;
        }
        Native.padSet(buttonsDown, stickX, stickY);
    }

    private void copyAsset(String name) throws IOException {
        File dst = new File(getFilesDir(), name);
        File parent = dst.getParentFile();
        if (parent != null) parent.mkdirs();
        try (InputStream in = getAssets().open(name);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    /** Copy an asset file, or an asset directory tree (AssetManager.list gives children). */
    private void copyAssetTree(String path) throws IOException {
        String[] names = getAssets().list(path);
        if (names == null || names.length == 0) {
            copyAsset(path);
            return;
        }
        new File(getFilesDir(), path).mkdirs();
        for (String n : names) {
            copyAssetTree(path + "/" + n);
        }
    }

    private void startRun(final int index) {
        currentDemo = index;
        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = Math.round(sw / DEMO_ASPECT[index]);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) surfaceView.getLayoutParams();
        if (lp.height != sh) {
            lp.height = sh;
            surfaceView.setLayoutParams(lp);
        }
        final String[] args = demoArgs(index);
        statusView.setText("正在运行 " + DEMO_LABELS[index] + " …");
        running = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                final int rc = Native.run(logFile.getAbsolutePath(), args);
                ui.post(new Runnable() {
                    @Override
                    public void run() {
                        running = false;
                        drain();
                        statusView.setText(rc == 0
                                ? "完成 · 退出码 0 · " + DEMO_DONE[index] + "（重新打开 App 可再选）"
                                : "完成 · 退出码 " + rc);
                    }
                });
            }
        }, "nxdroid-run").start();
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                poll();
            }
        }, 150);
    }

    private void poll() {
        drain();
        if (running) {
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    poll();
                }
            }, 150);
        }
    }

    /** Append whatever the native side has written since the last look. */
    private void drain() {
        if (!logFile.exists()) return;
        try (RandomAccessFile raf = new RandomAccessFile(logFile, "r")) {
            long len = raf.length();
            if (len <= offset) return;
            raf.seek(offset);
            byte[] buf = new byte[(int) Math.min(len - offset, 1 << 20)];
            int n = raf.read(buf);
            if (n <= 0) return;
            offset += n;
            shown.append(new String(buf, 0, n, StandardCharsets.UTF_8));
            logView.setText(shown);
            scroll.post(new Runnable() {
                @Override
                public void run() {
                    scroll.fullScroll(View.FOCUS_DOWN);
                }
            });
        } catch (IOException ignored) {
        }
    }
}
