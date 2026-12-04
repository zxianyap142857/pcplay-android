package io.github.zxianyap142857.pcplay.core

/**
 * Hard limits for importing, so a broken or hostile archive or folder
 * cannot fill the phone or hang the app.
 */
object ImportLimits {
    /** Most files a single game may contain. Large VNs have a few thousand. */
    const val MAX_FILES = 200_000

    /** Largest single game we copy or extract: 64 GiB. */
    const val MAX_TOTAL_BYTES = 64L * 1024 * 1024 * 1024

    /** Deepest folder nesting we follow. */
    const val MAX_DEPTH = 32

    /** Folder depth scanned for engine detection (game files sit near the top). */
    const val DETECT_DEPTH = 3

    /** Most names collected for engine detection. */
    const val DETECT_MAX_FILES = 20_000

    /** Keep this much space free on the phone after copying. */
    const val FREE_SPACE_RESERVE_BYTES = 512L * 1024 * 1024

    /** Reject archive entries that claim a compression ratio above this ("zip bomb"). */
    const val MAX_COMPRESSION_RATIO = 1000L

    /** Longest game title we store. */
    const val MAX_TITLE_CHARS = 120
}
