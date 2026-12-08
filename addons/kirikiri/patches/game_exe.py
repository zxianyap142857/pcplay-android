"""Make System.exeName name the game's own .exe.

On Windows, System.exeName is the game's .exe. krkr2 on Android returns the
game folder instead. Some games check their own .exe at startup (for
example the 炎のおっぱい series) and stop with "startup failed: corrupted
execution file" when System.exeName is not a file. The add-on finds the
game's .exe and passes its path in PCPLAY_GAME_EXE; System.exeName then
returns it. Without the variable, krkr2's behaviour is unchanged.
Usage: python3 game_exe.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/base/impl/SystemImpl.cpp"
src = path.read_text(encoding="utf-8")
old = "    static ttstr exename(TVPNormalizeStorageName(ExePath()));\n"
if src.count(old) != 1:
    sys.exit("game_exe.py: krkr2 changed, cannot find System.exeName")
src = src.replace(old, """    // PCPlay: the game's own .exe when the add-on found one.
    static ttstr exename(TVPNormalizeStorageName(
        std::getenv("PCPLAY_GAME_EXE") && *std::getenv("PCPLAY_GAME_EXE")
            ? ttstr(std::getenv("PCPLAY_GAME_EXE"))
            : ExePath()));
""")
src = src.replace('#include "tjsCommHead.h"\n', '#include "tjsCommHead.h"\n#include <cstdlib>\n', 1)
path.write_text(src, encoding="utf-8")
print("Patched", path)
