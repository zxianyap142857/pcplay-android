package org.github.krkr2;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.StatFs;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Keeps a working copy of a game folder in the add-on's private storage,
 * because the KiriKiri engine reads games through ordinary file paths.
 *
 * The first launch copies the whole game. Later launches only copy files that
 * are new or changed. Files that exist only in the copy (the game's save data)
 * are never deleted. Part of the PCPlay KiriKiri add-on overlay.
 */
final class GameMirror {
    static final int MAX_FILES = 200_000;
    static final int MAX_DEPTH = 32;
    static final long MAX_TOTAL_BYTES = 64L << 30; // 64 GiB
    private static final long FREE_SPACE_MARGIN = 256L << 20; // 256 MiB
    private static final int MAX_NAME_CHARS = 255;

    interface Progress {
        void onScan(int files);
        void onCopy(long copiedBytes, long totalBytes, String currentName);
    }

    /** A failure whose message is safe to show to the user. */
    static final class MirrorException extends IOException {
        MirrorException(String message) {
            super(message);
        }
    }

    private static final class Entry {
        final String documentId;
        final String relativePath;
        final long size;
        final long lastModified;

        Entry(String documentId, String relativePath, long size, long lastModified) {
            this.documentId = documentId;
            this.relativePath = relativePath;
            this.size = size;
            this.lastModified = lastModified;
        }
    }

    private final ContentResolver resolver;
    private final Uri treeUri;
    private final AtomicBoolean cancelled;

    GameMirror(Context context, Uri treeUri, AtomicBoolean cancelled) {
        this.resolver = context.getContentResolver();
        this.treeUri = treeUri;
        this.cancelled = cancelled;
    }

    /** Folder for one game's copy: files/pcplay-games/&lt;safe game id&gt;. */
    static File folderFor(Context context, String gameId) {
        File root = new File(context.getFilesDir(), "pcplay-games");
        return new File(root, safeFolderName(gameId));
    }

    /** A folder name made only of safe characters, or a hash of the id. */
    static String safeFolderName(String gameId) {
        if (gameId != null && gameId.matches("[A-Za-z0-9_-]{1,64}")) {
            return gameId;
        }
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(String.valueOf(gameId).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder("g-");
            for (int i = 0; i < 16; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** True for a single, harmless file or folder name. */
    static boolean validName(String name) {
        return name != null && !name.isEmpty() && name.length() <= MAX_NAME_CHARS
                && !name.equals(".") && !name.equals("..")
                && name.indexOf('/') < 0 && name.indexOf('\\') < 0 && name.indexOf('\0') < 0;
    }

    /** Brings [target] up to date with the game folder and returns it. */
    File sync(File target, Progress progress) throws IOException {
        List<Entry> files = scan(progress);

        File canonicalTarget = target.getCanonicalFile();
        List<Entry> needed = new ArrayList<>();
        long neededBytes = 0;
        for (Entry entry : files) {
            File dest = inside(canonicalTarget, entry.relativePath);
            if (!upToDate(dest, entry)) {
                needed.add(entry);
                neededBytes += Math.max(0, entry.size);
            }
        }

        if (!canonicalTarget.isDirectory() && !canonicalTarget.mkdirs()) {
            throw new MirrorException("The add-on could not create its game folder.");
        }
        long free = new StatFs(canonicalTarget.getPath()).getAvailableBytes();
        if (neededBytes + FREE_SPACE_MARGIN > free) {
            throw new MirrorException(String.format(
                    "Not enough free space. The game needs %s more, and the phone has %s free.",
                    readable(neededBytes + FREE_SPACE_MARGIN), readable(free)));
        }

        byte[] buffer = new byte[256 * 1024];
        long copied = 0;
        for (Entry entry : needed) {
            checkCancelled();
            File dest = inside(canonicalTarget, entry.relativePath);
            File parent = dest.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                throw new MirrorException("The add-on could not create a folder for " + entry.relativePath);
            }
            File part = new File(parent, dest.getName() + ".pcplay-part");
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId);
            long written = 0;
            try (InputStream in = resolver.openInputStream(doc);
                 FileOutputStream out = new FileOutputStream(part)) {
                if (in == null) {
                    throw new MirrorException("Could not read " + entry.relativePath);
                }
                for (int n; (n = in.read(buffer)) != -1; ) {
                    checkCancelled();
                    written += n;
                    if (entry.size >= 0 && written > entry.size + (1L << 20)) {
                        // The file grew while we copied it, or the size was wrong.
                        throw new MirrorException("A game file changed while it was copied. Try again.");
                    }
                    out.write(buffer, 0, n);
                    copied += n;
                    progress.onCopy(copied, neededBytes, entry.relativePath);
                }
                out.getFD().sync();
            } catch (IOException | RuntimeException failure) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw failure;
            }
            if (!part.renameTo(dest)) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                throw new MirrorException("Could not save " + entry.relativePath);
            }
            if (entry.lastModified > 0) {
                //noinspection ResultOfMethodCallIgnored
                dest.setLastModified(entry.lastModified);
            }
        }
        progress.onCopy(neededBytes, neededBytes, "");
        return canonicalTarget;
    }

    private List<Entry> scan(Progress progress) throws IOException {
        String rootId = DocumentsContract.getTreeDocumentId(treeUri);
        List<Entry> files = new ArrayList<>();
        long total = 0;
        // Breadth-first walk; each item is {documentId, relative path, depth}.
        ArrayDeque<Object[]> pending = new ArrayDeque<>();
        pending.add(new Object[]{rootId, "", 0});
        String[] columns = {Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED};
        while (!pending.isEmpty()) {
            checkCancelled();
            Object[] folder = pending.removeFirst();
            String folderId = (String) folder[0];
            String folderPath = (String) folder[1];
            int depth = (Integer) folder[2];
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, folderId);
            try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
                if (cursor == null) {
                    throw new MirrorException("The game folder could not be read. Open PCPlay and check the game.");
                }
                while (cursor.moveToNext()) {
                    String id = cursor.getString(0);
                    String name = cursor.getString(1);
                    String mime = cursor.getString(2);
                    if (id == null || !validName(name)) {
                        throw new MirrorException("The game folder has a file name the add-on cannot use.");
                    }
                    String path = folderPath.isEmpty() ? name : folderPath + "/" + name;
                    if (Document.MIME_TYPE_DIR.equals(mime)) {
                        if (depth + 1 > MAX_DEPTH) {
                            throw new MirrorException("The game folder is nested too deeply.");
                        }
                        pending.add(new Object[]{id, path, depth + 1});
                        continue;
                    }
                    long size = cursor.isNull(3) ? -1 : cursor.getLong(3);
                    long modified = cursor.isNull(4) ? 0 : cursor.getLong(4);
                    files.add(new Entry(id, path, size, modified));
                    total += Math.max(0, size);
                    if (files.size() > MAX_FILES) {
                        throw new MirrorException("The game folder has too many files.");
                    }
                    if (total > MAX_TOTAL_BYTES) {
                        throw new MirrorException("The game folder is larger than the add-on supports.");
                    }
                    if (files.size() % 200 == 0) {
                        progress.onScan(files.size());
                    }
                }
            } catch (SecurityException denied) {
                throw new MirrorException("PCPlay did not give the add-on access to this game. Start it again from PCPlay.");
            }
        }
        progress.onScan(files.size());
        if (files.isEmpty()) {
            throw new MirrorException("The game folder is empty.");
        }
        return files;
    }

    private static boolean upToDate(File dest, Entry entry) {
        if (!dest.isFile()) {
            return false;
        }
        if (entry.size >= 0 && dest.length() != entry.size) {
            return false;
        }
        return entry.lastModified <= 0 || Math.abs(dest.lastModified() - entry.lastModified) < 2000;
    }

    /** Resolves a relative path and refuses anything that would leave [root]. */
    private static File inside(File root, String relativePath) throws IOException {
        File file = root;
        for (String part : relativePath.split("/")) {
            if (!validName(part)) {
                throw new MirrorException("The game folder has a file name the add-on cannot use.");
            }
            file = new File(file, part);
        }
        String rootPath = root.getPath() + File.separator;
        if (!file.getCanonicalPath().startsWith(rootPath)) {
            throw new MirrorException("The game folder has a file name the add-on cannot use.");
        }
        return file;
    }

    private void checkCancelled() throws MirrorException {
        if (cancelled.get()) {
            throw new MirrorException("Cancelled.");
        }
    }

    static String readable(long bytes) {
        if (bytes >= (1L << 30)) {
            return String.format("%.1f GB", bytes / (double) (1L << 30));
        }
        return String.format("%d MB", Math.max(1, bytes >> 20));
    }
}
