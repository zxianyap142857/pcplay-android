package io.github.zxianyap142857.pcplay.core

/**
 * How an add-on plays big movies (for example 1080p at 60 fps).
 * The [id] is stored in game profiles and sent to add-ons, so never rename it.
 */
enum class MovieQuality(val id: String, val label: String, val detail: String) {
    FAST("fast", "Fast", "Big movies are decoded at half size and enlarged. Smooth, a little soft."),
    FULL("full", "Full quality", "Big movies are decoded at full size. Sharp, but can be slow on phones."),
    ;

    companion object {
        /** Profile key, shared with the add-ons (see docs/ADDON_CONTRACT.md). */
        const val PROFILE_KEY = "movieQuality"
        val DEFAULT = FAST

        /** Unknown or missing values give null, so the caller falls back to its default. */
        fun fromId(id: String?): MovieQuality? = entries.firstOrNull { it.id == id }
    }
}
