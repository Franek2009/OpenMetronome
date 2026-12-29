"""Offline IPA checks using only synthetic bundles and mocked Xcode tool output."""
import hashlib
from pathlib import Path
import plistlib
import runpy
import tempfile
import unittest
from unittest.mock import patch
import zipfile

package = runpy.run_path(str(Path(__file__).with_name("package-apple.py")))["package"]


class ApplePackaging(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        base = Path(temp.name)
        self.app = base / "OpenMetronome.app"
        self.output = base / "out"
        self.extension = self.app / "PlugIns" / "JournalWidgets.appex"
        self.extension.mkdir(parents=True)
        for folder in (self.app, self.extension):
            widget = folder == self.extension
            name = "JournalWidgets" if widget else "OpenMetronome"
            info = dict(CFBundleIdentifier="org.openmetronome.preview" + (".widgets" if widget else ""),
                        CFBundleVersion="1", CFBundleShortVersionString="1.5.0", CFBundleExecutable=name,
                        CFBundleSupportedPlatforms=["iPhoneOS"], DTPlatformName="iphoneos", UIDeviceFamily=[1, 2],
                        WidgetAppGroup="group.fixture")
            if widget:
                info["NSExtension"] = {"NSExtensionPointIdentifier": "com.apple.widgetkit-extension"}
            else:
                info["CFBundleURLTypes"] = [{"CFBundleURLSchemes": ["openmetronome"]}]
            (folder / "Info.plist").write_bytes(plistlib.dumps(info, fmt=plistlib.FMT_BINARY))
            (folder / name).write_bytes(b"fixture")
            (folder / name).chmod(0o755)
        tools = patch("subprocess.check_output")
        self.addCleanup(tools.stop)
        self.inspect = tools.start()
        self.inspect.side_effect = ["arm64\n", "   platform IOS\n"] * 2

    def test_device_archive_contains_only_payload_with_permissions_and_matching_hash(self):
        (self.app.parent / "unrelated.txt").write_bytes(b"not bundled")
        path = package(self.app, self.output)
        self.assertEqual(path.name, "OpenMetronome-1.5.0-ios-experimental-unsigned.ipa")
        self.assertEqual((self.output / "SHA256SUMS").read_text(),
                         f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.name}\n")
        with zipfile.ZipFile(path) as ipa:
            root = "Payload/OpenMetronome.app/"
            self.assertEqual(set(ipa.namelist()), {root + name for name in (
                "Info.plist", "OpenMetronome", "PlugIns/JournalWidgets.appex/Info.plist",
                "PlugIns/JournalWidgets.appex/JournalWidgets")})
            for name in ("OpenMetronome", "PlugIns/JournalWidgets.appex/JournalWidgets"):
                self.assertEqual(ipa.getinfo(root + name).external_attr >> 16 & 0o777, 0o755)
        self.assertEqual(self.inspect.call_count, 4)

    def test_arm64_simulator_or_wrong_architecture_in_either_binary_fails(self):
        for index in range(4):
            with self.subTest(index=index):
                values = ["arm64", "platform IOS"] * 2
                values[index] = "platform IOSSIMULATOR" if index % 2 else "x86_64"
                self.inspect.side_effect = values
                with self.assertRaises(ValueError):
                    package(self.app, self.output)
                self.assertFalse(self.output.exists())

    def test_simulator_metadata_or_missing_ipad_support_fails(self):
        path = self.app / "Info.plist"
        original = plistlib.loads(path.read_bytes())
        for field, value in (("CFBundleSupportedPlatforms", ["iPhoneSimulator"]),
                             ("DTPlatformName", "iphonesimulator"), ("UIDeviceFamily", [1])):
            with self.subTest(field=field):
                path.write_bytes(plistlib.dumps({**original, field: value}))
                with self.assertRaises(ValueError):
                    package(self.app, self.output)
        self.inspect.assert_not_called()

    def test_no_provisioning_profiles_or_signatures(self):
        for folder in (self.app, self.extension):
            for name in ("embedded.mobileprovision", "_CodeSignature"):
                marker = folder / name
                marker.mkdir()
                with self.assertRaises(ValueError):
                    package(self.app, self.output)
                marker.rmdir()
        self.inspect.assert_not_called()

    def test_reject_symlink_before_reading_any_binary(self):
        (self.extension / "link").symlink_to(self.app)
        with self.assertRaises(ValueError):
            package(self.app, self.output)
        self.inspect.assert_not_called()

    def test_never_replace_existing_output(self):
        self.output.mkdir()
        (self.output / "previous").write_text("keep")
        with self.assertRaises(FileExistsError):
            package(self.app, self.output)
        self.assertEqual((self.output / "previous").read_text(), "keep")


if __name__ == "__main__":
    unittest.main()
