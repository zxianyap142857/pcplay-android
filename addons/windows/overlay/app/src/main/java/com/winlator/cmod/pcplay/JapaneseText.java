package com.winlator.cmod.pcplay;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.core.WineRegistryEditor;

import java.io.File;

/**
 * Japanese text for games that ask Windows for a Western ("ANSI") font and
 * then draw Japanese Shift-JIS text with it. Many Japanese games do this and
 * rely on the Windows fonts "ＭＳ ゴシック" / "MS Gothic" being there. Wine has
 * no such font, picks a Western one, and reads the text as Western bytes:
 * the result is "‚Ì"-style garbage.
 *
 * Two registry settings fix it, both standard Windows settings:
 * - FontAssoc "Associated Charset" ANSI(00)=YES: text drawn with a Western
 *   font is read with the system code page (Japanese, 932). Wine writes NO the
 *   first time it starts in Japanese, so this is checked on every start.
 * - FontSubstitutes: the usual Japanese Windows font names point to a
 *   Japanese gothic font that Winlator already installs (07やさしさゴシック).
 * Part of the PCPlay Windows add-on overlay.
 */
final class JapaneseText {
    private static final String ASSOC_KEY = "System\\CurrentControlSet\\Control\\FontAssoc\\Associated Charset";
    private static final String SUBST_KEY = "Software\\Microsoft\\Windows NT\\CurrentVersion\\FontSubstitutes";
    private static final String DONE_EXTRA = "pcplayJapaneseFonts";
    private static final String DONE_VERSION = "1";
    /** Family name of 07Yasashisa.ttf (in C:\windows\Fonts from Winlator's common files). */
    static final String GOTHIC = "07YasashisaGothic";
    private static final String[] WINDOWS_JAPANESE_FONTS = {
            "ＭＳ ゴシック", "ＭＳ Ｐゴシック", "ＭＳ 明朝", "ＭＳ Ｐ明朝", "ＭＳ ＵＩ Gothic",
            "MS Gothic", "MS PGothic", "MS Mincho", "MS PMincho", "MS UI Gothic",
            "メイリオ", "Meiryo", "Meiryo UI", "游ゴシック", "Yu Gothic",
    };

    private JapaneseText() {}

    /** Before each start, with the container already chosen. Never throws. */
    static void apply(Container container) {
        try {
            File reg = new File(container.getRootDir(), ".wine/system.reg");
            if (!reg.isFile()) {
                return; // Wine has not made the registry yet; next start.
            }
            boolean firstTime = !DONE_VERSION.equals(container.getExtra(DONE_EXTRA));
            try (WineRegistryEditor editor = new WineRegistryEditor(reg)) {
                editor.setCreateKeyIfNotExist(true);
                if (!"YES".equalsIgnoreCase(editor.getStringValue(ASSOC_KEY, "ANSI(00)", ""))) {
                    editor.setStringValue(ASSOC_KEY, "ANSI(00)", "YES");
                }
                if (firstTime) {
                    // Japanese names are written once: Wine stores them escaped,
                    // so they cannot be looked up again here.
                    for (String name : WINDOWS_JAPANESE_FONTS) {
                        editor.setStringValue(SUBST_KEY, name, GOTHIC);
                    }
                }
            }
            if (firstTime) {
                container.putExtra(DONE_EXTRA, DONE_VERSION);
                container.saveData();
            }
        } catch (RuntimeException e) {
            // Only text looks; the game still starts.
        }
    }
}
