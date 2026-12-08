package org.github.krkr2;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Finds what to hand the engine as the game: the folder with startup.tjs or
 * data.xp3, a data.xp3 spelled in other letter case, a Windows .exe with the
 * game data built in (common for commercial KiriKiri games), or a subfolder
 * that holds the game. krkr2 itself accepts only an exact "data.xp3" or
 * "startup.tjs" in the folder it is given, or one archive file.
 * Part of the PCPlay KiriKiri add-on overlay.
 */
final class GameEntry {
    /** "XP3\r\n \n\u001a\u008bg\u0001": the start of every XP3 archive. */
    private static final byte[] XP3_MARK = {
            0x58, 0x50, 0x33, 0x0d, 0x0a, 0x20, 0x0a, 0x1a, (byte) 0x8b, 0x67, 0x01};
    private static final int READ_SIZE = 256 * 1024;
    private static final long MAX_EXE_SCAN_BYTES = 1L << 30; // 1 GiB
    private static final int MAX_SUBFOLDER_DEPTH = 2;
    private static final int MAX_FOLDERS_CHECKED = 200;

    private GameEntry() {
    }

    /** The path to pass to the engine, or null when nothing playable is found. */
    static String find(File root) {
        String here = inFolder(root);
        if (here != null) {
            return here;
        }
        File exe = exeWithData(root);
        if (exe != null) {
            return exe.getPath();
        }
        int[] budget = {MAX_FOLDERS_CHECKED};
        return inSubfolders(root, 1, budget);
    }

    /**
     * The game's own Windows .exe for System.exeName, or null. Some games
     * check that name and refuse to start when it is not their .exe.
     */
    static File gameExe(File root, String entry) {
        File start = new File(entry);
        if (start.isFile() && isGameExeName(start.getName())) {
            return start;
        }
        File dir = start.isDirectory() ? start : start.getParentFile();
        File exe = dir == null ? null : biggestExe(dir);
        if (exe == null && !root.equals(dir)) {
            exe = biggestExe(root);
        }
        return exe;
    }

    /**
     * True when the game ships a .tpm plugin next to its start. Those are
     * Windows-only, and usually decrypt the game's archives.
     */
    static boolean hasWindowsDataPlugin(File root, String entry) {
        File start = new File(entry);
        File dir = start.isDirectory() ? start : start.getParentFile();
        return hasTpm(root) || (dir != null && !dir.equals(root) && hasTpm(dir));
    }

    private static boolean hasTpm(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return false;
        }
        for (File f : files) {
            if (f.isFile() && f.getName().toLowerCase(Locale.ROOT).endsWith(".tpm")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isGameExeName(String fileName) {
        String name = fileName.toLowerCase(Locale.ROOT);
        return name.endsWith(".exe") && !name.startsWith("unins");
    }

    private static File biggestExe(File dir) {
        File[] files = dir.listFiles();
        File best = null;
        if (files == null) {
            return null;
        }
        for (File f : files) {
            if (f.isFile() && isGameExeName(f.getName())
                    && (best == null || f.length() > best.length())) {
                best = f;
            }
        }
        return best;
    }

    /** startup.tjs or data.xp3 directly in [dir], any letter case. */
    private static String inFolder(File dir) {
        if (new File(dir, "startup.tjs").isFile() || new File(dir, "data.xp3").isFile()) {
            return dir.getPath();
        }
        File[] files = dir.listFiles();
        if (files == null) {
            return null;
        }
        for (File f : files) {
            if (f.isFile() && f.getName().toLowerCase(Locale.ROOT).equals("data.xp3")) {
                return f.getPath(); // e.g. Data.xp3: open the archive itself
            }
        }
        return null;
    }

    private static String inSubfolders(File dir, int depth, int[] budget) {
        if (depth > MAX_SUBFOLDER_DEPTH) {
            return null;
        }
        File[] children = dir.listFiles(File::isDirectory);
        if (children == null) {
            return null;
        }
        Arrays.sort(children, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        for (File child : children) {
            String name = child.getName().toLowerCase(Locale.ROOT);
            if (name.equals("savedata") || name.startsWith(".") || --budget[0] < 0) {
                continue;
            }
            String found = inFolder(child);
            if (found == null) {
                found = inSubfolders(child, depth + 1, budget);
            }
            if (found != null) {
                return found;
            }
        }
        return null;
    }

    /** The biggest .exe in [dir] that has an XP3 archive built in. */
    private static File exeWithData(File dir) {
        File[] files = dir.listFiles();
        if (files == null) {
            return null;
        }
        List<File> exes = new ArrayList<>();
        for (File f : files) {
            if (f.isFile() && isGameExeName(f.getName())) {
                exes.add(f);
            }
        }
        exes.sort((a, b) -> Long.compare(b.length(), a.length()));
        for (File exe : exes) {
            if (hasXp3Inside(exe)) {
                return exe;
            }
        }
        return null;
    }

    /** Same search as the engine: the mark sits on a 16-byte boundary after the "MZ" header. */
    static boolean hasXp3Inside(File exe) {
        try (InputStream in = new FileInputStream(exe)) {
            byte[] buf = new byte[READ_SIZE + 16];
            int head = readFully(in, buf, 0, 16);
            if (head < 2 || buf[0] != 'M' || buf[1] != 'Z') {
                return false;
            }
            long scanned = 16;
            int carry = 0; // bytes kept from the previous block
            while (scanned < MAX_EXE_SCAN_BYTES) {
                int read = readFully(in, buf, carry, READ_SIZE);
                int have = carry + read;
                // Offsets in buf are 16-aligned in the file because every block
                // starts on a 16-byte boundary (16 + n * READ_SIZE).
                for (int p = 0; p + XP3_MARK.length <= have; p += 16) {
                    if (matches(buf, p)) {
                        return true;
                    }
                }
                if (read < READ_SIZE) {
                    return false;
                }
                // Keep the tail so a mark split between blocks is still found.
                int keepFrom = have - (have % 16 == 0 ? 16 : have % 16);
                carry = have - keepFrom;
                System.arraycopy(buf, keepFrom, buf, 0, carry);
                scanned += read;
            }
        } catch (IOException | SecurityException e) {
            return false;
        }
        return false;
    }

    private static boolean matches(byte[] buf, int at) {
        for (int i = 0; i < XP3_MARK.length; i++) {
            if (buf[at + i] != XP3_MARK[i]) {
                return false;
            }
        }
        return true;
    }

    private static int readFully(InputStream in, byte[] buf, int off, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, off + total, len - total);
            if (n < 0) {
                break;
            }
            total += n;
        }
        return total;
    }
}
