#!/usr/bin/env bash
# Signs a test APK with PCPlay's fixed test key, so a new build installs
# over the old one (Android only updates an app signed with the same key).
#
# The key comes from two GitHub secrets (Settings > Secrets and variables >
# Actions): PCPLAY_TEST_KEYSTORE_BASE64 and PCPLAY_TEST_KEYSTORE_PASSWORD.
# The "Make test signing key" workflow creates them. Without the secrets the
# APK keeps the random debug key of the build machine.
# Usage: scripts/sign-test-apk.sh <apk>
set -euo pipefail

apk="$1"
if [ -z "${PCPLAY_TEST_KEYSTORE_BASE64:-}" ] || [ -z "${PCPLAY_TEST_KEYSTORE_PASSWORD:-}" ]; then
  echo "::notice::No test signing key in the repository secrets; $(basename "$apk") keeps the random debug key, so installing it needs an uninstall first."
  exit 0
fi

tools="$ANDROID_HOME/build-tools/$(ls "$ANDROID_HOME/build-tools" | sort -V | tail -1)"
keystore="${RUNNER_TEMP:-/tmp}/pcplay-test.jks"
trap 'rm -f "$keystore"' EXIT
printf '%s' "$PCPLAY_TEST_KEYSTORE_BASE64" | base64 -d > "$keystore"

"$tools/apksigner" sign \
  --ks "$keystore" --ks-key-alias pcplay-test \
  --ks-pass env:PCPLAY_TEST_KEYSTORE_PASSWORD \
  --key-pass env:PCPLAY_TEST_KEYSTORE_PASSWORD \
  "$apk"
"$tools/apksigner" verify "$apk"
echo "Signed $(basename "$apk") with the PCPlay test key."
