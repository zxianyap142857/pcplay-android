"""Test builds: also write the engine's log to a file the add-on can show.

Honor/Huawei phones hide app logs from logcat, so the add-on cannot read
them. When the environment variable PCPLAY_KRKR2_LOG is set (the add-on sets
it only in test builds), each engine logger also writes to that file.
Usage: python3 engine_log_file.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/log/TVPInitLog.cpp"
src = path.read_text(encoding="utf-8")

old_include = "#include <spdlog/sinks/android_sink.h>\n"
new_include = old_include + "#include <spdlog/sinks/basic_file_sink.h>\n#include <cstdlib>\n#include <cstdio>\n#include <chrono>\n"
old_body = "    spdlog::android_logger_mt(name, makeAndroidLogTag(name));\n"
new_body = """    {
        auto logger = spdlog::android_logger_mt(name, makeAndroidLogTag(name));
        // PCPlay test builds: mirror the log into a file the add-on can show.
        const char *file = std::getenv("PCPLAY_KRKR2_LOG");
        if(file && *file) {
            // Launch errors are printed to stderr, which Android discards.
            static const bool stderrToFile = [file] {
                if(std::freopen(file, "a", stderr))
                    std::setvbuf(stderr, nullptr, _IONBF, 0);
                return true;
            }();
            (void)stderrToFile;
            try {
                logger->sinks().push_back(
                    std::make_shared<spdlog::sinks::basic_file_sink_mt>(file, false));
                // Writing every line at once slows skip mode to a crawl:
                // flush warnings and errors at once, the rest every second.
                logger->flush_on(spdlog::level::warn);
                static const bool periodicFlush = [] {
                    spdlog::flush_every(std::chrono::seconds(1));
                    return true;
                }();
                (void)periodicFlush;
            } catch(...) {
                // Logging must never stop the game.
            }
        }
    }
"""
for needle in (old_include, old_body):
    if src.count(needle) != 1:
        sys.exit(f"engine_log_file.py: krkr2 changed, cannot find: {needle.strip()}")
src = src.replace(old_include, new_include).replace(old_body, new_body)
path.write_text(src, encoding="utf-8")
print("Patched", path)
