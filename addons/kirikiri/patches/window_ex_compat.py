"""windowEx.dll compatibility: monitor info and the maximized/minimized flags.

Games with a resizable-window script (for example WindowResizable.ks) read
System.getMonitorInfo(...).work.w and Window.maximized. krkr2's windowEx
returns nothing for the first and does not register the second, so those
games stop with "Cannot convert the variable type (() to Object)" or
'Member "maximized" does not exist'. On Android the game always fills the
screen, so report one monitor the size of the screen and a window that is
neither maximized nor minimized.
Usage: python3 window_ex_compat.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/plugins/windowEx.cpp"
src = path.read_text(encoding="utf-8")


def once(old, new, what):
    global src
    if src.count(old) != 1:
        sys.exit(f"window_ex_compat.py: krkr2 changed, cannot find {what}")
    src = src.replace(old, new)


once('#include "WindowImpl.h"\n',
     '#include "WindowImpl.h"\n#include "TVPScreen.h"\n', "includes")

once("    static bool isMaximized(iTJSDispatch2 *obj) { return true; }\n",
     "    static bool isMaximized(iTJSDispatch2 *obj) { return false; }\n",
     "isMaximized")

once("""    // RawCallback(TJS_W("maximized"),           &Class::getMaximized,
    // &Class::setMaximized, 0); RawCallback(TJS_W("minimized"),
    // &Class::getMinimized,      &Class::setMinimized, 0);
""",
     """    // PCPlay: always full screen on Android: neither maximized nor minimized.
    RawCallback(TJS_W("maximized"), &Class::getMaximized,
                &Class::setMaximized, 0);
    RawCallback(TJS_W("minimized"), &Class::getMinimized,
                &Class::setMinimized, 0);
""", "maximized registration")

once("""    static tjs_error getMonitorInfo(tTJSVariant *result, tjs_int numparams,
                                    tTJSVariant **param,
                                    iTJSDispatch2 *objthis) {
        return TJS_S_OK;
    }
""",
     """    // PCPlay: one monitor, the size of the screen.
    static void pcplayRect(ncbDictionaryAccessor &dict, const tjs_char *name) {
        ncbDictionaryAccessor rect;
        rect.SetValue(TJS_W("x"), (tjs_int)tTVPScreen::GetDesktopLeft());
        rect.SetValue(TJS_W("y"), (tjs_int)tTVPScreen::GetDesktopTop());
        rect.SetValue(TJS_W("w"), (tjs_int)tTVPScreen::GetDesktopWidth());
        rect.SetValue(TJS_W("h"), (tjs_int)tTVPScreen::GetDesktopHeight());
        iTJSDispatch2 *dis = rect.GetDispatch();
        tTJSVariant value(dis, dis);
        dict.SetValue(name, value);
    }

    static tjs_error getMonitorInfo(tTJSVariant *result, tjs_int numparams,
                                    tTJSVariant **param,
                                    iTJSDispatch2 *objthis) {
        if(!result)
            return TJS_S_OK;
        ncbDictionaryAccessor info;
        pcplayRect(info, TJS_W("monitor"));
        pcplayRect(info, TJS_W("work"));
        info.SetValue(TJS_W("primary"), (tjs_int)1);
        info.SetValue(TJS_W("name"), ttstr(TJS_W("Android")));
        iTJSDispatch2 *dis = info.GetDispatch();
        result->SetObject(dis, dis);
        return TJS_S_OK;
    }
""", "getMonitorInfo")

path.write_text(src, encoding="utf-8")
print("Patched", path)
