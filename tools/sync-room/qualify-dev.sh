#!/bin/bash
set -euo pipefail

repo=$(cd "$(dirname "$0")/../.." && pwd)
serial="${1:?serial of isolated test AVD}"
result="${2:?private report directory}"
mode=${3:-matrix}
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5091
[[ $(ip -o link show | wc -l) = 1 && $(ip -o link show | awk '{print $2}') = lo: ]]
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
adb=("${ANDROID_HOME:?}/platform-tools/adb" -s "$serial")
guest() { "${adb[@]}" "$@"; }
api=$(guest shell getprop ro.build.version.sdk)
name=$(guest emu avd name | tr -d '\r' | head -n1)
[[ "$name" = "OpenMetronomeSyncDevApi${api}Port${serial#emulator-}" ]]
[[ $(guest shell getprop ro.kernel.qemu) = 1 && $(guest shell getprop sys.boot_completed) = 1 ]]
mkdir -p "$result"
pkg=org.openmetronome.dev.sync.debug
runner="$pkg.test/org.openmetronome.OpenMetronomeTestRunner"
guest install -r "$repo/app/build/outputs/apk/syncDev/debug/app-syncDev-debug.apk"
guest install -r "$repo/app/build/outputs/apk/androidTest/syncDev/debug/app-syncDev-debug-androidTest.apk"
guest shell appwidget grantbind --package "$pkg" --user 0
guest shell input keyevent KEYCODE_WAKEUP
guest shell wm dismiss-keyguard
guest shell svc power stayon true
run() {
    local logfile=$1
    shift
    guest shell am instrument -w -r -e allowAudio false -e allowHaptics false "$@" "$runner" > "$logfile"
    grep -q '^OK (' "$logfile"
}
if [[ "$mode" = ui ]]; then
    run "$result/ui.log" -e class org.openmetronome.sync.experiment.SyncExperimentUiTest
    exit
fi
if [[ "$mode" = widgets ]]; then
    run "$result/widgets.log" -e class org.openmetronome.widget.WidgetSystemHostTest
    exit
fi
if [[ "$mode" = matrix ]]; then read -r -a sizes <<< "25 100 250"; else sizes=("$mode"); fi
read -r -a sync_modes <<< "${SYNC_TEST_MODES:-false true}"
for count in "${sizes[@]}"; do
    [[ "$count" = 25 || "$count" = 100 || "$count" = 250 ]]
    for enabled in "${sync_modes[@]}"; do
        [[ "$enabled" == false || "$enabled" == true ]]
        base="$result/$count-sync-$enabled"
        guest shell am force-stop "$pkg"
        guest shell run-as "$pkg" rm -f cache/sync-contention.json
        outcome=0
        run "$base.log" -e presets "$count" -e sync "$enabled" \
            -e class org.openmetronome.sync.experiment.SyncContentionTest || outcome=$?
        guest exec-out run-as "$pkg" cat cache/sync-contention.json > "$base.json" || outcome=1
        guest logcat -d -t 400 -s AndroidRuntime ActivityManager OpenMetronomeAudio |
            awk '/org\.openmetronome\.dev\.sync\.debug|OpenMetronomeAudio/' > "$base.logcat"
        (( outcome == 0 )) || exit "$outcome"
    done
done
