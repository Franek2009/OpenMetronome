#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
export S1_APK_PASSWORD="${S1_APK_PASSWORD:?Set a local password for the disposable qualification APK key}"
tooling=${S1_TOOLS_ROOT:?Point S1_TOOLS_ROOT at the directory containing android-sdk and jdk-21}
export JAVA_HOME="$tooling/jdk-21" PATH="$tooling/jdk-21/bin:$PATH"
bt="$tooling/android-sdk/build-tools/36.0.0"
platform="$tooling/android-sdk/platforms/android-37.0/android.jar"
bc="$R/deps/bcprov-jdk18on-1.87.jar"
mkdir -p "$R/classes" "$R/dex"
javac --release 8 -cp "$bc:$platform" -d "$R/classes" "$R"/src/s1a/*.java
jar cf "$R/probe.jar" -C "$R/classes" .
"$bt/d8" --min-api 26 --lib "$platform" --output "$R/dex" "$R/probe.jar" "$bc"
"$bt/aapt2" link -I "$platform" --manifest "$R/AndroidManifest.xml" -o "$R/unsigned.apk"
python3 - "$R" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
r=Path(sys.argv[1])
with ZipFile(r/'unsigned.apk','a',ZIP_DEFLATED) as z:
 for f in (r/'dex').glob('classes*.dex'): z.write(f,f.name)
PY
"$bt/zipalign" -f 4 "$R/unsigned.apk" "$R/aligned.apk"
if [[ ! -f "$R/local-test.p12" ]]; then
 keytool -genkeypair -storetype PKCS12 -keystore "$R/local-test.p12" -storepass:env S1_APK_PASSWORD -keypass:env S1_APK_PASSWORD -alias probe -keyalg RSA -keysize 2048 -validity 365 -dname CN=S1bSyntheticProbe
fi
"$bt/apksigner" sign --ks "$R/local-test.p12" --ks-pass env:S1_APK_PASSWORD --out "$R/probe.apk" "$R/aligned.apk"
