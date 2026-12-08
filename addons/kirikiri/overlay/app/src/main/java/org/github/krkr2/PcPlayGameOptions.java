package org.github.krkr2;

import android.app.Activity;
import android.system.Os;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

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
    static final String EXTRA_GAME_EXE = "org.github.krkr2.extra.GAME_EXE";
    /** Read by the engine patch (patches/game_exe.py) for System.exeName. */
    static final String ENV_GAME_EXE = "PCPLAY_GAME_EXE";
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
            String exe = activity.getIntent() == null ? null
                    : checkedGameExe(activity, activity.getIntent().getStringExtra(EXTRA_GAME_EXE));
            if (exe != null) {
                Os.setenv(ENV_GAME_EXE, exe, true);
            } else {
                Os.unsetenv(ENV_GAME_EXE);
            }
        } catch (Exception e) {
            Log.w(TAG, "Could not apply game options: " + e.getClass().getSimpleName());
        }
    }

    /** The path when it is an .exe inside the add-on's own game copies, else null. */
    static String checkedGameExe(Activity activity, String path) {
        if (path == null || path.isEmpty() || path.length() > 1024) {
            return null;
        }
        try {
            File games = new File(activity.getFilesDir(), "pcplay-games").getCanonicalFile();
            File exe = new File(path).getCanonicalFile();
            if (!exe.getPath().startsWith(games.getPath() + File.separator)
                    || !exe.getName().toLowerCase(Locale.ROOT).endsWith(".exe")
                    || !exe.isFile()) {
                return null;
            }
            return exe.getPath();
        } catch (IOException | SecurityException e) {
            return null;
        }
    }
}
