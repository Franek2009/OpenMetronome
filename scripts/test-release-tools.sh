#!/usr/bin/env bash
set -euo pipefail
release_tests_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
cd -- "$release_tests_root"
for release_test_script in scripts/*.sh scripts/upgrade-host/*.sh; do bash -n "$release_test_script"; done
source scripts/release-info.sh
[[ "$release_tag" == "v$release_version" && "$release_code" -gt 0 ]]
[[ "$release_apk_name" == "OpenMetronome-$release_version.apk" ]]
[[ "$release_variant" == prodRelease && "$release_package" == org.openmetronome ]]
release_test_dir="$(mktemp -d "${TMPDIR:-/tmp}/openmetronome-release-test.XXXXXXXX")"
# Existing directories must be refused before any key is generated or modified.
if OM_SIGNING_DIR="$release_test_dir" bash scripts/prepare-release-key.sh > "$release_test_dir/refusal.log" 2>&1; then
    echo 'FAIL: key overwrite was allowed' >&2; exit 1
fi
grep -q 'Refusing to overwrite' "$release_test_dir/refusal.log"
[[ ! -e "$release_test_dir/openmetronome.p12" ]]
if (unset ANDROID_HOME; bash scripts/package-release.sh) > "$release_test_dir/no-sdk.log" 2>&1; then
    echo 'FAIL: packaging without SDK succeeded' >&2; exit 1
fi
if ANDROID_SERIAL=physical-device bash scripts/smoke-release.sh > "$release_test_dir/physical.log" 2>&1; then
    echo 'FAIL: release smoke accepted a physical device' >&2; exit 1
fi
grep -q 'Refusing a physical device' "$release_test_dir/physical.log"
if ANDROID_SERIAL=physical-device bash scripts/quiet-emulator.sh > "$release_test_dir/quiet-physical.log" 2>&1; then
    echo 'FAIL: quiet emulator suite accepted a physical device' >&2; exit 1
fi
grep -q 'Refusing a physical device' "$release_test_dir/quiet-physical.log"
if ANDROID_SERIAL=physical-device bash scripts/verify-upgrade.sh > "$release_test_dir/upgrade-physical.log" 2>&1; then
    echo 'FAIL: upgrade validation accepted a physical device' >&2; exit 1
fi
grep -q 'Refusing a physical device' "$release_test_dir/upgrade-physical.log"
# Prove either debuggable APK is rejected before signing or installation.
mkdir -p "$release_test_dir/bin" "$release_test_dir/sdk/build-tools/36.0.0"
cat > "$release_test_dir/bin/adb" <<'STUB'
#!/usr/bin/env bash
[[ "$*" == *'shell pm path org.openmetronome' ]]
STUB
cat > "$release_test_dir/sdk/build-tools/36.0.0/aapt" <<'STUB'
#!/usr/bin/env bash
if [[ "$3" == old.apk ]]; then
    echo "package: name='org.openmetronome' versionCode='15' versionName='0.13.0-beta.3'"
else
    echo "package: name='org.openmetronome' versionCode='$STUB_RELEASE_CODE' versionName='$STUB_RELEASE_VERSION'"
fi
if [[ "$3" == "$STUB_DEBUG_APK" ]]; then echo 'application-debuggable'; fi
exit 0
STUB
chmod +x "$release_test_dir/bin/adb" "$release_test_dir/sdk/build-tools/36.0.0/aapt"
for release_debug_apk in old.apk new.apk; do
    if PATH="$release_test_dir/bin:$PATH" ANDROID_HOME="$release_test_dir/sdk" ANDROID_SERIAL=emulator-5554 \
        STUB_RELEASE_CODE="$release_code" STUB_RELEASE_VERSION="$release_version" STUB_DEBUG_APK="$release_debug_apk" \
        bash scripts/verify-upgrade.sh old.apk new.apk > "$release_test_dir/debug-$release_debug_apk.log" 2>&1; then
        echo 'FAIL: upgrade validation accepted a debuggable APK' >&2; exit 1
    fi
    grep -q 'requires non-debuggable release APKs' "$release_test_dir/debug-$release_debug_apk.log"
done
echo 'Release tools: syntax, metadata, key overwrite, missing-SDK, physical-device and debuggable-upgrade guards PASS.'
# Wrong flavor/package, debug status and wrong certificate are refused even when
# the input is named like a production APK. No real signing material is used.
cat > "$release_test_dir/sdk/build-tools/36.0.0/aapt" <<'STUB'
#!/usr/bin/env bash
printf "package: name='%s' versionCode='%s' versionName='%s' platformBuildVersionName='x'\n" "$STUB_PACKAGE" "$STUB_RELEASE_CODE" "$STUB_RELEASE_VERSION"
[[ "${STUB_DEBUGGABLE:-false}" != true ]] || echo application-debuggable
exit 0
STUB
cat > "$release_test_dir/sdk/build-tools/36.0.0/apksigner" <<'STUB'
#!/usr/bin/env bash
printf 'Signer #1 certificate DN: CN=Packaging Test\nSigner #1 certificate SHA-256 digest: %s\n' "${STUB_CERT:-different-certificate}"
STUB
chmod +x "$release_test_dir/sdk/build-tools/36.0.0/"{aapt,apksigner}
for release_rejected_package in org.openmetronome.dev org.openmetronome.dev.debug org.openmetronome.debug; do
    if ANDROID_HOME="$release_test_dir/sdk" STUB_PACKAGE="$release_rejected_package" \
        STUB_RELEASE_CODE="$release_code" STUB_RELEASE_VERSION="$release_version" \
        bash scripts/package-release.sh app-prod-release.apk > "$release_test_dir/reject-$release_rejected_package.log" 2>&1; then
        echo 'FAIL: packaging accepted a non-production variant' >&2; exit 1
    fi
    grep -q 'Refusing a non-production package' "$release_test_dir/reject-$release_rejected_package.log"
done
if ANDROID_HOME="$release_test_dir/sdk" STUB_PACKAGE=org.openmetronome \
    STUB_RELEASE_CODE="$release_code" STUB_RELEASE_VERSION="$release_version" STUB_DEBUGGABLE=true \
    bash scripts/package-release.sh app-prod-release.apk > "$release_test_dir/package-debug.log" 2>&1; then
    echo 'FAIL: packaging accepted a debuggable production package' >&2; exit 1
fi
grep -q 'Refusing a debuggable APK' "$release_test_dir/package-debug.log"
if ANDROID_HOME="$release_test_dir/sdk" STUB_PACKAGE=org.openmetronome \
    STUB_RELEASE_CODE="$release_code" STUB_RELEASE_VERSION="$release_version" OM_CERT_SHA256=expected-certificate \
    bash scripts/package-release.sh app-prod-release.apk > "$release_test_dir/package-certificate.log" 2>&1; then
    echo 'FAIL: packaging accepted a wrong signing certificate' >&2; exit 1
fi
grep -q 'Signing certificate mismatch' "$release_test_dir/package-certificate.log"
if ANDROID_SERIAL=physical-device bash scripts/verify-variant-isolation.sh > "$release_test_dir/isolation-physical.log" 2>&1; then
    echo 'FAIL: variant isolation accepted a physical device' >&2; exit 1
fi
grep -q 'Refusing a physical device' "$release_test_dir/isolation-physical.log"
echo 'Production packaging: wrong flavor, renamed DEV, debug, signing certificate and isolation device guards PASS.'

# DEV must be explicitly selected, use its own package/version and its own cert.
if ANDROID_HOME="$release_test_dir/sdk" STUB_PACKAGE=org.openmetronome \
    STUB_RELEASE_CODE="$release_code" STUB_RELEASE_VERSION="$release_version" \
    bash scripts/package-release.sh --dev app-dev-release.apk > "$release_test_dir/dev-wrong-package.log" 2>&1; then
    echo 'FAIL: DEV publisher accepted production' >&2; exit 1
fi
grep -q 'Refusing a non-DEV package' "$release_test_dir/dev-wrong-package.log"
if ANDROID_HOME="$release_test_dir/sdk" STUB_PACKAGE=org.openmetronome.dev \
    STUB_RELEASE_CODE="$release_code" STUB_RELEASE_VERSION="$release_dev_version" \
    STUB_CERT=production-certificate OM_CERT_SHA256=production-certificate OM_DEV_CERT_SHA256=dev-certificate \
    bash scripts/package-release.sh --dev app-dev-release.apk > "$release_test_dir/dev-wrong-certificate.log" 2>&1; then
    echo 'FAIL: DEV publisher fell back to production certificate' >&2; exit 1
fi
grep -q 'Signing certificate mismatch' "$release_test_dir/dev-wrong-certificate.log"
echo 'DEV packaging: explicit selection, package and independent certificate guards PASS.'
