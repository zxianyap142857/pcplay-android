"""Small changes to yuris-kernel's game screen (MainActivity.java) for PCPlay.

- Test builds: the engine log goes to the file the add-on names
  (RunGameActivity.EXTRA_LOG_FILE), so "Show log" can read it, instead of a
  debug folder inside the game copy.
Usage: python3 game_screen.py <add-on project folder>
"""
import pathlib
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
from common import edit  # noqa: E402

S = "game_screen.py"
project = pathlib.Path(sys.argv[1])
main = project / "app/src/main/java/org/yuris/kernel/MainActivity.java"

edit(main, [
    ('                config.put("log_file", new File(gameDir, "debug/yu-kernel.jsonl").getAbsolutePath());\n',
     '                String pcplayLog = getIntent().getStringExtra(RunGameActivity.EXTRA_LOG_FILE);\n'
     '                config.put("log_file", pcplayLog != null ? pcplayLog\n'
     '                        : new File(gameDir, "debug/yu-kernel.jsonl").getAbsolutePath());\n',
     "engine log path"),
], S)
print("game_screen.py: applied")
