"""Builds PCPlay's in-place file library (cpp/pcplay/pcplay_files.c) with
Winlator's own native code, so it ships in the APK as libpcplayfiles.so."""
from common import APP, root

path = root() / APP / "cpp/CMakeLists.txt"
text = path.read_text(encoding="utf-8")
if "add_library(winlator SHARED" not in text:
    raise SystemExit("preload_library: Winlator's CMakeLists.txt changed")
if "pcplayfiles" in text:
    raise SystemExit("preload_library: already patched")
text += """
# PCPlay: lets Wine read big game files in place (see pcplay/pcplay_files.c).
add_library(pcplayfiles SHARED pcplay/pcplay_files.c)
target_link_libraries(pcplayfiles dl)
"""
path.write_text(text, encoding="utf-8")
print("preload_library: patched CMakeLists.txt")
