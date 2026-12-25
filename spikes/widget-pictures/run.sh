#!/bin/bash
# Measures on one emulator or phone: run.sh <adb name> <folder for results> <part>. Parts: change, many, reuse, stuck, hostile, pair, restart, save, dark, large, busy, film
set -u
cd "$(dirname "$0")"
DEVICE=$1; OUT=$2; P=dev.miniapp.widgetpictures; mkdir -p "$OUT"
adb() { "${ANDROID_HOME:?}/platform-tools/adb" -s "$DEVICE" "$@"; }
act() { adb shell am start -n $P/.Home --es act "$1" --ei n "${2:-1}" --ez reuse "${3:-false}" >/dev/null 2>&1; }
log() { adb logcat -d -v time -s LiveTiles:I AndroidRuntime:E | sed 's/.*LiveTiles([ 0-9]*): //'; }
until_log() { for _ in $(seq 1 "$2"); do log | grep -q "$1" && return; sleep 1; done; echo "never came: $1"; }
quiet() { until_log "painter process ends" 90; sleep 1; }
ours() { adb shell ps -A -o PID,NAME | tr -d '\r' | awk -v u="$P" '$2==u||$2==u":widgets"||$2~/webview.*sandboxed_process/{print $1,$2}'; }
memory() { ours | while read -r pid name; do echo "$(adb shell dumpsys meminfo "$pid" </dev/null | awk '/TOTAL PSS:/{print int($3/1024); exit}') $name"; done | awk '/sandboxed/{n++; p+=$1; next} /:widgets/{w=$1; next} {h=$1} END{print "homepage "h+0" MB, painter "w+0" MB, "n+0" page processes "p+0" MB"}'; }
numbers() { grep -oE "$1 ?ms=[0-9]+" | grep -oE "[0-9]+$" | sort -n | awk '{a[NR]=$1} END{if(NR) print NR" times, middle "a[int((NR+1)/2)]" ms, slowest "a[NR]" ms, 95% within "a[int(NR*.95+.5)]" ms"}'; }
adb shell am force-stop $P; adb shell pm path $P >/dev/null || adb install -r build/tiles.apk >/dev/null
adb logcat -c; adb shell am start -W -n $P/.Home | grep TotalTime; sleep 5; adb logcat -c
case $3 in
  change) # Nothing runs before the first change. The next ones come while the painter is still there.
    for n in 0 1 2; do adb logcat -c; act change $n; until_log "change to tile" 10; log | grep "change to tile" | sed 's/^/from nothing: /'; quiet; done
    adb logcat -c; for n in 0 1 2 3 4 5 6 7 8 9; do act change $n; sleep 1; done; echo "painter running: $(log | numbers 'change to tile [a-z]*')"; quiet;;
  many|reuse) echo "at rest:"; memory; R=false; [ "$3" = reuse ] && R=true; act many 100 $R
    for t in 1 2 3; do sleep 4; echo "while drawing, sample $t:"; memory; done
    until_log "all drawn" 80; log | grep "all drawn"; log | sed 's/painted [a-z0-9]*/painted/' | numbers painted; quiet; echo "at rest again:"; memory;;
  stuck) act stuck; until_log "all drawn" 30; log; quiet;;
  hostile) act hostile; until_log "all drawn" 30; log; quiet;;
  pair) act pair 1 false; until_log "pair done" 20; log | grep pair; adb logcat -c; act pair 1 true; until_log "pair done" 20; log | grep pair;;
  restart) adb shell am force-stop $P; adb logcat -c; adb shell am start -W -n $P/.Home | grep TotalTime; sleep 1; adb exec-out screencap -p > "$OUT/restart.png"; echo "painted: $(log | grep -c painted)"; memory;;
  save) act save; until_log "all drawn" 40; adb pull /sdcard/Android/data/$P/files "$OUT/pictures" >/dev/null; log | grep "simple way" | sort | uniq -c | sort -rn | head -3; ls "$OUT/pictures" | wc -l; quiet;;
  large) adb shell settings put system font_scale 2.0; sleep 10; log | grep "all drawn"; adb exec-out screencap -p > "$OUT/large.png"; adb shell settings put system font_scale 1.0; sleep 2;;
  busy) act many 40; sleep 3; act change 1; until_log "change to tile" 20; log | grep "change to tile"; until_log "all drawn" 30;;
  film) adb shell screenrecord --time-limit 12 --size 720x1600 /sdcard/tiles.mp4 & sleep 2; for n in 0 1 2 0 3 1 0; do act change $n; sleep 1.1; done; wait; adb pull /sdcard/tiles.mp4 "$OUT/tiles.mp4" >/dev/null; adb shell rm /sdcard/tiles.mp4;;
  dark) adb shell cmd uimode night yes; sleep 9; log | grep "all drawn"; adb exec-out screencap -p > "$OUT/dark.png"; adb shell cmd uimode night no; sleep 2;;
esac
