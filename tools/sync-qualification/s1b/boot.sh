#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
tooling=${S1_TOOLS_ROOT:?Point S1_TOOLS_ROOT at the directory containing android-sdk and jdk-21}
export JAVA_HOME="$tooling/jdk-21" ANDROID_HOME="$tooling/android-sdk" ANDROID_AVD_HOME="$R/avd" ANDROID_USER_HOME="$R/android" ANDROID_ADB_SERVER_PORT=5087
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
test "$(ip -o link show | wc -l)" = 1
ip link set lo up
mkdir -p "$R/results" "$R/avd" "$R/android"
echo "$$" > "$R/namespace.pid"
ip -br addr > "$R/results/namespace.txt"
env -u ADB_SERVER_SOCKET "$ANDROID_HOME/platform-tools/adb" -P 5087 start-server
export ADB_SERVER_SOCKET=tcp:127.0.0.1:5087
for pair in "$@"; do
 IFS=: read -r api port arch target image <<< "$pair"
 (
 name="OpenMetronomeS1bApi${api}Port$port"
 if [[ ! -f "$ANDROID_AVD_HOME/$name.ini" ]]; then
  printf 'no\n' | "$ANDROID_HOME/cmdline-tools/latest/bin/avdmanager" create avd -n "$name" -k "system-images;$image;$target;$arch" -d pixel
 fi
 exec "$ANDROID_HOME/emulator/emulator" -avd "$name" -port "$port" -accel on -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect -cores 2 -memory 2048
 ) > "$R/results/emulator-$port.log" 2>&1 &
done
wait
