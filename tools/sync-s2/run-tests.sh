#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export PYTHONPATH="$PWD/guard${PYTHONPATH:+:$PYTHONPATH}"
export PYTHONDONTWRITEBYTECODE=1
python3 -B - <<'PY'
import sys
import sitecustomize
try:
    sys.audit("socket.__new__", None)
except RuntimeError as err:
    assert "S2 network guard" in str(err)
    print("S2 socket guard active")
else:
    raise AssertionError("S2 socket guard missing")
PY
python3 -B -m unittest -v
