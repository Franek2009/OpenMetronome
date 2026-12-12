#!/bin/bash
set -euo pipefail
R=$(cd "$(dirname "$0")" && pwd)
export S1_APK_PASSWORD="${S1_APK_PASSWORD:?Set a local password for the disposable qualification APK key}"
tooling=${S1_TOOLS_ROOT:?Point S1_TOOLS_ROOT at the directory containing android-sdk and jdk-21}
export JAVA_HOME="$tooling/jdk-21" PATH="$tooling/jdk-21/bin:$PATH"
bt="$tooling/android-sdk/build-tools/36.0.0"
platform="$tooling/android-sdk/platforms/android-37.0/android.jar"
jarfile="$R/deps/bcprov-jdk18on-1.87.jar"
mkdir -p "$R"/{android-classes,d8,r8,baseline-classes,baseline-d8,baseline-r8}
javac --release 8 -cp "$jarfile:$platform" -d "$R/android-classes" "$R"/src/s1a/{Probe,Vectors,Runner}.java
jar cf "$R/probe.jar" -C "$R/android-classes" .
"$bt/d8" --min-api 26 --lib "$platform" --output "$R/d8" "$R/probe.jar" "$jarfile"
printf '%s\n' '-keep public class s1a.Runner { *; }' > "$R/keep.pro"
java -cp "$bt/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 --lib "$platform" --pg-conf "$R/keep.pro" --output "$R/r8" "$R/probe.jar" "$jarfile"
mkdir -p "$R/baseline-source"
cat > "$R/baseline-source/Runner.java" <<'JAVA'
package s1a;
public final class Runner extends android.app.Instrumentation {
 public void onCreate(android.os.Bundle args) { super.onCreate(args); start(); }
 public void onStart() { finish(-1,new android.os.Bundle()); }
}
JAVA
javac --release 8 -cp "$platform" -d "$R/baseline-classes" "$R/baseline-source/Runner.java"
jar cf "$R/baseline.jar" -C "$R/baseline-classes" .
"$bt/d8" --min-api 26 --lib "$platform" --output "$R/baseline-d8" "$R/baseline.jar"
java -cp "$bt/lib/d8.jar" com.android.tools.r8.R8 --release --min-api 26 --lib "$platform" --pg-conf "$R/keep.pro" --output "$R/baseline-r8" "$R/baseline.jar"
ks="$R/local-test.p12"
if [[ ! -f "$ks" ]]; then keytool -genkeypair -storetype PKCS12 -keystore "$ks" -storepass:env S1_APK_PASSWORD -keypass:env S1_APK_PASSWORD -alias probe -keyalg RSA -keysize 2048 -validity 365 -dname CN=S1aSyntheticProbe; fi
for variant in d8 r8 baseline-d8 baseline-r8; do
 "$bt/aapt2" link -I "$platform" --manifest "$R/AndroidManifest.xml" -o "$R/$variant-unsigned.apk"
 python3 - "$R" "$variant" <<'PYZIP'
from pathlib import Path
from zipfile import ZipFile, ZIP_DEFLATED
import sys
root, name=Path(sys.argv[1]),sys.argv[2]
with ZipFile(root/(name+"-unsigned.apk"),"a",compression=ZIP_DEFLATED,compresslevel=9) as ap:
 for dex in sorted((root/name).glob("classes*.dex")):
  ap.write(dex,dex.name)
PYZIP
 "$bt/zipalign" -f 4 "$R/$variant-unsigned.apk" "$R/$variant-aligned.apk"
 "$bt/apksigner" sign --ks "$ks" --ks-pass env:S1_APK_PASSWORD --out "$R/$variant.apk" "$R/$variant-aligned.apk"
 "$bt/apksigner" verify "$R/$variant.apk"
done
wc -c "$R"/{d8,r8,baseline-d8,baseline-r8}.apk
