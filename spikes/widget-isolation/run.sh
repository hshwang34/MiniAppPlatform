#!/bin/bash
# Runs both setups on one emulator or phone: $1 is its adb name, $2 a folder for screenshots and logs.
set -u
cd "$(dirname "$0")"
adb() { "${ANDROID_HOME:?}/platform-tools/adb" -s "$DEVICE" "$@"; }
DEVICE=$1; OUT=$2; P=dev.miniapp.widgetprobe
trap 'adb uninstall $P >/dev/null' EXIT
ticks() { # How often each widget counted during two seconds. A healthy one counts about ten times.
  adb logcat -c; sleep 2; adb logcat -d -s WidgetProbe:I > "$OUT/t.txt"
  for n in 0 1 2 3; do printf 'w%s=%s ' $n "$(grep -c "w$n tick" "$OUT/t.txt")"; done; echo "$1"; }
act() { adb shell am start -n $P/.Main --es act "$1" --ei n "$2" >/dev/null; sleep 1; }
memory() { adb shell ps -A -o PID,NAME | tr -d '\r' | grep -E "widgetprobe|sandboxed_process.*" > "$OUT/ps.txt"
  while read -r pid name; do echo "$pid $name $(adb shell dumpsys meminfo $pid </dev/null | awk '/TOTAL PSS:/{print $3; exit}') KB"; done < "$OUT/ps.txt"; }
adb install -r build/probe.apk >/dev/null
adb shell getprop ro.build.version.release; adb shell dumpsys webviewupdate | grep -m1 "Current WebView"
for mode in shared split; do
  echo "== $mode"; adb shell am force-stop $P; sleep 1; echo "before:"; memory; adb logcat -c
  adb shell am start -W -n $P/.Main --es mode $mode | grep TotalTime; sleep 5
  adb logcat -d -s WidgetProbe:I | grep started; echo "running:"; memory; ticks healthy
  adb exec-out screencap -p > "$OUT/$mode.png"
  adb shell input tap 500 600; sleep 1; adb logcat -d -s WidgetProbe:I | grep tapped
  act loop 1; ticks "after w1 loops"
  adb shell input tap 500 600; sleep 1; adb logcat -d -s WidgetProbe:I | grep tapped
  act end 1; adb logcat -d -s WidgetProbe:I | grep -E "gone|end asked|process ended"; ticks "after w1 was ended"
  [ $mode = split ] && { act kill 2; ticks "after the whole process of w2 was killed"; adb exec-out screencap -p > "$OUT/split-after.png"; }
done
