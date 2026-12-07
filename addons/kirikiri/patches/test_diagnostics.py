"""Test builds only: extra log lines for game-compatibility work.

1. TJS script errors: some games catch script exceptions and log only the
   place, not the reason. When PCPLAY_KRKR2_LOG is set (test builds), every
   TJS script error also writes its message to stderr, which the add-on
   redirects into the KiriKiri log.
2. PIMG layered images: log each layer the psbfile plugin reads (name,
   position, size, visibility, type), and layers it cannot match to image
   data, so layout problems can be traced from the log alone.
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

patch("cpp/plugins/psbfile/types/PimgType.cpp", [
    ("""                    } else {
                        continue;
                    }

                    res->setIndex(""",
     """                    } else {
                        G_PluginLog.debug("pimg layer {}: no image data",
                                          layerId);
                        continue;
                    }

                    res->setIndex("""),
    ("""                    if(auto lt = dynamic_cast<PSBNumber *>(
                           (*dic)["layer_type"].get())) {
                        res->setLayerType(static_cast<int>(*lt));
                    }
""",
     """                    if(auto lt = dynamic_cast<PSBNumber *>(
                           (*dic)["layer_type"].get())) {
                        res->setLayerType(static_cast<int>(*lt));
                    }
                    // PCPlay test builds: trace layer layout.
                    G_PluginLog.debug(
                        "pimg layer {} '{}' res={} left={} top={} w={} h={} "
                        "visible={} opacity={} type={} group={}",
                        layerId, res->getLabel(), res->getName(),
                        res->getLeft(), res->getTop(), res->getWidth(),
                        res->getHeight(), res->getVisible(), res->getOpacity(),
                        res->getLayerType(), res->getPart());
"""),
])
