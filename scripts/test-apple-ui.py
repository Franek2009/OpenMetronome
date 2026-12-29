#!/usr/bin/env python3
"""Require passing XCTest results for the selected family, or both by default."""
import argparse
import json
import plistlib
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time


FAMILIES = ("iPhone", "iPad")


def destinations(devices, sdk, requested=None):
    families = FAMILIES if requested is None else (requested,)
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
            for family in families:
                if device["name"].startswith(family):
                    selected.setdefault(family, device["udid"])
        if len(selected) == len(families):
            return selected
    raise RuntimeError(f"No compatible simulator set for {', '.join(families)}")


def checked(summary):
    return (summary["result"] == "Passed" and summary["passedTests"] > 0
            and summary["failedTests"] == 0 and summary["skippedTests"] == 0
            and summary["passedTests"] == summary["totalTestCount"])


def check_widget_bundle(app):
    """Check the embedded simulator product, not just the XcodeGen target declaration."""
    extension = app / "PlugIns" / "JournalWidgets.appex"
    with (app / "Info.plist").open("rb") as stream:
        host = plistlib.load(stream)
    with (extension / "Info.plist").open("rb") as stream:
        info = plistlib.load(stream)
    if not any("openmetronome" in item.get("CFBundleURLSchemes", [])
               for item in host.get("CFBundleURLTypes", [])):
        raise RuntimeError("The app cannot receive the activity widget URL")
    if info.get("NSExtension", {}).get("NSExtensionPointIdentifier") != "com.apple.widgetkit-extension":
        raise RuntimeError("Expected a WidgetKit extension")
    group = host.get("WidgetAppGroup", "")
    if not group.startswith("group.") or info.get("WidgetAppGroup") != group:
        raise RuntimeError("The app and widgets need the same application group identifier")
    if info["CFBundleIdentifier"] != host["CFBundleIdentifier"] + ".widgets":
        raise RuntimeError("Widget bundle identifier mismatch")
    for key in ("CFBundleVersion", "CFBundleShortVersionString"):
        if info[key] != host[key]:
            raise RuntimeError(f"Widget {key} mismatch")
    binary = extension / "JournalWidgets"
    if info["CFBundleExecutable"] != binary.name or not binary.is_file() or not binary.stat().st_size:
        raise RuntimeError("Missing embedded widget executable")


def test_summary(path):
    return json.loads(subprocess.check_output([
        "xcrun", "xcresulttool", "get", "test-results", "summary", "--path", str(path)], timeout=30))


def run_on_simulator(project, base, udid, path, *, isolated=False):
    # A cold boot must not consume the time allowed for XCTest and result export.
    started = time.monotonic()
    try:
        subprocess.run(["xcrun", "simctl", "bootstatus", udid, "-b"], check=True,
                       stdout=subprocess.DEVNULL, timeout=360)
        ready = time.monotonic()
        print(f"Simulator ready after {ready - started:.1f}s. Starting XCTest.", flush=True)
        try:
            subprocess.run(base + ["-destination", f"platform=iOS Simulator,id={udid}",
                                   "-resultBundlePath", str(path), "test-without-building"],
                           cwd=project, check=True, timeout=360)
        except subprocess.CalledProcessError:
            # Quiet xcodebuild often reports only exit 65. Preserve the actual failure.
            try:
                for issue in test_summary(path).get("testFailures", [])[:5]:
                    message = " ".join(issue.get("failureText", "").split())
                    print(f"XCTest: {message[:500]}", file=sys.stderr)
            except (OSError, subprocess.SubprocessError, ValueError, TypeError, AttributeError) as error:
                print(f"Could not read XCTest failure details: {error}", file=sys.stderr)
            raise
        finally:
            print(f"XCTest command took {time.monotonic() - ready:.1f}s.", flush=True)
    finally:
        # Only the disposable macOS runner owns its simulators. Leave local ones alone.
        if isolated:
            try:
                subprocess.run(["xcrun", "simctl", "shutdown", udid], check=True, timeout=30)
            except subprocess.SubprocessError as error:
                print(f"::warning::Simulator shutdown failed: {error}", file=sys.stderr)


def run():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--family", choices=FAMILIES, help="Run only this simulator family")
    parser.add_argument("--isolated-runner", action="store_true",
                        help="Shut down each selected simulator after testing on a disposable runner")
    args = parser.parse_args()
    project = Path(__file__).resolve().parents[1] / "iosApp"
    (project / "build").mkdir(exist_ok=True)
    subprocess.run(["xcodegen", "generate"], cwd=project, check=True)
    sdk = subprocess.check_output(["xcrun", "--sdk", "iphonesimulator", "--show-sdk-version"], text=True)
    devices = json.loads(subprocess.check_output(["xcrun", "simctl", "list", "devices", "available", "-j"]))
    targets = destinations(devices["devices"], tuple(map(int, sdk.strip().split("."))), args.family)
    results = Path(tempfile.mkdtemp(prefix="ui-", dir=project / "build"))
    base = ["xcodebuild", "-quiet", "-project", "OpenMetronome.xcodeproj", "-scheme", "OpenMetronome",
            "-configuration", "Debug", "-derivedDataPath", "build/DerivedData",
            "-parallel-testing-enabled", "NO", "ARCHS=arm64", "CODE_SIGNING_ALLOWED=NO"]
    subprocess.run(base + ["-destination", "generic/platform=iOS Simulator", "build-for-testing"],
                   cwd=project, check=True)
    check_widget_bundle(project / "build/DerivedData/Build/Products/Debug-iphonesimulator/OpenMetronome.app")
    failures = []
    for family, udid in targets.items():
        path = results / (family + ".xcresult")
        print(f"Testing {family} ({udid})", flush=True)
        try:
            run_on_simulator(project, base, udid, path, isolated=args.isolated_runner)
            summary = test_summary(path)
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
