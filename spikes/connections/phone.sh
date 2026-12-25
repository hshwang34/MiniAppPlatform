#!/bin/bash
# Test 3, second part: the browser's own ways to the phone, while the page's app holds location and health access.
# $1 is the position to put back afterwards, as "longitude latitude".
set -uo pipefail
. "$(dirname "$0")/common.sh"
BACK=${1:--122.084 37.421998}
trap 'adb emu geo fix $BACK >/dev/null; gone platform' EXIT
gone platform; put platform; grant_health platform READ; adb emu geo fix $PLACE >/dev/null; sleep 3
run() { echo "== $1"; adb logcat -c; adb shell am start -S -W -n $P.platform/$P.PhoneActivity --es rules "$2" >/dev/null; sleep 4
  adb shell input tap 540 700; sleep 10
  echo "on top afterwards: $(adb shell dumpsys activity activities | grep -m1 -E 'topResumedActivity' | grep -oE '[a-z.]+/[A-Za-z.]+' | head -1)"
  logs | cut -c1-260 > "build/phone-$2.log"
  echo "-- came through:"; grep -E "GOT " "build/phone-$2.log" | sed 's/^phone: page: /  /'
  echo "-- the platform was asked:"; grep "PLATFORM WAS ASKED" "build/phone-$2.log" | sort | uniq -c
  echo "-- everything else:"; grep -vE "GOT |PLATFORM WAS ASKED" "build/phone-$2.log" | sed 's/^phone: page: /  /'; }
run "Control: every page rule off, every request granted" off
run "The product's page rules" product
run "The product's page rules, with motion sensors, battery and network kind closed as well" stricter
