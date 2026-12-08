"""RegExp: accept \\xHHHH escapes in patterns.

KiriKiri scripts write character ranges such as [\\x0100-\\xFFFF]. krkr2's
RegExp uses Oniguruma with UTF-16 text, where \\xHH means one raw byte, so
those patterns fail with "too short multibyte code string" (犯罪边界,
kagenvbase.tjs). Before compiling, rewrite \\x followed by up to four hex
digits as \\x{HHHH}, the character with that code. Escaped backslashes and
\\x{...} are left alone.
Usage: python3 regexp_hex_escape.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/tjs2/tjsRegExp.cpp"
src = path.read_text(encoding="utf-8")


def once(old, new, what):
    global src
    if src.count(old) != 1:
        sys.exit(f"regexp_hex_escape.py: krkr2 changed, cannot find {what}")
    src = src.replace(old, new)


helper = r'''
//---------------------------------------------------------------------------
// PCPlay: \xHHHH in a pattern means the character U+HHHH (see
// addons/kirikiri/patches/regexp_hex_escape.py).
static bool PcPlayIsHex(tjs_char c) {
    return (c >= TJS_W('0') && c <= TJS_W('9')) ||
        (c >= TJS_W('a') && c <= TJS_W('f')) ||
        (c >= TJS_W('A') && c <= TJS_W('F'));
}

static ttstr PcPlayFixHexEscapes(const tjs_char *p, const tjs_char *end) {
    std::u16string out;
    out.reserve(static_cast<size_t>(end - p) + 8);
    while(p < end) {
        if(*p != TJS_W('\\') || p + 1 >= end) {
            out.push_back(*p++);
            continue;
        }
        if(p[1] == TJS_W('x') && p + 2 < end && PcPlayIsHex(p[2])) {
            const tjs_char *d = p + 2;
            const tjs_char *e = d;
            while(e < end && e - d < 4 && PcPlayIsHex(*e))
                ++e;
            out += u"\\x{";
            out.append(d, e);
            out.push_back(u'}');
            p = e;
            continue;
        }
        out.push_back(p[0]); // keep any other escape, including "\\"
        out.push_back(p[1]);
        p += 2;
    }
    return ttstr(out.c_str(), out.size());
}
'''

once("TJS_BEGIN_NATIVE_METHOD_DECL(/*func. name*/ _compile) {",
     helper + "\nTJS_BEGIN_NATIVE_METHOD_DECL(/*func. name*/ _compile) {",
     "_compile")

once("""        OnigErrorInfo einfo;
        int r = onig_new(&(_this->RegEx), (UChar *)exprstart,
                         (UChar *)(expr.c_str() + expr.length()),""",
     """        OnigErrorInfo einfo;
        const ttstr pcplayExpr =
            PcPlayFixHexEscapes(exprstart, expr.c_str() + expr.length());
        int r = onig_new(&(_this->RegEx), (UChar *)pcplayExpr.c_str(),
                         (UChar *)(pcplayExpr.c_str() + pcplayExpr.length()),""",
     "_compile onig_new")

once("""    OnigErrorInfo einfo;
    int r = onig_new(&(_this->RegEx), (UChar *)expr.c_str(),
                     (UChar *)(expr.c_str() + expr.length()),""",
     """    OnigErrorInfo einfo;
    expr = PcPlayFixHexEscapes(expr.c_str(), expr.c_str() + expr.length());
    int r = onig_new(&(_this->RegEx), (UChar *)expr.c_str(),
                     (UChar *)(expr.c_str() + expr.length()),""",
     "Compile onig_new")

if "#include <string>" not in src:
    once('#include "tjsCommHead.h"\n', '#include "tjsCommHead.h"\n#include <string>\n', "includes")

path.write_text(src, encoding="utf-8")
print("Patched", path)
