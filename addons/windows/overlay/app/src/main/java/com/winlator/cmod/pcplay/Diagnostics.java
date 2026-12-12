package com.winlator.cmod.pcplay;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Locale;

/**
 * Test builds only: what is needed to see why a Windows game did not start.
 * File names, sizes and Wine's own messages; never file contents. Everything
 * stays on the phone unless the person copies it. Part of the PCPlay Windows
 * add-on overlay.
 */
final class Diagnostics {
    static final String START_INFO = "start-info.txt";
    private static final int SHORT_LINES = 80;
    private static final int MAX_LISTED = 300;

    /** Test builds: the graphics choice for this start, for the log. */
    static volatile String graphics = "dxvk";

    private Diagnostics() {}

    static void writeStartInfo(Context context, File root, String exe, int linked) {
        StringBuilder out = new StringBuilder();
        out.append("exe: ").append(exe).append('\n');
        out.append("emulation: ").append(new String[]{"normal", "full safe", "exact (no dynarec)", "light safe", "medium safe", "fast"}[
                Math.max(0, Math.min(5, PcPlaySession.emulationMode()))]).append('\n');
        out.append("graphics: ").append(graphics).append('\n');
        out.append("files read in place: ").append(linked).append('\n');
        out.append(fonts(context)).append('\n');
        int[] left = {MAX_LISTED};
        list(root, "", 0, left, out);
        if (left[0] <= 0) {
            out.append("... (list cut at ").append(MAX_LISTED).append(" entries)\n");
        }
        try (Writer w = new OutputStreamWriter(new FileOutputStream(new File(context.getFilesDir(), START_INFO)),
                StandardCharsets.UTF_8)) {
            w.write(out.toString());
        } catch (IOException | SecurityException ignored) {
            // Test-only aid; the game still starts.
        }
    }

    /** How many fonts Windows has, and the names of the Japanese/Chinese ones. */
    private static String fonts(Context context) {
        File dir = new File(context.getFilesDir(), "imagefs/home/xuser/.wine/drive_c/windows/Fonts");
        File[] files = dir.listFiles();
        if (files == null) {
            return "fonts: (no Fonts folder)";
        }
        StringBuilder asian = new StringBuilder();
        for (File f : files) {
            String n = f.getName();
            String l = n.toLowerCase(Locale.ROOT);
            boolean wanted = l.contains("goth") || l.contains("mincho") || l.contains("yasashisa")
                    || l.contains("han") || l.contains("noto") || l.contains("ipa") || l.contains("msyh")
                    || n.chars().anyMatch(c -> c > 0x2e80);
            if (wanted && asian.length() < 400) {
                asian.append(asian.length() == 0 ? "" : ", ").append(n);
            }
        }
        return "fonts: " + files.length + " in C:\\windows\\Fonts; Asian: " + (asian.length() == 0 ? "none" : asian);
    }

    private static void list(File dir, String prefix, int depth, int[] left, StringBuilder out) {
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
                if (depth < 1) {
                    list(f, name + "/", depth + 1, left, out);
                }
            } else {
                out.append(name).append("  ").append(f.length()).append('\n');
            }
        }
    }

    /** Short log: versions, the start info, and Wine's error lines. */
    static String collectShort(Context context) {
        StringBuilder out = new StringBuilder();
        out.append("PCPlay Windows add-on ").append(version(context)).append('\n');
        out.append("Phone: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                .append(", Android ").append(Build.VERSION.RELEASE).append(", ")
                .append(Build.VERSION.SDK_INT >= 31 ? Build.SOC_MODEL : Build.HARDWARE).append('\n');
        FileBroker broker = PcPlaySession.broker();
        if (broker != null) {
            out.append("In-place files: ").append(broker.linkedCount()).append(" listed, ")
                    .append(broker.servedCount()).append(" opened, ")
                    .append(broker.refusedCount()).append(" refused\n");
        }
        out.append("\n--- start\n").append(head(new File(context.getFilesDir(), START_INFO), 40));
        File log = new File(context.getFilesDir(), PcPlaySession.WINE_LOG);
        if (!log.isFile()) {
            log = new File(context.getFilesDir(), PcPlaySession.PREVIOUS_WINE_LOG);
        }
        out.append("\n--- wine (errors and last lines)\n").append(important(log));
        File crash = new File(context.getFilesDir(), PcPlaySession.CRASH_FILE);
        if (crash.isFile()) {
            out.append("\n--- add-on crash\n").append(head(crash, 40));
        }
        out.append("\n--- how the add-on ended\n").append(exitInfo(context));
        out.append("\n--- system log (add-on and Wine start)\n").append(logcat(true, 120));
        return out.toString();
    }

    /** Full log: everything above plus the whole Wine log. */
    static String collect(Context context) {
        StringBuilder out = new StringBuilder(collectShort(context));
        out.append("\n--- full start info\n").append(head(new File(context.getFilesDir(), START_INFO), 400));
        File log = new File(context.getFilesDir(), PcPlaySession.WINE_LOG);
        out.append("\n--- full wine log\n").append(head(log, 4_000));
        out.append("\n--- full system log\n").append(logcat(false, 1_500));
        return out.toString();
    }

    /** Why Android ended the add-on's process (Android 11+). */
    private static String exitInfo(Context context) {
        if (Build.VERSION.SDK_INT < 30) {
            return "Not available before Android 11.\n";
        }
        StringBuilder sb = new StringBuilder();
        try {
            android.app.ActivityManager am = context.getSystemService(android.app.ActivityManager.class);
            for (android.app.ApplicationExitInfo info : am.getHistoricalProcessExitReasons(context.getPackageName(), 0, 3)) {
                sb.append(new java.util.Date(info.getTimestamp())).append("  reason=").append(info.getReason())
                        .append("  status=").append(info.getStatus()).append("  ")
                        .append(info.getDescription()).append('\n');
            }
        } catch (Exception e) {
            sb.append("Could not read exit reasons.\n");
        }
        return sb.length() == 0 ? "No record.\n" : sb.toString();
    }

    /** Tags that matter when a game does not start. */
    private static final String[] TAGS = {
            "AndroidRuntime", "ProcessHelper", "XServerDisplayActivity", "BionicProgramLauncher",
            "GuestProgramLauncher", "PCPlayWindows", "ImageFs", "ContainerManager", "linker", "DEBUG",
            "XEnvironment", "WinHandler", "System.err"};

    /**
     * This app's own recent log lines (Android only lets an app read its own).
     * [important] keeps warnings, errors and the start-up tags, and shortens
     * long lines (Winlator logs the whole environment).
     */
    private static String logcat(boolean important, int maxLines) {
        ArrayDeque<String> lines = new ArrayDeque<>();
        try {
            java.lang.Process p = new ProcessBuilder("logcat", "-d", "-t", "4000", "-v", "time")
                    .redirectErrorStream(true).start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = r.readLine()) != null; ) {
                    if (important && !isImportant(line)) {
                        continue;
                    }
                    lines.addLast(line.length() > 400 ? line.substring(0, 400) + "…" : line);
                    if (lines.size() > maxLines) {
                        lines.removeFirst();
                    }
                }
            }
        } catch (Exception e) {
            return "(could not read)\n";
        }
        if (lines.isEmpty()) {
            return "(empty: this phone hides app logs)\n";
        }
        StringBuilder sb = new StringBuilder();
        for (String l : lines) {
            sb.append(l).append('\n');
        }
        return sb.toString();
    }

    private static boolean isImportant(String line) {
        // "-v time" lines look like: "12-09 23:00:01.123 E/Tag( 123): message"
        int slash = line.indexOf('/', 19);
        if (slash > 19) {
            char level = line.charAt(slash - 1);
            if (level == 'E' || level == 'F' || level == 'W') {
                return true;
            }
        }
        for (String tag : TAGS) {
            if (line.contains("/" + tag)) {
                return true;
            }
        }
        return false;
    }

    private static String version(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private static String head(File file, int maxLines) {
        if (!file.isFile()) {
            return "(none)\n";
        }
        StringBuilder out = new StringBuilder();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            int n = 0;
            while ((line = in.readLine()) != null && n++ < maxLines) {
                out.append(line).append('\n');
            }
        } catch (IOException e) {
            out.append("(could not read)\n");
        }
        return out.toString();
    }

    /** Lines with "err:" or that mention a missing DLL, plus the last lines. */
    private static String important(File file) {
        if (!file.isFile()) {
            return "(none)\n";
        }
        ArrayDeque<String> last = new ArrayDeque<>();
        StringBuilder errors = new StringBuilder();
        int errorCount = 0;
        // Locale and text: the locale Wine picked, and how the game's own
        // (non-English) text was turned into letters, with which code page.
        StringBuilder text = new StringBuilder();
        int textCount = 0;
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                String lower = line.toLowerCase(Locale.ROOT);
                if (lower.contains("trace:")) {
                    // Kept trace lines (see PcPlaySession.keepTrace): the locale,
                    // the fonts the game asked for ("=> ") and the font Wine chose.
                    // Every Wine program asks for the same system fonts: the
                    // same request from another program is shown once.
                    String same = line.replaceFirst("^[0-9a-f]{4}:", "").replaceFirst("=> 0x[0-9a-f]+", "");
                    if (textCount < 60 && seen.add(same)) {
                        text.append(line.length() > 300 ? line.substring(0, 300) : line).append('\n');
                        textCount++;
                    }
                    continue;
                }
                boolean wanted = lower.contains("err:") || lower.contains("not found") || lower.contains("exception")
                        || lower.startsWith("pcplay-files") || lower.contains(":msgbox:")
                        || lower.contains(":seh:");
                // The same message over and over is shown once.
                if (wanted && !seen.add(line)) {
                    continue;
                }
                if (wanted && errorCount < SHORT_LINES) {
                    errors.append(line.length() > 300 ? line.substring(0, 300) : line).append('\n');
                    errorCount++;
                }
                last.addLast(line.length() > 300 ? line.substring(0, 300) : line);
                if (last.size() > 30) {
                    last.removeFirst();
                }
            }
        } catch (IOException e) {
            return "(could not read)\n";
        }
        StringBuilder out = new StringBuilder();
        if (text.length() > 0) {
            out.append("... locale and fonts:\n").append(text);
        }
        out.append(errors);
        out.append("... last lines:\n");
        for (String l : last) {
            out.append(l).append('\n');
        }
        return out.toString();
    }
}
