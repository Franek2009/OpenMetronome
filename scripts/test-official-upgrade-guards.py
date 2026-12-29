#!/usr/bin/env python3
"""Pre-install gates of the real upgrade script; fake SDK/adb, never a device."""
import hashlib
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parent.parent
CERT = "563cd960efc3fc5b483ceae4b96e66728af9e2bb0c52d6162fe37cded72ac4a2"


class WidgetKeyboardTest(unittest.TestCase):
    def test_only_dismiss_a_visible_keyboard_before_saving_shortcuts(self):
        # Oreo can retain an initialized input view after the keyboard has closed.
        script = r"""
set -euo pipefail
source scripts/upgrade-host/check.sh
upgrade_adb=(fake_device)
upgrade_report=$PWD
release_package=org.openmetronome
fake_device() {
    case "$*" in
        "shell am start "*) ;;
        "shell dumpsys input_method")
            echo "mInputShown=$shown mIsInputViewShown=$visible" ;;
        "shell input keyevent KEYCODE_BACK") echo back; shown=false ;;
        *) exit 20 ;;
    esac
}
bash() { [[ "$1" == scripts/upgrade-host/install.sh ]]; }
probe() { :; }
choose() { :; }
await_ui() { :; }
tap_node() { echo "$1"; }
seed_widgets
"""
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "scripts").symlink_to(ROOT / "scripts", target_is_directory=True)
            (root / "widgets-bind.txt").write_text(
                "INSTRUMENTATION_RESULT: Statistics=1\nINSTRUMENTATION_RESULT: ActivityTemplate=2\n"
                "INSTRUMENTATION_RESULT: ActivityShortcuts=3\n")
            for shown in ("true", "false"):
                for visible in ("true", "false"):
                    result = subprocess.run(["bash", "-c", script], cwd=root,
                                            env={"PATH": os.defpath, "shown": shown, "visible": visible},
                                            check=True, capture_output=True, text=True)
                    save = 'text="Zapisz"'
                    dismiss = ["back"] if shown == visible == "true" else []
                    self.assertEqual([save, *dismiss, save, save], result.stdout.splitlines())


class OfficialUpgradeGuardsTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory(prefix="official-upgrade-guards-")
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        for folder in ("scripts", "app", "bin", "sdk/build-tools/36.0.0"):
            (self.root / folder).mkdir(parents=True)
        for name in ("release-info.sh", "verify-upgrade.sh"):
            shutil.copyfile(ROOT / "scripts" / name, self.root / "scripts" / name)
        self.metadata(20)
        for name in ("old.apk", "new.apk"):
            (self.root / name).write_bytes(name.encode())
        self.stub("bin/adb", '''#!/usr/bin/env bash
if [[ "$*" == *'shell pm path'* ]]; then exit 0; fi
if [[ "$*" == *'install old.apk' ]]; then touch "$INSTALL_MARKER"; exit 73; fi
echo 'Unexpected adb command' >&2; exit 99
''')
        self.stub("sdk/build-tools/36.0.0/aapt", '''#!/usr/bin/env bash
if [[ "$3" == old.apk ]]; then code="$OLD_CODE"; version="$OLD_VERSION"; else code="$NEW_CODE"; version="$NEW_VERSION"; fi
printf "package: name='%s' versionCode='%s' versionName='%s'\n" "$PACKAGE" "$code" "$version"
[[ "${DEBUG_APK:-}" != "$3" ]] || echo application-debuggable
exit 0
''')
        self.stub("sdk/build-tools/36.0.0/apksigner", '''#!/usr/bin/env bash
[[ "$1" == verify ]] || { echo 'Signing forbidden' >&2; exit 99; }
cert="$CERTIFICATE"
[[ "${@: -1}" != new.apk ]] || cert="${NEW_CERTIFICATE:-$CERTIFICATE}"
printf 'Signer #1 certificate SHA-256 digest: %s\n' "$cert"
[[ "${SECOND_SIGNER:-}" != "${@: -1}" ]] || echo 'Signer #2 certificate SHA-256 digest: other'
''')
        self.env = os.environ | {
            "PATH": str(self.root / "bin") + ":" + os.environ["PATH"],
            "ANDROID_HOME": str(self.root / "sdk"), "ANDROID_SERIAL": "emulator-5554",
            "OLD_CODE": "19", "OLD_VERSION": "1.1.0-beta.1", "NEW_CODE": "20", "NEW_VERSION": "1.1.0",
            "PACKAGE": "org.openmetronome", "CERTIFICATE": CERT,
            "INSTALL_MARKER": str(self.root / "installed"),
            "OFFICIAL_BASELINE_SHA256": hashlib.sha256(b"old.apk").hexdigest(),
            "OFFICIAL_CANDIDATE_SHA256": hashlib.sha256(b"new.apk").hexdigest(),
        }

    def stub(self, name, content):
        path = self.root / name
        path.write_text(content)
        path.chmod(0o755)

    def metadata(self, code, version="1.1.0"):
        (self.root / "app/build.gradle.kts").write_text(f'versionName = "{version}"\nversionCode = {code}\n')

    def run_gate(self, mode="--official-beta", **env):
        (self.root / "installed").unlink(missing_ok=True)
        result = subprocess.run(["bash", "scripts/verify-upgrade.sh", mode, "old.apk", "new.apk"],
                                cwd=self.root, env=self.env | env, capture_output=True, text=True)
        return result, (self.root / "installed").exists()

    def test_both_official_baselines_pass_all_gates_without_signing(self):
        for mode, version, code in (("--official", "1.0.0", "18"),
                                    ("--official-beta", "1.1.0-beta.1", "19")):
            with self.subTest(mode=mode):
                result, installed = self.run_gate(mode, OLD_VERSION=version, OLD_CODE=code)
                self.assertEqual(73, result.returncode, result.stderr)
                self.assertTrue(installed)

    def test_wrong_baseline_package_hash_certificate_or_debug_refused_before_install(self):
        for change in ({"OLD_CODE": "18"}, {"OLD_VERSION": "1.0.0"},
                       {"PACKAGE": "org.openmetronome.dev"}, {"CERTIFICATE": "wrong"},
                       {"OFFICIAL_BASELINE_SHA256": "wrong"}, {"OFFICIAL_CANDIDATE_SHA256": "wrong"},
                       {"DEBUG_APK": "old.apk"}, {"DEBUG_APK": "new.apk"}):
            with self.subTest(change=change):
                result, installed = self.run_gate(**change)
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)

    def test_official_130_to_140_rc(self):
        self.metadata(26, "1.4.0-rc.1")
        valid = {"OLD_CODE": "25", "OLD_VERSION": "1.3.0", "NEW_CODE": "26", "NEW_VERSION": "1.4.0-rc.1"}
        result, installed = self.run_gate("--official-1.3.0", **valid)
        self.assertEqual(73, result.returncode, result.stderr)
        self.assertTrue(installed)
        for change in ({"OLD_CODE": "24"}, {"OLD_VERSION": "1.3.0-rc.2"},
                       {"NEW_CERTIFICATE": "wrong"}, {"OFFICIAL_BASELINE_SHA256": "wrong"},
                       {"OFFICIAL_CANDIDATE_SHA256": "wrong"}):
            with self.subTest(change=change):
                result, installed = self.run_gate("--official-1.3.0", **(valid | change))
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)

    def test_stable_140_requires_original_signatures_and_correct_baselines(self):
        self.metadata(27, "1.4.0")
        for version, code in (("1.3.0", "25"), ("1.4.0-rc.1", "26")):
            mode = "--official-" + version
            valid = dict(OLD_CODE=code, OLD_VERSION=version, NEW_CODE="27", NEW_VERSION="1.4.0")
            result, installed = self.run_gate(mode, **valid)
            self.assertEqual(73, result.returncode, result.stderr)
            self.assertTrue(installed)
            for change in ({"OLD_CODE": "24"}, {"OLD_VERSION": "1.3.0-rc.2"}, {"NEW_CODE": "26"},
                           {"SECOND_SIGNER": "new.apk"}, {"SECOND_SIGNER": "old.apk"},
                           {"NEW_CERTIFICATE": "wrong"}, {"OFFICIAL_BASELINE_SHA256": "wrong"},
                           {"OFFICIAL_CANDIDATE_SHA256": "wrong"}):
                result, installed = self.run_gate(mode, **(valid | change))
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)

    def test_stable_150_requires_the_original_140_and_a_newer_signed_build(self):
        self.metadata(28, "1.5.0")
        valid = dict(OLD_CODE="27", OLD_VERSION="1.4.0", NEW_CODE="28", NEW_VERSION="1.5.0")
        result, installed = self.run_gate("--official-1.4.0", **valid)
        self.assertEqual(73, result.returncode, result.stderr)
        self.assertTrue(installed)
        for change in ({"OLD_CODE": "26"}, {"OLD_VERSION": "1.4.0-rc.1"}, {"OLD_VERSION": "1x4x0"},
                       {"NEW_CODE": "27"}, {"NEW_VERSION": "1.5.0-rc.1"}, {"NEW_VERSION": "1x5x0"},
                       {"PACKAGE": "orgXopenmetronome"}, {"ANDROID_SERIAL": "physical"},
                       {"SECOND_SIGNER": "new.apk"}, {"SECOND_SIGNER": "old.apk"},
                       {"CERTIFICATE": "wrong"}, {"NEW_CERTIFICATE": "wrong"},
                       {"DEBUG_APK": "old.apk"}, {"DEBUG_APK": "new.apk"},
                       {"OFFICIAL_BASELINE_SHA256": "wrong"}, {"OFFICIAL_CANDIDATE_SHA256": "wrong"}):
            with self.subTest(change=change):
                result, installed = self.run_gate("--official-1.4.0", **(valid | change))
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)
        for code in (26, 27):
            self.metadata(code, "1.5.0")
            result, installed = self.run_gate("--official-1.4.0", **(valid | {"NEW_CODE": str(code)}))
            self.assertNotEqual(0, result.returncode)
            self.assertFalse(installed)

    def test_stable_151_refuses_invalid_apks_before_install(self):
        self.metadata(29, "1.5.1")
        valid = dict(OLD_CODE="28", OLD_VERSION="1.5.0", NEW_CODE="29", NEW_VERSION="1.5.1")
        for change in ({"OLD_CODE": "27"}, {"OLD_VERSION": "1.4.0"}, {"OLD_VERSION": "1.5.0-rc.1"},
                       {"NEW_CODE": "28"}, {"NEW_VERSION": "1.5.0"}, {"NEW_VERSION": "1x5x1"},
                       {"PACKAGE": "org.openmetronome.dev"}, {"ANDROID_SERIAL": "physical"},
                       {"SECOND_SIGNER": "new.apk"}, {"SECOND_SIGNER": "old.apk"},
                       {"CERTIFICATE": "wrong"}, {"NEW_CERTIFICATE": "wrong"},
                       {"DEBUG_APK": "old.apk"}, {"DEBUG_APK": "new.apk"},
                       {"OFFICIAL_BASELINE_SHA256": "wrong"}, {"OFFICIAL_CANDIDATE_SHA256": "wrong"}):
            with self.subTest(change=change):
                result, installed = self.run_gate("--official-1.5.0", **(valid | change))
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)
        for code in (27, 28):
            self.metadata(code, "1.5.1")
            result, installed = self.run_gate("--official-1.5.0", **(valid | {"NEW_CODE": str(code)}))
            self.assertNotEqual(0, result.returncode)
            self.assertFalse(installed)

    def test_140_exercises_appearance_and_widgets_across_in_place_install(self):
        self.check_in_place_upgrade(27, "1.4.0", 28, "1.5.0")

    def test_150_exercises_appearance_and_widgets_across_in_place_install(self):
        self.check_in_place_upgrade(28, "1.5.0", 29, "1.5.1")

    def check_in_place_upgrade(self, old_code, old_version, new_code, new_version):
        self.metadata(new_code, new_version)
        (self.root / "scripts/upgrade-host").mkdir()
        (self.root / "scripts/upgrade-host/check.sh").write_text("""
seed_appearance() { echo seed-appearance >> trace; }
seed_widgets() { echo seed-widgets >> trace; }
check_appearance() { echo check-appearance >> trace; }
check_widgets() { echo "widgets-$1" >> trace; if [[ "$1" == after ]]; then exit 74; fi; }
""")
        self.stub("bin/adb", r"""#!/usr/bin/env bash
shift 2
case "$*" in
    "install old.apk"|"install -r new.apk") echo "$*" >> trace ;;
    "push app/src/test/resources/backups/v3-upgrade.ombak "*)
        echo v3 >> trace; basename "$3" > filename ;;
    "shell wm size") echo "Physical size: 1080x2160" ;;
    "exec-out cat "*)
        for label in Dziennik 'Przywróć kopię' "$(cat filename)" Przywróć 'Kopia została przywrócona:' Metronom Start; do
            echo "text=\"$label\" bounds=\"[0,0][1,1]\""
        done
        echo 'package="com.android.documentsui" content-desc="91 BPM"' ;;
    "shell pm path "*|"shell wm "*|"shell mkdir "*|"shell ls "*|"shell am "*|"shell rm "*|"shell uiautomator "*|"shell input tap "*) ;;
    *) exit 99 ;;
esac
""")
        self.stub("bin/sleep", "#!/bin/sh\nexit 99\n")
        result, _ = self.run_gate("--official-" + old_version, OLD_CODE=str(old_code),
                                  OLD_VERSION=old_version, NEW_CODE=str(new_code), NEW_VERSION=new_version)
        self.assertEqual(74, result.returncode, result.stderr)
        self.assertEqual(["install old.apk", "v3", "seed-appearance", "seed-widgets", "widgets-before",
                          "install -r new.apk", "check-appearance", "widgets-after"],
                         (self.root / "trace").read_text().splitlines())

    def test_official_120_baseline_enforces_all_guards(self):
        self.metadata(22, "1.2.1")
        valid = {"OLD_CODE": "21", "OLD_VERSION": "1.2.0", "NEW_CODE": "22", "NEW_VERSION": "1.2.1"}
        result, installed = self.run_gate("--official-1.2", **valid)
        self.assertEqual(73, result.returncode, result.stderr)
        self.assertTrue(installed)
        for change in ({"OLD_CODE": "20"}, {"OLD_VERSION": "1.1.0"}, {"NEW_CODE": "21"},
                       {"CERTIFICATE": "wrong"}, {"NEW_CERTIFICATE": "wrong"},
                       {"SECOND_SIGNER": "old.apk"}, {"SECOND_SIGNER": "new.apk"},
                       {"OFFICIAL_BASELINE_SHA256": "wrong"},
                       {"OFFICIAL_CANDIDATE_SHA256": "wrong"}, {"DEBUG_APK": "old.apk"},
                       {"DEBUG_APK": "new.apk"}, {"PACKAGE": "org.openmetronome.dev"},
                       {"ANDROID_SERIAL": "phone"}):
            with self.subTest(change=change):
                result, installed = self.run_gate("--official-1.2", **(valid | change))
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)
        self.metadata(21, "1.2.1")
        result, installed = self.run_gate("--official-1.2", **(valid | {"NEW_CODE": "21"}))
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(installed)

    def test_same_version_code_is_not_an_upgrade(self):
        self.metadata(19)
        result, installed = self.run_gate(NEW_CODE="19")
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(installed)

    def test_official_121_to_release_candidate_requires_original_artifacts_and_higher_code(self):
        self.metadata(23, "1.3.0-rc.1")
        valid = {"OLD_CODE": "22", "OLD_VERSION": "1.2.1", "NEW_CODE": "23", "NEW_VERSION": "1.3.0-rc.1"}
        result, installed = self.run_gate("--official-1.2.1", **valid)
        self.assertEqual(73, result.returncode, result.stderr)
        self.assertTrue(installed)
        for change in ({"OLD_CODE": "21", "OLD_VERSION": "1.2.0"},
                       {"NEW_CERTIFICATE": "wrong"}, {"OFFICIAL_BASELINE_SHA256": "wrong"},
                       {"OFFICIAL_CANDIDATE_SHA256": "wrong"}):
            with self.subTest(change=change):
                result, installed = self.run_gate("--official-1.2.1", **(valid | change))
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)
        self.metadata(22, "1.3.0-rc.1")
        result, installed = self.run_gate("--official-1.2.1", **(valid | {"NEW_CODE": "22"}))
        self.assertNotEqual(0, result.returncode)
        self.assertFalse(installed)

    def test_baseline_is_explicit_and_hash_checked_before_resigning(self):
        self.metadata(26, "1.4.0-rc.1")
        (self.root / "app/build").mkdir()
        self.stub("bin/sha256sum", '''#!/usr/bin/env bash
echo "${BASELINE_HASH}  $1"
''')
        self.stub("bin/keytool", '''#!/usr/bin/env bash
touch "$KEY_MARKER"
exit 73
''')
        for version, code, digest in (
            ("1.2.1", "22", "c95aa7caa4b1cfca586b8a5fd7a1f0a6f4d28e01657b8f1d9113a0f1a39f6e72"),
            ("1.3.0", "25", "1cdb530ac7a41f4482db8a67fc7e796862d7ca03f8c43aff7723b19de2a5e94d"),
        ):
            with self.subTest(version=version):
                marker = self.root / "key-created"
                valid = {"OLD_CODE": code, "OLD_VERSION": version, "NEW_CODE": "26", "NEW_VERSION": "1.4.0-rc.1",
                         "BASELINE_HASH": digest, "KEY_MARKER": str(marker)}
                result, installed = self.run_gate(f"--test-{version}", **valid)
                self.assertEqual(73, result.returncode, result.stderr)
                self.assertFalse(installed)
                self.assertTrue(marker.exists())
                marker.unlink()
                result, installed = self.run_gate(f"--test-{version}", **(valid | {"BASELINE_HASH": "wrong"}))
                self.assertNotEqual(0, result.returncode)
                self.assertFalse(installed)
                self.assertFalse(marker.exists())


if __name__ == "__main__":
    unittest.main()
