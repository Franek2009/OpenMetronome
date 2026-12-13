#!/bin/bash
set -euo pipefail
source_dir=$(cd "$(dirname "$0")" && pwd)
out=${1:?Use a private empty build directory outside the checkout}
tooling=${S1_TOOLS_ROOT:?Point to the SDK and JDK directory}
export JAVA_HOME="$tooling/jdk-21" PATH="$tooling/jdk-21/bin:$PATH"
bt="$tooling/android-sdk/build-tools/36.0.0"
platform="$tooling/android-sdk/platforms/android-37.0/android.jar"
mkdir -p "$out/classes" "$out/dex"
javac --release 8 -cp "$platform" -d "$out/classes" "$source_dir/src/LanProbe.java"
jar cf "$out/probe.jar" -C "$out/classes" .
"$bt/d8" --min-api 26 --lib "$platform" --output "$out/dex" "$out/probe.jar"
"$bt/aapt2" link -I "$platform" --manifest "$source_dir/AndroidManifest.xml" -o "$out/unsigned.apk"
python3 - "$out" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
out = Path(sys.argv[1])
with ZipFile(out/'unsigned.apk', 'a', ZIP_DEFLATED) as archive:
    for source in (out/'dex').glob('classes*.dex'):
        archive.write(source, source.name)
PY
"$bt/zipalign" -f 4 "$out/unsigned.apk" "$out/aligned.apk"
: "${S1_APK_PASSWORD:?Use a disposable local qualification-key password}"
if [[ ! -f "$out/local-key.p12" ]]; then
    keytool -genkeypair -storetype PKCS12 -keystore "$out/local-key.p12" -storepass:env S1_APK_PASSWORD \
        -keypass:env S1_APK_PASSWORD -alias probe -keyalg RSA -keysize 2048 -validity 30 -dname CN=S1bPlatformProbe
fi
"$bt/apksigner" sign --ks "$out/local-key.p12" --ks-pass env:S1_APK_PASSWORD --out "$out/platform.apk" "$out/aligned.apk"
