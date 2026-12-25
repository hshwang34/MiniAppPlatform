#!/bin/bash
# Builds the test apps without Gradle. Apps listed in OTHER_KEY are signed with a second key, as a stranger's would be.
# androidx.webkit comes from the Gradle cache that a build of the product leaves behind.
set -euo pipefail
cd "$(dirname "$0")"
: "${ANDROID_HOME:?}" "${JAVA_HOME:?}"
BT="$ANDROID_HOME/build-tools/37.0.0"; JAR=$(ls -d "$ANDROID_HOME"/platforms/android-37*/android.jar | tail -1)
CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
mkdir -p build/classes build/dex build/gen build/lib
[ -f build/lib/webkit.jar ] || unzip -p "$(find "$CACHE/androidx.webkit/webkit/1.18.0" -name '*.aar' | head -1)" classes.jar > build/lib/webkit.jar
[ -f build/lib/annotation.jar ] || cp "$(find "$CACHE/androidx.annotation/annotation-jvm" -name 'annotation-jvm-1.*.jar' ! -name '*sources*' | sort | tail -1)" build/lib/annotation.jar
"$BT/aidl" --lang=java -I src -o build/gen src/dev/miniapp/connspike/door/*.aidl
python3 product-rules.py ../../app/src/main/kotlin/dev/miniapp/platform/web/PageGuard.kt build/gen/ProductRules.java
ISO=../internet-isolation/src/dev/miniapp/iso
"$JAVA_HOME/bin/javac" -nowarn --release 17 -cp "$JAR:build/lib/webkit.jar:build/lib/annotation.jar" -d build/classes \
  $(find src build/gen -name '*.java') "$ISO/Page.java"
"$BT/d8" --min-api 31 --lib "$JAR" --output build/dex $(find build/classes -name '*.class') build/lib/webkit.jar 2>&1 | grep -v "^Warning\|Missing class\|referenced" || true
for key in ours other; do
  [ -f build/$key.keystore ] || "$JAVA_HOME/bin/keytool" -genkeypair -keystore build/$key.keystore -storepass android -alias d -keyalg RSA -validity 3650 -dname CN=$key >/dev/null 2>&1
done
OTHER_KEY=" impostor squatter stranger "
for manifest in manifests/*.xml; do
  app=$(basename "$manifest" .xml)
  "$BT/aapt2" link --debug-mode -o build/$app-u.apk -I "$JAR" --manifest "$manifest"
  (cd build/dex && zip -q ../$app-u.apk classes.dex)
  "$BT/zipalign" -f 4 build/$app-u.apk build/$app-a.apk
  key=ours; [[ "$OTHER_KEY" == *" $app "* ]] && key=other
  "$BT/apksigner" sign --ks build/$key.keystore --ks-pass pass:android --out build/$app.apk build/$app-a.apk
  rm build/$app-u.apk build/$app-a.apk
done
echo "built: $(ls build/*.apk | xargs -n1 basename | tr '\n' ' ')"
