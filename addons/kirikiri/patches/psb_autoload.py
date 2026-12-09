"""Load a .pimg/.psb package on demand when a psb:// path names it.

Games such as 犯罪边界 load "message.PIMG" once and then refer to its
pictures as psb://message.pimg/5577.tlg. A save remembers those names, so
after the game is restarted and a save is loaded, the names are used before
the package was ever loaded, and the engine stops with "Cannot open storage
psb://message.pimg/...": the message window is drawn as a plain coloured box.
The Windows psbfile.dll finds the package by itself; this does the same:
on a miss, the psb storage loads the package named by the first part of the
path (once) and registers its pictures.
Usage: python3 psb_autoload.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/plugins/psbfile/PSBMedia.cpp"
src = path.read_text(encoding="utf-8")

old_inc = '#include "log/TVPLog.h"\n'
new_inc = old_inc + '''#include "PSBFile.h"
#include "PSBMediaRegistry.h"

#include <unordered_set>

namespace {
    // PCPlay: load the package a psb:// path names, the first time it is
    // missing, so that names kept in save data still resolve after a restart.
    void PcPlayPsbAutoLoad(const ttstr &name) {
        static std::unordered_set<std::string> tried;
        const tjs_int slash = name.IndexOf(TJS_W('/'));
        if(slash <= 0)
            return;
        const ttstr container = name.SubString(0, slash);
        if(!tried.insert(container.AsStdString()).second)
            return;
        try {
            if(TVPGetPlacedPath(container).IsEmpty())
                return;
            PSB::PSBFile file;
            if(file.loadPSBFile(container))
                PSB::registerRootResources(container, file);
        } catch(...) {
            // Not a package the game has; the normal error follows.
        }
    }
} // namespace
'''
if "PcPlayPsbAutoLoad" not in src:
    assert src.count(old_inc) == 1, "PSBMedia.cpp include not found"
    src = src.replace(old_inc, new_inc, 1)

old_check = '''    bool PSBMedia::CheckExistentStorage(const ttstr &name) {
        return _resources.find(name.AsStdString()) != _resources.end();
    }'''
new_check = '''    bool PSBMedia::CheckExistentStorage(const ttstr &name) {
        if(_resources.find(name.AsStdString()) == _resources.end())
            PcPlayPsbAutoLoad(name);
        return _resources.find(name.AsStdString()) != _resources.end();
    }'''
old_open = '''    tTJSBinaryStream *PSBMedia::Open(const ttstr &name, tjs_uint32 flags) {
        const auto found = _resources.find(name.AsStdString());'''
new_open = '''    tTJSBinaryStream *PSBMedia::Open(const ttstr &name, tjs_uint32 flags) {
        if(_resources.find(name.AsStdString()) == _resources.end())
            PcPlayPsbAutoLoad(name);
        const auto found = _resources.find(name.AsStdString());'''
for old, new in ((old_check, new_check), (old_open, new_open)):
    if new not in src:
        assert src.count(old) == 1, "PSBMedia.cpp anchor not found"
        src = src.replace(old, new, 1)

path.write_text(src, encoding="utf-8")
print("psb_autoload: patched", path)
