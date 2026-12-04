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
| `extra.PROFILE_JSON` (String) | Per-game settings (resolution, text speed, Wine options) |

## Trust

- **Release builds** of the launcher only start add-ons signed with the same
  key as the launcher, so another app cannot pose as an add-on.
- **Debug builds** also accept other signers, because each cloud debug build
  uses a throw-away key.
- Add-ons should check that the calling app is the launcher before running a game.

## Still open (phase 1)

Games copied into the launcher's private storage need a way to be shared with
the add-on (a read/write `DocumentsProvider` in the launcher). Until then only
"play in place" games can be handed over.
