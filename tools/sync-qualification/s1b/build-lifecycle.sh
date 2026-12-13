#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
export S1_APK_PASSWORD="${S1_APK_PASSWORD:?Set a local password for the disposable qualification APK key}"
tooling=${S1_TOOLS_ROOT:?Point S1_TOOLS_ROOT at the directory containing android-sdk and jdk-21}
export JAVA_HOME="$tooling/jdk-21" PATH="$tooling/jdk-21/bin:$PATH"
bt="$tooling/android-sdk/build-tools/36.0.0"
platform="$tooling/android-sdk/platforms/android-37.0/android.jar"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
mkdir "$work/classes" "$work/dex"
javac --release 8 -cp "$platform" -d "$work/classes" "$R/src/life/Window.java"
jar cf "$work/classes.jar" -C "$work/classes" .
"$bt/d8" --min-api 26 --lib "$platform" --output "$work/dex" "$work/classes.jar"
"$bt/aapt2" link -I "$platform" --manifest "$R/LifecycleManifest.xml" -o "$work/unsigned.apk"
python3 - "$work" <<'PY'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
r=Path(sys.argv[1])
with ZipFile(r/'unsigned.apk','a',ZIP_DEFLATED) as z:
 z.write(r/'dex'/'classes.dex','classes.dex')
PY
"$bt/zipalign" -f 4 "$work/unsigned.apk" "$work/aligned.apk"
"$bt/apksigner" sign --ks "$R/local-test.p12" --ks-pass env:S1_APK_PASSWORD --out "$R/lifecycle.apk" "$work/aligned.apk"
