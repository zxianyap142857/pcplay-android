package org.yuris.kernel;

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
import java.io.IOException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Entry point for the PCPlay launcher (add-on contract version 1).
 *
 * 1. Checks that PCPlay sent the request.
 * 2. Brings the add-on's game folder up to date: small files are copied,
 *    big .ypf archives are read from PCPlay's folder (GameMirror, PcPlayLinks).
 * 3. Starts yuris-kernel's game screen (MainActivity) on that folder, with
 *    saves kept in a separate folder that game updates never touch.
 *
 * Part of the PCPlay YU-RIS add-on.
 */
public final class RunGameActivity extends AppCompatActivity {
    private static final String TAG = "PCPlayYuris";
    private static final int REQUEST_GAME = 1;
    /** Set by the engine patch addons/yuris/patches/standard_script_key.py. */
    static final String CUSTOM_KEY_MARKER = "developer's own key";
    /** Read by the game screen patch (addons/yuris/patches/game_screen.py). */
    static final String EXTRA_LOG_FILE = "pcplay_log_file";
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
        heading.setText(title.isEmpty() ? "YU-RIS game" : title);

        final File target = GameMirror.folderFor(this, gameId);
        final File saves = new File(new File(getFilesDir(), "pcplay-saves"), GameMirror.safeFolderName(gameId));
        worker.execute(() -> prepare(folder, target, saves));
    }

    private void prepare(Uri folder, File target, File saves) {
        try {
            GameMirror mirror = new GameMirror(this, folder, cancelled);
            GameMirror.Result prepared = mirror.sync(target, new GameMirror.Progress() {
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
                    post("Copying small game files (first launch or after an update). Keep this screen open.\n"
                            + GameMirror.readable(copied) + " of " + GameMirror.readable(total)
                            + " · " + percent + "%", percent);
                }
            });
            // The game process reads this to open the big files in place.
            PcPlayLinks.writeSession(this, folder, prepared);
            Log.i(TAG, "Game prepared; reading " + GameMirror.readable(PcPlayLinks.linkedBytes(prepared.linked))
                    + " in place from PCPlay");

            File game = findDataRoot(prepared.folder);
            if (game == null) {
                fail("No YU-RIS game data was found in this folder (no .ypf archives and no "
                        + "ysbin folder). If the game sits in a subfolder, add that subfolder to PCPlay instead.");
                return;
            }
            prepareSaves(game, saves);
            if (diagnosticsAllowed()) {
                Diagnostics.writeFileList(this, game, game.getPath(), null);
            }
            main.post(() -> {
                if (isFinishing() || cancelled.get()) {
                    return;
                }
                Diagnostics.rotate(this); // one log per run; the last one is kept
                // A game process left from an earlier run still holds that
                // run's open files; the new run must start a fresh one.
                stopGameProcess();
                gameStartedAt = android.os.SystemClock.elapsedRealtime();
                Intent run = new Intent(this, MainActivity.class)
                        .putExtra(MainActivity.EXTRA_GAME_DIR, game.getPath())
                        .putExtra(MainActivity.EXTRA_SAVE_DIR, saves.getPath())
                        .putExtra(MainActivity.EXTRA_VERSION_BADGE, false)
                        // GPU drawing, as in yuris-kernel's own app.
                        .putExtra(MainActivity.EXTRA_BACKEND, "wgpu")
                        // Draw a character from another font when the main one lacks it.
                        .putExtra(MainActivity.EXTRA_FONT_FALLBACK, true);
                File font = gameFont(game);
                if (font != null) {
                    Log.i(TAG, "Text font: " + font.getName());
                    run.putExtra(MainActivity.EXTRA_FONT_PATH, font.getPath());
                }
                if (diagnosticsAllowed()) {
                    run.putExtra(MainActivity.EXTRA_DEBUG_LOG, true)
                            .putExtra(EXTRA_LOG_FILE,
                                    new File(getFilesDir(), PcPlayAddonApp.ENGINE_LOG_FILE).getPath());
                }
                startActivityForResult(run, REQUEST_GAME);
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

    /**
     * The folder the engine starts from: the game folder itself, or one
     * subfolder of it, whichever holds .ypf archives (also under pac/), a
     * ysbin folder or a data folder. Same layouts as yuris-kernel's discovery.
     */
    static File findDataRoot(File folder) {
        if (looksLikeGame(folder)) {
            return folder;
        }
        File[] children = folder.listFiles(File::isDirectory);
        if (children == null) {
            return null;
        }
        File found = null;
        for (File child : children) {
            if (looksLikeGame(child)) {
                if (found != null) {
                    return null; // two games: let the user pick the right subfolder
                }
                found = child;
            }
        }
        return found;
    }

    private static boolean looksLikeGame(File dir) {
        return hasYpf(dir) || hasYpf(new File(dir, "pac"))
                || new File(dir, "ysbin").isDirectory() || new File(dir, "data/ysbin").isDirectory();
    }

    private static boolean hasYpf(File dir) {
        String[] names = dir.list();
        if (names == null) {
            return false;
        }
        for (String name : names) {
            if (name.toLowerCase(Locale.ROOT).endsWith(".ypf")) {
                return true;
            }
        }
        return false;
    }

    /** Japanese/Chinese fonts that Android phones ship, best first. */
    private static final String[] SYSTEM_CJK_FONTS = {
            "NotoSansCJK-Regular.ttc", "NotoSansCJKjp-Regular.otf", "NotoSansJP-Regular.otf",
            "NotoSerifCJK-Regular.ttc", "NotoSansSC-Regular.otf", "NotoSansCJKsc-Regular.otf",
            "MiSansVF.ttf", "MiSans-Regular.ttf", "SamsungSansFallback.ttf",
            "DroidSansJapanese.ttf", "DroidSansFallbackFull.ttf", "DroidSansFallback.ttf",
    };

    /**
     * The font for the game's text. YU-RIS games ask for Windows fonts (MS
     * Gothic and similar) that phones do not have, so without this the text
     * stays blank. Fonts the user put in the game's "fonts" folder win, and
     * the engine loads those itself; otherwise a CJK font of the phone is used.
     */
    static File gameFont(File game) {
        File[] own = new File(game, "fonts").listFiles(File::isFile);
        if (own != null && own.length > 0) {
            return null;
        }
        for (String dir : new String[]{"/system/fonts", "/product/fonts"}) {
            for (String name : SYSTEM_CJK_FONTS) {
                File font = new File(dir, name);
                if (font.isFile() && font.canRead()) {
                    return font;
                }
            }
        }
        return null;
    }

    /**
     * Saves live outside the game copy, so copying a newer game file never
     * overwrites them. The first time, saves that came with the game folder
     * (for example from playing on a PC) are copied over once.
     */
    private static void prepareSaves(File game, File saves) throws IOException {
        if (saves.isDirectory()) {
            return;
        }
        if (!saves.mkdirs()) {
            throw new GameMirror.MirrorException("The add-on could not create its save folder.");
        }
        File old = new File(game, "save");
        File[] files = old.listFiles(File::isFile);
        if (files == null) {
            return;
        }
        for (File file : files) {
            if (!GameMirror.validName(file.getName())) {
                continue;
            }
            java.nio.file.Files.copy(file.toPath(), new File(saves, file.getName()).toPath());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_GAME) {
            return;
        }
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        stopGameProcess();
        String startError = data == null ? null : data.getStringExtra(MainActivity.EXTRA_START_ERROR);
        long seconds = (android.os.SystemClock.elapsedRealtime() - gameStartedAt) / 1000;
        if (startError != null && startError.contains(CUSTOM_KEY_MARKER)) {
            showError("This game's scripts are locked with the developer's own key. PCPlay only runs "
                    + "YU-RIS games that use the standard key, so this game cannot run here.");
        } else if (startError != null && !startError.trim().isEmpty()) {
            showError("The game could not start. The YU-RIS engine may not support this game's version yet."
                    + (diagnosticsAllowed() ? "\n\n" + clean(startError, 400)
                    + "\n\nTap \"Show log\" and send the log to the developer." : ""));
        } else if (seconds < 20) {
            showError("The game closed right after it started. The engine may not support "
                    + "something this game needs."
                    + (diagnosticsAllowed() ? " Tap \"Show log\" and send the log to the developer." : ""));
        } else {
            // A normal quit from the game: go straight back to PCPlay.
            finish();
        }
    }

    /** Ends this add-on's ":game" process, if one is running. */
    private void stopGameProcess() {
        android.app.ActivityManager am = getSystemService(android.app.ActivityManager.class);
        java.util.List<android.app.ActivityManager.RunningAppProcessInfo> running =
                am == null ? null : am.getRunningAppProcesses();
        if (running == null) {
            return;
        }
        for (android.app.ActivityManager.RunningAppProcessInfo info : running) {
            if (info.uid == android.os.Process.myUid() && info.processName != null
                    && info.processName.endsWith(":game") && info.pid != android.os.Process.myPid()) {
                android.os.Process.killProcess(info.pid);
            }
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
        heading.setText("YU-RIS game");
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
            cm.setPrimaryClip(android.content.ClipData.newPlainText("YU-RIS add-on crash", report));
            logButton.setText("Copied");
        });
        return true;
    }

    /** Only test (debug) builds show technical logs; release builds show plain messages. */
    private boolean diagnosticsAllowed() {
        return (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** Shows this app's own recent log lines. Nothing leaves the phone unless the user copies it. */
    private void showLog() {
        logButton.setEnabled(false);
        logView.setText("Reading log…");
        new Thread(() -> {
            final String shown = Diagnostics.collectShort(this);
            main.post(() -> {
                logView.setText(shown);
                logButton.setEnabled(true);
                logButton.setText("Copy short log");
                logButton.setOnClickListener(v -> {
                    android.content.ClipboardManager cm =
                            (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("YU-RIS add-on log", shown));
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
