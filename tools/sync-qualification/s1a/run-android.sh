#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5085
case "$1" in
 26) serial=emulator-5620 ;;
 35) serial=emulator-5622 ;;
 *) exit 2 ;;
esac
adb=("${S1_TOOLS_ROOT:?Set S1_TOOLS_ROOT}/android-sdk/platform-tools/adb" -s "$serial")
test "$("${adb[@]}" emu avd name | head -1 | tr -d '\r')" = "OpenMetronomeS1aApi$1"
test "$("${adb[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$("${adb[@]}" shell getprop ro.build.version.sdk | tr -d '\r')" = "$1"
test "$("${adb[@]}" shell getprop sys.boot_completed | tr -d '\r')" = 1
for variant in "${2:-r8}"; do
 log="$R/results/api$1-$variant.log"
 "${adb[@]}" install -r "$R/$variant.apk" > "$log"
 "${adb[@]}" shell am instrument -w -r org.openmetronome.s1a/s1a.Runner >> "$log"
 grep -q 'correctness_checks=2172 PASS' "$log"
 grep -q 'INSTRUMENTATION_CODE: -1' "$log"
done
