#!/bin/bash
# Builds a debug-signed APK without Gradle.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?}" "${JAVA_HOME:?}"
BT="$ANDROID_HOME/build-tools/37.0.0"; JAR=$(ls -d "$ANDROID_HOME"/platforms/android-37*/android.jar | tail -1)
mkdir -p build/classes build/dex
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/base.apk -I "$JAR" --manifest AndroidManifest.xml build/res.zip
"$JAVA_HOME/bin/javac" -nowarn --release 17 -cp "$JAR" -d build/classes src/dev/miniapp/probe/*.java
"$BT/d8" --min-api 31 --lib "$JAR" --output build/dex build/classes/dev/miniapp/probe/*.class
cp build/base.apk build/u.apk; (cd build/dex && zip -q ../u.apk classes.dex)
"$BT/zipalign" -f 4 build/u.apk build/a.apk
[ -f build/debug.keystore ] || "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/debug.keystore -storepass android -alias d -keyalg RSA -validity 3650 -dname CN=debug >/dev/null 2>&1
"$BT/apksigner" sign --ks build/debug.keystore --ks-pass pass:android --out build/probe.apk build/a.apk
echo built build/probe.apk
