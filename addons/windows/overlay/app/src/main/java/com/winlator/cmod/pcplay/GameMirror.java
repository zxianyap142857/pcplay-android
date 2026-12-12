package com.winlator.cmod.pcplay;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.StatFs;
import android.system.ErrnoException;
import android.system.Os;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Prepares a game folder in the add-on's private storage, because Wine finds
 * games through ordinary file paths. The folder becomes drive D: in Wine.
 *
 * Big game data files (archives, videos, music) are not copied. Each one gets
 * an empty placeholder of the same size that uses no space on the phone, and
 * Wine reads the real file from where PCPlay keeps it (see {@link FileBroker}
 * and cpp/pcplay/pcplay_files.c). Programs (.exe, .dll), plugins, scripts and
 * settings are copied, so the game runs its own code unchanged.
 *
 * Later launches only copy files that are new or changed. Files that exist
 * only here (the game's save data) are never deleted. Part of the PCPlay
 * Windows add-on overlay.
 */
final class GameMirror {
    static final int MAX_FILES = 200_000;
    static final int MAX_DEPTH = 32;
    static final long MAX_TOTAL_BYTES = 64L << 30; // 64 GiB
    private static final long FREE_SPACE_MARGIN = 256L << 20; // 256 MiB
    private static final int MAX_NAME_CHARS = 255;
    /** Files at least this big, of a read-only kind, are read in place instead of copied. */
    static final long LINK_MIN_BYTES = 1L << 20; // 1 MiB
    /**
     * Game data archives and media that games only read. Programs, plugins,
     * save data and settings are always copied. A placeholder opened for
     * writing is left as it is, so a wrong guess here cannot damage the game.
     */
    private static final Set<String> LINK_EXTENSIONS = Collections.unmodifiableSet(new HashSet<>(java.util.Arrays.asList(
            // KiriKiri, YU-RIS, Siglus, BGI, CatSystem2, Artemis, NeXAS, Majiro and similar archives
            "xp3", "ypf", "pck", "ovk", "arc", "int", "pac", "pak", "pfs", "cpz", "gpk", "npa", "xfl", "afs", "cpk",
            // audio and video
            "ogg", "opus", "wav", "mp3", "m4a", "flac", "wma",
            "mpg", "mpeg", "wmv", "mp4", "m4v", "webm", "ogv", "avi", "mkv", "amv", "bik", "usm")));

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

    /** A big file Wine reads from PCPlay's folder through a placeholder. */
    static final class Linked {
        final String documentId;
        final String relativePath;
        final long size;

        Linked(String documentId, String relativePath, long size) {
            this.documentId = documentId;
            this.relativePath = relativePath;
            this.size = size;
        }
    }

    /** The prepared folder, and the files in it that are placeholders. */
    static final class Result {
        final File folder;
        final List<Linked> linked;

        Result(File folder, List<Linked> linked) {
            this.folder = folder;
            this.linked = linked;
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

    /** Brings [target] up to date with the game folder. */
    Result sync(File target, Progress progress) throws IOException {
        List<Entry> files = scan(progress);

        File canonicalTarget = target.getCanonicalFile();
        if (!canonicalTarget.isDirectory() && !canonicalTarget.mkdirs()) {
            throw new MirrorException("The add-on could not create its game folder.");
        }

        // 1. Big read-only files: placeholders. This also turns full copies
        //    made by older add-on versions into placeholders, freeing that space.
        List<Linked> linked = new ArrayList<>();
        List<Entry> toCopy = new ArrayList<>();
        boolean sparseWorks = true;
        for (Entry entry : files) {
            checkCancelled();
            if (!sparseWorks || !linkable(entry) || !readableInPlace(entry)) {
                toCopy.add(entry);
                continue;
            }
            File dest = inside(canonicalTarget, entry.relativePath);
            if (!isPlaceholderFor(dest, entry) && !makePlaceholder(dest, entry)) {
                // This storage cannot hold empty placeholders; copy instead.
                sparseWorks = false;
                toCopy.add(entry);
                continue;
            }
            linked.add(new Linked(entry.documentId, entry.relativePath, entry.size));
        }

        // 2. Everything else: copy what is new or changed in PCPlay's copy.
        //    A file the game changed here (settings, saves) is kept, as long
        //    as PCPlay's copy of it has not changed since it was copied.
        File manifestFile = new File(canonicalTarget, MANIFEST);
        java.util.Map<String, String> copiedFrom = readManifest(manifestFile);
        java.util.Map<String, String> nowFrom = new java.util.HashMap<>();
        List<Entry> needed = new ArrayList<>();
        long neededBytes = 0;
        for (Entry entry : toCopy) {
            File dest = inside(canonicalTarget, entry.relativePath);
            String source = entry.size + " " + entry.lastModified;
            String before = copiedFrom.get(entry.relativePath);
            boolean placeholder = isPlaceholderFor(dest, entry);
            boolean keepLocal = dest.isFile() && !placeholder && (source.equals(before)
                    // Copied by an older add-on (no record yet): a file the game
                    // wrote after it was copied is newer than PCPlay's copy.
                    || (before == null && entry.lastModified > 0
                        && dest.lastModified() > entry.lastModified + 2000));
            nowFrom.put(entry.relativePath, source);
            if (keepLocal || (upToDate(dest, entry) && !placeholder)) {
                continue;
            }
            needed.add(entry);
            neededBytes += Math.max(0, entry.size);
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
        writeManifest(manifestFile, nowFrom);
        return new Result(canonicalTarget, linked);
    }

    /**
     * Record of PCPlay's copy of each copied file (size and time) when it was
     * last copied here, so a file the game later changed is not overwritten.
     */
    static final String MANIFEST = ".pcplay-copied.txt";

    private static java.util.Map<String, String> readManifest(File file) {
        java.util.Map<String, String> map = new java.util.HashMap<>();
        if (!file.isFile()) {
            return map;
        }
        try (java.io.BufferedReader in = new java.io.BufferedReader(new java.io.InputStreamReader(
                new java.io.FileInputStream(file), java.nio.charset.StandardCharsets.UTF_8))) {
            String line;
            while ((line = in.readLine()) != null) {
                int tab = line.lastIndexOf('\t');
                if (tab > 0) {
                    map.put(line.substring(0, tab), line.substring(tab + 1));
                }
            }
        } catch (IOException e) {
            map.clear(); // unreadable: behave as before (copy what differs)
        }
        return map;
    }

    private static void writeManifest(File file, java.util.Map<String, String> map) throws IOException {
        File part = new File(file.getParentFile(), file.getName() + ".pcplay-part");
        try (java.io.Writer out = new java.io.OutputStreamWriter(new FileOutputStream(part),
                java.nio.charset.StandardCharsets.UTF_8)) {
            for (java.util.Map.Entry<String, String> e : map.entrySet()) {
                out.write(e.getKey());
                out.write('\t');
                out.write(e.getValue());
                out.write('\n');
            }
        }
        if (!part.renameTo(file)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
        }
    }

    /** True for a big file of a kind games only read (not save data). */
    private static boolean linkable(Entry entry) {
        if (entry.size < LINK_MIN_BYTES) {
            return false;
        }
        String lower = entry.relativePath.toLowerCase(Locale.ROOT);
        for (String part : lower.split("/")) {
            if (part.startsWith("savedata")) {
                return false;
            }
        }
        int dot = lower.lastIndexOf('.');
        return dot >= 0 && LINK_EXTENSIONS.contains(lower.substring(dot + 1));
    }

    /** True when PCPlay hands this file over as a plain, seekable file of the expected size. */
    private boolean readableInPlace(Entry entry) {
        Uri doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, entry.documentId);
        try (ParcelFileDescriptor pfd = resolver.openFileDescriptor(doc, "r")) {
            return pfd != null && pfd.getStatSize() == entry.size;
        } catch (IOException | RuntimeException notReadable) {
            return false;
        }
    }

    /** True when [dest] is already an empty placeholder for [entry]. */
    private static boolean isPlaceholderFor(File dest, Entry entry) {
        return dest.isFile() && dest.length() == entry.size
                && allocatedBytes(dest) < entry.size / 2
                && (entry.lastModified <= 0 || Math.abs(dest.lastModified() - entry.lastModified) < 2000);
    }

    /** Disk space a file really uses (placeholders use almost none). */
    static long allocatedBytes(File file) {
        try {
            return Os.stat(file.getPath()).st_blocks * 512L;
        } catch (ErrnoException e) {
            return Long.MAX_VALUE;
        }
    }

    /**
     * Replaces [dest] with an empty file of the right size that uses no disk
     * space. Returns false if this storage does not support that.
     */
    private static boolean makePlaceholder(File dest, Entry entry) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new MirrorException("The add-on could not create a folder for " + entry.relativePath);
        }
        File part = new File(parent, dest.getName() + ".pcplay-part");
        try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
            raf.setLength(entry.size);
        }
        if (allocatedBytes(part) >= entry.size / 2) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            return false;
        }
        if (entry.lastModified > 0) {
            //noinspection ResultOfMethodCallIgnored
            part.setLastModified(entry.lastModified);
        }
        if (!part.renameTo(dest)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new MirrorException("Could not save " + entry.relativePath);
        }
        return true;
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
    static File inside(File root, String relativePath) throws IOException {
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
