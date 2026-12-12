"""Gives Wine the in-place file broker (see pcplay/PcPlaySession.addEnv).

Runs after Winlator has set its own LD_PRELOAD and merged the container's
and shortcut's variables, so PCPlay's library is added to the list instead
of replacing it. Does nothing for games not started by PCPlay.
"""
from common import JAVA, replace_once, root

path = root() / JAVA / "xenvironment/components/BionicProgramLauncherComponent.java"
replace_once(path,
             """        if (this.envVars != null) {
            envVars.putAll(this.envVars);
        }
""",
             """        if (this.envVars != null) {
            envVars.putAll(this.envVars);
        }
        // PCPlay: in-place game files (no-op for games not started by PCPlay).
        com.winlator.cmod.pcplay.PcPlaySession.addEnv(envVars);
""",
             "launcher_env")
