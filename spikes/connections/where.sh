#!/bin/bash
# Test 10: location from an app without INTERNET, with a made-up position.
# $1 is the position to put back afterwards, as "longitude latitude" (the emulator's own is "-122.084 37.421998").
set -uo pipefail
. "$(dirname "$0")/common.sh"
BACK=${1:--122.084 37.421998}
trap 'adb emu geo fix $BACK >/dev/null; gone where' EXIT
gone where
where() { adb logcat -c; adb shell am start -S -W -n $P.where/$P.WhereActivity --es act "$1" --es label "$2" >/dev/null; }
results() { for _ in $(seq 1 $(( ${1:-40} * 2 ))); do [ "$(logs | grep -c RESULT)" -ge 3 ] && break; sleep 0.5; done; logs | cut -c1-200; }
# Moves the emulator and waits until Android's own receiver reports the new place.
move() { adb emu geo fix $1 $2 >/dev/null; for _ in $(seq 1 20); do adb shell dumpsys location | grep -q "last location=Location\[gps $2" && break; sleep 0.5; done
  echo "(the phone is at $(adb shell dumpsys location | grep -m1 -o "last location=Location\[gps [0-9.,-]*" | sed 's/.*gps //'))"; }
grant() { adb shell pm grant $P.where android.permission.ACCESS_$1_LOCATION; }
revoke() { adb shell pm revoke $P.where android.permission.ACCESS_$1_LOCATION; }

move $PLACE
echo "The made-up position is latitude 52.52000, longitude 13.40500."
echo "Who answers for each provider:"; adb shell dumpsys location | grep -E "^    (fused|gps|network) provider:|target service=|identity=" | sed -E 's/^ +/  /; s/@[0-9]+$//' | cut -c1-120
echo "== Nothing allowed"
put_plain where; where read nothing; results
echo "== Approximate only"
grant COARSE; where read approximate; results
echo "-- again, to see whether repeated asking narrows it down"
where read approximate-again; results
echo "-- the phone moves about 330 m north"
move 13.40500 52.52300; where read approximate-moved; results
move $PLACE
echo "== Precise as well"
grant FINE; where read precise; results
echo "== Asked eight seconds after the person went to the home screen"
where later background; sleep 2; adb shell input keyevent KEYCODE_HOME; results 50
echo "== Precise is withdrawn, approximate stays"
revoke FINE; where read approximate-after; results
echo "== Everything is withdrawn"
revoke COARSE; where read withdrawn; results
