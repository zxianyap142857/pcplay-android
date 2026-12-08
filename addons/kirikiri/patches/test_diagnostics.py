"""Test builds only: extra log lines for game-compatibility work.

1. TJS script errors: some games catch script exceptions and log only the
   place, not the reason. When PCPLAY_KRKR2_LOG is set (test builds), every
   TJS script error also writes its message to stderr, which the add-on
   redirects into the KiriKiri log.
2. Large pictures: log which big image each layer loads, and every
   stretched or affine (scaled/rotated) copy of a big image, with source,
   destination and transform, so layout problems can be traced from the
   log alone. At most 1500 lines per run.
3. Start-up probe: storage names the scripts check, registry reads and
   message-box text, so a game that quits without a window can be traced.
4. Taps: which layer each tap reaches, to trace screens that ignore taps.
Usage: python3 test_diagnostics.py <krkr2 checkout>
"""
import pathlib
import sys

root = pathlib.Path(sys.argv[1])


def patch(rel, edits):
    path = root / rel
    src = path.read_text(encoding="utf-8")
    for old, new in edits:
        if src.count(old) != 1:
            sys.exit(f"test_diagnostics.py: krkr2 changed, cannot find in {rel}: {old.strip()[:60]}")
        src = src.replace(old, new)
    path.write_text(src, encoding="utf-8")
    print("Patched", path)


patch("cpp/core/tjs2/tjsError.cpp", [
    ("#include <spdlog/spdlog.h>\n",
     "#include <spdlog/spdlog.h>\n#include <cstdio>\n#include <cstdlib>\n"),
    ("""                                     tjs_int pos) :
        eTJSError(Msg), Block(block), Position(pos) {}
""",
     """                                     tjs_int pos) :
        eTJSError(Msg), Block(block), Position(pos) {
        // PCPlay test builds: record why a script failed, even if the game
        // catches the error and logs only where it happened.
        static const bool enabled = std::getenv("PCPLAY_KRKR2_LOG") != nullptr;
        if(enabled)
            std::fprintf(stderr, "[pcplay] TJS script error: %s\\n",
                         Msg.AsStdString().c_str());
    }
"""),
    ("    void TJS_eTJSError(const ttstr &msg) { throw eTJSError(msg); }\n",
     """    void TJS_eTJSError(const ttstr &msg) {
        static const bool enabled = std::getenv("PCPLAY_KRKR2_LOG") != nullptr;
        if(enabled)
            std::fprintf(stderr, "[pcplay] TJS error: %s\\n",
                         msg.AsStdString().c_str());
        throw eTJSError(msg);
    }
"""),
])

# Big-picture drawing trace. The psbfile layer hook above never ran (games
# read PSBFile.root instead), so trace what the scripts do with large images:
# which picture each layer loads, and every stretched or rotated/scaled copy
# of a large source. Capped so a long session cannot flood the log.
TRACE_HELPER = """
// PCPlay test builds: trace large-picture drawing (see test_diagnostics.py).
#include <cstdio>
static bool PcPlayDrawTraceOn() {
    static const bool on = std::getenv("PCPLAY_KRKR2_LOG") != nullptr;
    return on;
}
static int PcPlayDrawTraceBudget = 1500;
#define PCPLAY_DRAW_TRACE(...)                                                 \\
    do {                                                                       \\
        if(PcPlayDrawTraceOn() && PcPlayDrawTraceBudget > 0) {                 \\
            --PcPlayDrawTraceBudget;                                           \\
            std::fprintf(stderr, __VA_ARGS__);                                 \\
        }                                                                      \\
    } while(0)
"""

patch("cpp/core/visual/LayerBitmapIntf.cpp", [
    ('#include "tjsCommHead.h"\n',
     '#include "tjsCommHead.h"\n#include <cstdlib>\n' + TRACE_HELPER),
    ("""    // source and destination check
    tjs_int dw = destrect.get_width(), dh = destrect.get_height();
    tjs_int rw = refrect.get_width(), rh = refrect.get_height();
""",
     """    // source and destination check
    tjs_int dw = destrect.get_width(), dh = destrect.get_height();
    tjs_int rw = refrect.get_width(), rh = refrect.get_height();
    if(ref && ref->GetWidth() >= 400 && ref->GetHeight() >= 300 &&
       (dw != rw || dh != rh))
        PCPLAY_DRAW_TRACE(
            "[pcplay] stretch src=%ux%u from(%d,%d %dx%d) to(%d,%d %dx%d) "
            "clip(%d,%d,%d,%d) dst=%ux%u\\n",
            (unsigned)ref->GetWidth(), (unsigned)ref->GetHeight(),
            (int)refrect.left, (int)refrect.top, (int)rw, (int)rh,
            (int)destrect.left, (int)destrect.top, (int)dw, (int)dh,
            (int)cliprect.left, (int)cliprect.top, (int)cliprect.right,
            (int)cliprect.bottom, (unsigned)GetWidth(), (unsigned)GetHeight());
"""),
    ("""    // check source rectangle
    if(refrect.left >= refrect.right || refrect.top >= refrect.bottom)
        return false;
""",
     """    // check source rectangle
    if(ref && ref->GetWidth() >= 400 && ref->GetHeight() >= 300)
        PCPLAY_DRAW_TRACE(
            "[pcplay] affine src=%ux%u from(%d,%d,%d,%d) pts(%.1f,%.1f)"
            "(%.1f,%.1f)(%.1f,%.1f) clip(%d,%d,%d,%d) dst=%ux%u\\n",
            (unsigned)ref->GetWidth(), (unsigned)ref->GetHeight(),
            (int)refrect.left, (int)refrect.top, (int)refrect.right,
            (int)refrect.bottom, points_in[0].x, points_in[0].y,
            points_in[1].x, points_in[1].y, points_in[2].x, points_in[2].y,
            (int)destrect.left, (int)destrect.top, (int)destrect.right,
            (int)destrect.bottom, (unsigned)GetWidth(), (unsigned)GetHeight());
    if(refrect.left >= refrect.right || refrect.top >= refrect.bottom)
        return false;
"""),
])

patch("cpp/core/visual/LayerIntf.cpp", [
    ("#include <spdlog/spdlog.h>\n",
     "#include <spdlog/spdlog.h>\n" + TRACE_HELPER),
    ("""        iTJSDispatch2 *metainfo = _this->LoadImages(name, key);
""",
     """        iTJSDispatch2 *metainfo = _this->LoadImages(name, key);
        if(_this->GetImageWidth() >= 400 && _this->GetImageHeight() >= 300)
            PCPLAY_DRAW_TRACE(
                "[pcplay] loadImages %s -> image %ux%u layer %d,%d %ux%u\\n",
                name.AsStdString().c_str(), (unsigned)_this->GetImageWidth(),
                (unsigned)_this->GetImageHeight(), (int)_this->GetLeft(),
                (int)_this->GetTop(), (unsigned)_this->GetWidth(),
                (unsigned)_this->GetHeight());
"""),
])

# Start-up probe: some games check files, registry values or show a message
# and then end without opening a window, leaving nothing in the log. Record
# which storage names the scripts ask for (and whether they exist), which
# registry values they read, and the text of message boxes. Names only, no
# file contents. At most 400 lines per run.
PROBE_HELPER = """
// PCPlay test builds: start-up probe (see patches/test_diagnostics.py).
static bool PcPlayProbeOn() {
    static const bool on = std::getenv("PCPLAY_KRKR2_LOG") != nullptr;
    return on;
}
static bool PcPlayProbeTake() {
    static int left = 400;
    return PcPlayProbeOn() && left-- > 0;
}
"""

patch("cpp/core/base/StorageIntf.cpp", [
    ('#include "TickCount.h"\n',
     '#include "TickCount.h"\n#include <cstdio>\n#include <cstdlib>\n' + PROBE_HELPER),
    ("""bool TVPIsExistentStorage(const ttstr &name) {
    return !TVPGetPlacedPath(name).IsEmpty();
}""",
     """bool TVPIsExistentStorage(const ttstr &name) {
    const bool found = !TVPGetPlacedPath(name).IsEmpty();
    // Skip in-archive names: the image loader asks for every extension.
    if(!TJS_strchr(name.c_str(), TJS_W('>')) && PcPlayProbeTake())
        std::fprintf(stderr, "[pcplay] exists? %s -> %s\\n",
                     name.AsStdString().c_str(), found ? "yes" : "no");
    return found;
}"""),
])

patch("cpp/core/base/impl/SystemImpl.cpp", [
    ('#include "SystemImpl.h"\n',
     '#include "SystemImpl.h"\n#include <cstdio>\n' + PROBE_HELPER),
    ("        TVPReadRegValue(*result, key);\n",
     """        TVPReadRegValue(*result, key);
        if(PcPlayProbeTake())
            std::fprintf(stderr, "[pcplay] readRegValue %s -> %s\\n",
                         key.AsStdString().c_str(),
                         result->Type() == tvtVoid ? "(none)" : "(value)");
"""),
    ("""        TVPShowSimpleMessageBox(text, caption);

        if(result)
            result->Clear();
""",
     """        if(PcPlayProbeTake())
            std::fprintf(stderr, "[pcplay] message box: %s / %s\\n",
                         caption.AsStdString().c_str(),
                         text.AsStdString().c_str());
        TVPShowSimpleMessageBox(text, caption);

        if(result)
            result->Clear();
"""),
])

# Say why an archive could not be opened, not only which one.
patch("cpp/core/base/impl/StorageImpl.cpp", [
    ('        G_CoreLog.error("Error opening archive {}", localname.toString());\n',
     '        G_CoreLog.error("Error opening archive {}: {}", localname.toString(),\n'
     '                        e.getMessage().AsStdString());\n'),
])

# Taps: which layer each tap reaches, and the front-most layer at that point
# even if it is disabled (a modal layer or dialog can block the rest). Names,
# positions and sizes only. At most 80 lines per run.
patch("cpp/core/visual/LayerManager.cpp", [
    ('#include "DebugIntf.h"\n',
     '#include "DebugIntf.h"\n#include <cstdio>\n#include <cstdlib>\n'
     """
// PCPlay test builds: tap trace (see patches/test_diagnostics.py).
static bool PcPlayTapTake() {
    static const bool on = std::getenv("PCPLAY_KRKR2_LOG") != nullptr;
    static int left = 80;
    return on && left-- > 0;
}
static void PcPlayTapLayer(const char *what, tTJSNI_BaseLayer *l) {
    if(!l) {
        std::fprintf(stderr, "[pcplay]   %s: none\\n", what);
        return;
    }
    std::fprintf(stderr,
                 "[pcplay]   %s: '%s' at %d,%d size %ux%u visible=%d "
                 "enabled=%d modal-blocked=%d\\n",
                 what, l->GetName().AsStdString().c_str(), (int)l->GetLeft(),
                 (int)l->GetTop(), (unsigned)l->GetWidth(),
                 (unsigned)l->GetHeight(), l->GetVisible() ? 1 : 0,
                 l->GetEnabled() ? 1 : 0, l->IsDisabledByMode() ? 1 : 0);
}
"""),
    ("""    PrimaryMouseMove(x, y, flags);
    tTJSNI_BaseLayer *l =
        CaptureOwner ? CaptureOwner : GetMostFrontChildAt(x, y);
""",
     """    PrimaryMouseMove(x, y, flags);
    tTJSNI_BaseLayer *l =
        CaptureOwner ? CaptureOwner : GetMostFrontChildAt(x, y);
    if(PcPlayTapTake()) {
        std::fprintf(stderr, "[pcplay] tap at %d,%d\\n", (int)x, (int)y);
        PcPlayTapLayer("goes to", l);
        PcPlayTapLayer("front-most", GetMostFrontChildAt(x, y, nullptr, true));
    }
"""),
])
