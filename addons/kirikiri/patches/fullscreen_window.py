"""Ignore desktop window geometry while the game is full screen on Android.

On Android every game window is full screen. KiriKiri scripts still set
desktop-only properties such as borderStyle, width or left at startup, and
krkr2 throws "Invalid property in fullscreen" for each, which stops the game.
On Android these setters now do nothing while full screen (as on a phone
there is no window frame to change). Showing a window (visible, showModal)
is not geometry: on Android it always goes through, or the game window stays
hidden and the screen stays black. Desktop builds keep the original check.
Usage: python3 fullscreen_window.py <krkr2 checkout>
"""
import pathlib
import re
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/visual/impl/WindowImpl.cpp"
src = path.read_text(encoding="utf-8")
call = "    FullScreenGuard();\n"
count = src.count(call)
if count < 10:
    sys.exit(f"fullscreen_window.py: krkr2 changed, found {count} guard calls")

ALWAYS_ALLOWED = {"SetVisible", "ShowModal"}
out = []
pos = 0
for m in re.finditer(re.escape(call), src):
    # The guard must sit in a function that returns void, so 'return;' is valid.
    head = src.rfind("\ntTJSNI_Window::", 0, m.start())
    sig_start = src.rfind("\n", 0, max(head, 0)) + 1
    sig = src[sig_start:m.start()]
    if not re.search(r"^void\s+tTJSNI_Window::", sig, re.M):
        sys.exit("fullscreen_window.py: guard found outside a void setter:\n" + sig[:120])
    out.append(src[pos:m.start()])
    name = re.search(r"tTJSNI_Window::(\w+)\(", sig[sig.rfind("tTJSNI_Window::"):]).group(1)
    if name in ALWAYS_ALLOWED:
        out.append(
            "#if !defined(__ANDROID__)\n"
            "    FullScreenGuard();  // PCPlay: Android may always show windows.\n"
            "#endif\n"
        )
        pos = m.end()
        continue
    out.append(
        "#if defined(__ANDROID__)\n"
        "    // PCPlay: always full screen on Android; ignore window geometry.\n"
        "    if(_form && _form->GetFullScreenMode())\n"
        "        return;\n"
        "#else\n"
        "    FullScreenGuard();\n"
        "#endif\n"
    )
    pos = m.end()
out.append(src[pos:])
path.write_text("".join(out), encoding="utf-8")
print(f"Patched {path} ({count} setters)")
