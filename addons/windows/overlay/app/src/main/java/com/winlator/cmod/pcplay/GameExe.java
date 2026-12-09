package com.winlator.cmod.pcplay;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Picks the program that starts the game. The person can choose another one
 * in PCPlay (profile key {@code windowsExe}); otherwise the add-on takes the
 * biggest .exe near the top of the folder that is not a setup, settings or
 * uninstall tool. Part of the PCPlay Windows add-on overlay.
 */
final class GameExe {
    static final String PROFILE_KEY = "windowsExe";
    private static final int MAX_DEPTH = 2;
    private static final int MAX_SEEN = 2_000;

    /** Programs that come with games but do not start them. */
    private static final String[] NOT_THE_GAME = {
            "unins", "uninst", "setup", "install", "config", "setting", "vcredist", "vc_redist",
            "dxsetup", "dxwebsetup", "directx", "crash", "update", "patch", "autorun", "regist",
            "readme", "manual", "dotnet", "oalinst", "sysinfo", "physx", "ue4prereq", "notification_helper",
            "設定", "環境", "アンインストール", "インストール", "削除"};

    private GameExe() {}

    /** A path relative to [root] with forward slashes, or null when none fits. */
    static String pick(File root, String chosen) throws IOException {
        if (chosen != null && !chosen.isEmpty()) {
            String clean = chosen.replace('\\', '/');
            if (clean.toLowerCase(Locale.ROOT).endsWith(".exe")) {
                File file = GameMirror.inside(root, clean);
                if (file.isFile()) {
                    return clean;
                }
            }
        }
        List<String[]> found = new ArrayList<>(); // {relative path, depth}
        collect(root, "", 0, found);
        String best = null;
        long bestScore = Long.MIN_VALUE;
        for (String[] candidate : found) {
            String name = new File(candidate[0]).getName().toLowerCase(Locale.ROOT);
            if (isTool(name)) {
                continue;
            }
            long size = new File(root, candidate[0]).length();
            int depth = Integer.parseInt(candidate[1]);
            // Top-level programs first, then the biggest.
            long score = size - depth * (1L << 40);
            if (score > bestScore) {
                bestScore = score;
                best = candidate[0];
            }
        }
        return best;
    }

    static boolean isTool(String lowerName) {
        for (String word : NOT_THE_GAME) {
            if (lowerName.contains(word)) {
                return true;
            }
        }
        return false;
    }

    private static void collect(File dir, String prefix, int depth, List<String[]> out) {
        File[] files = dir.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (out.size() >= MAX_SEEN) {
                return;
            }
            String rel = prefix.isEmpty() ? f.getName() : prefix + "/" + f.getName();
            if (f.isDirectory()) {
                if (depth < MAX_DEPTH) {
                    collect(f, rel, depth + 1, out);
                }
            } else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".exe")) {
                out.add(new String[]{rel, String.valueOf(depth)});
            }
        }
    }

    /** "dir/Game.exe" as Wine sees it on drive D: ("D:\dir\Game.exe"). */
    static String windowsPath(String relative) {
        return "D:\\" + relative.replace('/', '\\');
    }
}
