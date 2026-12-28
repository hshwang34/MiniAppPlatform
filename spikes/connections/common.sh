# Shared by the run scripts. Needs a running emulator and ANDROID_HOME.
cd "$(dirname "$0")"
P=dev.miniapp.connspike
adb() { "${ANDROID_HOME:?}/platform-tools/adb" "$@"; }
put() { printf "install %-14s %s\n" "$1" "$(adb install -g "build/$1.apk" 2>&1 | grep -oE "Success|Install command complete|Failure \[[^\]]*\]|INSTALL_[A-Z_]+[^\]]*" | head -1 | cut -c1-230)"; }
gone() { for app in "$@"; do adb uninstall "$P.$app" >/dev/null 2>&1; done; }
ALL="platform leaky companion opencompanion squatter stranger remind health healthbare healthseed where"
logs() { adb logcat -d -s CONN:I | sed 's/^.* I CONN *: //'; }
# Waits until a log line matches $1, at most $2 seconds.
until_log() { for _ in $(seq 1 $(( ${2:-15} * 2 ))); do logs | grep -q "$1" && return 0; sleep 0.5; done; return 1; }
listen() { node listen.mjs > build/listen.log & LISTENER=$!; sleep 1; }
# Lines that reached the listener since the last call.
SEEN=0
arrived() { local all; all=$(wc -l < build/listen.log); tail -n +$((SEEN + 1)) build/listen.log; SEEN=$all; }
# Taps the middle of the first thing on screen whose text or description matches $1.
tap_text() { adb shell uiautomator dump /sdcard/conn-ui.xml >/dev/null 2>&1; adb shell cat /sdcard/conn-ui.xml > build/ui.xml
  local b; b=$(perl -pe 's/>/>\n/g' build/ui.xml | grep -iE "(text|content-desc)=\"$1\"" | head -1 | sed -E 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/')
  [ -z "$b" ] && { echo "  (nothing on screen matches \"$1\")"; return 1; }
  set -- $b; TX=$(( ($1 + $3) / 2 )); TY=$(( ($2 + $4) / 2 )); adb shell input tap $TX $TY; }
# The color of one point of the screen, as "r g b".
pixel() { adb exec-out screencap > build/screen.raw; python3 -c "
import struct,sys
d=open('build/screen.raw','rb').read(); w,h=struct.unpack('<II',d[:8]); o=len(d)-w*h*4+4*($2*w+$1); print(*d[o:o+3])"; }
grant_health() { for kind in STEPS SLEEP HEART_RATE; do adb shell pm grant "$P.$1" android.permission.health.$2_$kind 2>&1 | head -1; done; }
# Made-up health values and a made-up position, so that the platform stand-in holds something worth stealing.
seed() { put healthseed; grant_health healthseed WRITE; adb logcat -c
  adb shell am start -S -W -n $P.healthseed/$P.HealthActivity --es act seed >/dev/null; until_log "RESULT seed" 10; logs | grep RESULT; }
unseed() { adb logcat -c; adb shell am start -S -W -n $P.healthseed/$P.HealthActivity --es act clear >/dev/null; until_log "cleared HeartRate" 10; logs | grep RESULT; gone healthseed; }
# A made-up position in the middle of a large city. The emulator's console takes longitude first.
PLACE="13.40500 52.52000"
# Installs without granting anything, as a person's phone would.
put_plain() { printf 'install %-14s %s\n' "$1" "$(adb install "build/$1.apk" 2>&1 | grep -oE "Success|Failure \[[^]]*\]" | head -1)"; }
