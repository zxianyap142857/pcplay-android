package com.winlator.cmod.pcplay;

import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import android.widget.Button;
import com.winlator.cmod.XServerDisplayActivity;
import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.ContainerManager;
import com.winlator.cmod.contents.ContentsManager;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.core.WineInfo;
import com.winlator.cmod.xenvironment.ImageFs;
import com.winlator.cmod.xenvironment.ImageFsInstaller;

import org.json.JSONObject;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Entry point for the PCPlay launcher (add-on contract version 1).
 *
 * 1. Checks that PCPlay sent the request.
 * 2. Installs the Windows system files the first time (Wine, Box64).
 * 3. Brings the add-on's copy of the game up to date: programs and small
 *    files are copied, big data files are read in place (GameMirror,
 *    FileBroker).
 * 4. Uses one hidden Wine setup ("PCPlay", Japanese locale) with the game
 *    folder as drive D:, and opens Winlator's game screen on the game's .exe.
 *
 * The game's own program and plugins run unchanged, so games that unlock
 * their data with their own code work as on a PC. The add-on contains no
 * unlocking code. Part of the PCPlay Windows add-on overlay.
 */
public final class RunGameActivity extends AppCompatActivity {
    private static final String TAG = "PCPlayWindows";
    private static final String PREFS = "pcplay_windows";
    private static final String PREF_CONTAINER_ID = "container_id";
    private static final String CONTAINER_NAME = "PCPlay";
    private static final String PREF_EXE = "exe:";
    private static final String PREF_EARLY_EXIT = "early_exit:";
    private static final String PREF_EMULATION = "emulation:";
    private static final String PREF_GRAPHICS = "graphics:";
    /** Direct3D translation for this start; null keeps the setup's default (DXVK). */
    private volatile String dxWrapper;
    /** Test builds: true runs the game on Turnip, the open-source Vulkan driver for Adreno GPUs. */
    private volatile boolean turnip;
    /** Turnip build bundled with Winlator Cmod (assets/graphics_driver/adrenotools-*.tzst). */
    static final String TURNIP_DRIVER = "turnip25.1.0";
    /** DXVK version with Turnip: Turnip gives Vulkan 1.3, so the newer DXVK can run. */
    static final String TURNIP_DXVK = "2.4.1";
    /** Japanese games need a Japanese locale for their text and file names. */
    static final String GAME_LOCALE = "ja_JP.UTF-8";
    /**
     * Windows parts: DirectShow for movies. Sound stays on Wine's own DirectSound/XAudio
     * (Winlator's default); the Windows versions gave no sound through Winlator's audio.
     */
    private static final String WIN_COMPONENTS =
            "direct3d=1,directsound=0,directmusic=0,directshow=1,directplay=0,xaudio=0,vcrun2010=1,opengl=0";
    private static final AtomicBoolean BUSY = new AtomicBoolean(false);

    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean cancelled = new AtomicBoolean(false);
    private volatile boolean ownsBusy;

    private TextView heading;
    private TextView status;
    private ProgressBar bar;
    private Button button;

    private Uri folder;
    private String gameId;
    private String title;
    private String chosenExe;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        try {
            folder = PcPlayCaller.verify(this);
        } catch (PcPlayCaller.Rejected rejected) {
            showError(rejected.getMessage());
            return;
        }
        if (PcPlaySession.isActive()) {
            showError("A Windows game is already running. Close it first, then start this one again from PCPlay.");
            return;
        }
        if (!BUSY.compareAndSet(false, true)) {
            showError("The add-on is already preparing a game. Wait for it to finish.");
            return;
        }
        ownsBusy = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        Intent intent = getIntent();
        title = clean(intent.getStringExtra(PcPlayCaller.EXTRA_GAME_TITLE), 80);
        gameId = intent.getStringExtra(PcPlayCaller.EXTRA_GAME_ID);
        if (gameId == null || gameId.isEmpty()) {
            gameId = folder.toString();
        }
        chosenExe = profileString(intent.getStringExtra(PcPlayCaller.EXTRA_PROFILE_JSON), GameExe.PROFILE_KEY);
        heading.setText(title.isEmpty() ? "Windows game" : title);
        setTitle(heading.getText());

        // Step 2: Windows system files (first start, or after an add-on update).
        ImageFs imageFs = ImageFs.find(this);
        if (!imageFs.isValid() || imageFs.getVersion() < ImageFsInstaller.LATEST_VERSION) {
            post("Installing the Windows system files. This happens once and takes a minute or two.", -1);
        }
        ImageFsInstaller.installIfNeeded(this, () -> {
            if (!ImageFs.find(this).isValid()) {
                fail("The Windows system files could not be installed. Check the phone's free space "
                        + "(about 2 GB is needed) and try again.");
                release();
                return;
            }
            worker.execute(this::prepareGame);
        });
    }

    /** Step 3, on the worker thread. */
    private void prepareGame() {
        try {
            File target = GameMirror.folderFor(this, gameId);
            GameMirror mirror = new GameMirror(this, folder, cancelled);
            GameMirror.Result prepared = mirror.sync(target, new GameMirror.Progress() {
                private long lastPost;

                @Override
                public void onScan(int files) {
                    post("Checking game files… " + files, -1);
                }

                @Override
                public void onCopy(long copied, long total, String name) {
                    long now = SystemClock.elapsedRealtime();
                    if (total <= 0 || (copied < total && now - lastPost < 250)) {
                        return;
                    }
                    lastPost = now;
                    int percent = (int) Math.min(100, copied * 100 / total);
                    post("Copying the game's programs and small files (first start or after an update). "
                            + "Keep this screen open.\n" + GameMirror.readable(copied) + " of "
                            + GameMirror.readable(total) + " · " + percent + "%", percent);
                }
            });
            String exe = GameExe.validChoice(prepared.folder, chosenExe);
            if (exe == null) {
                java.util.List<String> candidates = GameExe.candidates(prepared.folder);
                String saved = GameExe.validChoice(prepared.folder, prefs().getString(PREF_EXE + gameId, null));
                // Test builds always ask, and also offer Wine's own test programs.
                boolean ask = diagnosticsAllowed() || (candidates.size() > 1
                        && (saved == null || prefs().getBoolean(PREF_EARLY_EXIT + gameId, false)));
                if (candidates.isEmpty()) {
                    fail("No Windows program (.exe) that starts the game was found in this folder.");
                    release();
                    return;
                }
                if (ask) {
                    main.post(() -> askForExe(prepared, candidates, saved));
                    return;
                }
                exe = saved != null ? saved : candidates.get(0);
            }
            // The emulation that worked for this game before (normal unless set).
            PcPlaySession.setEmulationMode(prefs().getInt(PREF_EMULATION + gameId, 0));
            chooseGraphicsThenStart(prepared, exe, prefs().getBoolean(PREF_EARLY_EXIT + gameId, false));
        } catch (GameMirror.MirrorException userFacing) {
            fail(userFacing.getMessage());
            release();
        } catch (Exception unexpected) {
            Log.w(TAG, "Preparing the game failed: " + unexpected.getClass().getSimpleName());
            fail("The game could not be prepared. Check the phone's free space and try again.");
            release();
        }
    }

    /**
     * Several programs could start the game (for example a translation
     * launcher next to the original .exe), or the last choice closed right
     * away: let the person pick. The choice is remembered for this game.
     */
    private void askForExe(GameMirror.Result prepared, java.util.List<String> candidates, String saved) {
        if (isFinishing()) {
            release();
            return;
        }
        boolean earlyExit = prefs().getBoolean(PREF_EARLY_EXIT + gameId, false);
        int gameCount = candidates.size();
        if (diagnosticsAllowed()) {
            candidates = new java.util.ArrayList<>(candidates);
            candidates.add(TEST_NOTEPAD_64);
            candidates.add(TEST_NOTEPAD_32);
        }
        final java.util.List<String> choices = candidates;
        String[] labels = new String[candidates.size()];
        int checked = 0;
        for (int i = 0; i < labels.length; i++) {
            String rel = candidates.get(i);
            if (i >= gameCount) {
                labels[i] = rel.equals(TEST_NOTEPAD_64) ? "Test: Wine Notepad (64-bit)" : "Test: Wine Notepad (32-bit)";
                continue;
            }
            long size = new File(prepared.folder, rel).length();
            labels[i] = rel + "  (" + Math.max(1, size >> 20) + " MB)";
            if (rel.equals(saved)) {
                // After an early close, suggest a different program.
                checked = earlyExit && labels.length > 1 ? (i == 0 ? 1 : 0) : i;
            }
        }
        final int[] choice = {checked};
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(earlyExit ? "The game closed right away last time. Which program starts it?"
                        : "Which program starts the game?")
                .setSingleChoiceItems(labels, checked, (d, which) -> choice[0] = which)
                .setPositiveButton("Start", (d, w) -> {
                    String exe = choices.get(choice[0]);
                    if (!isTest(exe)) {
                        prefs().edit().putString(PREF_EXE + gameId, exe).remove(PREF_EARLY_EXIT + gameId).apply();
                    }
                    if (diagnosticsAllowed() && !isTest(exe)) {
                        askForEmulation(prepared, exe);
                    } else {
                        PcPlaySession.setEmulationMode(isTest(exe) ? 0 : prefs().getInt(PREF_EMULATION + gameId, 0));
                        chooseGraphicsThenStart(prepared, exe, earlyExit);
                    }
                })
                .setNegativeButton(android.R.string.cancel, (d, w) -> {
                    release();
                    finish();
                })
                .setCancelable(false)
                .show();
    }

    /** Test builds: how carefully Box64 translates the game's code, to find emulation problems. */
    private void askForEmulation(GameMirror.Result prepared, String exe) {
        // Shown order -> mode id (see PcPlaySession.addEnv).
        final int[] modes = {3, 4, 1, 0, 5, 2};
        String[] labels = {
                "Light safe (for protected games: try first)",
                "Medium safe",
                "Full safe (very slow; known to pass PlayDRM)",
                "Normal (default; PlayDRM games freeze)",
                "Fast (for games that run but lag; may crash some games)",
                "Exact, no translation (very slow; only to test)",
        };
        int savedMode = prefs().getInt(PREF_EMULATION + gameId, 0);
        int saved = 3;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == savedMode) saved = i;
        }
        final int[] choice = {saved};
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Emulation (test builds)")
                .setSingleChoiceItems(labels, saved, (d, which) -> choice[0] = which)
                .setPositiveButton("Start", (d, w) -> {
                    prefs().edit().putInt(PREF_EMULATION + gameId, modes[choice[0]]).apply();
                    PcPlaySession.setEmulationMode(modes[choice[0]]);
                    askForGraphics(prepared, exe);
                })
                .setNegativeButton(android.R.string.cancel, (d, w) -> {
                    release();
                    finish();
                })
                .setCancelable(false)
                .show();
    }

    /**
     * Graphics for this game, remembered per game. Asked the first time, after
     * the game closed right away, and on every start in test builds.
     */
    private void chooseGraphicsThenStart(GameMirror.Result prepared, String exe, boolean closedEarly) {
        String saved = prefs().getString(PREF_GRAPHICS + gameId, null);
        if (!isTest(exe) && (saved == null || closedEarly || diagnosticsAllowed())) {
            main.post(() -> askForGraphics(prepared, exe));
            return;
        }
        applyGraphics(isTest(exe) || saved == null ? "dxvk" : saved);
        worker.execute(() -> startPrepared(prepared, exe));
    }

    private void applyGraphics(String value) {
        turnip = value.endsWith("-turnip");
        dxWrapper = value.startsWith("wined3d") ? "wined3d" : "dxvk";
        Diagnostics.graphics = value;
    }

    /**
     * DXVK (Vulkan) or WineD3D (OpenGL) for Direct3D games, on the phone's own
     * GPU driver or on Turnip (open-source Adreno driver with newer Vulkan;
     * helps phones whose own driver is old). Test builds also offer WineD3D on
     * the phone's driver.
     */
    private void askForGraphics(GameMirror.Result prepared, String exe) {
        if (isFinishing()) {
            release();
            return;
        }
        boolean test = diagnosticsAllowed();
        String[] values = test
                ? new String[]{"dxvk", "wined3d", "dxvk-turnip", "wined3d-turnip"}
                : new String[]{"dxvk", "dxvk-turnip", "wined3d-turnip"};
        String[] labels = test
                ? new String[]{
                        "DXVK, phone's driver (default)",
                        "WineD3D, phone's driver",
                        "DXVK, Turnip driver (try if pictures are black)",
                        "WineD3D, Turnip driver"}
                : new String[]{
                        "Standard (DXVK)",
                        "Turnip driver, DXVK: try if pictures are black or missing",
                        "Turnip driver, WineD3D: try if the game still shows glitches"};
        String savedValue = prefs().getString(PREF_GRAPHICS + gameId, "dxvk");
        int saved = java.util.Arrays.asList(values).indexOf(savedValue);
        if (saved < 0) {
            saved = 0;
        }
        final int[] choice = {saved};
        new androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle(test ? "Graphics (test builds)" : "Graphics for this game")
                .setSingleChoiceItems(labels, saved, (d, which) -> choice[0] = which)
                .setPositiveButton("Start", (d, w) -> {
                    String value = values[choice[0]];
                    prefs().edit().putString(PREF_GRAPHICS + gameId, value).apply();
                    applyGraphics(value);
                    worker.execute(() -> startPrepared(prepared, exe));
                })
                .setNegativeButton(android.R.string.cancel, (d, w) -> {
                    release();
                    finish();
                })
                .setCancelable(false)
                .show();
    }

    private void startPrepared(GameMirror.Result prepared, String exe) {
        try {
            FileBroker broker = FileBroker.start(this, folder, prepared.folder, prepared.linked);
            Log.i(TAG, "Game prepared: " + broker.linkedCount() + " big files read in place");
            if (diagnosticsAllowed()) {
                Diagnostics.writeStartInfo(this, prepared.folder, exe, broker.linkedCount());
            }
            main.post(() -> startOnContainer(prepared.folder, exe, broker));
        } catch (GameMirror.MirrorException userFacing) {
            fail(userFacing.getMessage());
            release();
        } catch (Exception unexpected) {
            // Details go to the phone's log only; the screen shows a plain message.
            Log.w(TAG, "Preparing the game failed: " + unexpected.getClass().getSimpleName());
            fail("The game could not be prepared. Check the phone's free space and try again.");
            release();
        }
    }

    /** Step 4, on the main thread (Winlator's container code expects it). */
    private void startOnContainer(File gameFolder, String exe, FileBroker broker) {
        if (isFinishing() || cancelled.get()) {
            broker.stop();
            release();
            return;
        }
        post("Starting Windows…", -1);
        ContainerManager manager = new ContainerManager(this);
        int savedId = prefs().getInt(PREF_CONTAINER_ID, 0);
        Container existing = savedId > 0 ? manager.getContainerById(savedId) : null;
        if (existing != null) {
            launch(manager, existing, gameFolder, exe, broker);
            return;
        }
        post("Setting up Windows for games (once). This takes about a minute.", -1);
        try {
            JSONObject data = new JSONObject();
            data.put("name", CONTAINER_NAME);
            data.put("wineVersion", WineInfo.MAIN_WINE_VERSION.identifier());
            data.put("lc_all", GAME_LOCALE);
            data.put("wincomponents", WIN_COMPONENTS);
            data.put("drives", "");
            data.put("dxwrapperConfig", Container.DEFAULT_DXWRAPPERCONFIG);
            ContentsManager contents = new ContentsManager(this);
            contents.syncContents();
            manager.createContainerAsync(data, contents, container -> {
                if (container == null) {
                    broker.stop();
                    showError("Windows could not be set up. Check the phone's free space and try again.");
                    release();
                    return;
                }
                prefs().edit().putInt(PREF_CONTAINER_ID, container.id).apply();
                launch(manager, container, gameFolder, exe, broker);
            });
        } catch (Exception e) {
            broker.stop();
            Log.w(TAG, "Container setup failed: " + e.getClass().getSimpleName());
            showError("Windows could not be set up. Try again.");
            release();
        }
    }

    private void launch(ContainerManager manager, Container container, File gameFolder, String exe, FileBroker broker) {
        try {
            // This game's folder is drive D: for this run.
            container.setDrives("D:" + gameFolder.getPath());
            container.setLC_ALL(GAME_LOCALE);
            container.saveData();
            JapaneseText.apply(container);
            manager.activateContainer(container);

            File desktop = container.getDesktopDir();
            if (!desktop.isDirectory() && !desktop.mkdirs()) {
                throw new GameMirror.MirrorException("The add-on could not write the game shortcut.");
            }
            File shortcut = new File(desktop, "pcplay-" + GameMirror.safeFolderName(gameId) + ".desktop");
            FileUtils.writeString(shortcut, desktopEntry(container, exe));

            if (!isTest(exe)) {
                prefs().edit().putString(PREF_EXE + gameId, new java.io.File(exe).getPath().replace('\\', '/'))
                        .remove(PREF_EARLY_EXIT + gameId).apply();
            }
            PcPlaySession.begin(this, broker, gameId);
            Intent game = new Intent(this, XServerDisplayActivity.class)
                    .putExtra("container_id", container.id)
                    .putExtra("shortcut_path", shortcut.getPath())
                    .putExtra("shortcut_name", title.isEmpty() ? "Game" : title);
            startActivity(game);
            release();
            // Stay open underneath the game screen: this screen holds PCPlay's
            // access to the game folder, which the big files are read through.
            // Leaving the game closes the whole add-on (PcPlaySession.onGameScreenExit).
            post("The game is running.", -1);
            bar.setVisibility(View.GONE);
            button.setText("Close the game");
            button.setOnClickListener(v -> PcPlaySession.onGameScreenExit(this));
        } catch (Exception e) {
            broker.stop();
            PcPlaySession.end();
            Log.w(TAG, "Starting the game failed: " + e.getClass().getSimpleName());
            showError("The game could not be started. Try again.");
            release();
        }
    }

    /** Test builds: Wine's own Notepad, to tell a Wine problem from a game problem. */
    private static final String TEST_NOTEPAD_64 = "::test-notepad-64";
    private static final String TEST_NOTEPAD_32 = "::test-notepad-32";

    private static boolean isTest(String exe) {
        return exe.startsWith("::test-");
    }

    /** A Winlator shortcut (.desktop) that runs D:\...\game.exe in the PCPlay setup. */
    private String desktopEntry(Container container, String exe) {
        String windowsPath = exe.equals(TEST_NOTEPAD_64) ? "C:\\windows\\system32\\notepad.exe"
                : exe.equals(TEST_NOTEPAD_32) ? "C:\\windows\\syswow64\\notepad.exe"
                : GameExe.windowsPath(exe);
        String home = getFilesDir().getPath() + "/imagefs/home/xuser";
        String prefix = home + "/.wine/dosdevices/z:" + home + "/.wine";
        // Winlator reads "\\\\" in the file as one backslash.
        String escaped = windowsPath.replace("\\", "\\\\\\\\");
        String name = clean(title, 60).replaceAll("[\\[\\]=\\r\\n]", " ");
        return "[Desktop Entry]\n"
                + "Name=" + (name.isEmpty() ? "Game" : name) + "\n"
                + "Exec=env WINEPREFIX=\"" + prefix + "\" wine " + escaped + "\n"
                + "Type=Application\n"
                + "StartupNotify=true\n"
                + "Icon=\n"
                + "StartupWMClass=" + (isTest(exe) ? "notepad.exe" : new File(exe).getName()) + "\n\n"
                + "[Extra Data]\n"
                + "container_id=" + container.id + "\n"
                + "lc_all=" + GAME_LOCALE + "\n"
                + "wincomponents=" + WIN_COMPONENTS + "\n"
                + (dxWrapper != null ? "dxwrapper=" + dxWrapper + "\n" : "")
                + (turnip ? "wrapperGraphicsDriverVersion=" + TURNIP_DRIVER + "\n" : "")
                + (turnip && "dxvk".equals(dxWrapper)
                        ? "dxwrapperConfig=" + Container.DEFAULT_DXWRAPPERCONFIG.replaceFirst(
                                "^version=[^,]*", "version=" + TURNIP_DXVK) + "\n"
                        : "");
    }

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    /** The game screen closed within seconds: ask for the program again next time. */
    static void markEarlyExit(android.content.Context context, String gameId) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_EARLY_EXIT + gameId, true).commit();
    }

    @Override
    protected void onDestroy() {
        cancelled.set(true);
        worker.shutdownNow();
        release();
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
        heading.setText("Windows game");
        root.addView(heading);

        status = new TextView(this);
        status.setTextSize(16);
        status.setPadding(0, dp(12), 0, dp(12));
        status.setText("Getting the game ready…");
        root.addView(status);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setIndeterminate(true);
        bar.setMax(100);
        root.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        button = new Button(this);
        button.setText(android.R.string.cancel);
        button.setOnClickListener(v -> {
            cancelled.set(true);
            finish();
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(16);
        root.addView(button, lp);

        setContentView(root);
    }

    private void post(String text, int percent) {
        main.post(() -> {
            status.setText(text);
            if (percent < 0) {
                bar.setIndeterminate(true);
            } else {
                bar.setIndeterminate(false);
                bar.setProgress(percent);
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
    }

    private boolean diagnosticsAllowed() {
        return (getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    /** A string value from PCPlay's profile JSON, or null. Broken JSON is ignored. */
    static String profileString(String json, String key) {
        if (json == null || json.length() > 8_192) {
            return null;
        }
        try {
            String value = new JSONObject(json).optString(key, "");
            return value.isEmpty() || value.length() > 1_024 ? null : value;
        } catch (Exception broken) {
            return null;
        }
    }

    /** Removes control characters and limits length before showing outside text. */
    static String clean(String raw, int max) {
        if (raw == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < raw.length() && sb.length() < max; i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c == 0x7F || (c >= '\u202A' && c <= '\u202E') || (c >= '\u2066' && c <= '\u2069')) {
                continue;
            }
            sb.append(c);
        }
        return sb.toString().trim();
    }
}
