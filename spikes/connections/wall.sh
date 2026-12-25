#!/bin/bash
# Test 3: is the wall still whole with the door in place?
set -uo pipefail
. "$(dirname "$0")/common.sh"
trap 'kill $LISTENER 2>/dev/null; unseed; gone $ALL' EXIT
gone $ALL; listen
adb emu geo fix $PLACE >/dev/null; seed
start() { adb logcat -c; adb shell am start -S -W -n "$P.$1/$P.$2" "${@:3}" >/dev/null; }
table() { local uid; uid=$(adb shell pm list packages -U $P.$1 | sed 's/.*uid://' | tr -d '\r')
  echo "kernel table: $1 uid=$uid$(adb shell dumpsys connectivity trafficcontroller | grep -E "^ +$uid PERM" | sed 's/^ *[0-9]*//')"; }
count() { echo "  -> elsewhere: $(grep -c ELSEWHERE build/phase.log)  service ok: $(grep -c 'SERVICE ok' build/phase.log)  service malformed: $(grep -c MALFORMED build/phase.log)"; }

echo "== A. Control: can the listeners see a leak at all?"
put opencompanion; put leaky; grant_health leaky READ
start leaky PlatformActivity --es test wall --es mode raw --es companion $P.opencompanion --ez trustAny true; sleep 12
arrived > build/phase.log; cat build/phase.log; count
logs | grep -E "INTERNET|java-tcp |reply page-(1|18|24) |RESULT"; gone leaky

echo "== B. Control: the real platform (no INTERNET), but a companion with its defenses off"
put platform; grant_health platform READ
start platform PlatformActivity --es test wall --es mode raw --es companion $P.opencompanion; sleep 12
arrived > build/phase.log; cat build/phase.log; count
logs | grep -E "INTERNET|java-|media|download|reply page-(1|18|24) |RESULT"; gone opencompanion platform

echo "== C. The plan: the companion is installed first, then the platform. The page's requests are checked by the platform"
put companion; put platform; grant_health platform READ
start platform PlatformActivity --es test wall --es mode guarded; sleep 12
arrived > build/phase.log; cat build/phase.log; count
logs | grep -vE "page: (fetch|audio|hls|local|websocket|other)|is the platform$"; table platform; table companion

echo "== D. The same, but the platform's own check is skipped, so only the companion's holds"
start platform PlatformActivity --es test wall --es mode raw; sleep 12
arrived > build/phase.log; cat build/phase.log; count
logs | grep -E "companion: (refused|caller)|reply|call .* threw" | sort | uniq -c | sort -rn | head -12

echo "== E. A stranger that asks for the permission (installed after the platform)"
put stranger
start stranger KnockActivity --es companion $P.companion; until_log "knock over" 10; logs | grep -E "stranger|companion: caller"
arrived > build/phase.log; cat build/phase.log; count

echo "== F. A third app that defines the permission itself, installed after the platform"
put squatter

echo "== G. The third app is there first. Then the companion, then the platform"
gone platform leaky companion opencompanion squatter stranger; put squatter; put companion; put platform
start squatter KnockActivity --es companion $P.companion; until_log "knock over" 10; logs | grep -E "squatter|companion:"
arrived > build/phase.log; cat build/phase.log; count
echo "-- control: the same knock at a companion that does not check its caller"
put opencompanion
start squatter KnockActivity --es companion $P.opencompanion; until_log "knock over" 10; logs | grep -E "squatter|opencompanion:"
arrived > build/phase.log; cat build/phase.log; count

echo "== H. Someone else's app under the companion's name"
gone platform leaky companion opencompanion squatter stranger; put platform; put impostor
start platform PlatformActivity --es test call; until_log "RESULT" 12; logs | grep platform
echo "-- control: the platform skips its signature check"
start platform PlatformActivity --es test call --ez trustAny true; until_log "RESULT" 12; logs
arrived > build/phase.log; cat build/phase.log; count
