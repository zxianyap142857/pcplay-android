package io.github.zxianyap142857.pcplay.data

import android.content.Context
import io.github.zxianyap142857.pcplay.core.MovieQuality
import org.json.JSONObject

/**
 * Reads and writes the per-game settings in [GameEntity.profileJson].
 * A broken or oversized profile is treated as empty, never as an error.
 */
object GameProfile {
    private const val MAX_CHARS = 8_192

    private fun parse(json: String): JSONObject =
        if (json.length > MAX_CHARS) JSONObject() else runCatching { JSONObject(json) }.getOrDefault(JSONObject())

    /** The game's own choice, or null when it follows the default. */
    fun movieQuality(json: String): MovieQuality? =
        MovieQuality.fromId(parse(json).optString(MovieQuality.PROFILE_KEY, ""))

    /** Profile with the game's own choice set, or removed when [quality] is null. */
    fun withMovieQuality(json: String, quality: MovieQuality?): String {
        val obj = parse(json)
        if (quality == null) obj.remove(MovieQuality.PROFILE_KEY) else obj.put(MovieQuality.PROFILE_KEY, quality.id)
        return obj.toString()
    }

    /** Profile sent to the add-on: every setting resolved, defaults filled in. */
    fun forLaunch(json: String, defaultMovieQuality: MovieQuality): String {
        val obj = parse(json)
        obj.put(MovieQuality.PROFILE_KEY, (movieQuality(json) ?: defaultMovieQuality).id)
        return obj.toString()
    }
}

/** Settings that apply to every game. Kept in the app's private preferences. */
class LauncherSettings(context: Context) {
    private val prefs = context.getSharedPreferences("pcplay_settings", Context.MODE_PRIVATE)

    var defaultMovieQuality: MovieQuality
        get() = MovieQuality.fromId(prefs.getString(KEY_MOVIE_QUALITY, null)) ?: MovieQuality.DEFAULT
        set(value) = prefs.edit().putString(KEY_MOVIE_QUALITY, value.id).apply()

    private companion object {
        const val KEY_MOVIE_QUALITY = "default_movie_quality"
    }
}
