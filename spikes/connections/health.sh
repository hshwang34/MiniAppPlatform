#!/bin/bash
# Test 9: Health Connect from an app without INTERNET.
set -uo pipefail
. "$(dirname "$0")/common.sh"
OUT=${1:-build}
trap 'unseed; gone health healthbare' EXIT
gone health healthbare healthseed
health() { adb logcat -c; adb shell am start -S -W -n $P.$1/$P.HealthActivity --es act "$2" >/dev/null; }
results() { until_log "$1" "${2:-10}"; sleep 1; logs | grep -E "RESULT|act=|reading while" | cut -c1-230; }

echo "== Before anything is written: what does a reader without access get?"
put_plain health; health health read; results "health heart"
echo "== Made-up values are written by another app"
seed
echo "== Still not allowed"
health health read; results "health heart"
echo "== Control: a reader that does not declare the screen explaining its use asks"
put_plain healthbare; health healthbare ask; sleep 3; adb exec-out screencap -p > "$OUT/health-bare.png"; tap_text "Allow all" && tap_text "Allow"; results "health heart" 6; gone healthbare
echo "== The reader asks. Health Connect's own screen opens"
health health ask; sleep 3; adb exec-out screencap -p > "$OUT/health-question.png"
adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity" | sed -E 's/.* (com[^ ]*|dev[^ ]*) .*/on top: \1/'
tap_text "Allow all"; sleep 1; adb exec-out screencap -p > "$OUT/health-question-2.png"; tap_text "Allow"; results "health heart" 10
echo "== Reading eight seconds after the person went to the home screen"
health health later; sleep 2; adb shell input keyevent KEYCODE_HOME; results "health heart" 14
echo "== Heart rate alone is withdrawn"
adb shell pm revoke $P.health android.permission.health.READ_HEART_RATE; health health read; results "health heart"
echo "== Everything is withdrawn"
adb shell pm revoke $P.health android.permission.health.READ_STEPS; adb shell pm revoke $P.health android.permission.health.READ_SLEEP; health health read; results "health heart"
echo "== Does asking again show the screen again?"
health health ask; sleep 3; adb exec-out screencap -p > "$OUT/health-again.png"; tap_text "Cancel" || tap_text "Don.t allow"; results "RESULT asked" 6
