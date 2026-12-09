"""Small helpers shared by the PCPlay YU-RIS engine patches."""
import pathlib
import sys


def replace_once(src, old, new, what, script):
    """Replace exactly one occurrence, or stop: yuris-kernel changed."""
    if src.count(old) != 1:
        sys.exit(f"{script}: yuris-kernel changed, cannot find {what}")
    return src.replace(old, new)


def edit(path: pathlib.Path, edits, script):
    text = path.read_text(encoding="utf-8")
    for old, new, what in edits:
        text = replace_once(text, old, new, what, script)
    path.write_text(text, encoding="utf-8")
