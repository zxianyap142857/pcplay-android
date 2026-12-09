# PCPlay YU-RIS add-on

Plays YU-RIS (`.ypf`) games that PCPlay hands over, for example games by
Liquid. It uses [yuris-kernel](https://github.com/NotFaceGUI/yuris-kernel), an
open-source YU-RIS runtime (GPL-3.0-or-later), with a small PCPlay layer on
top. The yuris-kernel source is not copied into this repository: GitHub
Actions downloads it at the commit pinned in `yuris-kernel.ref`, runs
`apply-overlay.sh`, builds the engine library and then this add-on's app.

## What PCPlay will not do

YU-RIS scrambles its compiled scripts with a key. Most games use the engine's
standard key; some developers set their own key to protect their scripts.
PCPlay runs only games that use the standard key (or no key). It does not
work out a developer's own key from the game's files or `.exe`. Such a game
stops with a plain message: "This game's scripts are locked with the
developer's own key…". PCPlay ships no games and no game data.

## Files

| File | What it does |
|---|---|
| `android/` | The add-on's own Android project: manifest (`RUN_GAME`, family `yuris`, contract 1; no internet, no storage permission, no home-screen icon), PCPlay's screens and helpers. |
| `android/.../RunGameActivity.java` | Checks the caller, prepares the game copy, finds the game data (folder or one subfolder), keeps saves in their own folder, starts the game screen and explains why a game stopped. |
| `android/.../PcPlayCaller.java`, `GameMirror.java`, `PcPlayLinks.java`, `PcPlayAddonApp.java`, `Diagnostics.java`, `LogActivity.java` | Same jobs as in the KiriKiri add-on: caller check, copy of small files with placeholders for big ones, opening the big files in the game process, crash notes and the test-build log. |
| `rust-src/pcplay_link.rs` + `patches/linked_files.py` | Engine patch: opening a placeholder `.ypf` (or other big file) reads the real file from PCPlay instead; reads inside an archive use pread. |
| `patches/standard_script_key.py` | Engine patch: only the standard YU-RIS script key (or none) is accepted; see above. |
| `patches/game_screen.py` | Test builds: the engine log goes where "Show log" reads it. |
| `apply-overlay.sh` | Applies the patches and puts yuris-kernel's game screen (`MainActivity`, `NativeHost`, `DialogPresenter`, `MovieCodecProbe`, `I18n`), translations and icon into the add-on project. |

## How a game starts

1. PCPlay sends the game folder (a `content://` URI with read/write access).
2. The add-on checks that PCPlay sent it (same rules as the KiriKiri add-on).
3. Small files are copied into the add-on's storage. Big `.ypf` archives,
   videos and music get an empty placeholder of the same size; while the game
   runs, the engine reads them straight from PCPlay's folder (read-only).
4. Saves live in a separate folder in the add-on's storage, so a later copy
   never overwrites them. On the first start, saves that came with the game
   folder (`save/`, for example from a PC) are copied there once.
   **Clearing the add-on's storage in Android settings deletes the saves too.**
5. Text font: YU-RIS games ask for Windows fonts (MS Gothic …) that phones
   lack, so the add-on hands the engine the phone's Japanese/Chinese font
   (Noto Sans CJK and similar). To use another font, put the font file in a
   `fonts` folder inside the game folder; the engine then uses that instead.
6. yuris-kernel's game screen runs the game in its own process. Touch is the
   left mouse button; a two-finger swipe up or down is the mouse wheel.

## Test builds

GitHub Actions → **Build YU-RIS add-on** → newest run → Artifacts →
**pcplay-yuris-addon-debug-apk**. Test builds add a "YU-RIS log" icon and a
"Show log" button with "Copy short log". Release builds show plain messages only.

## Updating yuris-kernel

Put a newer full commit id in `yuris-kernel.ref`. The build fails with a clear
message if yuris-kernel changed in a way the patches no longer fit.

## License

yuris-kernel is GPL-3.0-or-later, like PCPlay. Each build's download includes
`YURIS-KERNEL-LICENSE.txt` and `YURIS-KERNEL-THIRD-PARTY-NOTICES.md`; ship them
with any APK you share. Game movies are decoded with FFmpeg built from its
LGPL parts only.
