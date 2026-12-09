"""Helpers for the PCPlay Windows add-on source patches.

Each patch replaces an exact piece of Winlator Cmod source and fails loudly
if that piece is not there exactly once, so a changed upstream never builds
into something half-patched.
"""
import pathlib
import sys

APP = "app/src/main"
JAVA = APP + "/java/com/winlator/cmod"


def root():
    if len(sys.argv) != 2:
        sys.exit("usage: <patch>.py <winlator-checkout>")
    return pathlib.Path(sys.argv[1])


def replace_once(path, old, new, label):
    text = path.read_text(encoding="utf-8")
    count = text.count(old)
    if count != 1:
        sys.exit(f"{label}: expected the original text once in {path}, found {count}")
    path.write_text(text.replace(old, new), encoding="utf-8")
    print(f"{label}: patched {path.name}")


def replace_all(path, old, new, label, at_least=1):
    text = path.read_text(encoding="utf-8")
    count = text.count(old)
    if count < at_least:
        sys.exit(f"{label}: expected the original text at least {at_least}x in {path}, found {count}")
    path.write_text(text.replace(old, new), encoding="utf-8")
    print(f"{label}: patched {path.name} ({count}x)")
