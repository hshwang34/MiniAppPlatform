#!/bin/bash
# Builds the five test apps without Gradle. "stranger" is signed with another key.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?}" "${JAVA_HOME:?}"
BT="$ANDROID_HOME/build-tools/37.0.0"; JAR=$(ls -d "$ANDROID_HOME"/platforms/android-37*/android.jar | tail -1)
mkdir -p build/classes build/dex
"$JAVA_HOME/bin/javac" -nowarn --release 17 -cp "$JAR" -d build/classes src/dev/miniapp/iso/*.java
"$BT/d8" --min-api 31 --lib "$JAR" --output build/dex $(find build/classes -name '*.class')
for key in ours other; do
  [ -f build/$key.keystore ] || "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/$key.keystore -storepass android -alias d -keyalg RSA -validity 3650 -dname CN=$key >/dev/null 2>&1
done
for app in platform companion stranger single denied; do
  "$BT/aapt2" link --debug-mode -o build/$app-u.apk -I "$JAR" --manifest manifests/$app.xml
  (cd build/dex && zip -q ../$app-u.apk classes.dex)
  "$BT/zipalign" -f 4 build/$app-u.apk build/$app-a.apk
  key=ours; [ $app = stranger ] && key=other
  "$BT/apksigner" sign --ks build/$key.keystore --ks-pass pass:android --out build/$app.apk build/$app-a.apk
done
echo built
