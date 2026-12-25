#!/bin/bash
# Test 4 on this computer's JVM. The libraries come from the Gradle cache that a build of the product leaves behind.
set -euo pipefail
cd "$(dirname "$0")"
: "${JAVA_HOME:?}"
CACHE="${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1"
jar() { find "$CACHE/$1" -name "$2" ! -name '*sources*' | sort | tail -1; }
CP="$(jar com.squareup.okhttp3/okhttp-jvm 'okhttp-jvm-5.5.1.jar'):$(jar com.squareup.okhttp3/mockwebserver3 'mockwebserver3-5.5.1.jar'):$(jar com.squareup.okhttp3/okhttp-tls 'okhttp-tls-5.5.1.jar'):$(jar com.squareup.okio/okio-jvm 'okio-jvm-3.18.1.jar'):$(jar org.jetbrains.kotlin/kotlin-stdlib 'kotlin-stdlib-2.*.jar')"
mkdir -p ../build/webclient
"$JAVA_HOME/bin/javac" -nowarn --release 21 -cp "$CP" -d ../build/webclient src/webspike/*.java
"$JAVA_HOME/bin/java" -Xmx256m -cp "$CP:../build/webclient" webspike.GuardTest
