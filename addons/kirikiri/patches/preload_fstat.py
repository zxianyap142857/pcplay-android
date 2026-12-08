"""Load the built-in fstat.dll functions at start for every game.

KiriKiri Z builds and many game engines include the Storages functions of
fstat.dll (isExistentDirectory, dirlist, ...) without a Plugins.link call.
Games written for them stop with 'Member "isExistentDirectory" does not
exist' (for example 犯罪边界). krkr2 has those functions built in but only
adds them when a game links fstat.dll, so add them at start, like
xp3filter.dll. A later Plugins.link("fstat.dll") still works.
Usage: python3 preload_fstat.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/plugin/PluginImpl.cpp"
src = path.read_text(encoding="utf-8")
old = '    ncbAutoRegister::LoadModule(TJS_W("xp3filter.dll"));\n'
if src.count(old) != 1:
    sys.exit("preload_fstat.py: krkr2 changed, cannot find the built-in module list")
src = src.replace(old, old + '    // PCPlay: Storages.isExistentDirectory and friends for every game.\n'
                  '    ncbAutoRegister::LoadModule(TJS_W("fstat.dll"));\n')
path.write_text(src, encoding="utf-8")
print("Patched", path)
