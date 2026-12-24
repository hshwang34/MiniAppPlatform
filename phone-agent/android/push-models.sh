#!/bin/bash
# For developers: copies the assistant's model files into the platform app on a connected phone or emulator.
#
#   phone-agent/android/push-models.sh [-p package] <file.litertlm> [another.litertlm]
#
# The app has to be installed and debuggable, because only then may adb write into its files. The default package is the
# build that the emulator tests use. ANDROID_SERIAL picks the device when there are several. The file names, sizes and
# checksums that the app accepts are in ModelFiles.kt, and phone-agent/harness/README.md says where the files come from.
set -euo pipefail

package=dev.miniapp.platform.isolation
if [ "${1:-}" = "-p" ]; then
  package=$2
  shift 2
fi
[ $# -gt 0 ] || { sed -n '2,8p' "$0"; exit 2; }

adb shell run-as "$package" mkdir -p files/models
for file in "$@"; do
  name=$(basename "$file")
  passing=/data/local/tmp/$name
  # The app can't read what the shell put there, so run-as copies it. That needs the space twice for a moment.
  trap 'adb shell rm -f "$passing"' EXIT
  adb push "$file" "$passing"
  adb shell "cat '$passing' | run-as $package sh -c 'cat > files/models/$name'"
  adb shell rm -f "$passing"
  trap - EXIT
  on_phone=$(adb shell "run-as $package stat -c %s files/models/$name" | tr -d '\r')
  here=$(wc -c < "$file" | tr -d ' ')
  [ "$on_phone" = "$here" ] || { echo "$name has $on_phone bytes on the phone instead of $here" >&2; exit 1; }
  echo "$name is in $package"
done
