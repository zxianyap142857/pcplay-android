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

    private Diagnostics() {}

    static void writeStartInfo(Context context, File root, String exe, int linked) {
        StringBuilder out = new StringBuilder();
        out.append("exe: ").append(exe).append('\n');
        out.append("files read in place: ").append(linked).append('\n');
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
        out.append("\n--- start\n").append(head(new File(context.getFilesDir(), START_INFO), 12));
        File log = new File(context.getFilesDir(), PcPlaySession.WINE_LOG);
        if (!log.isFile()) {
            log = new File(context.getFilesDir(), PcPlaySession.PREVIOUS_WINE_LOG);
        }
        out.append("\n--- wine (errors and last lines)\n").append(important(log));
        return out.toString();
    }

    /** Full log: everything above plus the whole Wine log. */
    static String collect(Context context) {
        StringBuilder out = new StringBuilder(collectShort(context));
        out.append("\n--- full start info\n").append(head(new File(context.getFilesDir(), START_INFO), 400));
        File log = new File(context.getFilesDir(), PcPlaySession.WINE_LOG);
        out.append("\n--- full wine log\n").append(head(log, 4_000));
        return out.toString();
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
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                String lower = line.toLowerCase(Locale.ROOT);
                if ((lower.contains("err:") || lower.contains("not found") || lower.contains("exception"))
                        && errorCount < SHORT_LINES) {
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
        StringBuilder out = new StringBuilder(errors);
        out.append("... last lines:\n");
        for (String l : last) {
            out.append(l).append('\n');
        }
        return out.toString();
    }
}
