"""Shows PCPlay's ESC button on the game screen for games PCPlay started."""
from common import JAVA, replace_once, root

path = root() / JAVA / "XServerDisplayActivity.java"
replace_once(path,
             """        rootView.addView(inputControlsView);
""",
             """        rootView.addView(inputControlsView);
        // PCPlay: on-screen ESC key (menus, hide text box).
        if (com.winlator.cmod.pcplay.PcPlaySession.isActive()) {
            com.winlator.cmod.pcplay.PcPlayEscButton.attach(rootView, xServer);
        }
""",
             "esc_button")
