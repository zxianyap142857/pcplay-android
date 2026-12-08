"""Find local game files whose names differ in letter case on Android.

The engine lower-cases every storage name, then finds the real file by
walking the path from "/" and matching each part without regard to case.
Android does not let apps list /data or /data/data, so the walk stopped at
the first part and the rest stayed lower-case: a file named "Data.xp3" was
looked for as "data.xp3" and not found. With this patch a folder that
cannot be listed is kept as given and the walk goes on, so the parts inside
the add-on's own folders still get their real letter case.
Usage: python3 local_name_case.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/storage/impl/FileMedia.cpp"
src = path.read_text(encoding="utf-8")


def once(old, new, what):
    global src
    if src.count(old) != 1:
        sys.exit(f"local_name_case.py: krkr2 changed, cannot find {what}")
    src = src.replace(old, new)


once("""        const tjs_char *ptr_cur = ptr;
        tTJSNarrowStringHolder walker(""",
     """        const tjs_char *ptr_cur = ptr;
        const size_t pcplaySegLen = static_cast<size_t>(ptr_end - ptr);
        tTJSNarrowStringHolder walker(""", "path walk start")

once("""        } else {
            newname += ptr_cur;
            break;
        }
""",
     """        } else {
            // PCPlay: Android hides /data and /data/data from apps. Keep
            // this part as given and match the case of the parts below it.
            newname += ttstr(ptr_cur, pcplaySegLen);
        }
""", "unlistable folder")

path.write_text(src, encoding="utf-8")
print("Patched", path)
