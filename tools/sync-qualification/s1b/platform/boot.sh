#!/bin/bash
set -euo pipefail
R=${1:?Use a private state directory outside the checkout}
shift
tooling=${S1_TOOLS_ROOT:?Point to the SDK and JDK directory}
export JAVA_HOME="$tooling/jdk-21" ANDROID_HOME="$tooling/android-sdk"
export ANDROID_AVD_HOME="$R/avd" ANDROID_USER_HOME="$R/android" ANDROID_TMP="$R/netsim"
export ANDROID_ADB_SERVER_PORT=5089
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
mkdir -p "$ANDROID_AVD_HOME" "$ANDROID_USER_HOME" "$ANDROID_TMP" "$R/results"
[[ $(ip -o link show | wc -l) = 1 && $(ip -o link show | awk '{print $2}') = lo: ]]
ip link set lo up
ip -br addr > "$R/results/namespace.txt"
echo "$$" > "$R/namespace.pid"
env -u ADB_SERVER_SOCKET "$ANDROID_HOME/platform-tools/adb" -P 5089 start-server
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5089

for pair in "$@"; do
 IFS=: read -r api port arch image <<< "$pair"
 name="OpenMetronomeS1LabApi${api}Port$port"
 if [[ ! -f "$ANDROID_AVD_HOME/$name.ini" ]]; then
  printf 'no\n' | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n "$name" -k "system-images;$image;default;$arch" -d pixel
 fi
 "$ANDROID_HOME/emulator/emulator" -avd "$name" -port "$port" -accel on -no-window -no-audio -no-snapshot \
    -no-boot-anim -gpu swiftshader -feature -Vulkan -cores 2 -memory 2048 > "$R/results/emulator-$port.log" 2>&1 &
 # Start the shared Wi-Fi process before launching the next guest.
 ready=false
 for i in {1..60}; do
   if [[ $("$ANDROID_HOME/platform-tools/adb" -s "emulator-$port" shell getprop sys.boot_completed </dev/null 2>/dev/null || true) = 1 ]]; then ready=true; break; fi
   sleep 2
 done
 printf '%s boot_completed=%s\n' "$name" "$ready" >> "$R/results/boot-status.txt"
 [[ "$ready" = true ]]
done
wait
