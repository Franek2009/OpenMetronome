#!/usr/bin/env python3
"""Regression tests for the upgrade comparison oracle, using only a synthetic archive."""
import os
import runpy
import io
import struct
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parent.parent
FIXTURE = ROOT / "app/src/test/resources/backups/v1-beta1.ombak"
COMPARE = ROOT / "scripts/compare-backup-fixtures.py"


class UpgradeOracleTest(unittest.TestCase):
    def fixture(self, path, timeline=None, preference_changes=None, activities=None, note=None, correction=None,
                fit_timer=None, legacy_fit=False):
        module = runpy.run_path(str(COMPARE))
        settings, presets, sessions, days, samples, files, prefs, *_ = module["snapshot"](FIXTURE)
        prefs.update(preference_changes or {})
        data = io.BytesIO()
        def number(fmt, value): data.write(struct.pack(fmt, value))
        def string(value):
            raw = value.encode("utf-8"); number(">i", len(raw)); data.write(raw)
        def config(value): string("\n".join(f"{k}={v}" for k, v in value.items()))
        number(">i", 2 if activities is None else 3); config(settings)
        number(">i", len(presets))
        for identifier, name, cfg, created, updated in presets:
            string(identifier); string(name); config(cfg); number(">q", created); number(">q", updated)
        number(">i", len(sessions))
        for identifier, started, checkpoint, duration, finished, interrupted, zone, cfg, _ in sessions:
            string(identifier)
            for value in (started, checkpoint, duration): number(">q", value)
            number(">?", finished); number(">?", interrupted); string(zone); config(cfg)
            number(">?", timeline is not None)
            if timeline is not None: string(timeline)
        number(">i", len(days))
        for identifier, date, duration in days: string(identifier); string(date); number(">q", duration)
        number(">i", len(samples))
        for identifier, name, created in samples: string(identifier); string(name); number(">q", created)
        number(">?", True); config(prefs)
        if activities is not None:
            activity_id = "b6d58bfd-dc26-4e32-9bdb-bdf321c28197"
            number(">i", len(activities))
            for instrument in activities:
                for value in (activity_id, "LESSON", "FIT" if fit_timer is not None else "MANUAL"): string(value)
                number(">q", 0); number(">q", 2000); string("UTC")
                number(">q", 2000); number(">q", 1); number(">?", True); string(instrument)
                number(">q", 1); number(">q", 1); number(">?", False)
                number(">i", 1); number(">q", 0); number(">q", 2000)
            if note is not None:
                number(">i", 1); string(activity_id); string(note)
            if correction is not None:
                if note is None:
                    number(">i", 0)
                number(">i", 0x47525031); number(">i", 1)
                string("c6d58bfd-dc26-4e32-9bdb-bdf321c28197"); number(">q", 1)
                string("FINISH_AFTER"); string(activity_id); number(">?", False)
                number(">?", True); number(">q", correction)
            if fit_timer is not None:
                if note is None and correction is None:
                    number(">i", 0)
                number(">i", 0x46495431)
                if not legacy_fit:
                    number(">i", -1)
                number(">i", 1)

                def fit_text(value):
                    raw = value.encode("ascii")
                    number(">H", len(raw))
                    data.write(raw)

                fit_text(activity_id)
                fit_text("fit-sha256:v1:" + "a" * 64 + ":0")
                number(">i", 1)
                fit_text("b" * 64)
                for value in (0, 2000, -1, 2000, fit_timer, 1):
                    number(">q", value)
                number(">i", -1); number(">i", -1)
                if not legacy_fit:
                    number(">i", 0)
        with zipfile.ZipFile(path, "w", zipfile.ZIP_DEFLATED) as archive:
            archive.writestr("openmetronome.dat", data.getvalue())
            for name, raw in files.items(): archive.writestr(name, raw)

    def test_v2_defaults_are_compatible_and_added_history_or_changed_preferences_are_detected(self):
        with tempfile.TemporaryDirectory(prefix="upgrade-v2-") as directory:
            path = Path(directory) / "v2.ombak"
            self.fixture(path)
            self.assertEqual(0, self.run_compare(path).returncode)
            self.fixture(path, timeline="unexpected history for a legacy session")
            self.assertNotEqual(0, self.run_compare(path).returncode)
            self.fixture(path, preference_changes={"activeDayMinutes": "10"})
            self.assertNotEqual(0, self.run_compare(path).returncode)

    def test_v3_without_activities_matches_legacy_but_music_changes_are_detected(self):
        with tempfile.TemporaryDirectory(prefix="upgrade-v3-") as directory:
            plain, original, changed = (Path(directory) / name for name in ("empty", "old", "new"))
            self.fixture(plain, activities=[])
            self.assertEqual(0, self.run_compare(plain).returncode)
            self.fixture(original, activities=["Altówka"])
            self.fixture(changed, activities=["Kontrabas"])
            result = subprocess.run([sys.executable, str(COMPARE), str(original), str(changed)], capture_output=True)
            self.assertNotEqual(0, result.returncode)
            self.assertIn(b"Upgrade changed music activities", result.stderr)
            self.fixture(changed, activities=["Altówka"], note="Żółta część")
            result = subprocess.run([sys.executable, str(COMPARE), str(original), str(changed)], capture_output=True)
            self.assertNotEqual(0, result.returncode)
            self.assertIn(b"Upgrade changed music activities", result.stderr)
            self.fixture(original, activities=[], correction=1)
            self.fixture(changed, activities=[], correction=2)
            result = subprocess.run([sys.executable, str(COMPARE), str(original), str(changed)], capture_output=True)
            self.assertNotEqual(0, result.returncode)
            self.assertIn(b"Upgrade changed grouping corrections", result.stderr)

    def run_compare(self, actual):
        return subprocess.run([sys.executable, str(COMPARE), str(FIXTURE), str(actual)],
                              env=os.environ | {"PYTHONOPTIMIZE": "1"}, capture_output=True)

    def test_fit_origins_match_across_layouts_and_detect_changed_reported_timer(self):
        with tempfile.TemporaryDirectory(prefix="upgrade-fit1-") as directory:
            legacy, current = (Path(directory) / name for name in ("legacy.ombak", "current.ombak"))
            args = [sys.executable, str(COMPARE), str(legacy), str(current)]
            for correction in (None, 1):
                with self.subTest(correction=correction):
                    self.fixture(legacy, activities=["Flet"], correction=correction, fit_timer=2000, legacy_fit=True)
                    self.fixture(current, activities=["Flet"], correction=correction, fit_timer=2000)
                    self.assertEqual(0, subprocess.run(args, capture_output=True).returncode)
                    self.fixture(current, activities=["Flet"], correction=correction, fit_timer=1999)
                    result = subprocess.run(args, capture_output=True)
                    self.assertNotEqual(0, result.returncode)
                    self.assertIn(b"Upgrade changed FIT origins", result.stderr)

    def test_new_optional_defaults_preserve_semantics_but_nondefaults_do_not(self):
        canonical = runpy.run_path(str(COMPARE))["config"]
        legacy = canonical("version=1\nbpm=91")
        self.assertEqual(legacy, canonical("version=1\nbpm=91\ntempoPercent=FULL\ntempoChange=NEXT_BAR\ncountInBars=0"))
        self.assertEqual(legacy, canonical("version=1\nbpm=91\nvibration=true"))
        for field in ("visual=false", "tempoPercent=HALF", "tempoChange=NEXT_BEAT", "countInBars=1"):
            self.assertNotEqual(legacy, canonical("version=1\nbpm=91\n" + field))

    def test_identical_complete_fixture_passes(self):
        self.assertEqual(0, self.run_compare(FIXTURE).returncode)

    def test_changed_settings_records_days_names_or_sample_bytes_are_rejected(self):
        mutations = [
            (b"bpm=91", b"bpm=92"),
            (b"Kopia 0.13", b"Kopia 9.99"),
            (b"\x00\x00\x00\x00\x00\x00\x03\xe8", b"\x00\x00\x00\x00\x00\x00\x03\xe9"),
            (b"1970-01-01", b"1970-01-02"),
            (b"Klik", b"Klok"),
            (None, None),
        ]
        for old, new in mutations:
            with self.subTest(field=old), tempfile.TemporaryDirectory(prefix="upgrade-oracle-") as directory:
                actual = Path(directory) / "changed.ombak"
                with zipfile.ZipFile(FIXTURE) as source, zipfile.ZipFile(actual, "w", zipfile.ZIP_DEFLATED) as target:
                    for name in source.namelist():
                        content = source.read(name)
                        if name == "openmetronome.dat" and old is not None:
                            self.assertIn(old, content)
                            content = content.replace(old, new, 1)
                        if name.endswith(".wav") and old is None:
                            content = content[:-1] + bytes([content[-1] ^ 1])
                        target.writestr(name, content)
                self.assertNotEqual(0, self.run_compare(actual).returncode)


if __name__ == "__main__":
    unittest.main()
