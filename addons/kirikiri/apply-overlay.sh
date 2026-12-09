#!/usr/bin/env bash
# Turns a krkr2 checkout into the PCPlay KiriKiri add-on.
# Usage: addons/kirikiri/apply-overlay.sh <path-to-krkr2-checkout>
# Used by .github/workflows/kirikiri-addon.yml. Fails loudly if krkr2 changed
# in a way the overlay no longer matches, instead of building something wrong.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
krkr2="${1:?path to krkr2 checkout}"
android="$krkr2/platforms/android"
gradle="$android/app/build.gradle"

test -f "$gradle" || { echo "krkr2 Android project not found at $android" >&2; exit 1; }
test -f "$android/app/src/main/java/org/github/krkr2/GameActivity.java" || { echo "krkr2 GameActivity missing" >&2; exit 1; }

# 1. Our manifest, run-game activity and strings.
cp -R "$here/overlay/." "$android/"

# 2. Own application id, so the add-on installs next to a stock krkr2 app.
grep -q "applicationId 'org.github.krkr2'" "$gradle" || { echo "applicationId line changed in krkr2" >&2; exit 1; }
sed -i "s/applicationId 'org.github.krkr2'/applicationId 'io.github.zxianyap142857.pcplay.kirikiri'/" "$gradle"

# 3. Version shown in Android settings.
sed -i "s/versionName '\([^']*\)'/versionName '\1-pcplay1'/" "$gradle"

# 4. Source patches (each checks that krkr2 still matches).
python3 "$here/patches/engine_log_file.py" "$krkr2"
python3 "$here/patches/sjis_text.py" "$krkr2"
python3 "$here/patches/fullscreen_window.py" "$krkr2"
python3 "$here/patches/android_extra_windows.py" "$krkr2"
python3 "$here/patches/test_diagnostics.py" "$krkr2"
python3 "$here/patches/esc_button.py" "$krkr2"
python3 "$here/patches/linked_files.py" "$krkr2"
python3 "$here/patches/movie_quality.py" "$krkr2"
python3 "$here/patches/game_exe.py" "$krkr2"
python3 "$here/patches/window_ex_compat.py" "$krkr2"
python3 "$here/patches/local_name_case.py" "$krkr2"
python3 "$here/patches/preload_fstat.py" "$krkr2"
python3 "$here/patches/win32dialog_compat.py" "$krkr2"
python3 "$here/patches/regexp_hex_escape.py" "$krkr2"
python3 "$here/patches/glitch_effect_stub.py" "$krkr2"
python3 "$here/patches/data_pack.py" "$krkr2"
python3 "$here/patches/psb_autoload.py" "$krkr2"

grep -q "io.github.zxianyap142857.pcplay.kirikiri" "$gradle"
echo "Overlay applied to $android"
