"""Test builds: keeps PCPlay's Wine log running on the game screen.

Winlator's game screen clears every Wine output listener when it opens,
which also dropped the one behind PCPlay's "Copy short log". PCPlay's
listener is added back right after.
"""
from common import JAVA, replace_once, root

path = root() / JAVA / "XServerDisplayActivity.java"
replace_once(path,
             """        ProcessHelper.removeAllDebugCallbacks();
""",
             """        ProcessHelper.removeAllDebugCallbacks();
        // PCPlay: keep the Wine log for "Copy short log" (test builds only).
        com.winlator.cmod.pcplay.PcPlaySession.restoreWineLog();
""",
             "wine_log")
