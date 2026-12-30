// SPDX-License-Identifier: MIT
package dev.nxdroid;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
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
 * NXDroid v0.1: the Android shell around the Horizon user-mode runtime (switch2pc).
 *
 * On launch it copies the bundled test module kernel_test.nso (the switch2pc kernel test:
 * svc traps, threads, synchronisation, IPC, fs) into the app's files dir, runs it on a JNI
 * thread, and shows what it prints while it runs. The guest's svcExitProcess comes back to
 * the JNI entry through libhos_cpu's exit hook, so the app window stays.
 */
public final class MainActivity extends Activity {
    /** One run per process: hos_cpu's static state is initialized once. */
    private static boolean sStarted = false;

    private TextView statusView;
    private TextView logView;
    private ScrollView scroll;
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
        title.setText("NXDroid 0.1 · Horizon OS 用户态运行时");
        title.setTextColor(Color.parseColor("#7FD6A0"));
        title.setTextSize(17);
        title.setPadding(28, 40, 28, 6);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setText("准备中…");
        statusView.setTextColor(Color.parseColor("#C8CDD3"));
        statusView.setTextSize(12);
        statusView.setPadding(28, 0, 28, 10);
        root.addView(statusView);

        scroll = new ScrollView(this);
        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(11);
        logView.setTextColor(Color.parseColor("#E6E8EB"));
        logView.setPadding(28, 8, 28, 28);
        scroll.addView(logView);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        root.addView(scroll, lp);
        setContentView(root);

        logFile = new File(getFilesDir(), "run.log");
        try {
            copyAsset("hello.nso");
            copyAsset("kernel_test.nso");
            copyAsset("romfs.bin");
            new File(getFilesDir(), "sdmc").mkdirs();
        } catch (IOException e) {
            statusView.setText("资源复制失败: " + e);
            return;
        }

        if (sStarted) {
            statusView.setText("已经在本次进程里运行过；重新打开 App 可再运行一次。");
            return;
        }
        sStarted = true;
        startRun();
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
                "--romfs", dir + "/romfs.bin",
                dir + "/kernel_test.nso"
        };
        statusView.setText("正在运行 kernel_test.nso — Horizon 用户态内核测试…");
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
                                ? "完成 · 退出码 0 · kernel_test 全部通过"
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
