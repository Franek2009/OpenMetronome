#!/usr/bin/env bash
# This changes only debug packages on a disposable emulator.
set -euo pipefail
serial="${ANDROID_SERIAL:?Expected the disposable emulator serial}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || { echo 'Refusing a physical device' >&2; exit 1; }
device=(adb -s "$serial")
[[ "$("${device[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
baseline="${1:?Expected baseline directory}"
candidate="${2:?Expected Room 6 debug APK}"
report=app/build/reports/fit-journal-upgrade
mkdir -p "$report"
package=org.openmetronome.debug
runner="$package.test/org.openmetronome.OpenMetronomeTestRunner"
test=org.openmetronome.data.RestoreCrashTest
run_method() {
    local method="$1"
    "${device[@]}" shell am instrument -w -r -e allowAudio false -e allowHaptics false \
        -e class "$test#$method" "$runner" | tee "$report/$method.log"
    awk -f scripts/instrumentation-summary.awk "$report/$method.log"
}
"${device[@]}" install -r "$baseline/room5.apk"
"${device[@]}" install -r "$baseline/room5-test.apk"
run_method seedRoom5UpdateFixtures
"${device[@]}" install -r "$candidate"
run_method recoverAfterRoom6ApkUpdate
"${device[@]}" exec-out run-as "$package" cat cache/fit-b2-journal-results.txt > "$report/results.txt"
for version in 1 2; do
    for committed in false true; do
        grep -F "journal v$version committed=$committed PASS" "$report/results.txt"
    done
done
