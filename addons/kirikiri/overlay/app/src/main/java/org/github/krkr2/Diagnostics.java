package org.github.krkr2;

import android.content.Context;

import java.io.File;

/**
 * Test builds only: gathers what is needed to see why a game stopped.
 * Everything stays on the phone unless the user copies it.
 * Part of the PCPlay KiriKiri add-on overlay.
 */
final class Diagnostics {
    static final String ENGINE_LOG = PcPlayAddonApp.ENGINE_LOG_FILE;
    static final String PREVIOUS_ENGINE_LOG = "engine-log-previous.txt";

    private Diagnostics() {}

    /** Call before starting a game: keeps the last run's log as "previous". */
    static void rotate(Context context) {
        File current = new File(context.getFilesDir(), ENGINE_LOG);
        File previous = new File(context.getFilesDir(), PREVIOUS_ENGINE_LOG);
        if (current.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            previous.delete();
            //noinspection ResultOfMethodCallIgnored
            current.renameTo(previous);
        }
    }

    /** Exit reasons, the newest engine log (or the previous one) and logcat. */
    static String collect(Context context) {
        File current = new File(context.getFilesDir(), ENGINE_LOG);
        File previous = new File(context.getFilesDir(), PREVIOUS_ENGINE_LOG);
        StringBuilder out = new StringBuilder();
        out.append("== How the game process ended ==\n").append(exitInfo(context)).append('\n');
        if (current.isFile()) {
            out.append("== Engine log (latest run) ==\n").append(tail(current, 60_000)).append('\n');
        } else {
            out.append("== Engine log (previous run) ==\n").append(tail(previous, 60_000)).append('\n');
        }
        out.append("== System log ==\n").append(logcat());
        return out.toString();
    }

    /** Why Android ended the game process (Android 11+). */
    private static String exitInfo(Context context) {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            return "Not available before Android 11.\n";
        }
        StringBuilder sb = new StringBuilder();
        try {
            android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
            for (android.app.ApplicationExitInfo info : am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 4)) {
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

}
