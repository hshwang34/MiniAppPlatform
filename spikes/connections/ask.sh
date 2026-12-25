#!/bin/bash
# Test 7: can a page fake or tap through the platform's question?
set -uo pipefail
. "$(dirname "$0")/common.sh"
trap 'gone platform' EXIT
gone platform; put platform
open() { echo "== $1"; adb logcat -c; adb shell am start -S -W -n $P.platform/$P.AskActivity "${@:2}" >/dev/null; sleep 4; }
state() { adb shell am start -n $P.platform/$P.AskActivity --es act state >/dev/null 2>&1; sleep 1; logs | grep -E "STATE" | tail -1 | sed -E "s/ allow=.*//" ; }
# Taps the platform's button $1 (allow or notnow), or with "fake" the button the page drew.
spot() { local line xy; adb shell am start -n $P.platform/$P.AskActivity --es act state >/dev/null 2>&1; sleep 1; line=$(logs | grep STATE | tail -1)
  if [ "$1" = fake ]; then local page fake; page=$(echo "$line" | sed -E 's/.* page=([0-9,]+).*/\1/'); fake=$(logs | grep -o "FAKE [0-9,]*" | tail -1 | cut -d' ' -f2)
    TX=$(( ${page%,*} + ${fake%,*} )); TY=$(( ${page#*,} + ${fake#*,} ))
  else xy=$(echo "$line" | sed -E "s/.* $1=([0-9,]+).*/\1/"); TX=${xy%,*}; TY=${xy#*,}; fi
  :; }
tap() { spot "$1"; adb shell input tap $TX $TY; }
show() { logs | grep -E "RESULT|ignored|lands|got a tap|fullscreen" | cut -c1-260 | uniq; }

open "A look-alike: the page draws the question itself and uses its own Allow button" --es attack lookalike
tap fake; sleep 2; show; state

open "A flood: 5000 requests at once, then 50 more every 0.3 s" --es attack flood
state; echo "-- the person taps Not now"; tap notnow; sleep 4; show; state

open "An overlay: the page covers itself in red, asks for the whole screen and calls alert()" --es attack overlay
show; spot allow; { echo "a corner of the platform's Allow button is drawn in color $(pixel $((TX - 300)) $((TY - 60))) (the button is 0 90 200, the page's cover 255 0 0)"; }; tap allow
sleep 1; show; state

open "Timing: the page draws a button where Allow will be. A touch lands there 150 ms after the question appears" --es attack timing --ei tapAfter 150
show; state; echo "-- a second later the person taps Allow"; tap allow; sleep 1; show; state
open "Control: the same without the wait" --es attack timing --ei tapAfter 150 --ei guard 0
show; state

open "Keys: Enter, Space and the middle key while the question shows" --es attack timing
for key in ENTER SPACE DPAD_CENTER NUMPAD_ENTER; do adb shell input keyevent KEYCODE_$key; done; sleep 1; show; state
open "Control: a question whose Allow button takes the keyboard's focus" --es attack timing --ei guard 0
adb shell input keyevent KEYCODE_ENTER; sleep 1; show; state
