"""Points Winlator's fixed app-data paths at the add-on's own package.

Winlator writes "/data/data/com.winlator.cmod/..." in a few places. The
add-on has its own package name (so it installs next to Winlator), and its
files live under that name instead. The Wine system files get the same
change in fix_assets.py. The name must keep the same length, because the
Wine system files are compiled programs with the path built in.
"""
from common import APP, root

OLD = "com.winlator.cmod"
NEW = "io.pcplay.windows"
assert len(OLD) == len(NEW)

base = root()
changed = 0
sources = list((base / APP / "java").rglob("*.java"))
for pattern in ("*.c", "*.cpp", "*.h"):
    sources += list((base / APP / "cpp").rglob(pattern))
for path in sources:
    try:
        text = path.read_text(encoding="utf-8")
    except UnicodeDecodeError:
        continue
    patched = text.replace("/data/data/" + OLD + "/", "/data/data/" + NEW + "/") \
                  .replace("/data/user/0/" + OLD + "/", "/data/user/0/" + NEW + "/")
    if patched != text:
        path.write_text(patched, encoding="utf-8")
        changed += 1
if changed == 0:
    raise SystemExit("package_paths: no fixed paths found; Winlator changed")
print(f"package_paths: patched {changed} files")
