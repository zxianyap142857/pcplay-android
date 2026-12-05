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
| `GameMirror.java` | Keeps a working copy of the game in the add-on's private storage. |
| `RunGameActivity.java` | Shows progress, then starts krkr2's game screen on the copy. |

## How a game starts

1. PCPlay sends the game folder (a `content://` URI with read/write access).
2. The add-on checks the caller:
   - Android 14+: Android tells the add-on which app started it (PCPlay opts in).
   - Older Android: the referrer, plus the folder access grant, which only PCPlay can give.
   - Release builds also require PCPlay to be signed with the same key.
3. The engine reads games through normal file paths, so the add-on copies the
   game into its own storage the first time. Later launches copy only new or
   changed files, so they start quickly.
4. Save data is written inside that copy and is never deleted by a later sync.
   **Clearing the add-on's storage in Android settings deletes the saves too.**

## Space

Each game is stored twice: once where PCPlay keeps it and once in the add-on.
The add-on refuses to start a copy when the phone would drop below 256 MB free.
Reading games directly without a copy is a planned follow-up.

## Updating krkr2

Put a newer full commit id in `krkr2.ref`. The build fails with a clear message
if krkr2 changed in a way the overlay no longer fits.

## License

krkr2 is distributed under the KiriKiri license (BSD style, see
`KRKR2-LICENSE.txt` in each build's download). Its notice must ship with any
APK you share. The PCPlay overlay files are under this repository's license.
