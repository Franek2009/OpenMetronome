#!/usr/bin/env python3
"""Exercise the actual baseline fetcher offline with a synthetic release."""
import hashlib
from pathlib import Path
import subprocess
import tempfile
import unittest

FETCH = Path(__file__).resolve().parents[1] / ".github/actions/release-baseline/fetch.sh"
PAYLOAD = b"synthetic release\x00\xff"


class ReleaseBaselineTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        self.apk = self.root / "baseline/OpenMetronome-0.13.0-beta.3.apk"
        self.calls = self.root / "requests"
        (self.root / "asset").write_bytes(PAYLOAD)
        stub = self.root / "gh"
        stub.write_text("""#!/bin/bash
set -eu
echo request >> requests
[[ "$*" == "release download v0.13.0-beta.3 --repo Franek2009/OpenMetronome --pattern OpenMetronome-0.13.0-beta.3.apk --output -" ]]
cat asset
exit "${EXIT_CODE:-0}"
""")
        stub.chmod(0o700)

    def fetch(self, success=True, **extra):
        env = dict(PATH=f"{self.root}:/usr/bin:/bin", VERSION="0.13.0-beta.3",
                   EXPECTED_SHA256=hashlib.sha256(PAYLOAD).hexdigest())
        result = subprocess.run(["bash", FETCH], cwd=self.root, env={**env, **extra}, capture_output=True)
        self.assertEqual(result.returncode == 0, success, result)
        if success:
            self.assertEqual(self.apk.read_bytes(), PAYLOAD)

    def test_cold_then_warm_fetch_downloads_only_once(self):
        self.fetch()
        self.fetch(EXIT_CODE="1")
        self.assertEqual(self.calls.read_text(), "request\n")

    def test_corrupt_cache_requires_a_good_replacement(self):
        self.apk.parent.mkdir()
        self.apk.write_bytes(b"stale")
        self.fetch()
        self.assertEqual(self.calls.read_text(), "request\n")

    def test_wrong_release_is_never_promoted(self):
        (self.root / "asset").write_bytes(b"wrong release")
        self.fetch(success=False)
        self.assertEqual(list(self.apk.parent.iterdir()), [])

    def test_failed_transfer_is_not_a_hit_even_with_matching_bytes(self):
        self.fetch(success=False, EXIT_CODE="1")
        self.assertEqual(list(self.apk.parent.iterdir()), [])

    def test_missing_or_malformed_pin_stops_before_download(self):
        for value in ("", "0" * 63, "g" * 64):
            self.fetch(success=False, EXPECTED_SHA256=value)
        self.assertFalse(self.calls.exists())


if __name__ == "__main__":
    unittest.main()
