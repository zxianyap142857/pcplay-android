package io.github.zxianyap142857.pcplay.core

import java.io.File

/**
 * Input checks for anything that turns outside data (archive entries,
 * folder names, titles) into a file path or into stored text.
 */
object SafePaths {

    /** Longest file name segment we create. Most Android file systems allow 255 bytes. */
    const val MAX_SEGMENT_CHARS = 120

    private val WINDOWS_RESERVED = setOf(
        "con", "prn", "aux", "nul",
        "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
        "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9",
    )

    /**
     * Returns a safe single path segment (no separators), or null if the name
     * is empty or is "." / "..".
     */
    fun sanitizeSegment(raw: String): String? {
        val cleaned = buildString {
            for (ch in raw) {
                when {
                    ch.code < 0x20 || ch.code == 0x7F -> Unit // control characters
                    ch == '/' || ch == '\\' || ch == ':' || ch == '*' || ch == '?' ||
                        ch == '"' || ch == '<' || ch == '>' || ch == '|' -> append('_')
                    else -> append(ch)
                }
            }
        }.trim().trimEnd('.')
        if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") return null
        val limited = if (cleaned.length > MAX_SEGMENT_CHARS) cleaned.take(MAX_SEGMENT_CHARS) else cleaned
        val stem = limited.substringBefore('.').lowercase()
        return if (stem in WINDOWS_RESERVED) "_$limited" else limited
    }

    /**
     * Turns an archive entry name into a file inside [root], or returns null
     * when the entry would escape [root] ("zip slip"), is absolute, or is empty.
     */
    fun resolveArchiveEntry(root: File, entryName: String): File? {
        if (entryName.isEmpty() || entryName.contains('\u0000')) return null
        val normalized = entryName.replace('\\', '/')
        if (normalized.startsWith("/")) return null
        if (normalized.length >= 2 && normalized[1] == ':') return null // C:/...

        val parts = normalized.split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty()) return null
        if (parts.any { it == ".." }) return null

        val safeParts = parts.map { sanitizeSegment(it) ?: return null }
        var file = root
        for (part in safeParts) file = File(file, part)

        // Belt and braces: compare canonical paths.
        val rootCanonical = root.canonicalFile
        val fileCanonical = file.canonicalFile
        val inside = fileCanonical.path.startsWith(rootCanonical.path + File.separator)
        return if (inside) file else null
    }

    /** Joins already-sanitised segments into a relative path using '/'. */
    fun relative(vararg segments: String): String = segments.joinToString("/")
}

/** Cleans free text (titles, audit details) before it is shown or stored. */
object TextSanitizer {
    fun clean(raw: String, maxChars: Int): String {
        val sb = StringBuilder()
        for (ch in raw) {
            if (ch.code < 0x20 || ch.code == 0x7F || ch in '\u202A'..'\u202E' || ch in '\u2066'..'\u2069') {
                // Drop control characters and bidi overrides that can disguise text.
                if (ch == '\t' || ch == '\n') sb.append(' ')
                continue
            }
            sb.append(ch)
            if (sb.length >= maxChars) break
        }
        return sb.toString().trim()
    }
}
