package io.github.zxianyap142857.pcplay.importer

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.InputStream

/**
 * Reads a folder the user picked with Android's folder picker
 * (internal storage or a USB drive). Read-only walking helpers.
 */
class SafTree(private val resolver: ContentResolver, val treeUri: Uri) {

    data class Entry(
        val documentId: String,
        val name: String,
        val isDirectory: Boolean,
        val size: Long,
        /** Path relative to the picked folder, '/'-separated, using the original names. */
        val relativePath: String,
        val depth: Int,
    )

    val rootDocumentId: String = DocumentsContract.getTreeDocumentId(treeUri)

    fun documentUri(documentId: String): Uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)

    /** Display name of the picked folder, or null if it is gone (for example a USB drive was removed). */
    fun rootName(): String? = runCatching {
        resolver.query(
            documentUri(rootDocumentId),
            arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    fun exists(): Boolean = rootName() != null

    fun children(documentId: String, parentPath: String, depth: Int): List<Entry> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
        )
        val result = ArrayList<Entry>()
        resolver.query(uri, projection, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1) ?: continue
                val isDir = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                val size = if (c.isNull(3)) 0L else c.getLong(3)
                val rel = if (parentPath.isEmpty()) name else "$parentPath/$name"
                result += Entry(id, name, isDir, size, rel, depth)
            }
        }
        return result
    }

    /**
     * Visits every entry breadth-first, up to [maxDepth] folder levels.
     * [visit] returns false to stop early.
     */
    fun walk(maxDepth: Int, visit: (Entry) -> Boolean) {
        val queue = ArrayDeque<Triple<String, String, Int>>()
        queue.addLast(Triple(rootDocumentId, "", 1))
        while (queue.isNotEmpty()) {
            val (docId, path, depth) = queue.removeFirst()
            for (entry in children(docId, path, depth)) {
                if (!visit(entry)) return
                if (entry.isDirectory && depth < maxDepth) {
                    queue.addLast(Triple(entry.documentId, entry.relativePath, depth + 1))
                }
            }
        }
    }

    fun open(documentId: String): InputStream =
        resolver.openInputStream(documentUri(documentId))
            ?: throw java.io.FileNotFoundException("Cannot open document")
}
