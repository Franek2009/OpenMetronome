#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
A="${S1_TOOLS_ROOT:?Set S1_TOOLS_ROOT}/android-sdk/platform-tools/adb"
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5087
[[ $(ip -o link show | wc -l) = 1 ]]
host=${1:-5632}
peer=${2:-5634}
label=${3:-nsd}
d="$R/results/$label"
mkdir -p "$d"
pkg=org.openmetronome.s1b
for p in "$host" "$peer"; do
 api=$("$A" -s emulator-$p shell getprop ro.build.version.sdk)
 name=$("$A" -s emulator-$p emu avd name | tr -d "\r" | head -n1)
 [[ "$name" = "OpenMetronomeS1bApi${api}Port$p" ]]
done
guest() {
 local serial="$1"
 shift
 "$A" -s "emulator-$serial" shell "$@"
}
test_pair() {
 local phase="$1" host_pid
 guest "$host" am instrument -w -r -e host yes -e name "s1b-$phase" "$pkg/s1a.NsdRunner" > "$d/$phase-host.log" &
 host_pid=$!
 guest "$peer" am instrument -w -r -e name "s1b-$phase" "$pkg/s1a.NsdRunner" > "$d/$phase-peer.log"
 wait "$host_pid"
}
if [[ $(guest "$peer" getprop ro.build.version.sdk) -ge 37 && ${4:-compare} != current ]]; then
 guest "$peer" pm revoke "$pkg" android.permission.ACCESS_LOCAL_NETWORK
 guest "$peer" dumpsys package "$pkg" | grep 'ACCESS_LOCAL_NETWORK:' > "$d/permission-denied.txt"
 test_pair denied
 guest "$peer" pm grant "$pkg" android.permission.ACCESS_LOCAL_NETWORK
 guest "$peer" dumpsys package "$pkg" | grep 'ACCESS_LOCAL_NETWORK:' > "$d/permission-granted.txt"
fi
test_pair granted
address=$(guest "$host" ip -4 -o address show dev wlan0 scope global | awk 'NR==1 {sub(/\/.*/,"",$4); print $4}')
if [[ -n "$address" ]]; then
 guest "$peer" ping -c1 -W2 "$address" > "$d/ipv4-ping.txt" 2>&1 || true
fi
address=$(guest "$host" ip -6 -o address show dev wlan0 scope global | awk 'NR==1 {sub(/\/.*/,"",$4); print $4}')
if [[ -n "$address" ]]; then
 printf '%s\n' "$address" > "$d/host-ipv6.txt"
 guest "$peer" ping6 -c1 -W2 "$address" > "$d/ipv6-ping.txt" 2>&1 || true
fi
