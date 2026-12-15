#!/usr/bin/env bash
# Run only inside the private, loopback-only emulator namespace on fresh synthetic AVDs.
set -euo pipefail
[[ $(ip -o link show | awk '{print $2}') == lo: && -z $(ip route show default) ]]
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5089
pkg=org.openmetronome.dev.sync.debug
out=${1:?private results directory}
mkdir -p "$out"
shift
device() { local port=$1; shift; adb -s "emulator-$port" "$@"; }
for port in 5680 5682; do
    api=35
    [[ $port == 5680 ]] || api=36
    [[ $(device "$port" emu avd name | head -1 | tr -d '\r') == "OpenMetronomeS1LabApi${api}Port$port" ]]
    device "$port" shell ip -4 -o a show dev wlan0 | grep -F "10.0.2.$((api-19))/24"
    device "$port" install -r app/build/outputs/apk/syncDev/debug/app-syncDev-debug.apk
    device "$port" install -r app/build/outputs/apk/androidTest/syncDev/debug/app-syncDev-debug-androidTest.apk
    device "$port" shell input keyevent KEYCODE_WAKEUP
    device "$port" shell wm dismiss-keyguard
    boot=$(device "$port" shell settings get global boot_count | tr -d '\r')
    [[ $boot =~ ^[0-9]+$ ]]
    device "$port" shell "run-as $pkg sh -c 'mkdir -p no_backup && echo $boot > no_backup/lab-boot && (test -p no_backup/input-pipe || mkfifo no_backup/input-pipe) && chmod 600 no_backup/input-pipe'"
done
device 5682 shell pm grant "$pkg" android.permission.NEARBY_WIFI_DEVICES
for port in 5680 5682; do
    device "$port" shell am instrument -w -e class s1a.ChannelBindingTest -e allowAudio false -e allowHaptics false \
      "$pkg.test/org.openmetronome.OpenMetronomeTestRunner" > "$out/route-$port.txt"
    grep -F "OK (1 test)" "$out/route-$port.txt"
done
run() {
    local log="$out/$2-$1.txt"
    timeout 90 adb -s "emulator-$1" shell am instrument -w -e class s1a.ScreenExchangeTest -e screenAction "$2" \
      -e allowAudio false -e allowHaptics false "$pkg.test/org.openmetronome.OpenMetronomeTestRunner" > "$log"
    grep -F 'OK (1 test)' "$log"
}
for mode in "$@"; do
    echo "$mode"
    if [[ $mode == revoked ]]; then
        run 5682 revoked
        continue
    fi
    if [[ $mode == camera ]]; then
        for port in 5680 5682; do device "$port" shell pm grant "$pkg" android.permission.CAMERA; done
    fi
    if [[ $mode == offline ]]; then
        # The lab guard and both AVD names were checked before the first ADB mutation.
        since=$(device 5682 shell date "+%m-%d\ %H:%M:%S.000" | tr -d "\r")
        (
            timeout 65 adb -s emulator-5682 logcat -T "$since" -m 1 -e network_cut_ready -s ScreenFlow:I > "$out/cut.txt" || true
            grep -q network_cut_ready "$out/cut.txt" && device 5682 shell svc wifi disable
        ) & cutter=$!
    fi
    run 5680 "$mode" & left=$!
    run 5682 "$mode" & right=$!
    if [[ $mode == qr || $mode == number ]]; then
        timeout 40 adb -s emulator-5680 exec-out run-as "$pkg" cat no_backup/input-pipe |
          timeout 40 adb -s emulator-5682 shell -T "run-as $pkg sh -c 'cat > no_backup/input-pipe'"
    fi
    result=0
    wait "$left" || result=1
    wait "$right" || result=1
    if [[ $mode == offline ]]; then
        wait "$cutter" || result=1
        device 5682 shell ip -4 -o a show dev wlan0 > "$out/offline.txt"
        [[ ! -s "$out/offline.txt" ]] || result=1
        device 5682 shell svc wifi enable
        device 5682 shell cmd wifi connect-network AndroidWifi open
    fi
    [[ $result == 0 ]]
    if [[ $mode == reconcile || $mode == conflict || $mode == resolve || $mode == tomb ]]; then
        for port in 5680 5682; do
            device "$port" exec-out run-as "$pkg" cat "cache/$mode.png" > "$out/$mode-$port.png"
        done
    fi
done
