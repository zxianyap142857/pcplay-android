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
    static final String FILE_LIST = "game-files.txt";
    private static final int MAX_LISTED = 300;
    private static final int MAX_LIST_DEPTH = 2;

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

    /**
     * Test builds: the game folder's layout, names and sizes only, so a
     * start problem can be seen without opening any game archive.
     */
    static void writeFileList(Context context, File root, String entry, String exe) {
        StringBuilder out = new StringBuilder();
        out.append("start: ").append(relative(root, entry)).append('\n');
        out.append("exeName: ").append(exe == null ? "(none, folder)" : relative(root, exe)).append('\n');
        int[] left = {MAX_LISTED};
        listFolder(root, "", 0, left, out);
        if (left[0] <= 0) {
            out.append("... (list cut at ").append(MAX_LISTED).append(" entries)\n");
        }
        try (java.io.Writer w = new java.io.OutputStreamWriter(
                new java.io.FileOutputStream(new File(context.getFilesDir(), FILE_LIST)),
                java.nio.charset.StandardCharsets.UTF_8)) {
            w.write(out.toString());
        } catch (java.io.IOException | SecurityException ignored) {
            // Test-only aid; the game still starts.
        }
    }

    private static String relative(File root, String path) {
        String base = root.getPath() + File.separator;
        return path.startsWith(base) ? path.substring(base.length()) : (path.equals(root.getPath()) ? "." : "(outside)");
    }

    private static void listFolder(File dir, String prefix, int depth, int[] left, StringBuilder out) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        java.util.Arrays.sort(files, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File f : files) {
            if (--left[0] < 0) {
                return;
            }
            String name = prefix + f.getName();
            if (f.isDirectory()) {
                out.append(name).append("/\n");
                if (depth < MAX_LIST_DEPTH && !f.getName().equalsIgnoreCase("savedata")) {
                    listFolder(f, name + "/", depth + 1, left, out);
                }
            } else {
                out.append(name).append("  ").append(f.length()).append('\n');
            }
        }
    }

    /**
     * A short log that fits in a chat message: exit reasons, the error lines of
     * the newest engine log and its last lines, without the storage probe.
     */
    static String collectShort(Context context) {
        File current = new File(context.getFilesDir(), ENGINE_LOG);
        File log = current.isFile() ? current : new File(context.getFilesDir(), PREVIOUS_ENGINE_LOG);
        StringBuilder out = new StringBuilder();
        out.append("== How the game process ended ==\n").append(exitInfo(context)).append('\n');
        String[] lines = tail(log, 400_000).split("\n");
        java.util.List<String> errors = new java.util.ArrayList<>();
        java.util.List<String> recent = new java.util.ArrayList<>();
        for (String line : lines) {
            if (line.contains("[pcplay] exists?") || line.contains("Rebuilding Auto Path")
                    || line.contains("file(s) found")) {
                continue;
            }
            String lower = line.toLowerCase(java.util.Locale.ROOT);
            if (lower.contains("error") || lower.contains("exception") || lower.contains("does not exist")
                    || lower.contains("message box") || lower.contains("failed") || line.contains("失敗")) {
                errors.add(line);
            }
            recent.add(line);
        }
        out.append("== Errors (newest 40) ==\n");
        for (int i = Math.max(0, errors.size() - 40); i < errors.size(); i++) {
            out.append(cut(errors.get(i))).append('\n');
        }
        out.append("\n== Last 80 lines ==\n");
        for (int i = Math.max(0, recent.size() - 80); i < recent.size(); i++) {
            out.append(cut(recent.get(i))).append('\n');
        }
        return out.toString();
    }

    private static String cut(String line) {
        return line.length() > 300 ? line.substring(0, 300) + "…" : line;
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
        out.append("== Game folder (names and sizes) ==\n")
                .append(tail(new File(context.getFilesDir(), FILE_LIST), 30_000)).append('\n');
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
            // Pull the readable strings out of the crash record.
            java.util.List<String> strings = new java.util.ArrayList<>();
            StringBuilder run = new StringBuilder();
            for (int i = 0; i <= n; i++) {
                char c = i < n ? (char) (data[i] & 0xff) : 0;
                if (c >= 0x20 && c < 0x7f) {
                    run.append(c);
                } else {
                    if (run.length() >= 6) {
                        strings.add(run.toString());
                    }
                    run.setLength(0);
                }
            }
            // The header (device, signal, abort message) comes first.
            int lines = 0;
            for (int i = 0; i < strings.size() && i < 12; i++, lines++) {
                sb.append("  ").append(strings.get(i)).append('\n');
            }
            // Then every frame inside the add-on's own libraries (engine code),
            // with the function name on the line before it. These say where
            // the game crashed; Android's own threads are left out.
            sb.append("  -- frames in the add-on's own code --\n");
            int ownFrames = 0;
            for (int i = 12; i < strings.size() && ownFrames < 120; i++) {
                String line = strings.get(i);
                if (line.contains("/data/app/") && line.contains(".so")) {
                    if (i > 0 && !strings.get(i - 1).contains("/data/app/")) {
                        sb.append("  ").append(strings.get(i - 1)).append('\n');
                    }
                    sb.append("  ").append(line).append('\n');
                    ownFrames++;
                }
            }
            if (ownFrames == 0) {
                sb.append("  (none found; showing the start of the record)\n");
                for (int i = 12; i < strings.size() && lines < 400; i++, lines++) {
                    sb.append("  ").append(strings.get(i)).append('\n');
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
