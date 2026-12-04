package org.github.krkr2;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Entry point for the PCPlay launcher (add-on contract version 1).
 *
 * 1. Checks that PCPlay sent the request.
 * 2. Brings the add-on's private copy of the game up to date.
 * 3. Starts krkr2's GameActivity on that copy.
 *
 * Part of the PCPlay KiriKiri add-on overlay.
 */
public final class RunGameActivity extends AppCompatActivity {
    private static final String TAG = "PCPlayKiriKiri";
    /** Only one game is prepared at a time. */
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile boolean ownsBusy;

    private TextView heading;
    private TextView status;
    private LinearProgressIndicator bar;
    private MaterialButton button;
    private MaterialButton logButton;
    private TextView logView;

    /** Set once krkr2's game screen was started from here. */
    private boolean gameStarted;
    private long gameStartedAt;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        if (showPreviousCrash()) {
            return;
        }

        final Uri folder;
        try {
            folder = PcPlayCaller.verify(this);
        } catch (PcPlayCaller.Rejected rejected) {
            showError(rejected.getMessage());
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            showError("The add-on is already preparing a game. Wait for it to finish.");
            return;
        }
        ownsBusy = true;
        // Keep the screen on while copying: phones pause apps whose screen
        // turned off, which stalls a long copy halfway.
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Intent intent = getIntent();
        String title = clean(intent.getStringExtra(PcPlayCaller.EXTRA_GAME_TITLE), 80);
        String gameId = intent.getStringExtra(PcPlayCaller.EXTRA_GAME_ID);
        if (gameId == null || gameId.isEmpty()) {
            gameId = folder.toString();
        }
        setTitle(title.isEmpty() ? getString(R.string.pcplay_addon_name) : title);
        heading.setText(title.isEmpty() ? "KiriKiri game" : title);

        final File target = GameMirror.folderFor(this, gameId);
        worker.execute(() -> prepare(folder, target));
    }

    private void prepare(Uri folder, File target) {
        try {
            GameMirror mirror = new GameMirror(this, folder, cancelled);
            File game = mirror.sync(target, new GameMirror.Progress() {
                private long lastPost;

                @Override
                public void onScan(int files) {
                    post("Checking game files… " + files, -1);
                }

                @Override
                public void onCopy(long copied, long total, String name) {
                    long now = android.os.SystemClock.elapsedRealtime();
                    if (total <= 0 || (copied < total && now - lastPost < 250)) {
                        return; // at most four screen updates a second
                    }
                    lastPost = now;
                    int percent = (int) Math.min(100, copied * 100 / total);
                    post("Copying game files (first launch or after an update). Keep this screen open.\n"
                            + GameMirror.readable(copied) + " of " + GameMirror.readable(total)
                            + " · " + percent + "%", percent);
                }
            });
            String[] argv = {"--game", game.getPath()};
            try {
                EngineSettings.checkLaunch(argv);
            } catch (RuntimeException notAGame) {
                fail("The KiriKiri engine cannot start this folder. "
                        + clean(notAGame.getMessage(), 200));
                return;
            }
            main.post(() -> {
                if (isFinishing() || cancelled.get()) {
                    return;
                }
                // Stay underneath the game screen, so this screen can say
                // what happened if the game closes right away.
                //noinspection ResultOfMethodCallIgnored
                new File(getFilesDir(), PcPlayAddonApp.ENGINE_LOG_FILE).delete(); // one log per run
                gameStarted = true;
                gameStartedAt = android.os.SystemClock.elapsedRealtime();
                startActivity(new Intent(this, GameActivity.class)
                        .putExtra(GameActivity.EXTRA_ARGUMENTS, argv));
            });
        } catch (GameMirror.MirrorException userFacing) {
            fail(userFacing.getMessage());
        } catch (Exception unexpected) {
            // Details go to the phone's log only; the screen shows a plain message.
            Log.w(TAG, "Preparing the game failed: " + unexpected.getClass().getSimpleName());
            fail("The game could not be prepared. Check the phone's free space and try again.");
        } finally {
            release();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (!gameStarted) {
            return;
        }
        gameStarted = false;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        long seconds = (android.os.SystemClock.elapsedRealtime() - gameStartedAt) / 1000;
        if (seconds < 20) {
            showError("The game closed right after it started. The engine may not support "
                    + "something this game needs."
                    + (diagnosticsAllowed() ? " Tap \"Show log\" and send the log to the developer." : ""));
        } else {
            // A normal quit from the game: go straight back to PCPlay.
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        worker.shutdownNow();
        super.onDestroy();
    }

    private void release() {
        if (ownsBusy) {
            ownsBusy = false;
            BUSY.set(false);
        }
    }

    // ------------------------------------------------------------------ UI

    private void buildUi() {
        int pad = dp(24);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        heading = new TextView(this);
        heading.setTextSize(22);
        heading.setTypeface(Typeface.DEFAULT_BOLD);
        heading.setText("KiriKiri game");
        root.addView(heading);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, dp(12), 0, dp(12));
        status.setText("Getting the game ready…");
        root.addView(status);

        bar = new LinearProgressIndicator(this);
        bar.setIndeterminate(true);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        button = new MaterialButton(this);
        button.setText(android.R.string.cancel);
        button.setOnClickListener(v -> {
            cancelled.set(true);
            finish();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        root.addView(button, lp);

        logButton = new MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle);
        logButton.setText("Show log");
        logButton.setVisibility(View.GONE);
        logButton.setOnClickListener(v -> showLog());
        root.addView(logButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        logView = new TextView(this);
        logView.setTypeface(Typeface.MONOSPACE);
        logView.setTextSize(10);
        logView.setTextIsSelectable(true);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(logView);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
    }

    private void post(String text, int percent) {
        main.post(() -> {
            status.setText(text);
            if (percent < 0) {
                bar.setIndeterminate(true);
            } else {
                bar.setIndeterminate(false);
                bar.setProgressCompat(percent, true);
            }
        });
    }

    private void fail(String message) {
        main.post(() -> showError(message));
    }

    private void showError(String message) {
        status.setText(message);
        bar.setVisibility(View.GONE);
        button.setText("Back to PCPlay");
        button.setOnClickListener(v -> finish());
        if (diagnosticsAllowed()) {
            logButton.setVisibility(View.VISIBLE);
        }
    }

    /** Why Android ended the game process (Android 11+). */
    private String exitInfo() {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            return "Not available before Android 11.\n";
        }
        StringBuilder sb = new StringBuilder();
        try {
            android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
            for (android.app.ApplicationExitInfo info : am.getHistoricalProcessExitReasons(getPackageName(), 0, 4)) {
                sb.append(new java.util.Date(info.getTimestamp())).append("  ")
                        .append(info.getProcessName()).append("  reason=").append(info.getReason())
                        .append("  status=").append(info.getStatus())
                        .append("  ").append(info.getDescription()).append('\n');
                if (info.getReason() == android.app.ApplicationExitInfo.REASON_CRASH_NATIVE
                        && info.getProcessName() != null && info.getProcessName().endsWith(":game")) {
                    sb.append(nativeTrace(info));
                }
            }
        } catch (Exception e) {
            sb.append("Could not read exit reasons.\n");
        }
        return sb.length() == 0 ? "No record.\n" : sb.toString();
    }

    /** Readable text (function and library names) from a native crash record. */
    private static String nativeTrace(android.app.ApplicationExitInfo info) {
        StringBuilder sb = new StringBuilder("  native crash details:\n");
        try (java.io.InputStream in = info.getTraceInputStream()) {
            if (in == null) {
                return sb.append("  (none)\n").toString();
            }
            byte[] data = new byte[2 << 20];
            int n = 0;
            for (int r; n < data.length && (r = in.read(data, n, data.length - n)) > 0; ) {
                n += r;
            }
            StringBuilder run = new StringBuilder();
            int lines = 0;
            for (int i = 0; i < n && lines < 400; i++) {
                char c = (char) (data[i] & 0xff);
                if (c >= 0x20 && c < 0x7f) {
                    run.append(c);
                } else {
                    if (run.length() >= 6) {
                        sb.append("  ").append(run).append('\n');
                        lines++;
                    }
                    run.setLength(0);
                }
            }
        } catch (Exception e) {
            sb.append("  (unreadable)\n");
        }
        return sb.toString();
    }

    private static String tail(File file, int maxChars) {
        if (!file.isFile()) {
            return "(no engine log was written)\n";
        }
        try {
            byte[] all = java.nio.file.Files.readAllBytes(file.toPath());
            String text = new String(all, java.nio.charset.StandardCharsets.UTF_8);
            return text.length() > maxChars ? text.substring(text.length() - maxChars) : text;
        } catch (Exception e) {
            return "(could not read the engine log)\n";
        }
    }

    private static String logcat() {
        try {
            Process p = new ProcessBuilder("logcat", "-d", "-t", "400", "-v", "time")
                    .redirectErrorStream(true).start();
            StringBuilder sb = new StringBuilder();
            try (java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(p.getInputStream(), java.nio.charset.StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null && sb.length() < 30_000; ) {
                    sb.append(line).append('\n');
                }
            }
            return sb.length() == 0 ? "(empty: this phone hides app logs)\n" : sb.toString();
        } catch (Exception e) {
            return "(could not read)\n";
        }
    }

    /** Test builds: if the add-on crashed last time, show that error once. */
    private boolean showPreviousCrash() {
        if (!diagnosticsAllowed()) {
            return false;
        }
        File crash = new File(getFilesDir(), PcPlayAddonApp.CRASH_FILE);
        if (!crash.isFile()) {
            return false;
        }
        String text;
        try {
            text = new String(java.nio.file.Files.readAllBytes(crash.toPath()), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception e) {
            text = "Could not read the crash report.";
        }
        //noinspection ResultOfMethodCallIgnored
        crash.delete();
        heading.setText("The add-on crashed last time");
        showError("Copy this report and send it to the developer. Tap Play in PCPlay again to retry.");
        final String report = text;
        logView.setText(report);
        logButton.setText("Copy report");
        logButton.setOnClickListener(v -> {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(android.content.ClipData.newPlainText("KiriKiri add-on crash", report));
            logButton.setText("Copied");
        });
        return true;
    }

    /** Only test (debug) builds show technical logs; release builds show plain messages. */
    private boolean diagnosticsAllowed() {
        return (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /**
     * Shows this app's own recent log lines (Android only lets an app read its
     * own). Nothing leaves the phone unless the user copies it.
     */
    private void showLog() {
        logButton.setEnabled(false);
        logView.setText("Reading log…");
        new Thread(() -> {
            StringBuilder out = new StringBuilder();
            out.append("== How the game process ended ==\n").append(exitInfo()).append('\n');
            out.append("== Engine log ==\n").append(tail(new File(getFilesDir(), PcPlayAddonApp.ENGINE_LOG_FILE), 60_000)).append('\n');
            out.append("== System log ==\n").append(logcat());
            String text = out.toString();
            final String shown = text;
            main.post(() -> {
                logView.setText(shown);
                logButton.setEnabled(true);
                logButton.setText("Copy log");
                logButton.setOnClickListener(v -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("KiriKiri add-on log", shown));
                    logButton.setText("Copied");
                });
            });
        }, "pcplay-log").start();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** Removes control characters and limits length before showing outside text. */
    static String clean(String raw, int max) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < max; i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7F || (c >= '‪' && c <= '‮') || (c >= '⁦' && c <= '⁩')) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
