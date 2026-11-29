#!/usr/bin/env bash
set -euo pipefail

root=$(git rev-parse --show-toplevel)
output="${1:?Expected baseline output directory}"
mkdir -p "$output"
output=$(realpath "$output")
legacy=$(mktemp -d)
trap 'rm -rf "$legacy"' EXIT
schema="${2:-5}"
case "$schema" in
    5) baseline=64c000b43e2cf72e872d9572cb196723fa56250d ;;
    6) baseline=f8d63d222fb7e47fde8d7562f4aa268de3178c46 ;;
    *) exit 2 ;;
esac
git -C "$root" archive "$baseline" | tar -x -C "$legacy"
python3 - "$root" "$legacy" <<'PY'
from pathlib import Path
import sys

root, legacy = map(Path, sys.argv[1:])
test = legacy / "app/src/androidTest/kotlin/org/openmetronome/data/RestoreCrashTest.kt"
source = test.read_text().rstrip()
assert source.endswith("}")
methods = (root / "scripts/fixtures/fit-journal-upgrade-methods.kt.inc").read_text()
test.write_text(source[:-1] + methods + "}\n")
PY
(
    cd "$legacy"
    ./gradlew --no-daemon :app:assembleProdDebug :app:assembleProdDebugAndroidTest
    cp app/build/outputs/apk/prod/debug/app-prod-debug.apk "$output/room$schema.apk"
    cp app/build/outputs/apk/androidTest/prod/debug/app-prod-debug-androidTest.apk "$output/room$schema-test.apk"
)
