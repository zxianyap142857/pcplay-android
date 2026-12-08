"""Add PCPlay's on-screen ESC button and game options to the game screen.

Inserts an onCreate override into krkr2's GameActivity that applies PCPlay's
per-game options (PcPlayGameOptions, before the engine starts) and attaches
PcPlayEscButton (overlay) to SDL's layout.
Usage: python3 esc_button.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "platforms/android/app/src/main/java/org/github/krkr2/GameActivity.java"
src = path.read_text(encoding="utf-8")
anchor = "    private boolean resumed;\n"
if src.count(anchor) != 1 or "void onCreate(" in src:
    sys.exit("esc_button.py: krkr2 changed, cannot add onCreate to GameActivity")
src = src.replace(anchor, anchor + """
    @Override
    protected void onCreate(android.os.Bundle savedInstanceState) {
        // PCPlay: per-game options (movie quality) for the engine.
        PcPlayGameOptions.apply(this);
        super.onCreate(savedInstanceState);
        // PCPlay: on-screen ESC key in the black bar beside the game.
        PcPlayEscButton.attach(mLayout);
    }
""")
path.write_text(src, encoding="utf-8")
print("Patched", path)
