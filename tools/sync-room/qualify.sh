#!/bin/bash
set -euo pipefail
tool=$(cd "$(dirname "$0")" && pwd)
serial="${1:?serial of isolated test AVD}"
result="${2:?private report directory}"
mode=${3:-suite}
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5091
[[ $(ip -o link show | wc -l) = 1 && $(ip -o link show | awk '{print $2}') = lo: ]]
adb=("${ANDROID_HOME:?}/platform-tools/adb" -s "$serial")
guest() { "${adb[@]}" "$@"; }
api=$(guest shell getprop ro.build.version.sdk)
name=$(guest emu avd name | tr -d '\r' | head -n1)
[[ "$serial" =~ ^emulator-[0-9]+$ ]]
[[ "$name" = "OpenMetronomeRoomApi${api}Port${serial#emulator-}" ||
   "$name" = "OpenMetronomeSyncDevApi${api}Port${serial#emulator-}" ]]
[[ $(guest shell getprop ro.kernel.qemu) = 1 && $(guest shell getprop sys.boot_completed) = 1 ]]
mkdir -p "$result"
pkg=org.openmetronome.sync.isolated
runner="$pkg.test/androidx.test.runner.AndroidJUnitRunner"
run_test() {
    local filename="$1"
    shift
    guest shell am instrument -w -r "$@" "$runner" > "$result/$filename.log"
    grep -q '^OK (' "$result/$filename.log"
}
case "$mode" in
 suite)
    guest install -r "$tool/build/outputs/apk/debug/IsolatedPresetReplication-debug.apk"
    guest install -r "$tool/build/outputs/apk/androidTest/debug/IsolatedPresetReplication-debug-androidTest.apk"
    run_test suite -e class "$pkg.ReplicaRoomTest,$pkg.ReferenceVectorTest"
    ;;
 measure)
    for count in 25 100 250; do
        run_test "measure-$count" -e presets "$count" -e revisions 5 -e class "$pkg.ReplicaRoomTest#measurementPoint"
    done
    ;;
 restart)
    for cut in validated before after; do
        fixture="api${api}-$(date +%s)-${cut}"
        guest shell am instrument -w -r -e cut "$cut" -e fixture "$fixture" \
            -e class "$pkg.RestartRoomTest#prepare" "$runner" > "$result/kill-$cut.log" &
        launch=$!
        observed=""
        for _ in {1..50}; do
            observed=$(guest shell run-as "$pkg" cat "cache/room-cut-$fixture/ready" 2>/dev/null || true)
            [[ "$observed" = "$cut" ]] && break
            sleep .2
        done
        [[ "$observed" = "$cut" ]]
        guest shell am force-stop "$pkg"
        wait "$launch" || true
        printf '%s\n' "$observed" > "$result/marker-$cut.txt"
        run_test "recover-$cut" -e cut "$cut" -e fixture "$fixture" -e class "$pkg.RestartRoomTest#recover"
    done
    ;;
 full)
    scratch="${4:?verified mounted tmpfs inside the cache of the isolated application}"
    run_test enospc -e scratch "$scratch" -e class "$pkg.FullFilesystemTest"
    ;;
 *) exit 2 ;;
esac
