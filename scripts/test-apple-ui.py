#!/usr/bin/env python3
"""Build once, then require a real XCTest result from each simulator family."""
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time


def destinations(devices, sdk):
    versions = {}
    for runtime, entries in devices.items():
        match = re.fullmatch(r"com.apple.CoreSimulator.SimRuntime.iOS-([0-9-]+)", runtime)
        if match:
            versions[tuple(map(int, match[1].split("-")))] = entries
    for version in sorted(versions, reverse=True):
        if version[:2] > sdk[:2] or version[0] < 16:
            continue
        selected = {}
        for device in versions[version]:
            if not device["isAvailable"]:
                continue
            for family in ("iPhone", "iPad"):
                if device["name"].startswith(family):
                    selected.setdefault(family, device["udid"])
        if len(selected) == 2:
            return selected
    raise RuntimeError("Need both iPhone and iPad simulators compatible with the selected Xcode")


def checked(summary):
    return (summary["result"] == "Passed" and summary["passedTests"] > 0
            and summary["failedTests"] == 0 and summary["skippedTests"] == 0
            and summary["passedTests"] == summary["totalTestCount"])


def run_on_simulator(project, base, udid, path):
    # A cold boot must not consume the time allowed for XCTest and result export.
    started = time.monotonic()
    subprocess.run(["xcrun", "simctl", "bootstatus", udid, "-b"], check=True,
                   stdout=subprocess.DEVNULL, timeout=360)
    print(f"Simulator ready after {time.monotonic() - started:.1f}s. Starting XCTest.", flush=True)
    subprocess.run(base + ["-destination", f"platform=iOS Simulator,id={udid}",
                           "-resultBundlePath", str(path), "test-without-building"],
                   cwd=project, check=True, timeout=360)


def run():
    project = Path(__file__).resolve().parents[1] / "iosApp"
    (project / "build").mkdir(exist_ok=True)
    subprocess.run(["xcodegen", "generate"], cwd=project, check=True)
    sdk = subprocess.check_output(["xcrun", "--sdk", "iphonesimulator", "--show-sdk-version"], text=True)
    devices = json.loads(subprocess.check_output(["xcrun", "simctl", "list", "devices", "available", "-j"]))
    targets = destinations(devices["devices"], tuple(map(int, sdk.strip().split("."))))
    results = Path(tempfile.mkdtemp(prefix="ui-", dir=project / "build"))
    base = ["xcodebuild", "-quiet", "-project", "OpenMetronome.xcodeproj", "-scheme", "OpenMetronome",
            "-configuration", "Debug", "-derivedDataPath", "build/DerivedData",
            "-parallel-testing-enabled", "NO", "ARCHS=arm64", "CODE_SIGNING_ALLOWED=NO"]
    subprocess.run(base + ["-destination", "generic/platform=iOS Simulator", "build-for-testing"],
                   cwd=project, check=True)
    failures = []
    for family, udid in targets.items():
        path = results / (family + ".xcresult")
        print(f"Testing {family} ({udid})", flush=True)
        try:
            run_on_simulator(project, base, udid, path)
            summary = json.loads(subprocess.check_output([
                "xcrun", "xcresulttool", "get", "test-results", "summary", "--path", str(path)]))
            if not checked(summary):
                raise ValueError(f"Missing, failed or skipped tests in {path}")
            print(f"{family}: {summary['passedTests']} passed", flush=True)
        except (subprocess.SubprocessError, ValueError, KeyError) as error:
            print(error, file=sys.stderr)
            failures.append(family)
    if failures:
        sys.exit("UI verification failed on " + ", ".join(failures))


if __name__ == "__main__":
    run()
