#!/bin/bash
# Test 8: do late answers reach the right page while 200 records calls are in the queue?
set -uo pipefail
. "$(dirname "$0")/common.sh"
trap 'gone platform' EXIT
gone platform; put platform
run() { echo "== $1"; adb logcat -c; adb shell am start -S -W -n $P.platform/$P.QueueActivity "${@:3}" >/dev/null; sleep "$2"; logs; }
run "The plan: answers come later, by id" 9 --es mode late
run "Control: connection calls wait in the queue like records calls" 16 --es mode inline
run "Control: 300 records calls at once" 5 --es mode overflow
run "The page asks for a plain reload" 4 --es mode reload-plain
run "The page reloads itself while an answer is on its way. The answer goes to the page object of its request" 10 --es mode reload --es via request
run "Control: the same, but the answer goes to whichever page object wrote last" 10 --es mode reload --es via latest
run "The platform reloads the page while an answer is on its way" 10 --es mode reload-platform --es via request
run "Control: the same, but the answer goes to whichever page object wrote last" 10 --es mode reload-platform --es via latest
run "The page is closed and another app's page opens while an answer is on its way" 9 --es mode swap --es via request
