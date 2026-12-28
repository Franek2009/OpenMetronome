"""Offline checks for destination selection and the XCTest gate."""
import plistlib
import runpy
import tempfile
import subprocess
import unittest
from pathlib import Path
from unittest.mock import patch

ui = runpy.run_path(str(Path(__file__).with_name("test-apple-ui.py")))


class AppleUIGuards(unittest.TestCase):
    def test_require_embedded_widget_binary_matching_host_and_url(self):
        with tempfile.TemporaryDirectory() as root:
            app = Path(root) / "OpenMetronome.app"
            widget = app / "PlugIns" / "JournalWidgets.appex"
            widget.mkdir(parents=True)
            version = {"CFBundleVersion": "1", "CFBundleShortVersionString": "1.5.0", "WidgetAppGroup": "group.test"}
            host = dict(version, CFBundleIdentifier="test.app",
                        CFBundleURLTypes=[{"CFBundleURLSchemes": ["openmetronome"]}])
            info = dict(version, CFBundleIdentifier="test.app.widgets", CFBundleExecutable="JournalWidgets",
                        NSExtension={"NSExtensionPointIdentifier": "com.apple.widgetkit-extension"})
            (app / "Info.plist").write_bytes(plistlib.dumps(host))
            (widget / "Info.plist").write_bytes(plistlib.dumps(info))
            check = ui["check_widget_bundle"]
            with self.assertRaises(RuntimeError):
                check(app)
            (widget / "JournalWidgets").write_bytes(b"fixture")
            check(app)
            for key, value in (("CFBundleVersion", "2"), ("CFBundleShortVersionString", "1.4.0"),
                               ("WidgetAppGroup", "group.other"), ("CFBundleIdentifier", "other.widgets"),
                               ("NSExtension", {})):
                with self.subTest(key=key), self.assertRaises(RuntimeError):
                    (widget / "Info.plist").write_bytes(plistlib.dumps({**info, key: value}))
                    check(app)
            (widget / "Info.plist").write_bytes(plistlib.dumps(info))
            (app / "Info.plist").write_bytes(plistlib.dumps({**host, "CFBundleURLTypes": []}))
            with self.assertRaises(RuntimeError):
                check(app)

    @patch("subprocess.check_output")
    @patch("subprocess.run")
    def test_xcode_failure_reports_assertion_without_masking_exit_code(self, invoke, output):
        invoke.side_effect = [None, subprocess.CalledProcessError(65, "xcodebuild")]
        output.return_value = b'{"testFailures":[{"failureText":"Missing tempo-121"}]}'
        with patch("sys.stderr") as stderr, self.assertRaises(subprocess.CalledProcessError) as failure:
            ui["run_on_simulator"](".", ["xcodebuild"], "pad", "pad.xcresult")
        self.assertIn("Missing tempo-121", str(stderr.write.call_args_list))
        self.assertEqual(failure.exception.returncode, 65)
        self.assertEqual(invoke.call_count, 2)

    def test_matrix_runs_exactly_the_requested_family_or_fails(self):
        phones = [{"name": "iPhone 17", "isAvailable": True, "udid": "phone"}]
        tablets = [{"name": "iPad Air", "isAvailable": True, "udid": "pad"}]
        runtime = "com.apple.CoreSimulator.SimRuntime.iOS-26-4"
        for family, entries, udid in (("iPhone", phones, "phone"), ("iPad", tablets, "pad")):
            for available in (entries, phones + tablets):
                selected = ui["destinations"]({runtime: available}, (26, 4), family)
                self.assertEqual(selected, {family: udid})
        with self.assertRaises(RuntimeError):
            ui["destinations"]({runtime: phones}, (26, 4), "iPad")

    @patch("subprocess.run")
    def test_isolated_runner_releases_each_simulator_before_booting_the_next(self, invoke):
        for device in ("phone", "pad"):
            ui["run_on_simulator"](".", ["xcodebuild"], device, device + ".xcresult", isolated=True)
        calls = [call.args[0] for call in invoke.call_args_list]
        self.assertEqual(len(calls), 6)
        self.assertEqual(calls[2], ["xcrun", "simctl", "shutdown", "phone"])
        self.assertEqual(calls[3], ["xcrun", "simctl", "bootstatus", "pad", "-b"])
        self.assertEqual(calls[5], ["xcrun", "simctl", "shutdown", "pad"])

    @patch("subprocess.run")
    def test_cleanup_does_not_hide_xctest_timeout(self, invoke):
        invoke.side_effect = [None, subprocess.TimeoutExpired("xcodebuild", 360),
                              subprocess.TimeoutExpired("shutdown", 30)]
        with patch("sys.stderr") as stderr, self.assertRaises(subprocess.TimeoutExpired) as failure:
            ui["run_on_simulator"](".", ["xcodebuild"], "pad", "pad.xcresult", isolated=True)
        self.assertIn("Simulator shutdown failed", stderr.write.call_args_list[0].args[0])
        self.assertEqual(failure.exception.cmd, "xcodebuild")
        self.assertEqual(invoke.call_args.args[0], ["xcrun", "simctl", "shutdown", "pad"])

    @patch("subprocess.run")
    def test_slow_boot_does_not_consume_xctest_timeout(self, invoke):
        ui["run_on_simulator"](".", ["xcodebuild"], "phone", "phone.xcresult")
        boot, test = invoke.call_args_list
        self.assertEqual(boot.args[0], ["xcrun", "simctl", "bootstatus", "phone", "-b"])
        self.assertIn("platform=iOS Simulator,id=phone", test.args[0])
        self.assertIn("test-without-building", test.args[0])
        for command in (boot, test):
            self.assertTrue(command.kwargs["check"])
            self.assertEqual(command.kwargs["timeout"], 360)

    @patch("subprocess.run")
    def test_timeout_of_either_phase_is_a_failure(self, invoke):
        for phase in (0, 1):
            invoke.reset_mock()
            invoke.side_effect = [None] * phase + [subprocess.TimeoutExpired("stalled", 360)]
            with self.assertRaises(subprocess.TimeoutExpired):
                ui["run_on_simulator"](".", ["xcodebuild"], "pad", "pad.xcresult")
            self.assertEqual(invoke.call_count, phase + 1)

    def test_select_latest_complete_pair_supported_by_sdk(self):
        def device(name, available=True):
            return {"name": name, "udid": name, "isAvailable": available}
        pair = [device("iPhone 16"), device("iPad Air")]
        devices = {
            "com.apple.CoreSimulator.SimRuntime.iOS-18-5": pair,
            "com.apple.CoreSimulator.SimRuntime.iOS-26-2": [device("iPhone 17"), device("iPad Pro")],
            "com.apple.CoreSimulator.SimRuntime.iOS-26-4": [device("iPhone 17"), device("iPad Pro", False)],
            "com.apple.CoreSimulator.SimRuntime.iOS-26-5": pair,
        }
        self.assertEqual(ui["destinations"](devices, (26, 4)), {"iPhone": "iPhone 17", "iPad": "iPad Pro"})
        with self.assertRaises(RuntimeError):
            ui["destinations"]({"com.apple.CoreSimulator.SimRuntime.iOS-26-4": [device("iPhone 17")]}, (26, 4))

    def test_require_executed_and_passing_tests(self):
        passed = dict(result="Passed", passedTests=1, totalTestCount=1, failedTests=0, skippedTests=0)
        self.assertTrue(ui["checked"](passed))
        for change in (dict(result="Failed"), dict(passedTests=0, totalTestCount=0),
                       dict(failedTests=1), dict(skippedTests=1), dict(totalTestCount=2)):
            self.assertFalse(ui["checked"](passed | change))


if __name__ == "__main__":
    unittest.main()
