#!/bin/bash
# Needs a running emulator, and `node listen.mjs` on this computer. Prints what each app logged.
set -uo pipefail
cd "$(dirname "$0")"
ADB="${ANDROID_HOME:?}/platform-tools/adb"
HOST="${HOST:-10.0.2.2}" # The computer, as an emulator sees it. For a phone, the computer's Wi-Fi address.
for app in platform companion stranger single denied; do "$ADB" uninstall dev.miniapp.iso.$app >/dev/null 2>&1; done
# The companion goes first, to see whether it still gets the permission that the platform defines.
for app in companion platform stranger single denied; do "$ADB" install -g build/$app.apk | tail -1; done
"$ADB" shell settings put global private_dns_mode off # so that a lookup can be seen in a packet capture
"$ADB" logcat -c
start() { "$ADB" shell am start -W -n "dev.miniapp.iso.$1/dev.miniapp.iso.$2" --es host "$HOST" --ei tcp 9100 "${@:3}" >/dev/null; }
port=9101
for app in platform single denied; do
  start $app PageActivity --es variant $app --ei udp $port --ei local 9
  sleep 8; port=$((port + 1))
done
start companion CompanionActivity --es door dev.miniapp.iso.platform
start stranger CompanionActivity --es door dev.miniapp.iso.platform
start denied CompanionActivity
sleep 3
"$ADB" shell dumpsys connectivity trafficcontroller > build/traffic.txt
for app in platform companion single denied; do
  uid=$("$ADB" shell pm list packages -U dev.miniapp.iso.$app | sed "s/.*uid://" | tr -d "\r")
  echo "kernel table: $app uid=$uid $(grep -E "^ +$uid PERM" build/traffic.txt | sed "s/^ *[0-9]*//")"
done
"$ADB" logcat -d -s ISO:I AndroidRuntime:E | sed 's/^.* I ISO *: //'
