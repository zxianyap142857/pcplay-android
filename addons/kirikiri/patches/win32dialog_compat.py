"""win32dialog.dll compatibility: message box with Windows constants.

krkr2's built-in win32dialog.dll defines WIN32Dialog.messageBox(message,
caption, type) only. Games written for the real plugin call
WIN32Dialog.messageBox(window, message, caption, MB_YESNO|...) and compare
the answer with IDYES, so they stop with 'Member "MB_YESNO" does not exist'
(for example 犯罪边界). This version takes both forms, has the MB_* and ID*
constants with their Windows values, shows the matching buttons and returns
the matching ID*.
Usage: python3 win32dialog_compat.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/plugins/win32dialog.cpp"
src = path.read_text(encoding="utf-8")
start = "static void InitPlugin_WIN32Dialog() {"
end = "NCB_PRE_REGIST_CALLBACK(InitPlugin_WIN32Dialog);"
if src.count(start) != 1 or src.count(end) != 1:
    sys.exit("win32dialog_compat.py: krkr2 changed, cannot find InitPlugin_WIN32Dialog")

script = r'''
class WIN32Dialog {
    function WIN32Dialog() {}
    function finalize() {}
    function messageBox(a, b, c, d) {
        var msg, caption, type;
        if (typeof a == "Object" && a !== null && (a instanceof "Window")) {
            msg = b; caption = c; type = d;
        } else {
            msg = a; caption = b; type = c;
        }
        msg = msg === void ? "" : (string)msg;
        caption = caption === void ? "" : (string)caption;
        type = type === void ? 0 : (int)type;
        var labels, ids;
        switch (type & 0x0f) {
        case 1: labels = ["OK", "Cancel"]; ids = [1, 2]; break;
        case 2: labels = ["Abort", "Retry", "Ignore"]; ids = [3, 4, 5]; break;
        case 3: labels = ["Yes", "No", "Cancel"]; ids = [6, 7, 2]; break;
        case 4: labels = ["Yes", "No"]; ids = [6, 7]; break;
        case 5: labels = ["Retry", "Cancel"]; ids = [4, 2]; break;
        default: labels = ["OK"]; ids = [1]; break;
        }
        var r = System.inform(msg, caption, labels);
        if (typeof r != "Integer" || r < 0 || r >= ids.count) return ids[ids.count - 1];
        return ids[r];
    }
}
with (WIN32Dialog) {
    .MB_OK = 0x0; .MB_OKCANCEL = 0x1; .MB_ABORTRETRYIGNORE = 0x2;
    .MB_YESNOCANCEL = 0x3; .MB_YESNO = 0x4; .MB_RETRYCANCEL = 0x5;
    .MB_ICONHAND = 0x10; .MB_ICONERROR = 0x10; .MB_ICONSTOP = 0x10;
    .MB_ICONQUESTION = 0x20; .MB_ICONEXCLAMATION = 0x30; .MB_ICONWARNING = 0x30;
    .MB_ICONASTERISK = 0x40; .MB_ICONINFORMATION = 0x40;
    .MB_DEFBUTTON1 = 0x0; .MB_DEFBUTTON2 = 0x100; .MB_DEFBUTTON3 = 0x200; .MB_DEFBUTTON4 = 0x300;
    .MB_APPLMODAL = 0x0; .MB_SYSTEMMODAL = 0x1000; .MB_TASKMODAL = 0x2000;
    .MB_SETFOREGROUND = 0x10000; .MB_TOPMOST = 0x40000;
    .IDOK = 1; .IDCANCEL = 2; .IDABORT = 3; .IDRETRY = 4; .IDIGNORE = 5; .IDYES = 6; .IDNO = 7;
}
'''

new_body = ('static void InitPlugin_WIN32Dialog() {\n'
            '    // PCPlay: see addons/kirikiri/patches/win32dialog_compat.py\n'
            '    TVPExecuteScript(TJS_W(R"PCPLAY(' + script + ')PCPLAY"));\n'
            '}\n\n')
head, rest = src.split(start, 1)
_, tail = rest.split(end, 1)
path.write_text(head + new_body + end + tail, encoding="utf-8")
print("Patched", path)
