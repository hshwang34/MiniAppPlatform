#!/bin/bash
# Builds a debug-signed APK without Gradle. The web pages come from gallery/apps, which is not in the repository.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?}" "${JAVA_HOME:?}"
BT="$ANDROID_HOME/build-tools/37.0.0"; JAR=$(ls -d "$ANDROID_HOME"/platforms/android-37*/android.jar | tail -1)
CACHE="$HOME/.gradle/caches/modules-2/files-2.1"
"${NODE:-node}" web/build.mjs
cp ../../design/src/main/res/font/*.ttf build/ && cp "$(ls build/*.ttf | grep -vi italic | head -1)" build/assets/font.ttf
mkdir -p build/lib build/classes build/dex
unzip -qo "$(ls "$CACHE"/androidx.webkit/webkit/1.18.0/*/webkit-1.18.0.aar)" classes.jar -d build/lib
"$BT/aapt2" link -o build/base.apk -I "$JAR" --manifest AndroidManifest.xml -A build/assets
"$JAVA_HOME/bin/javac" -nowarn --release 17 -cp "$JAR:build/lib/classes.jar" -d build/classes src/dev/miniapp/widgetpictures/*.java
# The libraries never change, so they are converted once.
if [ ! -f build/libs/classes.dex ]; then
  mkdir -p build/libs
  "$BT/d8" --release --min-api 33 --lib "$JAR" --output build/libs build/lib/classes.jar $(ls "$CACHE"/androidx.annotation/annotation-jvm/1.10.0/*/annotation-jvm-1.10.0.jar) \
    $(ls "$CACHE"/org.jetbrains.kotlin/kotlin-stdlib/*/*/kotlin-stdlib-2*.jar | grep -v sources | tail -1) > build/libs.log 2>&1 || { tail -20 build/libs.log; exit 1; }
fi
"$BT/d8" --min-api 33 --lib "$JAR" --classpath build/lib/classes.jar --output build/dex $(find build/classes -name '*.class')
cp build/libs/classes.dex build/dex/classes2.dex
cp build/base.apk build/u.apk; (cd build/dex && zip -q ../u.apk classes*.dex)
"$BT/zipalign" -f 4 build/u.apk build/a.apk
[ -f build/debug.keystore ] || "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/debug.keystore -storepass android -alias d -keyalg RSA -validity 3650 -dname CN=debug >/dev/null 2>&1
"$BT/apksigner" sign --ks build/debug.keystore --ks-pass pass:android --out build/tiles.apk build/a.apk
echo built build/tiles.apk
