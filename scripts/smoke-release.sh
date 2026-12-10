#!/usr/bin/env bash
# ONLY for a fresh disposable emulator. Never target a user's phone or tablet.
set -euo pipefail
source "$(dirname -- "${BASH_SOURCE[0]}")/release-info.sh"
release_smoke_serial="${ANDROID_SERIAL:?Set the disposable emulator serial explicitly}"
[[ "$release_smoke_serial" =~ ^emulator-[0-9]+$ ]] || { echo 'Refusing a physical device' >&2; exit 1; }
if [[ "${1:-}" == --dev ]]; then
    shift
    release_package="$release_dev_package"
    release_version="$release_dev_version"
    release_apk_name="$release_dev_apk_name"
fi
release_smoke_apk="${1:-release-assets/$release_apk_name}"
release_smoke_adb=(adb -s "$release_smoke_serial")
[[ -z "$("${release_smoke_adb[@]}" shell pm path "$release_package" | tr -d '\r')" ]] || {
    echo 'Requires a clean emulator without OpenMetronome' >&2; exit 1;
}
release_smoke_report="${2:-app/build/reports/release-smoke}"
mkdir -p -- "$release_smoke_report"
"${release_smoke_adb[@]}" install "$release_smoke_apk"
"${release_smoke_adb[@]}" shell am start -W -n "$release_package/org.openmetronome.MainActivity"

release_smoke_ui_path=/data/local/tmp/openmetronome-release-ui.xml
release_smoke_ui=""

dump_ui() {
    local xml
    # UI Automator can fail while an Activity is changing. Never read an older dump.
    "${release_smoke_adb[@]}" shell rm -f "$release_smoke_ui_path" || return 1
    "${release_smoke_adb[@]}" shell uiautomator dump "$release_smoke_ui_path" >&2 || return 1
    xml="$("${release_smoke_adb[@]}" exec-out cat "$release_smoke_ui_path")" || return 1
    [[ "$xml" == *'<hierarchy '* && "$xml" == *'</hierarchy>'* ]] || return 1
    sed 's/></>\n</g' <<< "$xml"
}

await_ui() {
    local expected="$1" scrolls_left="${2:-0}" scroll_direction="${3:-down}"
    local attempt current size width height from_y to_y
    for ((attempt=1; attempt<=10; attempt++)); do
        if current="$(dump_ui 2>> "$release_smoke_report/ui-automation.log")"; then
            release_smoke_ui="$current"
            if grep -Fq "$expected" <<< "$release_smoke_ui"; then return; fi
            if ((scrolls_left > 0)); then
                size="$("${release_smoke_adb[@]}" shell wm size | tail -n 1 | tr -d '\r')"
                if [[ "$size" =~ ([1-9][0-9]*)x([1-9][0-9]*)$ ]]; then
                    width="${BASH_REMATCH[1]}"
                    height="${BASH_REMATCH[2]}"
                    from_y=$((height*7/10))
                    to_y=$((height*3/10))
                    if [[ "$scroll_direction" == up ]]; then
                        from_y=$((height*3/10))
                        to_y=$((height*7/10))
                    fi
                    "${release_smoke_adb[@]}" shell input swipe "$((width/2))" "$from_y" "$((width/2))" "$to_y" 350
                    scrolls_left=$((scrolls_left-1))
                fi
            fi
        fi
        sleep 1
    done
    printf '%s\n' "$release_smoke_ui" > "$release_smoke_report/failed-ui.xml"
    "${release_smoke_adb[@]}" exec-out screencap -p > "$release_smoke_report/failed-screen.png" || true
    echo "Missing UI: $expected after $((attempt-1)) attempts. Last successful tree and screenshot: $release_smoke_report" >&2
    exit 1
}
tap_node() {
    local expression="$1" bounds left top right bottom
    bounds="$(grep -F "$expression" <<< "$release_smoke_ui" | head -1 | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')"
    read -r left top right bottom <<< "$bounds"
    [[ "$left $top $right $bottom" =~ ^[0-9]+\ [0-9]+\ [0-9]+\ [0-9]+$ ]]
    "${release_smoke_adb[@]}" shell input tap "$(((left+right)/2))" "$(((top+bottom)/2))"
}

await_ui 'content-desc="120 BPM"'
tap_node 'content-desc="120 BPM"'
await_ui 'text="Zastosuj"'
tap_node 'class="android.widget.EditText"'
"${release_smoke_adb[@]}" shell input keyevent KEYCODE_MOVE_END
for release_smoke_digit in 1 2 3; do "${release_smoke_adb[@]}" shell input keyevent KEYCODE_DEL; done
"${release_smoke_adb[@]}" shell input text 137
await_ui 'text="Zastosuj"'
tap_node 'text="Zastosuj"'
# With the keyboard open, API 26 can scroll the BPM readout out of the viewport.
await_ui 'content-desc="137 BPM"' 2 up
# Wait for the asynchronous settings write by navigating through UI, never Start.
tap_node 'text="Ustawienia"'
await_ui 'text="Dźwięk"' 5
tap_node 'text="Metronom"'
await_ui 'content-desc="137 BPM"'
"${release_smoke_adb[@]}" shell am force-stop "$release_package"
"${release_smoke_adb[@]}" install -r "$release_smoke_apk"
"${release_smoke_adb[@]}" shell am start -W -n "$release_package/org.openmetronome.MainActivity"
await_ui 'content-desc="137 BPM"'
await_ui 'text="Start"'
"${release_smoke_adb[@]}" shell dumpsys package "$release_package" > "$release_smoke_report/package.txt"
grep -q "versionName=$release_version" "$release_smoke_report/package.txt"
grep -q "versionCode=$release_code " "$release_smoke_report/package.txt"
"${release_smoke_adb[@]}" exec-out screencap -p > "$release_smoke_report/release.png"
printf '%s\n' "$release_smoke_ui" > "$release_smoke_report/final-ui.xml"
"${release_smoke_adb[@]}" shell am force-stop "$release_package"
echo 'PASS: release installed, BPM persisted across reinstall, no playback requested.'
