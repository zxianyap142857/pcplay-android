"""Turns off Winlator's Linux terminal in the add-on.

The add-on does not declare Winlator's terminal screen (a debugging tool), so
the game screen's "Terminal" menu entry does nothing instead of crashing.
"""
from common import JAVA, replace_once, root

path = root() / JAVA / "XServerDisplayActivity.java"
replace_once(path,
             """    private void openTerminal() {
        Intent intent = new Intent(this, TerminalActivity.class);
""",
             """    private void openTerminal() {
        Intent intent = new Intent(this, TerminalActivity.class);
        // PCPlay: the terminal (a debugging tool) is not part of the add-on.
        if (getPackageManager().resolveActivity(intent, 0) == null) return;
""",
             "no_terminal")
