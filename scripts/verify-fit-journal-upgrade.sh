#!/usr/bin/env bash
# This changes only debug packages on a disposable emulator.
set -euo pipefail
serial="${ANDROID_SERIAL:?Expected the disposable emulator serial}"
[[ "$serial" =~ ^emulator-[0-9]+$ ]] || { echo 'Refusing a physical device' >&2; exit 1; }
device=(adb -s "$serial")
[[ "$("${device[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
baseline="${1:?Expected baseline directory}"
candidate="${2:?Expected Room 7 debug APK}"
schema="${3:-5}"
case "$schema" in
    5) versions=(1 2) ;;
    6) versions=(3) ;;
    *) exit 2 ;;
esac
report=app/build/reports/fit-journal-upgrade/room"$schema"
mkdir -p "$report"
package=org.openmetronome.debug
runner="$package.test/org.openmetronome.OpenMetronomeTestRunner"
test=org.openmetronome.data.RestoreCrashTest
run_method() {
    local method="$1"
    "${device[@]}" shell am instrument -w -r -e allowAudio false -e allowHaptics false \
        -e journalUpgradeBase "$schema" -e class "$test#$method" "$runner" | tee "$report/$method.log"
    awk -f scripts/instrumentation-summary.awk "$report/$method.log"
}
# Quiet verification leaves the current debug build installed. Reinstall the
# older debug fixtures for seeding, then exercise the upgrade without -d.
"${device[@]}" install -r -d "$baseline/room$schema.apk"
"${device[@]}" install -r -d "$baseline/room$schema-test.apk"
run_method seedRoom5UpdateFixtures
"${device[@]}" install -r "$candidate"
run_method recoverAfterRoom7ApkUpdate
"${device[@]}" exec-out run-as "$package" cat cache/fit-b2-journal-results.txt > "$report/results.txt"
for version in "${versions[@]}"; do
    for committed in false true; do
        grep -F "journal v$version committed=$committed PASS" "$report/results.txt"
    done
done
