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
    static final String PRELOAD_LIBRARY = "libpcplayfiles.so";

    private static volatile boolean active;
    private static volatile FileBroker broker;
    private static volatile String nativeLibraryDir;
    private static volatile Callback<String> wineLog;

    private PcPlaySession() {}

    static void begin(Context context, FileBroker fileBroker) {
        end();
        broker = fileBroker;
        nativeLibraryDir = context.getApplicationInfo().nativeLibraryDir;
        active = true;
        if ((context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            startWineLog(context);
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

    public static boolean isActive() {
        return active;
    }

    static FileBroker broker() {
        return broker;
    }

    /** Called by the patched Wine launcher just before Wine starts. */
    public static void addEnv(EnvVars envVars) {
        FileBroker b = broker;
        String libDir = nativeLibraryDir;
        if (!active || b == null || libDir == null || b.linkedCount() == 0) {
            return;
        }
        File library = new File(libDir, PRELOAD_LIBRARY);
        if (!library.isFile()) {
            return;
        }
        String preload = envVars.get("LD_PRELOAD");
        envVars.put("LD_PRELOAD", preload == null || preload.isEmpty()
                ? library.getPath() : preload + ":" + library.getPath());
        envVars.put("PCPLAY_FILES_MAP", b.mapPath());
        envVars.put("PCPLAY_FILES_SOCKET", b.socketName());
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
        end();
        ProcessHelper.terminateAllWineProcesses();
        if (context instanceof Activity) {
            ((Activity) context).finishAffinity();
        }
        // Wine's helper threads and sockets belong to this process; a clean
        // process is the simplest way to make the next start reliable.
        android.os.Process.killProcess(android.os.Process.myPid());
        return true;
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
                if (written[0] >= MAX_WINE_LOG_BYTES || line == null) {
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
