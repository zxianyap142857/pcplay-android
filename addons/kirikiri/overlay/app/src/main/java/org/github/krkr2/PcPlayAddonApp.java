package org.github.krkr2;

import android.app.Application;
import android.content.pm.ApplicationInfo;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

/**
 * Game process: hands the linked game files to the engine (all builds).
 *
 * Test builds only: if the add-on crashes, keep the error on the phone so the
 * next launch can show it. Release builds record nothing.
 * Part of the PCPlay KiriKiri add-on overlay.
 */
public final class PcPlayAddonApp extends Application {
    static final String CRASH_FILE = "last-crash.txt";
    static final String ENGINE_LOG_FILE = "engine-log.txt";

    @Override
    public void onCreate() {
        super.onCreate();
        // The game screen runs in its own process. Before the engine starts
        // there, open the big game files it reads from PCPlay's folder.
        if (Application.getProcessName().endsWith(":game")) {
            PcPlayLinks.openForEngine(this);
        }
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            return;
        }
        // The engine (patched in test builds) also writes its log to this file,
        // because some phones hide app logs from logcat.
        try {
            android.system.Os.setenv("PCPLAY_KRKR2_LOG",
                    new File(getFilesDir(), ENGINE_LOG_FILE).getPath(), true);
        } catch (Exception ignored) {
            // Diagnostics only.
        }
        final Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        final File file = new File(getFilesDir(), CRASH_FILE);
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (FileOutputStream out = new FileOutputStream(file)) {
                StringWriter sw = new StringWriter();
                error.printStackTrace(new PrintWriter(sw));
                String text = "Process: " + android.app.Application.getProcessName()
                        + "\nThread: " + thread.getName() + "\n\n" + sw;
                out.write(text.substring(0, Math.min(text.length(), 64_000)).getBytes(StandardCharsets.UTF_8));
            } catch (Throwable ignored) {
                // Never let crash recording cause a second crash.
            }
            if (previous != null) {
                previous.uncaughtException(thread, error);
            }
        });
    }
}
