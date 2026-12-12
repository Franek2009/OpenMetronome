#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
A="${S1_TOOLS_ROOT:?Set S1_TOOLS_ROOT}/android-sdk/platform-tools/adb"
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5087
[[ $(ip -o link show | wc -l) = 1 ]]
serial=emulator-5636
name=$("$A" -s "$serial" emu avd name | tr -d '\r' | head -n1)
[[ "$name" = OpenMetronomeS1bApi35Port5636 ]]
g() { "$A" -s "$serial" shell "$@"; }
pkg=org.openmetronome.s1blifecycle
d="$R/results/lifecycle-api35"
mkdir -p "$d"
"$A" -s "$serial" install --no-incremental -r "$R/lifecycle.apk"
probe() { g toybox nc -z -w 1 ::1 43524 >/dev/null 2>&1; }
expect() {
 local state="$1" stage="$2"
 for i in {1..15}; do
  if probe; then actual=open; else actual=closed; fi
  if [[ "$state" = "$actual" ]]; then printf '%s PASS %s\n' "$stage" "$actual"; return 0; fi
  sleep .2
 done
 printf '%s FAIL expected=%s actual=%s\n' "$stage" "$state" "$actual"
 return 1
}
start() { g am start -W -n "$pkg/life.Window" --ez enable "$1"; }
finish() {
 "$A" -s "$serial" logcat -d -s S1bWindow:I > "$d/close-reasons.log"
 g am force-stop "$pkg"
 g input keyevent KEYCODE_WAKEUP
 g wm dismiss-keyguard
 g svc wifi enable
}
trap finish EXIT
g input keyevent KEYCODE_WAKEUP
g wm dismiss-keyguard
start true > "$d/start.log"
expect open foreground
g input keyevent KEYCODE_HOME
expect closed background
start true >> "$d/start.log"
expect open foreground_again
g input keyevent KEYCODE_SLEEP
g dumpsys power | sed -n '/mWakefulness=/p' > "$d/power.txt"
expect closed screen_off
g input keyevent KEYCODE_WAKEUP
g wm dismiss-keyguard
start true >> "$d/start.log"
expect open foreground_after_screen
start false >> "$d/start.log"
expect closed disabled
start true >> "$d/start.log"
expect open enabled_again
g svc wifi disable
expect closed wifi_lost
