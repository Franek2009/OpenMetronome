"""Reject a disabled KMP target, an empty suite or silently skipped tests in CI."""

import argparse
from pathlib import Path
import xml.etree.ElementTree as ET

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("task", choices=("jvmTest", "iosSimulatorArm64Test"))
task = parser.parse_args().task
directory = Path("shared/build/test-results") / task
total = 0
for report in sorted(directory.glob("TEST-*.xml")):
    suite = ET.parse(report).getroot()
    if any(int(suite.attrib[key]) for key in ("errors", "failures", "skipped")):
        raise SystemExit(f"Failed or skipped tests in {report}")
    total += len(suite.findall("testcase"))
if not total:
    raise SystemExit(f"No shared tests executed for {task}")
print(f"{task}: {total} shared tests passed")
