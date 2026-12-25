#!/bin/bash
# Tests 1 and 2: does the companion answer through the door when it is not running?
# ./binding.sh           everything that needs no restart
# ./binding.sh restart   restarts the emulator, then asks as soon as it is up
set -uo pipefail
. "$(dirname "$0")/common.sh"
C=$P.companion
restore() { adb shell cmd netpolicy set restrict-background false; adb shell svc wifi enable; adb shell cmd connectivity airplane-mode disable >/dev/null; }
trap 'kill $LISTENER 2>/dev/null; restore; gone platform companion' EXIT
listen
condition() { echo "   companion before: stopped=$(adb shell dumpsys package $C | grep -m1 -o 'stopped=[a-z]*' | cut -d= -f2) running=$([ -n "$(adb shell pidof $C)" ] && echo yes || echo no)"; }
# Asks once from the platform's screen and prints how long it took.
ask() { echo "== $1"; condition; adb logcat -c; adb shell am start -S -W -n $P.platform/$P.PlatformActivity --es test call "${@:2}" >/dev/null
  until_log "RESULT" 14 || echo "   NO RESULT in 14 s"; logs | grep -E "RESULT|offline|slow|failed|refused|binds while" | sed 's/^/   /' | cut -c1-210
  arrived > build/phase.log
  echo "   companion during: $(adb shell dumpsys activity processes | grep -m1 "Proc #.*$C" | sed -E 's/^ *Proc #[0-9]+: *//; s/ t: .*//')  the service got $(grep -c 'SERVICE ok' build/phase.log) request(s)"; }
away() { sleep 1.5; adb shell input keyevent KEYCODE_HOME; }

if [ "${1:-}" = restart ]; then
  gone platform companion; put companion; put platform
  adb shell am start -W -n $C/$P.IdleActivity >/dev/null; sleep 1; adb shell input keyevent KEYCODE_HOME
  echo "restarting the emulator"; adb reboot; adb wait-for-device
  until [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 1; done
  echo "up after $(adb shell cat /proc/uptime | cut -d' ' -f1) s"
  ask "Just restarted, the companion not opened since"
  for n in 2 3 4; do grep -q "status=ok" <(logs) && break; sleep 5; adb shell am force-stop $C
    echo "   network for apps: $(adb shell dumpsys connectivity | grep -m1 -o 'Active default network: [0-9a-z]*')"
    ask "Again, $(adb shell cat /proc/uptime | cut -d' ' -f1) s after the restart"; done
  exit
fi

gone platform companion; put companion; put platform
ask "1a. Never opened (just installed)"
adb shell am start -W -n $C/$P.IdleActivity >/dev/null; sleep 1
adb shell input keyevent KEYCODE_APP_SWITCH; sleep 1.5; adb shell input swipe 540 1200 540 100 120; sleep 1.5; adb shell input keyevent KEYCODE_HOME; sleep 1
echo "   after the swipe: in the recent apps $(adb shell dumpsys activity recents | grep -c "$C") times"
ask "1b. Opened once, then swiped away from the recent apps"
adb shell am kill $C; adb shell am start -W -n $C/$P.IdleActivity >/dev/null; sleep 1; adb shell input keyevent KEYCODE_HOME; sleep 1; adb shell am kill $C; sleep 1
ask "1b2. Opened once, then its process ended by Android to free memory"
adb shell am force-stop $C
ask "1c. Force-stopped, as some phones do on a swipe"
ask "1d. Already running (for comparison)"

echo; echo "Data Saver on, and Wi-Fi off so that the phone is on a metered mobile connection"
adb shell cmd netpolicy set restrict-background true; adb shell svc wifi disable; sleep 6
echo "   network: $(adb shell dumpsys connectivity | grep -m1 -o 'Active default network: [0-9]*') metered=$(adb shell dumpsys connectivity | grep -c 'NOT_METERED' | sed 's/^0$/yes/')  $(adb shell cmd netpolicy get restrict-background)"
adb shell am force-stop $C
ask "2a. Data Saver, the platform's screen in front"
adb shell am force-stop $C
ask "2b. Control: Data Saver, and the person leaves before the request is made" --ei delay 6000 & A=$!; away; wait $A
adb shell cmd netpolicy set restrict-background false; adb shell svc wifi enable; sleep 6

echo; echo "Battery use of the companion restricted"
adb shell cmd appops set $C RUN_ANY_IN_BACKGROUND ignore; adb shell am set-standby-bucket $C restricted; adb shell am force-stop $C
echo "   $(adb shell cmd appops get $C RUN_ANY_IN_BACKGROUND | tr -d '\r')  bucket=$(adb shell am get-standby-bucket $C)"
ask "2c. Restricted battery, the platform's screen in front"
adb shell am force-stop $C
ask "2d. Restricted battery, and the person leaves before the request is made" --ei delay 6000 & A=$!; away; wait $A

echo; echo "Both at once"
adb shell cmd netpolicy set restrict-background true; adb shell svc wifi disable; sleep 6; adb shell am force-stop $C
ask "2e. Data Saver and restricted battery, the platform's screen in front"
adb shell cmd netpolicy set restrict-background false; adb shell svc wifi enable; sleep 5

echo; echo "No network at all"
adb shell cmd connectivity airplane-mode enable >/dev/null; sleep 4; adb shell am force-stop $C
ask "2f. Aeroplane mode"
adb shell cmd connectivity airplane-mode disable >/dev/null; sleep 6
kill $LISTENER; sleep 1; LISTENER=
ask "2g. The service is down (nothing listens)"
listen
