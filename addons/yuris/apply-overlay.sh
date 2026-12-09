#!/usr/bin/env bash
# Prepares the PCPlay YU-RIS add-on build.
# Usage: addons/yuris/apply-overlay.sh <yuris-kernel checkout> <output folder>
#
# 1. Patches the yuris-kernel engine source (patches/*.py).
# 2. Makes the add-on's Android project in <output folder>: PCPlay's own
#    project (android/) plus yuris-kernel's game screen, its helper classes,
#    translations and icon.
# The engine library (libyu_host_android.so) is built afterwards from the
# patched checkout and copied into <output folder>/app/src/main/jniLibs.
# Used by .github/workflows/yuris-addon.yml. Fails loudly if yuris-kernel
# changed in a way the patches no longer match.
set -euo pipefail

here="$(cd "$(dirname "$0")" && pwd)"
kernel="${1:?path to yuris-kernel checkout}"
out="${2:?output folder}"
up="$kernel/android/app/src/main"

test -f "$up/java/org/yuris/kernel/MainActivity.java" || { echo "yuris-kernel game screen not found in $kernel" >&2; exit 1; }

# 1. Engine patches.
python3 "$here/patches/linked_files.py" "$kernel"
python3 "$here/patches/standard_script_key.py" "$kernel"

# 2. Android project.
rm -rf "$out"
mkdir -p "$out"
cp -R "$here/android/." "$out/"
dst="$out/app/src/main"
for f in MainActivity NativeHost DialogPresenter MovieCodecProbe I18n; do
  cp "$up/java/org/yuris/kernel/$f.java" "$dst/java/org/yuris/kernel/"
done
mkdir -p "$dst/assets" "$dst/res/values"
cp -R "$up/assets/i18n" "$dst/assets/"
for d in "$up"/res/mipmap-*; do
  cp -R "$d" "$dst/res/"
done
cp "$up/res/values/ic_launcher_background.xml" "$dst/res/values/"
cp "$kernel/LICENSE" "$dst/assets/YURIS-KERNEL-LICENSE.txt"
python3 "$here/patches/game_screen.py" "$out"

echo "YU-RIS add-on project ready in $out"
