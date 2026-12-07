"""Read Shift-JIS (cp932) and GBK script files without iconv.

krkr2 converts non-UTF script text with Boost.Locale, which on Android has
no iconv/ICU backend, so every Japanese game stops at startup.tjs with
"Invalid or unsupported charset: cp932". krkr2 already ships Shift-JIS and
GBK tables (utils/encoding/*.c); this patch decodes with them first.
Other non-UTF guesses (ISO-8859-1, WINDOWS-1252, ASCII) are read as
Shift-JIS when the bytes are valid Shift-JIS, otherwise as Latin-1. When
uchardet guesses UTF-8/ASCII/nothing but the bytes are not valid UTF-8, the
same rule applies (short Shift-JIS files were silently mangled before).
Usage: python3 sjis_text.py <krkr2 checkout>
"""
import pathlib
import sys

path = pathlib.Path(sys.argv[1]) / "cpp/core/base/TextStream.cpp"
src = path.read_text(encoding="utf-8")

anchor_decl = 'static std::string G_DefaultReadEncoding = "UTF-8";\n'
decl = anchor_decl + r'''
// PCPlay: built-in decoders (krkr2's own tables), used before Boost.Locale.
extern "C" int sjis_mbtowc(unsigned short *wc, const unsigned char *s);
extern "C" int gbk_mbtowc(unsigned short *wc, const unsigned char *s);

static bool PcPlayValidUtf8(const unsigned char *s, size_t n) {
    size_t i = 0;
    while(i < n) {
        const unsigned char c = s[i];
        size_t len;
        if(c < 0x80) { ++i; continue; }
        else if(c >= 0xC2 && c <= 0xDF) len = 2;
        else if(c >= 0xE0 && c <= 0xEF) len = 3;
        else if(c >= 0xF0 && c <= 0xF4) len = 4;
        else return false;
        if(i + len > n)
            return false;
        for(size_t k = 1; k < len; ++k)
            if((s[i + k] & 0xC0) != 0x80)
                return false;
        i += len;
    }
    return true;
}

static bool PcPlayDecodeLegacy(const std::string &encoding,
                               const unsigned char *raw, size_t size,
                               std::u16string &out) {
    std::string e;
    for(char c : encoding)
        e += static_cast<char>(std::tolower(static_cast<unsigned char>(c)));
    bool sjis = e == "cp932" || e == "shift_jis" || e == "shift-jis" ||
        e == "sjis" || e == "windows-31j" || e == "ms932";
    const bool gbk = e == "gbk" || e == "gb2312" || e == "gb18030" ||
        e == "cp936" || e == "euc-cn";
    if(!sjis && !gbk) {
        // Any other single-byte guess (ISO-8859-1, WINDOWS-1252, ASCII, or
        // none): Boost.Locale has no iconv on Android. Original KiriKiri
        // reads such files with the system code page, which for these games
        // is Shift-JIS, so use Shift-JIS when every byte decodes cleanly,
        // otherwise Latin-1 (each byte is its own code point).
        if(e.rfind("utf", 0) == 0 || e.rfind("ucs", 0) == 0)
            return false;
        bool clean = true;
        for(size_t j = 0; j < size && clean;) {
            if(raw[j] < 0x80) {
                ++j;
                continue;
            }
            unsigned char two[2] = { raw[j], 0 };
            if(j + 1 < size)
                two[1] = raw[j + 1];
            unsigned short probe = 0;
            const int n = sjis_mbtowc(&probe, two);
            if(n <= 0 || (n == 2 && j + 1 >= size))
                clean = false;
            else
                j += static_cast<size_t>(n);
        }
        if(!clean) {
            out.assign(raw, raw + size);  // Latin-1
            return true;
        }
        sjis = true;
    }
    out.clear();
    out.reserve(size);
    size_t i = 0;
    while(i < size) {
        const unsigned char b = raw[i];
        if(b < 0x80) {
            out.push_back(static_cast<char16_t>(b));
            ++i;
            continue;
        }
        unsigned char pair[2] = { b, 0 };
        if(i + 1 < size)
            pair[1] = raw[i + 1];
        unsigned short wc = 0;
        const int used = sjis ? sjis_mbtowc(&wc, pair) : gbk_mbtowc(&wc, pair);
        if(used <= 0 || (used == 2 && i + 1 >= size)) {
            out.push_back(u'�'); // unknown byte: keep going
            ++i;
            continue;
        }
        out.push_back(static_cast<char16_t>(wc));
        i += static_cast<size_t>(used);
    }
    return true;
}
'''


anchor_guess = """        } else if(encoding == "WINDOWS-1252") {
            encoding = "ASCII";
        }
    }

    return encoding;
"""
guess = """        } else if(encoding == "WINDOWS-1252") {
            encoding = "ASCII";
        }
        // PCPlay: uchardet often guesses UTF-8, ASCII or nothing for short
        // Shift-JIS files (e.g. UI .ini lists), and the UTF-8 reader then
        // drops the Japanese silently. If the bytes are not valid UTF-8,
        // read them like original KiriKiri: Shift-JIS, else Latin-1.
        std::string guessed;
        for(char c : encoding)
            guessed += static_cast<char>(
                std::toupper(static_cast<unsigned char>(c)));
        const bool weakGuess = guessed.empty() || guessed == "UTF-8" ||
            guessed == "ASCII" || guessed.rfind("ISO-8859", 0) == 0 ||
            guessed.rfind("WINDOWS-125", 0) == 0;
        if(weakGuess && !PcPlayValidUtf8(raw, size))
            encoding = "PCPLAY-LEGACY";
    }

    return encoding;
"""

anchor_body = "        // 其他文本字符\n        try {\n"
body = """        // 其他文本字符
        if(PcPlayDecodeLegacy(encoding, raw.data(), size, _buffer))
            return;
        try {
"""
for needle in (anchor_decl, anchor_body, anchor_guess):
    if src.count(needle) != 1:
        sys.exit(f"sjis_text.py: krkr2 changed, cannot find: {needle.strip()[:60]}")
if "#include <cctype>" not in src:
    src = "#include <cctype>\n" + src
src = src.replace(anchor_decl, decl).replace(anchor_body, body).replace(anchor_guess, guess)
path.write_text(src, encoding="utf-8")
print("Patched", path)
