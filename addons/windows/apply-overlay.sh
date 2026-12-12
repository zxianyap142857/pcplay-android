#!/usr/bin/env bash
# Turns a Winlator Cmod checkout into the PCPlay Windows add-on.
# Usage: addons/windows/apply-overlay.sh <path-to-winlator-checkout>
# Run fix_assets.py first. Used by .github/workflows/windows-addon.yml.
# Fails loudly if Winlator changed in a way the overlay no longer matches,
# instead of building something wrong.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
src="${1:?path to Winlator Cmod checkout}"
gradle="$src/app/build.gradle"

test -f "$gradle" || { echo "Winlator Android project not found at $src" >&2; exit 1; }
test -f "$src/app/src/main/java/com/winlator/cmod/XServerDisplayActivity.java" || { echo "Winlator XServerDisplayActivity missing" >&2; exit 1; }

# 1. Our manifest, start screen, file broker and preload library.
cp -R "$here/overlay/." "$src/"

# 2. Own application id (same length as Winlator's, see patches/package_paths.py),
#    so the add-on installs next to Winlator Cmod.
grep -q 'applicationId "com.winlator.cmod"' "$gradle" || { echo "applicationId line changed in Winlator" >&2; exit 1; }
sed -i 's/applicationId "com.winlator.cmod"/applicationId "io.pcplay.windows"/' "$gradle"

# 3. Version shown in Android settings.
grep -q 'versionName "' "$gradle" || { echo "versionName line changed in Winlator" >&2; exit 1; }
sed -i 's/versionName "\([^"]*\)"/versionName "\1-pcplay1"/' "$gradle"

# 4. Source patches (each checks that Winlator still matches).
cd "$here/patches"
python3 image_fs_installer.py "$src"
python3 launcher_env.py "$src"
python3 exit_to_pcplay.py "$src"
python3 esc_button.py "$src"
python3 no_terminal.py "$src"
python3 wine_log.py "$src"
python3 no_evshim_build.py "$src"
python3 preload_library.py "$src"
python3 wine_versions.py "$src"
python3 package_paths.py "$src"

grep -q 'applicationId "io.pcplay.windows"' "$gradle"
echo "Overlay applied to $src"
