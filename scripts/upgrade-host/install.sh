#!/usr/bin/env bash
# Called only by verify-upgrade.sh after its empty-emulator and APK checks.
set -euo pipefail
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]]
tools="$ANDROID_HOME/build-tools/36.0.0"
platform="$ANDROID_HOME/platforms/android-37.0/android.jar"
src="$(dirname -- "$0")"
dir="$(mktemp -d app/build/upgrade-host.XXXXXXXX)"
trap 'rm -f -- "$dir/test.p12"' EXIT
mkdir "$dir/classes"
javac --release 11 -classpath "$platform" -d "$dir/classes" "$src/Probe.java"
"$tools/d8" --min-api 26 --lib "$platform" --output "$dir" "$dir"/classes/org/openmetronome/upgradehost/*.class
"$tools/aapt2" link -I "$platform" --manifest "$src/AndroidManifest.xml" -o "$dir/host.apk"
(cd "$dir" && jar uf host.apk classes.dex)
export HOST_TEST_PASSWORD="$(openssl rand -hex 24)"
keytool -genkeypair -keystore "$dir/test.p12" -storetype PKCS12 -storepass:env HOST_TEST_PASSWORD \
    -alias disposable -keyalg RSA -keysize 2048 -validity 2 -dname 'CN=Disposable emulator host' >/dev/null 2>&1
"$tools/apksigner" sign --ks "$dir/test.p12" --ks-pass env:HOST_TEST_PASSWORD "$dir/host.apk"
adb -s "$ANDROID_SERIAL" install "$dir/host.apk"
adb -s "$ANDROID_SERIAL" shell appwidget grantbind --package org.openmetronome.upgradehost --user 0
