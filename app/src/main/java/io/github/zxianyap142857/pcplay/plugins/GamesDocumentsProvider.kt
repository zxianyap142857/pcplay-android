package io.github.zxianyap142857.pcplay.plugins

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import io.github.zxianyap142857.pcplay.BuildConfig
import java.io.File
import java.io.FileNotFoundException

/**
 * Shares the games that were copied into PCPlay with engine add-ons.
 *
 * - Android only lets the system file UI call a DocumentsProvider directly
 *   (MANAGE_DOCUMENTS). Other apps reach a game only through a URI that
 *   PCPlay grants when it starts an add-on, and only for that one game.
 * - No roots are listed, so the games do not show up in the Files app.
 * - Document ids are "<game folder>" or "<game folder>/<path inside it>".
 *   Every id is checked so it can never point outside PCPlay's games folder.
 */
class GamesDocumentsProvider : DocumentsProvider() {

    private lateinit var gamesRoot: File

    override fun onCreate(): Boolean {
        gamesRoot = rootFor(context ?: return false)
        return true
    }

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(projection ?: DEFAULT_ROOT_PROJECTION) // nothing listed on purpose

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        addRow(cursor, documentId, fileFor(documentId))
        return cursor
    }

    override fun queryChildDocuments(
        parentDocumentId: String,
        projection: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val parent = fileFor(parentDocumentId)
        if (!parent.isDirectory) throw FileNotFoundException("Not a folder")
        val cursor = MatrixCursor(projection ?: DEFAULT_DOCUMENT_PROJECTION)
        parent.listFiles()?.sortedBy { it.name }?.forEach { child ->
            if (child.name.endsWith(PART_SUFFIX)) return@forEach
            addRow(cursor, "$parentDocumentId/${child.name}", child)
        }
        return cursor
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val file = fileFor(documentId)
        if (file.isDirectory) throw FileNotFoundException("Is a folder")
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = fileFor(parentDocumentId)
        if (!parent.isDirectory) throw FileNotFoundException("Not a folder")
        if (!isSafeSegment(displayName)) throw IllegalArgumentException("Bad name")
        val id = "$parentDocumentId/$displayName"
        val file = fileFor(id)
        if (file.exists()) throw IllegalStateException("Already exists")
        val made = if (mimeType == Document.MIME_TYPE_DIR) file.mkdir() else file.createNewFile()
        if (!made) throw IllegalStateException("Could not create")
        return id
    }

    override fun deleteDocument(documentId: String) {
        if (!documentId.contains('/')) throw SecurityException("Remove games from the PCPlay library instead")
        val file = fileFor(documentId)
        if (!file.deleteRecursively()) throw IllegalStateException("Could not delete")
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean =
        runCatching {
            fileFor(parentDocumentId)
            fileFor(documentId)
            documentId.startsWith("$parentDocumentId/")
        }.getOrDefault(false)

    override fun getDocumentType(documentId: String): String = mimeOf(fileFor(documentId))

    // ---------------------------------------------------------------- helpers

    /** Turns a document id into a file inside the games folder, or throws. */
    private fun fileFor(documentId: String): File {
        val parts = documentId.split('/')
        if (parts.isEmpty() || parts.any { !isSafeSegment(it) }) throw FileNotFoundException("Bad id")
        if (parts[0].startsWith(".")) throw FileNotFoundException("Bad id") // staging folders
        var file = gamesRoot
        for (part in parts) file = File(file, part)
        val root = gamesRoot.canonicalPath + File.separator
        if (!file.canonicalPath.startsWith(root)) throw FileNotFoundException("Bad id")
        if (!file.exists()) throw FileNotFoundException("Missing")
        return file
    }

    private fun addRow(cursor: MatrixCursor, id: String, file: File) {
        val isDir = file.isDirectory
        var flags = Document.FLAG_SUPPORTS_DELETE
        flags = flags or if (isDir) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE
        if (!id.contains('/')) flags = flags and Document.FLAG_SUPPORTS_DELETE.inv()
        cursor.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, id)
            add(Document.COLUMN_DISPLAY_NAME, file.name)
            add(Document.COLUMN_MIME_TYPE, mimeOf(file))
            add(Document.COLUMN_SIZE, if (isDir) null else file.length())
            add(Document.COLUMN_LAST_MODIFIED, file.lastModified())
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    private fun mimeOf(file: File): String {
        if (file.isDirectory) return Document.MIME_TYPE_DIR
        val ext = file.extension.lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    companion object {
        private const val PART_SUFFIX = ".pcplay-part"

        /** The authority, which includes the build's application id. */
        val AUTHORITY: String = "${BuildConfig.APPLICATION_ID}.games"

        /** Same folder the importer copies games into. */
        fun rootFor(context: Context): File = File(context.filesDir, "games")

        /** The tree URI of one copied game, handed to add-ons. */
        fun treeUriFor(localDir: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, localDir)

        fun isSafeSegment(s: String): Boolean =
            s.isNotEmpty() && s.length <= 255 && s != "." && s != ".." &&
                s.none { it == '\\' || it == '/' || it == '\u0000' }

        private val DEFAULT_ROOT_PROJECTION = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_TITLE, Root.COLUMN_DOCUMENT_ID,
        )
        private val DEFAULT_DOCUMENT_PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )
    }
}
