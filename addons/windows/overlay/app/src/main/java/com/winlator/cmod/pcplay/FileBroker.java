package com.winlator.cmod.pcplay;

import android.content.Context;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.os.Process;
import android.provider.DocumentsContract;
import android.system.Os;
import android.system.StructStat;
import android.util.Log;

import java.io.File;
import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Hands the real game files to Wine, read-only, in place of the placeholders
 * that {@link GameMirror} made.
 *
 * Wine runs as separate Linux processes that cannot use Android's document
 * access. A small library preloaded into them (cpp/pcplay/pcplay_files.c)
 * notices when a placeholder is opened for reading, and asks this broker for
 * the real file over a local socket. The broker opens it through the folder
 * access PCPlay granted and passes the open file back.
 *
 * Only processes of this add-on (same Linux user) may ask, the socket name is
 * random for every game start, and only the listed files of the one granted
 * game folder can be handed out, read-only. Part of the PCPlay Windows add-on
 * overlay.
 */
final class FileBroker {
    private static final String TAG = "PCPlayWindows";
    static final String MAP_FILE = "pcplay-linked-files.txt";
    private static final int MAX_REQUEST = 16;

    private final Context context;
    private final Uri treeUri;
    private final List<GameMirror.Linked> linked;
    private final String socketName;
    private final File mapFile;
    private final AtomicInteger served = new AtomicInteger();
    private final AtomicInteger refused = new AtomicInteger();
    private volatile LocalServerSocket server;

    private volatile String gameDir;

    private FileBroker(Context context, Uri treeUri, List<GameMirror.Linked> linked, String socketName, File mapFile) {
        this.context = context.getApplicationContext();
        this.treeUri = treeUri;
        this.linked = linked;
        this.socketName = socketName;
        this.mapFile = mapFile;
    }

    /**
     * Writes the placeholder list for the preload library and starts
     * listening. Placeholders that cannot be identified are left out; Wine
     * then sees them as they are (empty) and the game reports a broken file.
     */
    static FileBroker start(Context context, Uri treeUri, File folder, List<GameMirror.Linked> linked) throws IOException {
        File map = new File(context.getCacheDir(), MAP_FILE);
        List<GameMirror.Linked> usable = new ArrayList<>();
        File part = new File(context.getCacheDir(), MAP_FILE + ".part");
        try (FileOutputStream fos = new FileOutputStream(part);
             Writer out = new OutputStreamWriter(fos, StandardCharsets.US_ASCII)) {
            for (GameMirror.Linked link : linked) {
                try {
                    File placeholder = GameMirror.inside(folder, link.relativePath);
                    StructStat st = Os.stat(placeholder.getPath());
                    if (st.st_size != link.size) {
                        continue;
                    }
                    out.write(Long.toUnsignedString(st.st_dev) + " " + Long.toUnsignedString(st.st_ino)
                            + " " + usable.size() + "\n");
                    usable.add(link);
                } catch (Exception skipped) {
                    // Left out; see above.
                }
            }
            out.flush();
            fos.getFD().sync();
        }
        if (!part.renameTo(map)) {
            //noinspection ResultOfMethodCallIgnored
            part.delete();
            throw new GameMirror.MirrorException("The add-on could not save its game list.");
        }
        byte[] random = new byte[16];
        new SecureRandom().nextBytes(random);
        StringBuilder name = new StringBuilder("pcplay-files-");
        for (byte b : random) {
            name.append(String.format("%02x", b));
        }
        FileBroker broker = new FileBroker(context, treeUri, usable, name.toString(), map);
        broker.gameDir = folder.getPath();
        broker.listen();
        return broker;
    }

    String socketName() {
        return socketName;
    }

    /** The prepared game folder (Wine's drive D:). */
    String gameDir() {
        return gameDir;
    }

    String mapPath() {
        return mapFile.getPath();
    }

    int linkedCount() {
        return linked.size();
    }

    int servedCount() {
        return served.get();
    }

    int refusedCount() {
        return refused.get();
    }

    private void listen() throws IOException {
        server = new LocalServerSocket(socketName);
        Thread thread = new Thread(() -> {
            while (true) {
                LocalServerSocket s = server;
                if (s == null) {
                    return;
                }
                try {
                    LocalSocket client = s.accept();
                    Thread worker = new Thread(() -> serve(client), "pcplay-files-client");
                    worker.setDaemon(true);
                    worker.start();
                } catch (IOException closed) {
                    return;
                }
            }
        }, "pcplay-files");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        LocalServerSocket s = server;
        server = null;
        if (s != null) {
            try {
                s.close();
            } catch (IOException ignored) {
                // Already closed.
            }
        }
    }

    private void serve(LocalSocket client) {
        ParcelFileDescriptor pfd = null;
        try (LocalSocket socket = client) {
            // Only this add-on's own processes (Wine runs as the add-on's user).
            if (socket.getPeerCredentials().getUid() != Process.myUid()) {
                refused.incrementAndGet();
                return;
            }
            int index = readIndex(socket.getInputStream());
            if (index < 0 || index >= linked.size()) {
                refused.incrementAndGet();
                return;
            }
            GameMirror.Linked link = linked.get(index);
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, link.documentId);
            pfd = context.getContentResolver().openFileDescriptor(doc, "r");
            OutputStream out = socket.getOutputStream();
            if (pfd == null || pfd.getStatSize() != link.size) {
                refused.incrementAndGet();
                out.write('N');
                return;
            }
            socket.setFileDescriptorsForSend(new FileDescriptor[]{pfd.getFileDescriptor()});
            out.write('K');
            out.flush();
            served.incrementAndGet();
        } catch (Exception e) {
            refused.incrementAndGet();
            Log.w(TAG, "A game file could not be handed over: " + e.getClass().getSimpleName());
        } finally {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (IOException ignored) {
                    // Wine holds its own copy of the descriptor.
                }
            }
        }
    }

    /** Reads "<number>\n"; anything else is refused. */
    private static int readIndex(InputStream in) throws IOException {
        int value = 0;
        for (int i = 0; i < MAX_REQUEST; i++) {
            int c = in.read();
            if (c == '\n') {
                return i == 0 ? -1 : value;
            }
            if (c < '0' || c > '9' || value > 100_000_000) {
                return -1;
            }
            value = value * 10 + (c - '0');
        }
        return -1;
    }
}
