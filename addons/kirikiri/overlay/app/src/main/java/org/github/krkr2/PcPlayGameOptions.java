package org.github.krkr2;

import android.app.Activity;
import android.system.Os;
import android.util.Log;

import org.json.JSONObject;

/**
 * Per-game options from PCPlay's game profile (extra.PROFILE_JSON).
 *
 * The start screen reads the profile and hands the checked values to the
 * game screen, which sets them as environment variables for the engine
 * before the game starts. Only known values pass; anything else falls back
 * to the default.
 * Part of the PCPlay KiriKiri add-on overlay.
 */
final class PcPlayGameOptions {
    private static final String TAG = "PCPlayKiriKiri";
    static final String EXTRA_MOVIE_QUALITY = "org.github.krkr2.extra.MOVIE_QUALITY";
    /** Read by the engine patch (patches/movie_quality.py). */
    static final String ENV_MOVIE_QUALITY = "PCPLAY_MOVIE_QUALITY";
    static final String MOVIE_FAST = "fast";
    static final String MOVIE_FULL = "full";
    private static final int MAX_PROFILE_CHARS = 8192;

    private PcPlayGameOptions() {
    }

    /** "fast" or "full"; "fast" for a missing, broken or unknown value. */
    static String movieQualityFrom(String profileJson) {
        if (profileJson == null || profileJson.length() > MAX_PROFILE_CHARS) {
            return MOVIE_FAST;
        }
        try {
            return checked(new JSONObject(profileJson).optString("movieQuality", MOVIE_FAST));
        } catch (Exception broken) {
            return MOVIE_FAST;
        }
    }

    private static String checked(String value) {
        return MOVIE_FULL.equals(value) ? MOVIE_FULL : MOVIE_FAST;
    }

    /** Game process, before the engine starts. Never throws. */
    static void apply(Activity activity) {
        String quality = MOVIE_FAST;
        try {
            if (activity.getIntent() != null) {
                quality = checked(activity.getIntent().getStringExtra(EXTRA_MOVIE_QUALITY));
            }
            Os.setenv(ENV_MOVIE_QUALITY, quality, true);
        } catch (Exception e) {
            Log.w(TAG, "Could not apply game options: " + e.getClass().getSimpleName());
        }
    }
}
