package io.github.zxianyap142857.pcplay.importer

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import io.github.zxianyap142857.pcplay.audit.AuditLog
import io.github.zxianyap142857.pcplay.audit.AuditType
import io.github.zxianyap142857.pcplay.core.Engine
import io.github.zxianyap142857.pcplay.core.EngineDetector
import io.github.zxianyap142857.pcplay.core.ImportLimits
import io.github.zxianyap142857.pcplay.core.SafePaths
import io.github.zxianyap142857.pcplay.core.TextSanitizer
import io.github.zxianyap142857.pcplay.data.GameDao
import io.github.zxianyap142857.pcplay.data.GameEntity
import io.github.zxianyap142857.pcplay.data.StorageMode
import io.github.zxianyap142857.pcplay.data.storageMode
import io.github.zxianyap142857.pcplay.util.UserFacingException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.util.UUID

/** Progress of a long import step, for the progress dialog. */
data class ImportProgress(val label: String, val doneBytes: Long, val totalBytes: Long) {
    val fraction: Float? get() = if (totalBytes > 0) (doneBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else null
}

/** What we learned about a picked folder before the user chooses how to add it. */
data class FolderInfo(
    val treeUri: Uri,
    val title: String,
    val engine: Engine,
    val reason: String,
    val fileCount: Int,
    val totalBytes: Long,
)

/**
 * Adds games to the library: a folder played in place, a folder copied to
 * the phone, or a .zip / .7z archive extracted to the phone.
 *
 * All names that come from outside (folder names, archive entries) go
 * through [SafePaths] before they become files.
 */
class GameImporter(
    private val context: Context,
    private val games: GameDao,
    private val audit: AuditLog,
) {
    private val resolver = context.contentResolver

    /** PCPlay's private folder that holds copied and extracted games. */
    val gamesRoot: File = File(context.filesDir, "games").apply { mkdirs() }

    // ---------------------------------------------------------------- folders

    suspend fun inspectFolder(treeUri: Uri, onProgress: (ImportProgress) -> Unit): FolderInfo {
        val tree = SafTree(resolver, treeUri)
        val rawName = tree.rootName() ?: throw UserFacingException("That folder could not be opened.")
        var files = 0
        var bytes = 0L
        val detectNames = ArrayList<String>()
        val pckIds = HashMap<String, String>()
        tree.walk(ImportLimits.MAX_DEPTH) { e ->
            if (!e.isDirectory) {
                files++
                bytes += e.size
                if (files > ImportLimits.MAX_FILES) {
                    throw UserFacingException("That folder has more than ${ImportLimits.MAX_FILES} files. Pick the game's own folder.")
                }
                if (e.depth <= ImportLimits.DETECT_DEPTH && detectNames.size < ImportLimits.DETECT_MAX_FILES) {
                    detectNames += e.relativePath
                    if (e.name.endsWith(".pck", ignoreCase = true)) pckIds[e.relativePath] = e.documentId
                }
                if (files % 500 == 0) onProgress(ImportProgress("Scanning: $files files", 0, 0))
            } else if (e.depth <= ImportLimits.DETECT_DEPTH && detectNames.size < ImportLimits.DETECT_MAX_FILES) {
                detectNames += e.relativePath + "/"
            }
            true
        }
        currentCoroutineContext().ensureActive()
        val result = EngineDetector.detect(detectNames) { path ->
            pckIds[path]?.let { id -> runCatching { tree.open(id).use { readHeader(it) } }.getOrNull() }
        }
        return FolderInfo(treeUri, cleanTitle(rawName), result.engine, result.reason, files, bytes)
    }

    /** Keeps the game where it is; PCPlay remembers access to that one folder. */
    suspend fun addInPlace(info: FolderInfo): GameEntity {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        resolver.takePersistableUriPermission(info.treeUri, flags)
        val game = GameEntity(
            id = UUID.randomUUID().toString(),
            title = info.title,
            engineId = info.engine.id,
            detectReason = info.reason,
            storage = StorageMode.IN_PLACE.name,
            treeUri = info.treeUri.toString(),
            localDir = null,
            sizeBytes = info.totalBytes,
            fileCount = info.fileCount,
            addedAt = System.currentTimeMillis(),
            lastPlayedAt = null,
        )
        games.insert(game)
        audit.record(AuditType.GAME_IMPORTED, game, "Play in place · ${info.engine.displayName}")
        return game
    }

    /** Copies the folder into PCPlay's private storage (faster, and works after a USB drive is removed). */
    suspend fun copyToPhone(info: FolderInfo, onProgress: (ImportProgress) -> Unit): GameEntity {
        requireFreeSpace(info.totalBytes)
        val id = UUID.randomUUID().toString()
        val target = File(gamesRoot, id)
        // Copy into a hidden staging folder first, so a copy that is
        // interrupted never looks like a finished game.
        val staging = File(gamesRoot, ".staging-$id")
        try {
            staging.mkdirs()
            val tree = SafTree(resolver, info.treeUri)
            var done = 0L
            val buffer = ByteArray(BUFFER)
            copyDir(tree, tree.rootDocumentId, staging, 1, buffer) { n ->
                done += n
                if (done > ImportLimits.MAX_TOTAL_BYTES) throw UserFacingException("That game is too large.")
                onProgress(ImportProgress("Copying to phone", done, info.totalBytes))
            }
            if (!staging.renameTo(target)) throw UserFacingException("Could not finish copying the game.")
            return newInternalGame(id, info.title, target, "Copied to phone")
        } catch (t: Throwable) {
            target.deleteRecursively()
            throw t
        } finally {
            staging.deleteRecursively()
        }
    }

    /**
     * Deletes leftovers of imports that were interrupted (for example when the
     * phone stopped the app): staging folders, and game folders that never
     * made it into the library. Call only while no import is running.
     */
    suspend fun cleanUpInterrupted() {
        val known = games.allLocalDirs().toSet()
        gamesRoot.listFiles().orEmpty().forEach { dir ->
            val leftover = dir.name.startsWith(".staging-") || (!dir.name.startsWith(".") && dir.name !in known)
            if (leftover && isInside(gamesRoot, dir)) dir.deleteRecursively()
        }
        context.cacheDir.listFiles().orEmpty()
            .filter { it.name.startsWith("import-") }
            .forEach { it.delete() }
    }

    private suspend fun copyDir(
        tree: SafTree,
        docId: String,
        into: File,
        depth: Int,
        buffer: ByteArray,
        onBytes: (Int) -> Unit,
    ) {
        if (depth > ImportLimits.MAX_DEPTH) return
        val usedNames = HashSet<String>()
        for (child in tree.children(docId, "", depth)) {
            currentCoroutineContext().ensureActive()
            val safe = SafePaths.sanitizeSegment(child.name) ?: continue
            val unique = uniqueName(safe, usedNames)
            val dest = File(into, unique)
            if (!isInside(gamesRoot, dest)) continue
            if (child.isDirectory) {
                dest.mkdirs()
                copyDir(tree, child.documentId, dest, depth + 1, buffer, onBytes)
            } else {
                tree.open(child.documentId).use { input ->
                    dest.outputStream().use { out ->
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            onBytes(n)
                        }
                    }
                }
            }
        }
    }

    // --------------------------------------------------------------- archives

    /** Extracts a .zip or .7z archive the user picked into PCPlay's private storage. */
    suspend fun importArchive(uri: Uri, onProgress: (ImportProgress) -> Unit): GameEntity {
        val displayName = queryDisplayName(uri) ?: "Game"
        val archiveSize = querySize(uri)
        val kind = detectArchiveKind(uri, displayName)
            ?: throw UserFacingException("Only .zip and .7z archives are supported.")

        val id = UUID.randomUUID().toString()
        val target = File(gamesRoot, id)
        val staging = File(gamesRoot, ".staging-$id")
        val cacheCopy = File(context.cacheDir, "import-$id.7z")
        try {
            staging.mkdirs()
            when (kind) {
                ArchiveKind.ZIP -> extractZip(uri, archiveSize, staging, onProgress)
                ArchiveKind.SEVEN_Z -> {
                    // 7z needs random access, so copy it to the app cache first.
                    requireFreeSpace(archiveSize * 2)
                    copyUriToFile(uri, cacheCopy, archiveSize, onProgress)
                    extract7z(cacheCopy, staging, onProgress)
                }
            }
            // If the archive holds one top folder, use that folder as the game root.
            val top = staging.listFiles().orEmpty()
            val root = if (top.size == 1 && top[0].isDirectory) top[0] else staging
            if (!root.renameTo(target)) throw UserFacingException("Could not finish unpacking the archive.")
            val title = cleanTitle(if (root === staging) displayName.substringBeforeLast('.') else root.name)
            return newInternalGame(id, title, target, "Extracted from ${kind.label}")
        } catch (t: Throwable) {
            target.deleteRecursively()
            throw t
        } finally {
            staging.deleteRecursively()
            cacheCopy.delete()
        }
    }

    private enum class ArchiveKind(val label: String) { ZIP(".zip"), SEVEN_Z(".7z") }

    private fun detectArchiveKind(uri: Uri, name: String): ArchiveKind? {
        val header = resolver.openInputStream(uri)?.use { readHeader(it, 6) } ?: return null
        if (header.size >= 4 && header[0] == 'P'.code.toByte() && header[1] == 'K'.code.toByte()) return ArchiveKind.ZIP
        val sevenZ = byteArrayOf(0x37, 0x7A, 0xBC.toByte(), 0xAF.toByte(), 0x27, 0x1C)
        if (header.size >= 6 && header.copyOf(6).contentEquals(sevenZ)) return ArchiveKind.SEVEN_Z
        // Fall back to the extension only if the header was unreadable.
        return when {
            header.isNotEmpty() -> null
            name.endsWith(".zip", true) -> ArchiveKind.ZIP
            name.endsWith(".7z", true) -> ArchiveKind.SEVEN_Z
            else -> null
        }
    }

    private suspend fun extractZip(uri: Uri, archiveSize: Long, into: File, onProgress: (ImportProgress) -> Unit) {
        val input = resolver.openInputStream(uri) ?: throw UserFacingException("The archive could not be opened.")
        // Japanese games often store file names in Shift-JIS; entries flagged as UTF-8 are read as UTF-8.
        ZipArchiveInputStream(BufferedInputStream(input), zipNameCharset(), true, true).use { zin ->
            val buffer = ByteArray(BUFFER)
            var written = 0L
            var count = 0
            val freeBudget = freeBytes() - ImportLimits.FREE_SPACE_RESERVE_BYTES
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry: ZipArchiveEntry = zin.nextEntry ?: break
                if (++count > ImportLimits.MAX_FILES) throw UserFacingException("The archive has too many files.")
                if (entry.isUnixSymlink) continue
                if (!zin.canReadEntryData(entry)) {
                    throw UserFacingException("This archive is password-protected or uses an unsupported format.")
                }
                val dest = SafePaths.resolveArchiveEntry(into, entry.name) ?: continue // blocks zip slip
                if (entry.isDirectory) {
                    dest.mkdirs(); continue
                }
                dest.parentFile?.mkdirs()
                dest.outputStream().use { out ->
                    while (true) {
                        val n = zin.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        written += n
                        checkBudget(written, freeBudget)
                        val compressed = zin.compressedCount
                        if (compressed > 1_000_000 && zin.uncompressedCount / compressed > ImportLimits.MAX_COMPRESSION_RATIO) {
                            throw UserFacingException("The archive looks damaged or unsafe (it expands too much).")
                        }
                    }
                }
                onProgress(ImportProgress("Unpacking .zip", zin.bytesRead, archiveSize))
            }
        }
    }

    private suspend fun extract7z(file: File, into: File, onProgress: (ImportProgress) -> Unit) {
        SevenZFile.builder().setFile(file).get().use { sevenZ ->
            val entries = sevenZ.entries.toList()
            if (entries.size > ImportLimits.MAX_FILES) throw UserFacingException("The archive has too many files.")
            val total = entries.sumOf { if (it.hasStream()) it.size else 0L }
            checkBudget(total, freeBytes() - ImportLimits.FREE_SPACE_RESERVE_BYTES)
            val buffer = ByteArray(BUFFER)
            var written = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val entry = sevenZ.nextEntry ?: break
                if (entry.isAntiItem) continue
                val dest = SafePaths.resolveArchiveEntry(into, entry.name) ?: continue
                if (entry.isDirectory) {
                    dest.mkdirs(); continue
                }
                dest.parentFile?.mkdirs()
                dest.outputStream().use { out ->
                    while (true) {
                        val n = sevenZ.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        written += n
                        if (written > total + BUFFER) throw UserFacingException("The archive looks damaged.")
                    }
                }
                onProgress(ImportProgress("Unpacking .7z", written, total))
            }
        }
    }

    private suspend fun copyUriToFile(uri: Uri, dest: File, size: Long, onProgress: (ImportProgress) -> Unit) {
        val input = resolver.openInputStream(uri) ?: throw UserFacingException("The archive could not be opened.")
        input.use { inp ->
            dest.outputStream().use { out ->
                val buffer = ByteArray(BUFFER)
                var done = 0L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = inp.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    done += n
                    if (done > ImportLimits.MAX_TOTAL_BYTES) throw UserFacingException("That archive is too large.")
                    onProgress(ImportProgress("Reading archive", done, size))
                }
            }
        }
    }

    // ---------------------------------------------------------------- removal

    /** Removes a game from the library. Copied games are deleted from PCPlay's storage; in-place games are left untouched. */
    suspend fun remove(game: GameEntity) {
        when (game.storageMode) {
            StorageMode.INTERNAL -> localDirOf(game)?.deleteRecursively()
            StorageMode.IN_PLACE -> game.treeUri?.let { uri ->
                runCatching {
                    resolver.releasePersistableUriPermission(
                        Uri.parse(uri),
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                    )
                }
            }
        }
        games.delete(game.id)
        audit.record(AuditType.GAME_REMOVED, game, if (game.storageMode == StorageMode.INTERNAL) "Files deleted from phone" else "Original folder kept")
    }

    /** The private folder of a copied game, or null if the stored name is not safe. */
    fun localDirOf(game: GameEntity): File? {
        val name = game.localDir ?: return null
        val safe = SafePaths.sanitizeSegment(name) ?: return null
        if (safe != name) return null
        val dir = File(gamesRoot, safe)
        return if (isInside(gamesRoot, dir)) dir else null
    }

    // ---------------------------------------------------------------- helpers

    private suspend fun newInternalGame(id: String, title: String, dir: File, how: String): GameEntity {
        val names = ArrayList<String>()
        var files = 0
        var bytes = 0L
        dir.walkTopDown().maxDepth(ImportLimits.MAX_DEPTH).forEach { f ->
            val rel = f.relativeTo(dir).invariantSeparatorsPath
            if (rel.isEmpty()) return@forEach
            val depth = rel.count { it == '/' } + 1
            if (f.isFile) {
                files++
                bytes += f.length()
            }
            if (depth <= ImportLimits.DETECT_DEPTH && names.size < ImportLimits.DETECT_MAX_FILES) {
                names += if (f.isDirectory) "$rel/" else rel
            }
        }
        val detected = EngineDetector.detect(names) { rel ->
            runCatching { File(dir, rel).inputStream().use { readHeader(it) } }.getOrNull()
        }
        val game = GameEntity(
            id = id,
            title = title,
            engineId = detected.engine.id,
            detectReason = detected.reason,
            storage = StorageMode.INTERNAL.name,
            treeUri = null,
            localDir = id,
            sizeBytes = bytes,
            fileCount = files,
            addedAt = System.currentTimeMillis(),
            lastPlayedAt = null,
        )
        games.insert(game)
        audit.record(AuditType.GAME_IMPORTED, game, "$how · ${detected.engine.displayName}")
        return game
    }

    private fun cleanTitle(raw: String): String =
        TextSanitizer.clean(raw, ImportLimits.MAX_TITLE_CHARS).ifEmpty { "Untitled game" }

    private fun uniqueName(name: String, used: MutableSet<String>): String {
        var candidate = name
        var i = 2
        while (!used.add(candidate.lowercase())) candidate = "${name}_${i++}"
        return candidate
    }

    private fun isInside(root: File, file: File): Boolean =
        file.canonicalPath.startsWith(root.canonicalPath + File.separator)

    private fun freeBytes(): Long = StatFs(context.filesDir.path).availableBytes

    private fun requireFreeSpace(needed: Long) {
        if (needed + ImportLimits.FREE_SPACE_RESERVE_BYTES > freeBytes()) {
            throw UserFacingException("Not enough free space on the phone. Free up space or play the game in place.")
        }
    }

    private fun checkBudget(written: Long, budget: Long) {
        if (written > budget) throw UserFacingException("Not enough free space on the phone to unpack this archive.")
        if (written > ImportLimits.MAX_TOTAL_BYTES) throw UserFacingException("That archive is too large.")
    }

    private fun queryDisplayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun querySize(uri: Uri): Long = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        } ?: 0L
    }.getOrDefault(0L)

    private fun zipNameCharset(): String =
        listOf("windows-31j", "Shift_JIS", "UTF-8").first { runCatching { Charset.isSupported(it) }.getOrDefault(false) }

    private companion object {
        const val BUFFER = 64 * 1024

        fun readHeader(input: InputStream, size: Int = 16): ByteArray {
            val buf = ByteArray(size)
            var read = 0
            while (read < size) {
                val n = input.read(buf, read, size - read)
                if (n < 0) break
                read += n
            }
            return buf.copyOf(read)
        }
    }
}
