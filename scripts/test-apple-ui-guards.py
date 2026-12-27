"""Offline checks for destination selection and the XCTest gate."""
import runpy
import unittest
from pathlib import Path

ui = runpy.run_path(str(Path(__file__).with_name("test-apple-ui.py")))


class AppleUIGuards(unittest.TestCase):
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
