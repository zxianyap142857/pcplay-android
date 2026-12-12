"""Leaving a game PCPlay started closes the add-on instead of restarting it.

Winlator "restarts the app" (opens its home screen) when the game screen
closes. The add-on has no home screen, and the person should land back in
PCPlay, so for PCPlay's games the add-on closes completely instead.
"""
from common import JAVA, replace_once, root

path = root() / JAVA / "core/AppUtils.java"
replace_once(path,
             """    public static void restartApplication(Context context, int selectedMenuItemId) {
""",
             """    public static void restartApplication(Context context, int selectedMenuItemId) {
        // PCPlay: back to the launcher after a game it started.
        if (com.winlator.cmod.pcplay.PcPlaySession.onGameScreenExit(context)) return;
        if (context.getPackageManager().getLaunchIntentForPackage(context.getPackageName()) == null) {
            // The add-on has no home screen to restart into.
            if (context instanceof android.app.Activity) ((android.app.Activity) context).finishAffinity();
            Runtime.getRuntime().exit(0);
            return;
        }
""",
             "exit_to_pcplay")
