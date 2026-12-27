"""Reject a disabled KMP target, an empty suite or silently skipped tests in CI."""

import argparse
from pathlib import Path
from xml.parsers import expat


def passed_tests(report):
    """Count direct test cases in one Gradle suite. Gradle never needs a DTD."""
    expected = None
    count = depth = 0

    def reject_doctype(*_):
        raise ValueError("DOCTYPE is forbidden")

    def start(name, attrs):
        nonlocal expected, count, depth
        if depth == 0:
            if name != "testsuite":
                raise ValueError("Expected a Gradle testsuite")
            expected = int(attrs["tests"])
            if any(int(attrs[key]) for key in ("errors", "failures", "skipped")):
                raise ValueError("Failed or skipped tests")
        elif name in ("error", "failure", "skipped"):
            raise ValueError(f"Unexpected {name} element")
        elif name == "testcase" and depth == 1:
            count += 1
        depth += 1

    def end(_):
        nonlocal depth
        depth -= 1

    parser = expat.ParserCreate()
    parser.StartDoctypeDeclHandler = reject_doctype
    parser.StartElementHandler = start
    parser.EndElementHandler = end
    with report.open("rb") as stream:
        parser.ParseFile(stream)
    if count != expected:
        raise ValueError(f"Expected {expected} test cases, found {count}")
    return count


parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("task", choices=("jvmTest", "iosSimulatorArm64Test"))
task = parser.parse_args().task
directory = Path("shared/build/test-results") / task
total = 0
for report in sorted(directory.glob("TEST-*.xml")):
    try:
        total += passed_tests(report)
    except (OSError, KeyError, ValueError, expat.ExpatError) as error:
        raise SystemExit(f"{report}: {error}") from error
if not total:
    raise SystemExit(f"No shared tests executed for {task}")
print(f"{task}: {total} shared tests passed")
