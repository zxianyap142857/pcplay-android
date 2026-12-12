package com.winlator.cmod.pcplay;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;

import com.winlator.cmod.core.Callback;
import com.winlator.cmod.core.EnvVars;
import com.winlator.cmod.core.ProcessHelper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * The game PCPlay started, while it runs. Winlator's own code calls in here
 * through small source patches (see addons/windows/patches):
 *
 * - {@link #addEnv}: Wine processes get the file broker (in-place game files).
 * - {@link #onGameScreenExit}: leaving the game closes the add-on instead of
 *   opening Winlator's own home screen.
 * - {@link #isActive}: the game screen shows PCPlay's ESC button.
 *
 * Part of the PCPlay Windows add-on overlay.
 */
public final class PcPlaySession {
    static final String WINE_LOG = "wine-log.txt";
    static final String PREVIOUS_WINE_LOG = "wine-log-previous.txt";
    private static final long MAX_WINE_LOG_BYTES = 2L << 20; // 2 MiB

    /**
     * Wine's trace lines come by the thousand (one per letter drawn); only the
     * ones that say which font was asked for and which font was used are kept.
     */
    static boolean keepTrace(String line) {
        if (line.startsWith("    ") && line.contains(" = ")) {
            return false; // the rest of a font trace (text metrics, one line each)
        }
        if (!line.contains("trace:")) {
            return true;
        }
        return line.contains("init_locale") || line.contains("Chosen:") || line.contains("substituting")
                || line.contains("associated_charset")
                || line.contains("NtGdiHfontCreate");
    }
    static final String PRELOAD_LIBRARY = "libpcplayfiles.so";
    /** The same library built for x86_64, for the emulated Wine (asset, copied out at start). */
    static final String PRELOAD_LIBRARY_X64_ASSET = "pcplay/libpcplayfiles-x64.so";
    static final String CRASH_FILE = "last-crash.txt";
    /** A game screen that closes this soon after the start most likely failed. */
    private static final long EARLY_EXIT_MS = 30_000;

    private static volatile boolean active;
    private static volatile FileBroker broker;
    private static volatile String nativeLibraryDir;
    private static volatile String x64Library;
    private static volatile Callback<String> wineLog;
    private static volatile long startedAt;
    private static volatile String gameId;
    private static volatile boolean crashHandlerSet;
    private static volatile boolean testBuild;
    /**
     * Box64 emulation: 0 normal (default), 1 full safe (copy protections such
     * as PlayDRM freeze in normal mode), 2 no dynarec, 3 light safe,
     * 4 medium safe. Chosen per game and remembered.
     */
    private static volatile int emulationMode;

    private PcPlaySession() {}

    static void begin(Context context, FileBroker fileBroker, String startedGameId) {
        end();
        gameId = startedGameId;
        broker = fileBroker;
        nativeLibraryDir = context.getApplicationInfo().nativeLibraryDir;
        x64Library = copyX64Library(context);
        active = true;
        startedAt = android.os.SystemClock.elapsedRealtime();
        testBuild = debuggable(context);
        if (testBuild) {
            startWineLog(context);
            recordCrashes(context.getApplicationContext());
        }
    }

    static void end() {
        active = false;
        FileBroker b = broker;
        broker = null;
        if (b != null) {
            b.stop();
        }
        Callback<String> log = wineLog;
        wineLog = null;
        if (log != null) {
            ProcessHelper.removeDebugCallback(log);
        }
    }

    static void setEmulationMode(int mode) {
        emulationMode = mode;
    }

    static int emulationMode() {
        return emulationMode;
    }

    public static boolean isActive() {
        return active;
    }

    static FileBroker broker() {
        return broker;
    }

    /** Called by the patched Wine launcher just before Wine starts. */
    public static void addEnv(EnvVars envVars) {
        if (active && (emulationMode == 1 || emulationMode == 3 || emulationMode == 4)) {
            // Careful translation for self-modifying, packed or protected programs.
            // 3 (light) and 4 (medium) keep only part of it, to find what the
            // protection needs: full safe mode is slow.
            envVars.put("BOX64_DYNAREC_DIRTY", "0");
            envVars.put("BOX64_DYNAREC_NATIVEFLAGS", "0");
            if (emulationMode == 4 || emulationMode == 1) {
                envVars.put("BOX64_DYNAREC_STRONGMEM", emulationMode == 1 ? "3" : "2");
            }
            if (emulationMode == 1) {
                envVars.put("BOX64_DYNAREC_SAFEFLAGS", "2");
                envVars.put("BOX64_DYNAREC_BIGBLOCK", "0");
                envVars.put("BOX64_DYNAREC_CALLRET", "0");
                envVars.put("BOX64_DYNAREC_FORWARD", "0");
                envVars.put("BOX64_DYNAREC_X87DOUBLE", "1");
                envVars.put("BOX64_DYNAREC_FASTNAN", "0");
                envVars.put("BOX64_DYNAREC_FASTROUND", "0");
            }
        }
        if (active && emulationMode == 5) {
            // Fast: Winlator's "Performance" Box64 preset (the default is its
            // slower "Compatibility" preset). For games that run but lag.
            envVars.put("BOX64_DYNAREC_SAFEFLAGS", "1");
            envVars.put("BOX64_DYNAREC_FASTNAN", "1");
            envVars.put("BOX64_DYNAREC_FASTROUND", "1");
            envVars.put("BOX64_DYNAREC_X87DOUBLE", "0");
            envVars.put("BOX64_DYNAREC_BIGBLOCK", "3");
            envVars.put("BOX64_DYNAREC_STRONGMEM", "0");
            envVars.put("BOX64_DYNAREC_FORWARD", "512");
            envVars.put("BOX64_DYNAREC_CALLRET", "1");
            envVars.put("BOX64_UNITYPLAYER", "0");
            envVars.put("BOX64_MMAP32", "1");
        }
        if (active && testBuild) {
            // Test builds: keep Wine's own error messages (Winlator turns them all
            // off), and let the file library say what it does, for the log screen.
            // loaddll: which DLLs the game loads (graphics, movies); msgbox: the
            // text of any message box; seh: crashes inside the game.
            // No trace channels here: Wine writes a trace line for every letter
            // drawn, and the game slows down more the longer it runs. For a
            // one-off font check add ",trace+font" (keepTrace keeps the useful lines).
            envVars.put("WINEDEBUG", "err+all,warn+module,fixme-all");
            envVars.put("PCPLAY_FILES_LOG", "1");
            if (emulationMode == 2) {
                envVars.put("BOX64_DYNAREC", "0");
            }
            FileBroker fb = broker;
            if (fb != null && fb.gameDir() != null) {
                envVars.put("PCPLAY_GAME_DIR", fb.gameDir());
            }
        }
        if (!active) {
            return;
        }
        String x64 = x64Library;
        if (x64 != null) {
            // The emulated Wine (x86_64): reads big game files in place (Box64
            // calls some C library functions past LD_PRELOAD), and tells Wine
            // the game's locale, which Android's C library cannot set.
            appendPath(envVars, "BOX64_LD_PRELOAD", x64);
        }
        FileBroker b = broker;
        String libDir = nativeLibraryDir;
        if (b == null || libDir == null || b.linkedCount() == 0) {
            return;
        }
        File library = new File(libDir, PRELOAD_LIBRARY);
        if (library.isFile()) {
            // Box64 itself (arm64).
            appendPath(envVars, "LD_PRELOAD", library.getPath());
        }
        envVars.put("PCPLAY_FILES_MAP", b.mapPath());
        envVars.put("PCPLAY_FILES_SOCKET", b.socketName());
    }

    private static void appendPath(EnvVars envVars, String name, String path) {
        String current = envVars.get(name);
        envVars.put(name, current == null || current.isEmpty() ? path : current + ":" + path);
    }

    /** Copies the x86_64 library out of the APK (assets cannot be loaded in place). */
    private static String copyX64Library(Context context) {
        File dir = new File(context.getFilesDir(), "pcplay");
        File out = new File(dir, "libpcplayfiles-x64.so");
        File part = new File(dir, "libpcplayfiles-x64.so.part");
        try {
            if (!dir.isDirectory() && !dir.mkdirs()) {
                return null;
            }
            try (java.io.InputStream in = context.getAssets().open(PRELOAD_LIBRARY_X64_ASSET);
                 FileOutputStream os = new FileOutputStream(part)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                }
                os.getFD().sync();
            }
            if (!part.renameTo(out)) {
                return null;
            }
            //noinspection ResultOfMethodCallIgnored
            out.setReadable(true, true);
            return out.getPath();
        } catch (IOException e) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return null;
        }
    }

    /**
     * Called by the patched AppUtils.restartApplication when the game screen
     * closes. Returns true when PCPlay started the game: the add-on then
     * closes completely, and PCPlay comes back.
     */
    public static boolean onGameScreenExit(Context context) {
        if (!active) {
            return false;
        }
        long ranFor = android.os.SystemClock.elapsedRealtime() - startedAt;
        end();
        ProcessHelper.terminateAllWineProcesses();
        if (ranFor < EARLY_EXIT_MS && gameId != null) {
            // Next start asks again which program starts the game.
            RunGameActivity.markEarlyExit(context, gameId);
        }
        if (debuggable(context) && ranFor < EARLY_EXIT_MS) {
            // Test builds: the game closed right after it started. Show the
            // log screen (in a fresh process) instead of going back silently.
            try {
                context.startActivity(new android.content.Intent(context, LogActivity.class)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(LogActivity.EXTRA_EARLY_EXIT_SECONDS, (int) (ranFor / 1000)));
            } catch (RuntimeException ignored) {
                // Log screen not available; just close.
            }
        }
        if (context instanceof Activity) {
            ((Activity) context).finishAffinity();
        }
        // Wine's helper threads and sockets belong to this process; a clean
        // process is the simplest way to make the next start reliable.
        android.os.Process.killProcess(android.os.Process.myPid());
        return true;
    }

    /** Called by the patched game screen after it cleared Wine's output listeners. */
    public static void restoreWineLog() {
        Callback<String> log = wineLog;
        if (active && log != null) {
            ProcessHelper.addDebugCallback(log);
        }
    }

    static boolean debuggable(Context context) {
        return (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    /** Test builds only: keep an add-on crash on the phone for the log screen. */
    private static void recordCrashes(Context context) {
        if (crashHandlerSet) {
            return;
        }
        crashHandlerSet = true;
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        final File file = new File(context.getFilesDir(), CRASH_FILE);
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (FileOutputStream out = new FileOutputStream(file)) {
                java.io.StringWriter sw = new java.io.StringWriter();
                error.printStackTrace(new java.io.PrintWriter(sw));
                String text = "Thread: " + thread.getName() + "\n" + sw;
                out.write(text.substring(0, Math.min(text.length(), 32_000)).getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                // Never let crash recording cause a second crash.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }

    /** Test builds: Wine and Box64 messages go to a small file for "Copy short log". */
    private static void startWineLog(Context context) {
        File current = new File(context.getFilesDir(), WINE_LOG);
        File previous = new File(context.getFilesDir(), PREVIOUS_WINE_LOG);
        if (current.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            previous.delete();
            //noinspection ResultOfMethodCallIgnored
            current.renameTo(previous);
        }
        final OutputStream out;
        try {
            out = new FileOutputStream(current);
        } catch (IOException e) {
            return;
        }
        final long[] written = {0};
        Callback<String> callback = line -> {
            synchronized (written) {
                if (written[0] >= MAX_WINE_LOG_BYTES || line == null || !keepTrace(line)) {
                    return;
                }
                byte[] bytes = (line + "\n").getBytes(StandardCharsets.UTF_8);
                try {
                    out.write(bytes);
                    out.flush();
                    written[0] += bytes.length;
                    if (written[0] >= MAX_WINE_LOG_BYTES) {
                        out.write("... (log cut at 2 MB)\n".getBytes(StandardCharsets.UTF_8));
                    }
                } catch (IOException ignored) {
                    written[0] = MAX_WINE_LOG_BYTES;
                }
            }
        };
        wineLog = callback;
        ProcessHelper.addDebugCallback(callback);
    }
}
