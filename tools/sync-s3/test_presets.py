from dataclasses import replace
from pathlib import Path
from tempfile import TemporaryDirectory
import unittest
from uuid import UUID

from paging import Staging, make_manifest
from presets import Codec, PresetError, PresetLibrary, PresetValue
from replica import Operation, ProtocolError
from scoped import CompareRequired, Entry, MemoryLink, RecoveryRequired, digest


def uid(n):
    return str(UUID(int=n))


def config(bpm):
    return f"version=1\nbpm={bpm}"


class PresetsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.codec = Codec()
        cls.addClassCleanup(cls.codec.close)

    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.a, self.b = self.open(1), self.open(2)
        self.a.remember(self.b.actor)
        self.b.remember(self.a.actor)
        # A separate playback fixture is observed throughout; the library has no port to it.
        self.playback = {"tempo": 77, "running": False, "settings": config(77)}

    def tearDown(self):
        self.assertEqual(self.playback, {"tempo": 77, "running": False, "settings": config(77)})

    def open(self, number):
        peer = PresetLibrary(self.root / f"{number}.db", uid(number), self.codec)
        self.addCleanup(peer.close)
        return peer

    def save(self, src, dst, record, name, bpm, **args):
        return src.save(record, name, config(bpm), audience=(src.actor, dst.actor),
                        expected=src.projection(record), **args)

    def send(self, src, dst, *, full=False, lose_ack=False):
        link = MemoryLink(src, dst)
        offer = link.offer(compare=full)
        link.deliver(offer, lose_ack=lose_ack)
        return offer

    def test_existing_libraries_and_same_names_preserve_uuid(self):
        one, two = uid(51), uid(52)
        self.save(self.a, self.b, one, " Kontrabas ", 72)
        self.save(self.b, self.a, two, "Kontrabas", 96)
        self.send(self.a, self.b, full=True)
        self.send(self.b, self.a, full=True)
        for record, bpm in ((one, 72), (two, 96)):
            self.assertEqual(self.a.local_options(record), self.b.local_options(record))
            self.assertEqual(self.b.local_options(record)[0].name, "Kontrabas")
            self.assertIn(f"\nbpm={bpm}\n", self.b.local_options(record)[0].config)
        self.assertNotEqual(self.b.local_options(one), self.b.local_options(two))

    def test_rename_delete_explicit_restore_and_lost_ack(self):
        record = uid(55)
        self.save(self.a, self.b, record, "Old", 60)
        self.send(self.a, self.b, full=True)
        self.save(self.a, self.b, record, "New", 60)
        self.send(self.a, self.b, lose_ack=True)
        self.send(self.a, self.b)
        self.assertEqual(self.b.local_options(record)[0].name, "New")
        self.assertEqual(len(self.b.history(record)), 2)
        self.a.remove(record, self.a.projection(record))
        self.send(self.a, self.b)
        self.assertEqual(self.b.local_options(record), ())
        with self.assertRaises(ProtocolError):
            self.save(self.a, self.b, record, "Not a restore", 80)
        self.save(self.a, self.b, record, "Restored", 80, restore=True)
        self.send(self.a, self.b)
        self.assertEqual(self.b.local_options(record)[0].name, "Restored")
        self.assertEqual(sum(op.kind == "delete" for op in self.b.history(record)), 1)

    def test_same_id_and_concurrent_edit_have_no_automatic_winner(self):
        record = uid(49)
        self.save(self.a, self.b, record, "Fork", 70)
        self.save(self.b, self.a, record, "Fork", 90)
        self.send(self.a, self.b, full=True)
        self.send(self.b, self.a, full=True)
        state = self.a.projection(record)
        self.assertEqual(state.status, "edit-conflict")
        self.assertEqual(len(self.a.local_options(record)), 2)
        with self.assertRaises(ProtocolError):
            self.a.save(record, "silent overwrite", config(100))
        self.save(self.a, self.b, record, "Chosen", 90)
        self.send(self.a, self.b)
        self.assertEqual(self.b.local_options(record)[0].name, "Chosen")
        self.save(self.a, self.b, record, "Left", 77)
        self.save(self.b, self.a, record, "Right", 78)
        self.send(self.b, self.a)
        self.send(self.a, self.b)
        self.assertEqual(self.a.projection(record), self.b.projection(record))
        self.assertEqual(len(self.b.local_options(record)), 2)

    def test_withdraw_and_reshare_leave_local_revisions_in_both_libraries(self):
        record = uid(59)
        self.save(self.a, self.b, record, "Shared", 95)
        self.send(self.a, self.b, full=True)
        self.a.share(self.b.actor, record, False)
        self.save(self.a, self.b, record, "Local A", 95)
        self.save(self.b, self.a, record, "Local B", 96)
        self.assertFalse(self.send(self.a, self.b, full=True).entries)
        self.assertFalse(self.send(self.b, self.a, full=True).entries)
        self.a.share(self.b.actor, record, True)
        with self.assertRaises(CompareRequired):
            self.send(self.a, self.b)
        self.send(self.a, self.b, full=True)
        self.send(self.b, self.a, full=True)
        self.assertEqual({value.name for value in self.a.local_options(record)}, {"Local A", "Local B"})
        self.assertEqual(self.a.projection(record), self.b.projection(record))

    def test_custom_sample_is_local_only_and_return_does_not_cancel_manual_withdrawal(self):
        record, sample = uid(61), uid(71)
        self.save(self.a, self.b, record, "Public", 99)
        self.send(self.a, self.b, full=True)
        self.a.share(self.b.actor, record, False)
        custom = config(100) + f"\ncustomSampleId={sample}"
        with self.assertRaises(PresetError):
            self.a.save(record, "Unknown sample", custom, expected=self.a.projection(record))
        self.assertEqual(self.a.save(record, "Private click", custom, sample=sample,
                                     expected=self.a.projection(record)), "local-only")
        self.assertIn(sample, self.a.local_options(record)[0].config)
        self.assertFalse(self.send(self.a, self.b, full=True).entries)
        self.assertEqual(self.b.local_options(record)[0].name, "Public")
        self.save(self.b, self.a, record, "While private", 97)
        self.assertFalse(self.send(self.b, self.a, full=True).entries)
        self.save(self.a, self.b, record, "Portable again", 102)
        self.assertFalse(self.send(self.a, self.b, full=True).entries)
        self.a.share(self.b.actor, record, True)
        offer = self.send(self.a, self.b, full=True)
        self.send(self.b, self.a, full=True)
        self.assertNotIn(sample, str(offer))
        self.assertEqual(self.a.projection(record).status, "edit-conflict")

    def test_local_only_preset_first_publication_keeps_identity(self):
        record, sample = uid(65), uid(76)
        custom = config(100) + f"\ncustomSampleId={sample}"
        self.a.save(record, "Local only", custom, sample=sample, audience=(self.a.actor, self.b.actor))
        self.assertFalse(self.send(self.a, self.b, full=True).entries)
        self.a.save(record, "Now public", config(105))
        offer = self.send(self.a, self.b, full=True)
        self.assertEqual([entry.operation.record for entry in offer.entries], [record])

    def test_config_uses_codec_constraints_and_rejects_noncanonical_imports(self):
        record = uid(63)
        for payload in ("version=2\nbpm=120", config(301), config(120) + "\nramp=yes",
                        config(120) + "\nbpm=121", config(120) + "\nclickSound=UNKNOWN",
                        config(120) + "\nunknown=1", config(120) + "\nbeatAccents=ACCENT",
                        config(120) + "\nvolumePercent=-1", "version=1\nbroken"):
            with self.subTest(payload=payload), self.assertRaises(PresetError):
                self.a.save(record, "Fixture", payload, audience=(self.a.actor, self.b.actor))
        for label in ("   ", "😀" * 61):
            with self.assertRaises(PresetError):
                self.a.save(record, label, config(120), audience=(self.a.actor, self.b.actor))
        with self.assertRaises(PresetError):
            self.a._portable(record, PresetValue("Valid name", config(120)).wire())
        self.a.save(record, "😀" * 60, config(120), audience=(self.a.actor, self.b.actor))
        self.assertEqual(len(self.a.history(record)), 1)

    def test_full_domain_config_round_trip_is_exact(self):
        record = uid(68)
        payload = ("version=1\nbpm=137\nmeter=SIX_EIGHT\naccent=false\nsilentBars=4"
                   "\nsubdivision=TRIPLETS\naccents=NORMAL,ACCENT,MUTE"
                   "\nclickSound=SAMPLE_NATURAL\nvolumePercent=70\ncountInBars=2"
                   "\nbeatAccents=ACCENT,NORMAL,MUTE,NORMAL,NORMAL,NORMAL"
                   "\ntempoPercent=THREE_QUARTERS\ntempoChange=NEXT_BEAT\nramp=true"
                   "\nvisual=false\nvibration=true")
        self.a.save(record, "Sześć ósmych", payload, audience=(self.a.actor, self.b.actor))
        self.send(self.a, self.b, full=True)
        self.assertEqual(self.b.local_options(record), self.a.local_options(record))
        actual = self.b.local_options(record)[0].config
        for line in payload.splitlines():
            self.assertIn(line, actual.splitlines())

    def test_third_author_derived_preset_is_not_implicitly_forwarded(self):
        c = self.open(3)
        for peer in (self.a, self.b):
            peer.remember(c.actor)
            c.remember(peer.actor)
        record = uid(69)
        self.a.save(record, "Explicit three-way original", config(100),
                    audience=(self.a.actor, self.b.actor, c.actor))
        self.send(self.a, self.b, full=True)
        self.send(self.a, c, full=True)
        self.save(self.b, self.a, record, "B change", 103)
        self.send(self.b, self.a, full=True)
        self.assertFalse(self.send(self.b, c, full=True).entries)
        self.save(self.a, self.b, record, "A reviewed B change", 104)
        self.assertFalse(self.send(self.a, c).entries)
        self.assertEqual(c.local_options(record)[0].name, "Explicit three-way original")

    def test_blocked_replication_leaves_local_use_and_requires_reviewed_import(self):
        record = uid(64)
        self.save(self.a, self.b, record, "Existing", 80)
        self.a.pause_for_recovery("missing-ledger")
        self.assertEqual(self.a.local_options(record)[0].name, "Existing")
        self.assertEqual(self.save(self.a, self.b, record, "Local edit while blocked", 81), "held")
        self.assertEqual(self.a.local_options(record)[0].name, "Local edit while blocked")
        with self.assertRaises(RecoveryRequired):
            self.send(self.a, self.b, full=True)
        recovered = self.open(3)
        recovered.remember(self.b.actor)
        self.b.remember(recovered.actor)
        scope = (recovered.actor, self.b.actor)
        with self.assertRaises(PresetError):
            recovered.review_local_import(self.a, record, record, scope)
        fresh = uid(66)
        token = recovered.review_local_import(self.a, record, fresh, scope)
        with self.assertRaises(PresetError):
            recovered.import_reviewed(self.a, record, fresh, scope, "stale")
        recovered.import_reviewed(self.a, record, fresh, scope, token)
        self.send(recovered, self.b, full=True)
        self.assertEqual(self.b.local_options(fresh)[0].name, "Local edit while blocked")
        self.assertEqual(self.b.local_options(record), ())

    def test_paged_resume_requires_complete_valid_snapshot_after_restart(self):
        for i in range(3):
            self.save(self.a, self.b, uid(80+i), f"Name {i}", 90 + i)
        link = MemoryLink(self.a, self.b)
        manifest, pieces = make_manifest(link.offer(compare=True), size=1)
        approved = lambda candidate: candidate.id() == manifest.id()
        stage = Staging(self.b, manifest, approved)
        stage.add(pieces[0])
        with self.assertRaises(ProtocolError):
            stage.add(pieces[2])
        with self.assertRaises(ProtocolError):
            stage.commit()
        self.assertEqual(self.b.local_options(uid(80)), ())
        resumed = self.open(2)
        stage = Staging(resumed, manifest, approved)
        self.assertEqual(stage.progress()[0], 1)
        stage.add(pieces[0])
        for piece in pieces[1:]:
            stage.add(piece)
        self.assertEqual(stage.commit(), (manifest.id(), 3))
        self.assertEqual(resumed.local_options(uid(82))[0].name, "Name 2")
        self.assertEqual(resumed.policy(self.a.actor)[3], 3)

    def test_invalid_last_preset_rolls_back_valid_first_preset_from_full_compare(self):
        self.save(self.a, self.b, uid(70), "Valid", 80)
        offer = MemoryLink(self.a, self.b).offer(compare=True)
        value = PresetValue("Invalid", config(400)).wire()
        malformed = Operation(self.a.actor, 2, uid(71), (self.a.actor, self.b.actor), "create", value, ())
        fake = replace(offer, end=2, entries=offer.entries + (Entry(malformed, digest(malformed.encode()), False),))
        manifest, pages = make_manifest(fake, 1)
        stage = Staging(self.b, manifest, lambda candidate: candidate == manifest)
        for page in pages:
            stage.add(page)
        with self.assertRaises(PresetError):
            stage.commit()
        self.assertEqual(self.b.local_options(uid(70)), ())
        self.assertIsNone(self.b.policy(self.a.actor)[3])
        stage.cancel()

    def test_paged_scope_change_and_corruption_do_not_apply(self):
        self.save(self.a, self.b, uid(70), "Valid", 80)
        offer = MemoryLink(self.a, self.b).offer(compare=True)
        manifest, pages = make_manifest(offer, 1)
        stage = Staging(self.b, manifest, lambda candidate: candidate == manifest)
        stage.add(pages[0])
        with self.b.tx():
            self.b.db.execute("UPDATE s3_staged SET entry='[]'")
        with self.assertRaisesRegex(ProtocolError, "integrity"):
            stage.commit()
        stage.cancel()
        stage = Staging(self.b, manifest, lambda candidate: candidate == manifest and
                        self.a.policy(self.b.actor)[0] == manifest.scope[0])
        stage.add(pages[0])
        self.a.share(self.b.actor, uid(70), False)
        with self.assertRaises(ProtocolError):
            stage.commit()
        self.assertEqual(self.b.local_options(uid(70)), ())


if __name__ == "__main__":
    unittest.main()
