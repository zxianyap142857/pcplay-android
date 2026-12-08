"""Add a stand-in for the GlitchEffect.dll plugin.

Some games (for example 犯罪边界) link GlitchEffect.dll, a Windows-only
plugin, and call Layer.glitchCopy(dx, dy, src, sx, sy, sw, sh, options) to
draw a picture with a "glitch" distortion. krkr2 has no such plugin, so the
game stops with 'Member "glitchCopy" does not exist'. This adds a built-in
GlitchEffect.dll module whose glitchCopy copies the picture without the
distortion (Layer.copyRect), so the game can go on.
Usage: python3 glitch_effect_stub.py <krkr2 checkout>
"""
import pathlib
import sys

root = pathlib.Path(sys.argv[1]) / "cpp/plugins"

(root / "GlitchEffect.cpp").write_text(r'''// PCPlay: stand-in for the Windows GlitchEffect.dll plugin.
// Layer.glitchCopy draws the source without the glitch distortion.
#include "ncbind.hpp"

#define NCB_MODULE_NAME TJS_W("GlitchEffect.dll")

struct PcPlayGlitchLayer {
    // glitchCopy(dx, dy, src, sx, sy, sw, sh [, options])
    static tjs_error glitchCopy(tTJSVariant *result, tjs_int numparams,
                                tTJSVariant **param, iTJSDispatch2 *objthis) {
        if(numparams < 7) return TJS_E_BADPARAMCOUNT;
        if(!objthis) return TJS_E_NATIVECLASSCRASH;
        return objthis->FuncCall(0, TJS_W("copyRect"), nullptr, result, 7,
                                 param, objthis);
    }
};

NCB_ATTACH_CLASS(PcPlayGlitchLayer, Layer) {
    RawCallback(TJS_W("glitchCopy"), &PcPlayGlitchLayer::glitchCopy, 0);
};
''', encoding="utf-8")

cmake = root / "CMakeLists.txt"
src = cmake.read_text(encoding="utf-8")
old = "    LayerExRaster.cpp\n"
if src.count(old) != 1:
    sys.exit("glitch_effect_stub.py: krkr2 changed, cannot find the plugin source list")
cmake.write_text(src.replace(old, old + "    GlitchEffect.cpp\n"), encoding="utf-8")
print("Added", root / "GlitchEffect.cpp")
