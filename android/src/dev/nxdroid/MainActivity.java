// SPDX-License-Identifier: MIT
package dev.nxdroid;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
 * NXDroid 0.3: the Android shell around the Horizon user-mode runtime (switch2pc).
 *
 * Layout: title, status, a 16:9 SurfaceView (libnx_console's 1280x720 frame goes there through
 * libhos_gpu's display_android.c), and the live log of the runtime below it.
 * The run starts once the SurfaceView's surface exists, so no frame is missed.
 */
public final class MainActivity extends Activity {
    /** One run per process: hos_cpu's static state is initialized once. */
    private static boolean sStarted = false;

    private TextView statusView;
    private TextView logView;
    private ScrollView scroll;
    private SurfaceView surfaceView;
    private File logFile;
    private final StringBuilder shown = new StringBuilder();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private long offset = 0;
    private volatile boolean running = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0E1114"));

        TextView title = new TextView(this);
        title.setText("NXDroid 0.3 · Horizon OS 用户态运行时");
        title.setTextColor(Color.parseColor("#7FD6A0"));
        title.setTextSize(17);
        title.setPadding(28, 36, 28, 4);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setText("准备中…");
        statusView.setTextColor(Color.parseColor("#C8CDD3"));
        statusView.setTextSize(12);
        statusView.setPadding(28, 0, 28, 8);
        root.addView(statusView);

        int sw = getResources().getDisplayMetrics().widthPixels;
        int sh = Math.round(sw * 9f / 16f);
        surfaceView = new SurfaceView(this);
        root.addView(surfaceView, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, sh));
        surfaceView.getHolder().addCallback(new SurfaceHolder.Callback() {
            @Override
            public void surfaceCreated(SurfaceHolder holder) {
                Native.setSurface(holder.getSurface());
                if (!sStarted) {
                    sStarted = true;
                    startRun();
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
            copyAsset("romfs.bin");
            new File(getFilesDir(), "sdmc").mkdirs();
        } catch (IOException e) {
            statusView.setText("资源复制失败: " + e);
            return;
        }
    }

    private void copyAsset(String name) throws IOException {
        File dst = new File(getFilesDir(), name);
        try (InputStream in = getAssets().open(name);
             FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        }
    }

    private void startRun() {
        final String dir = getFilesDir().getAbsolutePath();
        final String[] args = {
                "hosrun",
                "--sdmc", dir + "/sdmc",
                dir + "/libnx_console.nso"
        };
        statusView.setText("正在运行 libnx_console.nso — libnx 控制台（vi 帧缓冲 → SurfaceView）…");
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
                                ? "完成 · 退出码 0 · libnx_console 已绘制 3 帧"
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
