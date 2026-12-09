package org.yuris.kernel;

import android.content.Context;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.StructStat;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * Lets the engine read big game files from where PCPlay keeps them, instead
 * of from a second copy in the add-on.
 *
 * 1. {@link RunGameActivity} (main process) writes a session file that lists
 *    the placeholders {@link GameMirror} made and the PCPlay documents behind them.
 * 2. In the game process, before the engine starts, {@link #openForEngine}
 *    opens each document read-only and tells the engine, through a small map
 *    file, which open file stands for which placeholder. The engine patch
 *    (addons/yuris/patches/linked_files.py) then reads that file instead of the placeholder.
 *
 * The add-on can only open documents inside the one game folder PCPlay
 * granted, and only while the start screen (which holds that grant) is open.
 * Part of the PCPlay YU-RIS add-on (adapted from the KiriKiri add-on).
 */
final class PcPlayLinks {
    private static final String TAG = "PCPlayYuris";
    private static final String HEADER = "pcplay-links 1";
    private static final String SESSION_FILE = "link-session.txt";
    private static final String MAP_FILE = "linked-files.txt";
    /** Read by the engine patch. */
    static final String ENV_NAME = "PCPLAY_LINKED_FILES";
    private static final int MAX_LINKS = 20_000;

    private PcPlayLinks() {
    }

    private static File gamesRoot(Context context) {
        return new File(context.getFilesDir(), "pcplay-games");
    }

    /** Main process: records which placeholders the next game run must link. */
    static void writeSession(Context context, Uri treeUri, GameMirror.Result result) throws IOException {
        File root = gamesRoot(context);
        if (!root.isDirectory() && !root.mkdirs()) {
            throw new GameMirror.MirrorException("The add-on could not create its game folder.");
        }
        File part = new File(root, SESSION_FILE + ".part");
        try (FileOutputStream fos = new FileOutputStream(part);
             Writer out = new OutputStreamWriter(fos, StandardCharsets.UTF_8)) {
            out.write(HEADER + "\n");
            out.write(Uri.encode(treeUri.toString()) + "\n");
            out.write(Uri.encode(result.folder.getPath()) + "\n");
            for (GameMirror.Linked link : result.linked) {
                out.write(Uri.encode(link.documentId) + "\t" + Uri.encode(link.relativePath) + "\t" + link.size + "\n");
            }
            out.flush();
            fos.getFD().sync();
        }
        if (!part.renameTo(new File(root, SESSION_FILE))) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new GameMirror.MirrorException("The add-on could not save its game list.");
        }
    }

    /**
     * Game process, before the engine starts: opens the linked files and
     * publishes the map for the engine. Never throws; a file that cannot be
     * opened is left out, and the engine then reports it as missing instead
     * of reading an empty placeholder.
     */
    static void openForEngine(Context context) {
        File map = new File(context.getCacheDir(), MAP_FILE);
        //noinspection ResultOfMethodCallIgnored
        map.delete();
        File session = new File(gamesRoot(context), SESSION_FILE);
        if (!session.isFile()) {
            return;
        }
        int opened = 0;
        int failed = 0;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                     new FileInputStream(session), StandardCharsets.UTF_8));
             Writer out = new OutputStreamWriter(new FileOutputStream(map), StandardCharsets.US_ASCII)) {
            if (!HEADER.equals(in.readLine())) {
                return;
            }
            Uri treeUri = Uri.parse(Uri.decode(in.readLine()));
            File folder = new File(Uri.decode(in.readLine())).getCanonicalFile();
            // The folder must be one of the add-on's own game folders.
            String rootPath = gamesRoot(context).getCanonicalPath() + File.separator;
            if (!folder.getPath().startsWith(rootPath) || !"content".equals(treeUri.getScheme())) {
                return;
            }
            String line;
            int lines = 0;
            while ((line = in.readLine()) != null && ++lines <= MAX_LINKS) {
                String[] parts = line.split("\t", -1);
                if (parts.length != 3) {
                    continue;
                }
                long size;
                try {
                    size = Long.parseLong(parts[2]);
                } catch (NumberFormatException bad) {
                    continue;
                }
                String documentId = Uri.decode(parts[0]);
                String relativePath = Uri.decode(parts[1]);
                if (link(context, treeUri, folder, documentId, relativePath, size, out)) {
                    opened++;
                } else {
                    failed++;
                }
            }
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "Linking game files failed: " + e.getClass().getSimpleName());
        }
        try {
            Os.setenv(ENV_NAME, map.getPath(), true);
        } catch (Exception e) {
            Log.w(TAG, "Could not pass linked files to the engine");
        }
        Log.i(TAG, "Linked game files: " + opened + " opened, " + failed + " not available");
    }

    private static boolean link(Context context, Uri treeUri, File folder, String documentId,
                                String relativePath, long size, Writer out) {
        ParcelFileDescriptor pfd = null;
        try {
            File placeholder = GameMirror.inside(folder, relativePath);
            if (!placeholder.isFile() || placeholder.length() != size) {
                return false;
            }
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId);
            pfd = context.getContentResolver().openFileDescriptor(doc, "r");
            if (pfd == null || pfd.getStatSize() != size) {
                return false;
            }
            StructStat st = Os.stat(placeholder.getPath());
            // The descriptor stays open for the life of the game process.
            int fd = pfd.detachFd();
            pfd = null;
            out.write(Long.toUnsignedString(st.st_dev) + " " + Long.toUnsignedString(st.st_ino)
                    + " " + fd + " " + size + "\n");
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                    // Nothing else to do.
                }
            }
        }
    }

    /** The game files that the next run reads in place, for messages. */
    static long linkedBytes(List<GameMirror.Linked> linked) {
        long total = 0;
        for (GameMirror.Linked link : linked) {
            total += link.size;
        }
        return total;
    }
}
