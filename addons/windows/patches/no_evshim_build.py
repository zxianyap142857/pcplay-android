"""Skips building Winlator's controller shim (evshim) from source.

It needs an SDL2 source tree that Winlator's repository points to but does
not publish (a submodule with no address). The built library is not packed
into the APK anyway: Wine loads the copy that ships in the Wine system files
(imagefs/usr/lib/libevshim.so).
"""
from common import APP, root

path = root() / APP / "cpp/CMakeLists.txt"
text = path.read_text(encoding="utf-8")
start = text.find("# ---- EVSHIM (phase-0 stub)")
end_marker = '"${CMAKE_CURRENT_SOURCE_DIR}/jniLibs/${ANDROID_ABI}")'
end = text.find(end_marker, start)
if start < 0 or end < 0 or "add_subdirectory(sdl2)" not in text[start:end]:
    raise SystemExit("no_evshim_build: Winlator's evshim block changed")
text = text[:start] + "# PCPlay: evshim is not built here (see addons/windows/patches/no_evshim_build.py).\n" \
    + text[end + len(end_marker):]
path.write_text(text, encoding="utf-8")
print("no_evshim_build: patched CMakeLists.txt")
