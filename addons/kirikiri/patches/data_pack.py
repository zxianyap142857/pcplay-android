"""Add Scripts.loadDataPack/saveDataPack/makeDataPackDigest/makeDataPackThumb and Storages.saveOctet (unencrypted packs only).

Some games (for example 犯罪边界) keep character-layer data in .pbd "data
packs" and save settings with saveDataPack. The Windows engine reads them
through a plugin krkr2 does not have, so character pictures are missing and
the log fills with 'Member "loadDataPack" does not exist'. This copies
engine-src/PcPlayDataPack*.{cpp,h} into krkr2's plugins, builds them, and
loads the module at start (games call it without Plugins.link).
Encrypted packs are not supported and still fail with a script error.
Usage: python3 data_pack.py <krkr2 checkout>
"""
import pathlib
import shutil
import sys

here = pathlib.Path(__file__).resolve().parent.parent / "engine-src"
root = pathlib.Path(sys.argv[1]) / "cpp"
plugins = root / "plugins"


def fail(what):
    sys.exit(f"data_pack.py: krkr2 changed, cannot find {what}")


for name in ("PcPlayDataPack.cpp", "PcPlayDataPackCore.h"):
    shutil.copyfile(here / name, plugins / name)

cmake = plugins / "CMakeLists.txt"
src = cmake.read_text(encoding="utf-8")
old = "    LayerExRaster.cpp\n"
if src.count(old) != 1:
    fail("the plugin source list")
cmake.write_text(src.replace(old, old + "    PcPlayDataPack.cpp\n"), encoding="utf-8")

impl = root / "core/plugin/PluginImpl.cpp"
src = impl.read_text(encoding="utf-8")
old = '    ncbAutoRegister::LoadModule(TJS_W("xp3filter.dll"));\n'
if src.count(old) != 1:
    fail("the built-in module list")
impl.write_text(src.replace(
    old, old + '    // PCPlay: Scripts.loadDataPack / saveDataPack for every game.\n'
    '    ncbAutoRegister::LoadModule(TJS_W("pcplay_datapack.dll"));\n'),
    encoding="utf-8")
print("Added", plugins / "PcPlayDataPack.cpp")
