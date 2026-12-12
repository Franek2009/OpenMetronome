#!/bin/bash
set -euo pipefail
tool=$(cd "$(dirname "$0")" && pwd)
bash "$tool/../sync-s2/run-tests.sh"
export PYTHONPATH="$tool/../sync-s2/guard:$tool/../sync-s2${PYTHONPATH:+:$PYTHONPATH}"
export PYTHONDONTWRITEBYTECODE=1
cd "$tool"
python3 -B -m unittest -v
