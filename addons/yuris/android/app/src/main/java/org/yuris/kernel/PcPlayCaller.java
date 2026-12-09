package org.yuris.kernel;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ProviderInfo;
import android.net.Uri;
import android.os.Build;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Checks that a RUN_GAME request really comes from the PCPlay launcher before
 * the add-on touches any file. Part of the PCPlay YU-RIS add-on (adapted from the KiriKiri add-on).
 */
final class PcPlayCaller {
    static final String NS = "io.github.zxianyap142857.pcplay";
    static final String ACTION_RUN_GAME = NS + ".action.RUN_GAME";
    static final String EXTRA_CONTRACT_VERSION = NS + ".extra.CONTRACT_VERSION";
    static final String EXTRA_GAME_ID = NS + ".extra.GAME_ID";
    static final String EXTRA_GAME_TITLE = NS + ".extra.GAME_TITLE";
    static final String EXTRA_ENGINE_ID = NS + ".extra.ENGINE_ID";
    static final String EXTRA_PROFILE_JSON = NS + ".extra.PROFILE_JSON";
    static final int CONTRACT_VERSION = 1;

    private static final String RELEASE_LAUNCHER = NS;
    private static final String DEBUG_LAUNCHER = NS + ".debug";
    private static final String EXTERNAL_STORAGE = "com.android.externalstorage.documents";

    /** Thrown with a message that is safe to show to the user. */
    static final class Rejected extends Exception {
        Rejected(String message) {
            super(message);
        }
    }

    private PcPlayCaller() {}

    /** Launcher packages this build of the add-on accepts. */
    static List<String> trustedLaunchers(Activity activity) {
        boolean debuggable = (activity.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        // Debug (test) builds come from cloud builds with throw-away keys, so
        // they also accept the debug launcher. Release builds accept only the
        // release launcher, and only when it is signed with the same key.
        return debuggable
                ? Arrays.asList(RELEASE_LAUNCHER, DEBUG_LAUNCHER)
                : Collections.singletonList(RELEASE_LAUNCHER);
    }

    /** Returns the verified game folder URI, or throws [Rejected]. */
    static Uri verify(Activity activity) throws Rejected {
        Intent intent = activity.getIntent();
        if (intent == null || !ACTION_RUN_GAME.equals(intent.getAction())) {
            throw new Rejected("Start YU-RIS games from the PCPlay app.");
        }
        if (intent.getIntExtra(EXTRA_CONTRACT_VERSION, 0) != CONTRACT_VERSION) {
            throw new Rejected("This add-on does not match your PCPlay version. Update both apps.");
        }
        Uri uri = intent.getData();
        if (uri == null || !"content".equals(uri.getScheme()) || uri.getAuthority() == null) {
            throw new Rejected("PCPlay did not send a game folder.");
        }

        List<String> trusted = trustedLaunchers(activity);
        String caller = callerPackage(activity);
        if (caller == null || !trusted.contains(caller)) {
            throw new Rejected("Start YU-RIS games from the PCPlay app.");
        }
        PackageManager pm = activity.getPackageManager();
        if (!trusted.contains(DEBUG_LAUNCHER)
                && pm.checkSignatures(activity.getPackageName(), caller) != PackageManager.SIGNATURE_MATCH) {
            throw new Rejected("This add-on and PCPlay come from different builds. Install both from the same release.");
        }

        String authority = uri.getAuthority();
        if (!EXTERNAL_STORAGE.equals(authority)) {
            // Games copied into PCPlay come through PCPlay's own document provider.
            ProviderInfo provider = pm.resolveContentProvider(authority, 0);
            if (provider == null || !caller.equals(provider.packageName)
                    || !authority.equals(caller + ".games")) {
                throw new Rejected("PCPlay sent a game folder this add-on cannot open.");
            }
        }
        return uri;
    }

    private static String callerPackage(Activity activity) {
        if (Build.VERSION.SDK_INT >= 34) {
            // PCPlay opts in to sharing its identity (ActivityOptions
            // .setShareIdentityEnabled), so Android tells us who started us.
            String pkg = activity.getLaunchedFromPackage();
            if (pkg != null) {
                return pkg;
            }
        }
        // Older Android versions: the referrer is the best hint available. The
        // folder itself can only be read if the caller granted access to it.
        Uri referrer = activity.getReferrer();
        if (referrer != null && "android-app".equals(referrer.getScheme())) {
            return referrer.getHost();
        }
        return null;
    }
}
