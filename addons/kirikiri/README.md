# PCPlay KiriKiri add-on

Plays KiriKiri (吉里吉里, `.xp3`) games that PCPlay hands over. It is the
[krkr2](https://github.com/2468785842/krkr2) engine with a small PCPlay layer
on top. The krkr2 source is not copied into this repository: GitHub Actions
downloads it at the commit pinned in `krkr2.ref`, applies `overlay/`, and builds.

## What the overlay adds

| File | What it does |
|---|---|
| `overlay/app/src/main/AndroidManifest.xml` | Declares the add-on (`RUN_GAME`, family `kirikiri`, contract 1). No internet, no storage permission, no home-screen icon. |
| `PcPlayCaller.java` | Checks that the request comes from PCPlay before touching any file. |
| `GameMirror.java` | Prepares the game folder in the add-on's storage: copies small files, puts space-free placeholders for big ones. |
| `PcPlayLinks.java` | In the game process, opens the big files from PCPlay (read-only) and tells the engine which placeholder they stand for. |
| `patches/linked_files.py` | Engine patch: reading a placeholder reads the real file from PCPlay instead. |
| `RunGameActivity.java` | Shows progress, then starts krkr2's game screen on the copy. |
| `GameEntry.java` | Finds the game start: `data.xp3`/`startup.tjs` (any letter case), a game `.exe` with the data built in, or a subfolder. |
| `PcPlayGameOptions.java` | Reads PCPlay's per-game profile (movie quality) and hands it to the engine. |
| `patches/movie_quality.py` | Engine patch: big movies decode at half size and are enlarged (Fast), or decode at full size (Full quality). |
| `patches/game_exe.py` | Engine patch: `System.exeName` reports the game's own `.exe` (picked by `GameEntry`), since some games refuse to start otherwise. Test builds also write `game-files.txt` (folder names and sizes only) for the log. |
| `patches/window_ex_compat.py` | Engine patch: `System.getMonitorInfo` reports the phone screen, and `Window.maximized`/`minimized` exist (false), for games with a resizable-window script. |
| `patches/local_name_case.py` | Engine patch: finds game files whose names differ in letter case (e.g. `Data.xp3`); the engine's case-insensitive lookup stopped at `/data`, which Android apps cannot list. |
| `patches/preload_fstat.py` | Engine patch: the built-in `fstat.dll` functions (`Storages.isExistentDirectory`, `dirlist`, ...) are available to every game without `Plugins.link`, as in KiriKiri Z builds. |
| `patches/win32dialog_compat.py` | Engine patch: `WIN32Dialog.messageBox` takes the real plugin's form (window, text, caption, `MB_*`), shows matching buttons and returns `ID*`. |
| `patches/regexp_hex_escape.py` | Engine patch: `\xHHHH` in RegExp patterns means the character U+HHHH (Oniguruma read it as a raw byte and failed with "too short multibyte code string"). |
| `patches/glitch_effect_stub.py` | Engine patch: a built-in `GlitchEffect.dll` whose `Layer.glitchCopy` draws the picture without the glitch distortion, so games that use the Windows plugin (for example 犯罪边界) do not stop with `Member "glitchCopy" does not exist`. |
| `patches/data_pack.py` + `engine-src/PcPlayDataPack*` | Engine patch: built-in `Scripts.loadDataPack` / `Scripts.saveDataPack` / `Scripts.makeDataPackDigest` / `Scripts.makeDataPackThumb` and `Storages.saveOctet` for unencrypted "TJS/ns0" data packs (.pbd), loaded at start. Games such as 犯罪边界 keep character-layer data in these; without it character pictures are missing. Encrypted packs are not supported. |
| `patches/psb_autoload.py` | Engine patch: a `psb://name.pimg/...` path loads `name.pimg` on demand the first time it is missing. Saves keep such names, so without it a save loaded after a restart shows the message window as a plain coloured box (犯罪边界). |

## How a game starts

1. PCPlay sends the game folder (a `content://` URI with read/write access).
2. The add-on checks the caller:
   - Android 14+: Android tells the add-on which app started it (PCPlay opts in).
   - Older Android: the referrer, plus the folder access grant, which only PCPlay can give.
   - Release builds also require PCPlay to be signed with the same key.
3. The engine finds games through normal file paths, so the add-on makes a
   game folder in its own storage:
   - Small files (scripts, settings, anything under 1 MB) are copied.
   - Big `.xp3` archives, videos and music get an empty placeholder of the same
     size that uses no space. While the game runs, the engine reads those files
     straight from where PCPlay keeps them (read-only).
   Later launches copy only new or changed small files, so they start quickly.
4. Save data is written inside the add-on's folder and is never deleted by a
   later sync. **Clearing the add-on's storage in Android settings deletes the
   saves too.**

## Space

A game is stored once, where PCPlay keeps it. The add-on only adds the small
files and the saves, usually a few MB. Full copies made by older add-on
versions are turned into placeholders on the next launch, which frees that
space. The add-on refuses to copy when the phone would drop below 256 MB free.

## Updating krkr2

Put a newer full commit id in `krkr2.ref`. The build fails with a clear message
if krkr2 changed in a way the overlay no longer fits.

## License

krkr2 is distributed under the KiriKiri license (BSD style, see
`KRKR2-LICENSE.txt` in each build's download). Its notice must ship with any
APK you share. The PCPlay overlay files are under this repository's license.
