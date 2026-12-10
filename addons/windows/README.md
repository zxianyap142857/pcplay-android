# PCPlay Windows add-on

Runs a game's own Windows program (`.exe`) on Android with Wine and Box64.
It is for:

- engines that have no PCPlay engine add-on (Siglus, BGI, CatSystem2, Artemis, ...), and
- games whose data is locked by their own Windows code, which the engine
  add-ons refuse: KiriKiri games with `.tpm` plugins or encrypted `.pbd`
  packs, YU-RIS games with a developer key. Choose **Play with → Windows
  add-on** in the game's menu in PCPlay.

The game unlocks its own data with its own program and plugins, exactly as on
a PC. The add-on contains no unlocking code and never reads or stores keys.

It is [Winlator Cmod](https://github.com/coffincolors/winlator) (MIT license)
with a PCPlay layer on top. Winlator's source is not copied into this
repository: GitHub Actions downloads it at the commit pinned in
`winlator-cmod.ref`, applies `overlay/` and `patches/`, and builds.

## Trade-offs

- Big download: the APK carries Wine, so it is several hundred MB.
- First start installs the Windows system files (a minute or two, about 2 GB
  on the phone). Later starts take about 10-20 seconds.
- Slower than an engine add-on and uses more battery. A recent phone is
  recommended (Snapdragon 8 Gen 1 or newer, 6 GB RAM or more).

## What the overlay adds

| File | What it does |
|---|---|
| `overlay/app/src/main/AndroidManifest.xml` | Declares the add-on (`RUN_GAME`, family `windows`, contract 1). Internet permission only because Wine and Winlator talk over localhost sockets (WinHandler, UDP 127.0.0.1:7946/7947), which Android blocks without it; the add-on contacts no server. No storage permissions, no home-screen icon. Winlator's own screens are not exported. |
| `pcplay/PcPlayCaller.java` | Checks that the request comes from PCPlay before touching any file (same check as the other add-ons). |
| `pcplay/RunGameActivity.java` | Installs the system files once, prepares the game, sets up one hidden Wine setup "PCPlay" (Japanese locale, DirectShow and DirectSound on), maps the game folder as drive `D:`, and opens Winlator's game screen on the game's `.exe`. |
| `pcplay/JapaneseText.java` | Before each start: Windows' FontAssoc setting so text drawn with a Western font uses the Japanese code page, and the usual Japanese Windows font names (MS Gothic, ＭＳ ゴシック, …) pointed to the Japanese gothic font Winlator installs. Fixes garbled Japanese game text. |
| `pcplay/GameMirror.java` | Prepares the game folder in the add-on's storage: programs, plugins, scripts and settings are copied; big archives, movies and music become space-free placeholders. |
| `pcplay/FileBroker.java` + `cpp/pcplay/pcplay_files.c` | In-place files: a small library preloaded into Wine notices when a placeholder is opened for reading and asks the add-on for the real file, which the add-on opens read-only through PCPlay's folder access. The library is built twice: arm64 for Box64 (LD_PRELOAD) and x86_64 for the emulated Wine (BOX64_LD_PRELOAD, built in CI with gcc and shipped as an asset), because Box64 calls some C library functions past LD_PRELOAD. Only the add-on's own processes may ask; the socket name is random per start. |
| `pcplay/GameExe.java` | Picks the game's `.exe` (PCPlay profile key `windowsExe`, or the biggest program near the top that is not setup/settings/uninstall). |
| `pcplay/PcPlayEscButton.java` | On-screen ESC key beside the game picture, and a keyboard key under it (for typing names or a license key). |
| `pcplay/PcPlaySession.java` (emulation) | Box64 runs games with normal settings. Copy protections such as DLsite PlayDRM freeze there and need a careful "safe" mode (light, medium or full), which is much slower. The mode is chosen per game (test builds ask, with DXVK or WineD3D) and remembered. PlayDRM games still need the person's own license key once per device, entered in the game's own window: PCPlay does not touch the protection. |
| `pcplay/LogActivity.java`, `Diagnostics.java` | Test builds only: a "Windows add-on log" icon with **Copy short log** (versions, the start info, Wine's error lines; no file contents). |
| `patches/image_fs_installer.py` | The system-file installer can run from PCPlay's start screen. |
| `patches/launcher_env.py` | Wine gets the in-place file library (only for games PCPlay started). |
| `patches/exit_to_pcplay.py` | Leaving the game closes the add-on and returns to PCPlay. |
| `patches/esc_button.py` | Shows the ESC button on the game screen. |
| `patches/wine_log.py` | Test builds: keeps the Wine log for "Copy short log" after the game screen resets Winlator's own log listeners. |
| `patches/no_terminal.py` | Winlator's Linux terminal (a debugging tool) is not part of the add-on; its menu entry does nothing. |
| `patches/no_evshim_build.py` | Skips building Winlator's controller shim, whose SDL2 source Winlator does not publish; Wine uses the copy in the system files. |
| `patches/preload_library.py` | Builds `libpcplayfiles.so` with Winlator's native code. |
| `patches/wine_versions.py` | Keeps only Proton 9 x86_64 (the Arm64EC build is left out to save space). |
| `patches/package_paths.py`, `fix_assets.py` | The add-on's own package name, `io.pcplay.windows` (same length as Winlator's, because Wine's system files have the app folder built in), so it installs next to Winlator Cmod. |

## Where the big files come from

Winlator Cmod does not keep its Wine system image and Proton in its source.
The build takes them from the matching Winlator Cmod release APK. The APK's
SHA-256 is fixed in `.github/workflows/windows-addon.yml`; files the source
keeps in Git LFS are also checked against the checksums the source records.

## Saves

Saves are written in the add-on's copy of the game folder (or in Wine's user
folder, for games that save to "My Documents"). **Clearing the add-on's
storage in Android settings deletes them.**

## Updating Winlator Cmod

Put a newer full commit id in `winlator-cmod.ref`, and the matching release
APK's URL and SHA-256 in the workflow. The build fails with a clear message if
Winlator changed in a way the overlay no longer fits.

## License

Winlator Cmod is under the MIT license (see `WINLATOR-CMOD-LICENSE.txt` in each
build's download). Wine is LGPL-2.1, Box64 is MIT. The PCPlay overlay files
are under this repository's license (GPL-3.0-or-later).
