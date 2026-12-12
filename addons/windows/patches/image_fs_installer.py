"""Lets PCPlay's start screen install the Windows system files.

Winlator only installs them from its own home screen (MainActivity). The
installer uses nothing specific to that screen, so it is widened to accept
any screen of the app.
"""
from common import JAVA, replace_all, root

path = root() / JAVA / "xenvironment/ImageFsInstaller.java"
replace_all(path, "final MainActivity activity", "final androidx.appcompat.app.AppCompatActivity activity",
            "image_fs_installer", at_least=4)
