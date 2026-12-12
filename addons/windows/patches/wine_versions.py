"""Keeps only the Wine build the add-on uses (Proton 9 x86_64 with Box64).

Winlator Cmod also ships an Arm64EC build of Proton. Visual novels run on the
x86_64 build, so the Arm64EC files are left out to make the APK smaller.
"""
from common import APP, replace_once, root

base = root()
path = base / APP / "res/values/arrays.xml"
replace_once(path,
             """        <item>proton-9.0-x86_64</item>
        <item>proton-9.0-arm64ec</item>
""",
             """        <item>proton-9.0-x86_64</item>
""",
             "wine_versions")
assets = base / APP / "assets"
for name in ("proton-9.0-arm64ec.txz", "proton-9.0-arm64ec_container_pattern.tzst"):
    f = assets / name
    if f.exists():
        f.unlink()
        print(f"wine_versions: removed {name}")
