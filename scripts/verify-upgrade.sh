#!/usr/bin/env bash
# Disposable emulator only. Default uses throwaway signed copies; --official/--official-dev never sign.
set -euo pipefail
source "$(dirname -- "${BASH_SOURCE[0]}")/release-info.sh"
cd -- "$release_script_root"
upgrade_serial="${ANDROID_SERIAL:?Set disposable emulator serial}"
[[ "$upgrade_serial" =~ ^emulator-[0-9]+$ ]] || { echo 'Refusing a physical device' >&2; exit 1; }
upgrade_official=false
upgrade_dev=false
upgrade_beta=false
upgrade_120=false
upgrade_121=false
upgrade_130=false
upgrade_rc140=false
upgrade_140=false
upgrade_150=false
upgrade_test_121=false
case "${1:-}" in
    --official) upgrade_official=true; shift ;;
    --official-beta) upgrade_official=true; upgrade_beta=true; shift ;;
    --official-1.2) upgrade_official=true; upgrade_120=true; shift ;;
    --official-1.2.1) upgrade_official=true; upgrade_121=true; shift ;;
    --official-1.3.0) upgrade_official=true; upgrade_130=true; shift ;;
    --official-1.4.0) upgrade_official=true; upgrade_140=true; shift ;;
    --official-1.5.0) upgrade_official=true; upgrade_150=true; shift ;;
    --official-1.4.0-rc.1) upgrade_official=true; upgrade_rc140=true; shift ;;
    --test-1.4.0-rc.1) upgrade_rc140=true; shift ;;
    --test-1.3.0) upgrade_130=true; shift ;;
    --test-1.2.1) upgrade_test_121=true; shift ;;
    --official-dev) upgrade_official=true; upgrade_dev=true; shift
        release_package="$release_dev_package"; release_version="$release_dev_version" ;;
esac
[[ $# == 2 ]] || { echo 'Usage: verify-upgrade.sh [--official|--official-beta|--official-1.2|--official-1.2.1|--official-1.3.0|--official-1.4.0|--official-1.5.0|--official-1.4.0-rc.1|--test-1.4.0-rc.1|--official-dev|--test-1.2.1|--test-1.3.0] old.apk new.apk' >&2; exit 2; }
: "${ANDROID_HOME:?Set ANDROID_HOME}"
upgrade_old="$1"
upgrade_new="$2"
upgrade_tools="$ANDROID_HOME/build-tools/36.0.0"
upgrade_adb=(adb -s "$upgrade_serial")
[[ -z "$("${upgrade_adb[@]}" shell pm path "$release_package" | tr -d '\r')" ]] || {
    echo 'Requires an emulator without OpenMetronome; no uninstall or data clearing is allowed.' >&2; exit 1;
}
upgrade_old_badging="$($upgrade_tools/aapt dump badging "$upgrade_old")"
upgrade_new_badging="$($upgrade_tools/aapt dump badging "$upgrade_new")"
upgrade_baseline_code=15
upgrade_baseline_version=0.13.0-beta.3
upgrade_expected_cert=563cd960efc3fc5b483ceae4b96e66728af9e2bb0c52d6162fe37cded72ac4a2
if [[ "$upgrade_test_121" == true ]]; then
    upgrade_baseline_code=22; upgrade_baseline_version=1.2.1
    [[ "$(sha256sum "$upgrade_old" | cut -d ' ' -f 1)" == c95aa7caa4b1cfca586b8a5fd7a1f0a6f4d28e01657b8f1d9113a0f1a39f6e72 ]]
fi
if [[ "$upgrade_official" == true ]]; then
    upgrade_baseline_code=18; upgrade_baseline_version=1.0.0
    if [[ "$upgrade_beta" == true ]]; then
        upgrade_baseline_code=19; upgrade_baseline_version=1.1.0-beta.1
    fi
    if [[ "$upgrade_120" == true ]]; then
        upgrade_baseline_code=21; upgrade_baseline_version=1.2.0
    fi
    if [[ "$upgrade_121" == true ]]; then
        upgrade_baseline_code=22; upgrade_baseline_version=1.2.1
    fi
    if [[ "$upgrade_dev" == true ]]; then
        upgrade_baseline_code="$release_code"; upgrade_baseline_version="$release_version"
        upgrade_expected_cert="${OM_DEV_CERT_SHA256:?Set the expected public DEV certificate}"
    fi
fi
if [[ "$upgrade_130" == true ]]; then
    upgrade_baseline_code=25; upgrade_baseline_version=1.3.0
    if [[ "$upgrade_official" == false ]]; then
        [[ "$(sha256sum "$upgrade_old" | cut -d ' ' -f 1)" == 1cdb530ac7a41f4482db8a67fc7e796862d7ca03f8c43aff7723b19de2a5e94d ]]
    fi
fi
if [[ "$upgrade_rc140" == true ]]; then
    upgrade_baseline_code=26; upgrade_baseline_version=1.4.0-rc.1
    if [[ "$upgrade_official" == false ]]; then
        [[ "$(sha256sum "$upgrade_old" | cut -d ' ' -f 1)" == 3d200645728a0016a763cfe74d0804ad100846de4ae5706b318afc6276a14a76 ]]
    fi
fi
if [[ "$upgrade_140" == true ]]; then
    upgrade_baseline_code=27; upgrade_baseline_version=1.4.0
fi
if [[ "$upgrade_150" == true ]]; then
    upgrade_baseline_code=28; upgrade_baseline_version=1.5.0
fi
upgrade_appearance=false
upgrade_full_data=false
if [[ "$upgrade_rc140" == true || "$upgrade_140" == true || "$upgrade_150" == true ]]; then upgrade_appearance=true; fi
if [[ "$upgrade_130" == true || "$upgrade_appearance" == true ]]; then upgrade_full_data=true; fi
[[ "$upgrade_old_badging" == "package: name='$release_package' versionCode='$upgrade_baseline_code' versionName='$upgrade_baseline_version'"* ]]
[[ "$upgrade_new_badging" == "package: name='$release_package' versionCode='$release_code' versionName='$release_version'"* ]]
if [[ "$upgrade_dev" == true || "$upgrade_test_121" == true ]]; then
    [[ "$release_code" -ge "$upgrade_baseline_code" ]]
else
    [[ "$release_code" -gt "$upgrade_baseline_code" ]]
fi
if grep -q 'application-debuggable' <<< "$upgrade_old_badging" ||
    grep -q 'application-debuggable' <<< "$upgrade_new_badging"; then
    echo 'Upgrade validation requires non-debuggable release APKs.' >&2; exit 1
fi
upgrade_old_cert="$($upgrade_tools/apksigner verify --print-certs "$upgrade_old")"
[[ "$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<< "$upgrade_old_cert")" == "$upgrade_expected_cert" ]]
if grep -q '^Signer #2 certificate' <<< "$upgrade_old_cert"; then
    echo 'Baseline APK has multiple signers.' >&2; exit 1
fi
if [[ "$upgrade_official" == true ]]; then
    upgrade_new_cert="$($upgrade_tools/apksigner verify --verbose --print-certs "$upgrade_new")"
    [[ "$(sed -n 's/^Signer #1 certificate SHA-256 digest: //p' <<< "$upgrade_new_cert")" == "$upgrade_expected_cert" ]]
    if grep -q '^Signer #2 certificate' <<< "$upgrade_new_cert"; then
        echo 'Candidate APK has multiple signers.' >&2; exit 1
    fi
    [[ "$(sha256sum "$upgrade_old" | cut -d ' ' -f 1)" == "${OFFICIAL_BASELINE_SHA256:?Set verified baseline APK hash}" ]]
    [[ "$(sha256sum "$upgrade_new" | cut -d ' ' -f 1)" == "${OFFICIAL_CANDIDATE_SHA256:?Set verified candidate APK hash}" ]]
fi
upgrade_report="${UPGRADE_REPORT_DIR:-app/build/reports/upgrade-validation}"
upgrade_apk_dir="app/build/upgrade-fixtures/$upgrade_serial"
mkdir -p -- "$upgrade_report" "$upgrade_apk_dir"
if [[ "$upgrade_official" == false ]]; then
    upgrade_key_dir="$(mktemp -d "$release_script_root/app/build/upgrade-key.XXXXXXXX")"
    trap 'rm -f -- "$upgrade_key_dir/key.p12"; rmdir -- "$upgrade_key_dir"' EXIT
    umask 077
    export OM_UPGRADE_TEST_PASSWORD="$(openssl rand -hex 24)"
    keytool -genkeypair -keystore "$upgrade_key_dir/key.p12" -storetype PKCS12 \
        -storepass:env OM_UPGRADE_TEST_PASSWORD -keypass:env OM_UPGRADE_TEST_PASSWORD \
        -alias upgrade-test -keyalg RSA -keysize 2048 -validity 2 \
        -dname 'CN=OpenMetronome Upgrade Test' >/dev/null 2>&1
    for upgrade_kind in old new; do
        if [[ "$upgrade_kind" == old ]]; then upgrade_input="$upgrade_old"; else upgrade_input="$upgrade_new"; fi
        "$upgrade_tools/apksigner" sign --ks "$upgrade_key_dir/key.p12" --ks-key-alias upgrade-test \
            --ks-pass env:OM_UPGRADE_TEST_PASSWORD --key-pass env:OM_UPGRADE_TEST_PASSWORD \
            --out "$upgrade_apk_dir/$upgrade_kind-test.apk" "$upgrade_input"
    done
    unset OM_UPGRADE_TEST_PASSWORD
    upgrade_old="$upgrade_apk_dir/old-test.apk"
    upgrade_new="$upgrade_apk_dir/new-test.apk"
fi
"${upgrade_adb[@]}" install "$upgrade_old"
fixture=app/src/test/resources/backups/v1-beta1.ombak
if [[ "$upgrade_full_data" == true ]]; then
    fixture=app/src/test/resources/backups/v3-upgrade.ombak
    source scripts/upgrade-host/check.sh
    "${upgrade_adb[@]}" shell wm size 1080x2160
    "${upgrade_adb[@]}" shell wm density 160
fi
sha256sum "$upgrade_old" "$upgrade_new" > "$upgrade_report/apks.sha256"
"${upgrade_adb[@]}" shell mkdir -p /sdcard/Download
upgrade_input_name="openmetronome-upgrade-$RANDOM.ombak"
"${upgrade_adb[@]}" push "$fixture" "/sdcard/Download/$upgrade_input_name"
# Never overwrite or pull an unrelated old export.
[[ -z "$("${upgrade_adb[@]}" shell 'ls /sdcard/Download/OpenMetronome-*.ombak 2>/dev/null' | tr -d '\r')" ]] || {
    echo 'Requires Downloads without a previous OpenMetronome export.' >&2; exit 1;
}
upgrade_size="$("${upgrade_adb[@]}" shell wm size | tr -d '\r' | tail -1 | sed -n 's/.*: \([0-9]*\)x\([0-9]*\)/\1 \2/p')"
read -r upgrade_width upgrade_height <<< "$upgrade_size"
[[ "$upgrade_width $upgrade_height" =~ ^[0-9]+\ [0-9]+$ ]]

dump_ui() {
    # Some platform versions report a transient null accessibility root while a window opens.
    # Never reuse an XML dump left by the preceding screen.
    "${upgrade_adb[@]}" shell rm -f /data/local/tmp/openmetronome-upgrade-ui.xml
    if ! "${upgrade_adb[@]}" shell uiautomator dump /data/local/tmp/openmetronome-upgrade-ui.xml >/dev/null; then return 1; fi
    "${upgrade_adb[@]}" exec-out cat /data/local/tmp/openmetronome-upgrade-ui.xml | sed 's/></>\n</g'
}
await_ui() {
    local expected="$1" scroll="${2:-false}" attempt
    for attempt in {1..12}; do
        if ! upgrade_ui="$(dump_ui)"; then sleep 1; continue; fi
        if grep -Fq "$expected" <<< "$upgrade_ui"; then return; fi
        if [[ "$scroll" == true ]]; then
            "${upgrade_adb[@]}" shell input swipe "$((upgrade_width/2))" "$((upgrade_height*65/100))" "$((upgrade_width/2))" "$((upgrade_height*30/100))" 350
        fi
        sleep 1
    done
    printf '%s\n' "$upgrade_ui" > "$upgrade_report/failed-ui.xml"
    echo "Missing upgrade UI: $expected" >&2; exit 1
}
tap_node() {
    local expression="$1" bounds left top right bottom match=1
    # The journal also has a Metronom scope chip above the navigation tab.
    if [[ "$expression" == 'text="Metronom"' && ( "$upgrade_appearance" == true || "$upgrade_dev" == true ) ]]; then match='$'; fi
    bounds="$(grep -F "$expression" <<< "$upgrade_ui" | sed -n "${match}p" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')"
    read -r left top right bottom <<< "$bounds"
    [[ "$left $top $right $bottom" =~ ^[0-9]+\ [0-9]+\ [0-9]+\ [0-9]+$ && "$right" -gt "$left" && "$bottom" -gt "$top" ]]
    "${upgrade_adb[@]}" shell input tap "$(((left+right)/2))" "$(((top+bottom)/2))"
}
open_downloads() {
    await_ui 'package="com.android.documentsui"'
    if grep -Fq "text=\"$upgrade_input_name\"" <<< "$upgrade_ui"; then return; fi
    if ! grep -Fq 'text="Downloads"' <<< "$upgrade_ui"; then
        tap_node 'content-desc="Show roots"'
        await_ui 'text="Downloads"'
    fi
    tap_node 'text="Downloads"'
}

"${upgrade_adb[@]}" shell am start -W -n "$release_package/org.openmetronome.MainActivity"
upgrade_old_tab='text="Statystyki"'
if [[ "$upgrade_dev" == true || "$upgrade_appearance" == true ]]; then upgrade_old_tab='text="Dziennik"'; fi
await_ui "$upgrade_old_tab"; tap_node "$upgrade_old_tab"
await_ui 'text="Przywróć kopię"' true; tap_node 'text="Przywróć kopię"'
open_downloads
await_ui "text=\"$upgrade_input_name\""; tap_node "text=\"$upgrade_input_name\""
await_ui 'text="Przywróć"'; tap_node 'text="Przywróć"'
await_ui 'Kopia została przywrócona:' true
await_ui 'text="Metronom"'; tap_node 'text="Metronom"'
await_ui 'content-desc="91 BPM"'
if [[ "$upgrade_appearance" == true ]]; then seed_appearance; fi
if [[ "$upgrade_full_data" == true ]]; then
    seed_widgets
    check_widgets before
fi
"${upgrade_adb[@]}" shell am force-stop "$release_package"
# The actual version upgrade; only -r, never uninstall or pm clear.
"${upgrade_adb[@]}" install -r "$upgrade_new"
"${upgrade_adb[@]}" shell am start -W -n "$release_package/org.openmetronome.MainActivity"
await_ui 'content-desc="91 BPM"'
await_ui 'text="Start"'
if [[ "$upgrade_appearance" == true ]]; then check_appearance; fi
if [[ "$upgrade_full_data" == true ]]; then check_widgets after; fi
await_ui 'text="Dziennik"'; tap_node 'text="Dziennik"'
await_ui 'text="Kopia zapasowa"' true; tap_node 'text="Kopia zapasowa"'
open_downloads
upgrade_save_node=''
for upgrade_save_attempt in {1..12}; do
    if ! upgrade_ui="$(dump_ui)"; then sleep 1; continue; fi
    for upgrade_label in Save SAVE Zapisz ZAPISZ; do
        if grep -Fq "text=\"$upgrade_label\"" <<< "$upgrade_ui"; then upgrade_save_node="text=\"$upgrade_label\""; break; fi
    done
    [[ -z "$upgrade_save_node" ]] || break
    sleep 1
done
[[ -n "$upgrade_save_node" ]]
tap_node "$upgrade_save_node"
await_ui 'Kopia zapasowa została zapisana.' true
upgrade_output="$("${upgrade_adb[@]}" shell 'ls /sdcard/Download/OpenMetronome-*.ombak' | tr -d '\r')"
[[ "$upgrade_output" != *$'\n'* && "$upgrade_output" == /sdcard/Download/OpenMetronome-*.ombak ]]
"${upgrade_adb[@]}" pull "$upgrade_output" "$upgrade_report/after-upgrade.ombak"
# A responsive final screen must not hide an earlier crash or startup ANR.
if [[ "$upgrade_full_data" == true ]]; then
    "${upgrade_adb[@]}" logcat -d -b events -s am_anr:I am_crash:I |
        awk -F, -v package="$release_package" '$3 == package' > "$upgrade_report/app-failures.txt"
    if [[ -s "$upgrade_report/app-failures.txt" ]]; then
        echo 'Crash or ANR during upgrade validation' >&2
        exit 1
    fi
fi
python3 scripts/compare-backup-fixtures.py "$fixture" "$upgrade_report/after-upgrade.ombak" | tee "$upgrade_report/summary.txt"
"${upgrade_adb[@]}" shell dumpsys package "$release_package" > "$upgrade_report/package.txt"
grep -q "versionName=$release_version" "$upgrade_report/package.txt"
grep -q "versionCode=$release_code " "$upgrade_report/package.txt"
"${upgrade_adb[@]}" shell am force-stop "$release_package"
if [[ "$upgrade_full_data" == true ]]; then
    echo "PASS: six widget IDs and displayed configurations retained." >> "$upgrade_report/summary.txt"
fi
if [[ "$upgrade_appearance" == true ]]; then
    echo "PASS: automatic mode, custom day palette and night selection retained." >> "$upgrade_report/summary.txt"
fi
if [[ "$upgrade_official" == true ]]; then
    printf '%s\n' "PASS: original signed $release_package $upgrade_baseline_version -> $release_version; no re-signing, no uninstall or data clearing." >> "$upgrade_report/summary.txt"
else
    printf '%s\n' 'Test used re-signed copies with an ephemeral key; no official signing key was accessed.' >> "$upgrade_report/summary.txt"
fi
