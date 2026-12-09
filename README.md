# PCPlay

An Android launcher for PC visual novels (Galgames). PCPlay finds a game on
your phone or a USB-C drive, works out which engine it uses, and hands it to
an **engine add-on** (a separate app) that runs it.

PCPlay targets engines that [JoiPlay](https://joiplay.net/) does not cover.
Ren'Py, RPG Maker, TyranoScript and HTML5 games are recognised but left to JoiPlay.

| Add-on | Engines | Status |
|---|---|---|
| KiriKiri | KiriKiri 2 / Z (`.xp3`) | Phase 1 |
| YU-RIS | YU-RIS (`.ypf`), e.g. Liquid games; standard script key only. See [addons/yuris](addons/yuris/README.md) | Phase 2 |
| Windows (Wine + Box64) | Siglus, BGI, CatSystem2, Artemis, Unity, other `.exe` | Phase 3 |
| Godot | Godot (`.pck`) | Phase 4 |
| NScripter | NScripter / ONScripter | Later |

## Phase 0 (this version)

- Library screen with every imported game, its engine and where it is stored.
- Add a game from a **folder** (phone storage or USB-C drive) and either
  **play in place** or **copy to phone**, or from a **.zip / .7z archive**
  (extracted to the phone; Shift-JIS file names are handled).
- Engine detection by file names only (no game code is run).
- Add-on structure: the launcher discovers installed add-ons and hands them the
  game folder. See [docs/ADDON_CONTRACT.md](docs/ADDON_CONTRACT.md).
- Local **audit log** of imports, launches and changes. It stays on the phone
  and is never uploaded.
- Fully offline: the app has no internet permission and no server.

No engine add-on exists yet, so games cannot start in this version; tapping a
game tells you which add-on it needs.

## Get the APK (no Android Studio needed)

Every push is built in the cloud by GitHub Actions.

1. Open the repository on GitHub and click the **Actions** tab.
2. Click the newest **Build APK** run with a green tick.
3. Scroll to **Artifacts** and download **pcplay-debug-apk** (a .zip).
4. Unzip it, copy the `.apk` to the phone and open it to install
   (allow "install unknown apps" for your file manager when asked).

To build again without a code change: **Actions → Build APK → Run workflow**.

## Project layout

```
core/   Pure Kotlin: engine detector, path safety (zip-slip guard), add-on contract. Unit-tested.
app/    Android app: Jetpack Compose UI, Room database, importer, add-on registry, audit log.
docs/   Add-on contract and security notes.
.github/workflows/build.yml   Cloud build that produces the APK.
```

## Security

See [docs/SECURITY.md](docs/SECURITY.md). In short: no secrets in the repo,
no network access, input paths and archive entries are checked, release builds
have no debug logging and never show stack traces.

## Legal

PCPlay ships no games and no game data; import only games you own. It does not
include or support any DRM or copy-protection bypass.

Licensed under the GNU General Public License v3.0 or later. See [LICENSE](LICENSE).
