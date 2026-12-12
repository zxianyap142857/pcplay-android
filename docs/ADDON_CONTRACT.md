# Engine add-on contract (version 1)

The launcher never runs game code. It detects the engine, then starts an
add-on app with the game folder. Constants live in
`core/src/main/kotlin/.../core/PluginContract.kt`.

## Declaring an add-on

In the add-on's `AndroidManifest.xml`:

```xml
<activity android:name=".RunGameActivity" android:exported="true">
  <intent-filter>
    <action android:name="io.github.zxianyap142857.pcplay.action.RUN_GAME" />
    <category android:name="android.intent.category.DEFAULT" />
  </intent-filter>
  <meta-data android:name="io.github.zxianyap142857.pcplay.PLUGIN_FAMILY" android:value="kirikiri" />
  <meta-data android:name="io.github.zxianyap142857.pcplay.CONTRACT_VERSION" android:value="1" />
</activity>
```

`PLUGIN_FAMILY` is one of `kirikiri`, `windows`, `godot`, `nscripter`.

## What the launcher sends

| Field | Meaning |
|---|---|
| Intent data | `content://` tree URI of the game folder, with read + write permission granted |
| `extra.CONTRACT_VERSION` (Int) | Contract version, currently 1 |
| `extra.GAME_ID` (String) | Launcher's id for the game; use it to keep saves apart |
| `extra.GAME_TITLE` (String) | Display title |
| `extra.ENGINE_ID` (String) | Detected engine, e.g. `kirikiri`, `siglus`, `unity` |
| `extra.PROFILE_JSON` (String) | Per-game settings as a JSON object, with the launcher's defaults already filled in (see below) |

### Profile keys

Add-ons ignore keys they do not know, and treat a missing or unknown value as
their own default.

| Key | Values | Meaning |
|---|---|---|
| `movieQuality` | `fast` (default), `full` | `fast`: decode big movies at half size and enlarge them (smooth). `full`: decode at full size (sharp, slower). Set per game from the game's menu, with a default under Engine add-ons. |
| `runner` | `native` (default, key left out), `windows` | Launcher-side choice of add-on ("Play with" in the game's menu). With `windows`, a game whose engine has its own add-on (KiriKiri, Godot, NScripter, and YU-RIS once its add-on is in) is sent to the Windows add-on instead. Add-ons can ignore it. |
| `windowsExe` | relative path, e.g. `Game.exe` | Windows add-on only: the program to start. Missing means the add-on picks one (the biggest `.exe` near the top that is not a setup/settings/uninstall tool). |

## Trust

- **Release builds** of the launcher only start add-ons signed with the same
  key as the launcher, so another app cannot pose as an add-on.
- **Debug builds** also accept other signers, because each cloud debug build
  uses a throw-away key.
- Add-ons should check that the calling app is the launcher before running a game.

## Where the folder comes from

| Game kind | Intent data |
|---|---|
| Played in place | The tree URI the user picked (`com.android.externalstorage.documents`, or a USB drive) |
| Copied to the phone | A tree URI from PCPlay's own provider, authority `<launcher package>.games` |

PCPlay's provider lists no roots, so copied games never show in the Files app.
Only the system can call it directly; an add-on reaches one game at a time
through the URI grant on the launch intent.

## Caller identity

On Android 14+ PCPlay starts add-ons with
`ActivityOptions.setShareIdentityEnabled(true)`, so an add-on can read
`getLaunchedFromPackage()` and check it is PCPlay. On older Android the
referrer is the only hint; the folder grant is the real gate.

## Add-ons

| Family | Where | Engine |
|---|---|---|
| `kirikiri` | `addons/kirikiri/` | [krkr2](https://github.com/2468785842/krkr2) |
| `windows` | `addons/windows/` | [Winlator Cmod](https://github.com/coffincolors/winlator) (Wine + Box64) |
