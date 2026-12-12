from pathlib import Path
import random
from tempfile import TemporaryDirectory
import unittest

from replica import Interrupted, ProtocolError
from scoped import CompareRequired, MemoryLink, RecoveryRequired, ScopedReplica
from test_replica import uid


class ScopeRetentionTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.directory = Path(directory.name)
        self.a, self.b, self.c = (self.open(i) for i in (1, 2, 3))
        for first in (self.a, self.b, self.c):
            for second in (self.a, self.b, self.c):
                if first is not second:
                    first.remember(second.actor)

    def open(self, number):
        peer = ScopedReplica(self.directory / str(number), uid(number))
        self.addCleanup(peer.close)
        return peer

    def change(self, peer, record, kind, value=None, targets=()):
        audience = (peer.actor, *(target.actor for target in targets))
        return peer.mutate(record, kind, value, audience=audience, expected=peer.projection(record))

    def sync(self, first, second, *, compare=False):
        link = MemoryLink(first, second)
        link.deliver(link.offer(compare=compare))

    def test_withdraw_bilateral_retention_and_reshare_with_offline_conflict(self):
        record = uid(72)
        other = uid(73)
        self.change(self.a, record, "create", "base", (self.b, self.c))
        self.sync(self.a, self.b, compare=True)
        self.sync(self.b, self.a, compare=True)
        self.sync(self.a, self.c, compare=True)
        stale = MemoryLink(self.a, self.b).offer()
        self.a.share(self.b.actor, record, False)
        with self.assertRaises(CompareRequired):
            MemoryLink(self.a, self.b).deliver(stale)
        self.assertEqual(self.b.projection(record).heads[0].value, "base")
        self.change(self.a, record, "edit", "left")
        self.change(self.b, record, "edit", "right")
        self.change(self.a, other, "create", "still shared", (self.b,))
        self.sync(self.a, self.b, compare=True)
        self.sync(self.b, self.a, compare=True)
        self.sync(self.a, self.c)
        self.assertEqual(self.c.projection(record).heads[0].value, "left")
        self.assertEqual(self.b.projection(record).heads[0].value, "right")
        self.assertEqual(self.a.projection(record).heads[0].value, "left")
        self.assertEqual(self.b.projection(other).heads[0].value, "still shared")
        self.a.share(self.b.actor, record, True)
        with self.assertRaises(CompareRequired):
            MemoryLink(self.a, self.b).offer()
        self.sync(self.a, self.b, compare=True)
        self.sync(self.b, self.a, compare=True)
        self.assertEqual(self.a.projection(record), self.b.projection(record))
        self.assertEqual(self.b.projection(record).status, "edit-conflict")
        # A cross-peer resolution depending on B cannot become a disclosure to C.
        self.change(self.a, record, "edit", "resolved using both revisions")
        self.sync(self.a, self.c)
        self.assertEqual(self.c.projection(record).heads[0].value, "left")

    def test_withdrawal_is_not_delete_and_revocation_is_not_a_record_operation(self):
        hidden, shared = uid(91), uid(92)
        for record in (hidden, shared):
            self.change(self.a, record, "create", "stored", (self.b,))
        self.sync(self.a, self.b, compare=True)
        self.a.share(self.b.actor, hidden, False)
        self.change(self.a, hidden, "delete")
        self.change(self.a, shared, "delete")
        self.sync(self.a, self.b, compare=True)
        self.assertEqual(self.b.projection(hidden).status, "visible")
        self.assertEqual(self.b.projection(shared).status, "deleted")
        self.a.share(self.b.actor, hidden, True)
        self.sync(self.a, self.b, compare=True)
        self.assertEqual(self.b.projection(hidden).status, "deleted")
        self.a.revoke(self.b.actor)
        with self.assertRaisesRegex(ProtocolError, "revoked"):
            self.sync(self.b, self.a, compare=True)
        self.assertEqual(self.b.projection(hidden).status, "deleted")

    def test_cursor_loss_requires_full_comparison_and_never_treats_absence_as_delete(self):
        one, two = uid(31), uid(32)
        self.change(self.a, one, "create", "base", (self.b,))
        self.change(self.b, two, "create", "unrelated", (self.a,))
        self.sync(self.a, self.b, compare=True)
        self.change(self.a, one, "delete")
        self.b.lose_checkpoint(self.a.actor)
        with self.assertRaises(CompareRequired):
            self.sync(self.a, self.b)
        self.sync(self.a, self.b, compare=True)
        self.assertEqual(self.b.projection(one).status, "deleted")
        self.assertEqual(self.b.projection(two).heads[0].value, "unrelated")

    def test_stale_copy_epoch_regression_and_missing_tombstone_fail_closed(self):
        record = uid(45)
        self.change(self.a, record, "create", "old", (self.b,))
        old = ScopedReplica(self.directory / "old", self.a.actor)
        self.addCleanup(old.close)
        self.a.db.backup(old.db)
        self.change(self.a, record, "delete")
        self.sync(self.a, self.b, compare=True)
        with self.assertRaisesRegex(RecoveryRequired, "counter-regression"):
            self.sync(old, self.b, compare=True)
        reviewed, equivalent = old.recover_review(self.b)
        self.assertFalse(equivalent)
        old.decide(self.b, reviewed)
        with self.assertRaises(RecoveryRequired):
            old.decide(self.b, reviewed, accept_equivalent=True)
        with self.assertRaises(RecoveryRequired):
            old.project_for_display(record)
        self.assertEqual(self.b.project_for_display(record).status, "deleted")
        with self.b.tx():
            self.b.db.execute("DELETE FROM operations WHERE author=? AND counter=2", (self.a.actor,))
        with self.assertRaisesRegex(RecoveryRequired, "integrity"):
            self.sync(self.a, self.b, compare=True)

    def test_old_receive_only_copy_cannot_drop_an_acknowledged_tombstone(self):
        record = uid(46)
        self.change(self.a, record, "create", "base", (self.b,))
        self.sync(self.a, self.b, compare=True)
        old = ScopedReplica(self.directory / "old-receiver", self.b.actor)
        self.addCleanup(old.close)
        self.b.db.backup(old.db)
        self.change(self.a, record, "delete")
        self.sync(self.a, self.b)
        self.assertEqual(old.counter(), self.b.counter())
        with self.assertRaisesRegex(RecoveryRequired, "counter-regression"):
            self.sync(self.a, old, compare=True)
        with self.assertRaises(RecoveryRequired):
            old.project_for_display(record)

    def test_old_scope_cannot_reopen_after_its_withdrawal_was_seen(self):
        record = uid(48)
        self.change(self.a, record, "create", "base", (self.b,))
        self.sync(self.a, self.b, compare=True)
        old = ScopedReplica(self.directory / "old-policy", self.a.actor)
        self.addCleanup(old.close)
        self.a.db.backup(old.db)
        self.a.share(self.b.actor, record, False)
        self.sync(self.a, self.b, compare=True)
        self.assertEqual(old.counter(), self.a.counter())
        with self.assertRaisesRegex(RecoveryRequired, "counter-regression"):
            self.sync(old, self.b, compare=True)
        self.assertEqual(self.b.projection(record).status, "visible")

    def test_exact_restore_review_is_bound_to_compared_state(self):
        record = uid(47)
        self.change(self.a, record, "create", "old", (self.b,))
        self.change(self.a, record, "delete")
        self.sync(self.a, self.b, compare=True)
        self.a.block("restore-review")
        reviewed, equivalent = self.a.recover_review(self.b)
        self.assertTrue(equivalent)
        with self.assertRaises(RecoveryRequired):
            self.a.decide(self.b, "old UI token", accept_equivalent=True)
        self.a.decide(self.b, reviewed, accept_equivalent=True)
        self.assertEqual(self.a.project_for_display(record).status, "deleted")

    def test_compaction_replays_causal_witnesses_preserving_tombstones_and_conflicts(self):
        compacted, conflict = uid(51), uid(52)
        self.change(self.a, compacted, "create", "payload" * 300, (self.b, self.c))
        self.change(self.a, conflict, "create", "conflict base", (self.b,))
        self.sync(self.a, self.b, compare=True)
        self.change(self.a, compacted, "edit", "old second")
        self.change(self.a, compacted, "delete")
        self.change(self.a, conflict, "edit", "left")
        self.change(self.b, conflict, "edit", "right")
        self.sync(self.b, self.a, compare=True)
        self.assertEqual(self.a.compact(), 2)
        with self.assertRaisesRegex(CompareRequired, "retention"):
            self.sync(self.a, self.b)
        self.sync(self.a, self.b, compare=True)
        self.assertEqual(self.b.projection(compacted).status, "deleted")
        self.assertEqual(self.a.projection(conflict), self.b.projection(conflict))
        self.assertEqual(self.b.projection(conflict).status, "edit-conflict")
        reused_epoch = ScopedReplica(self.directory / "fresh", self.b.actor)
        self.addCleanup(reused_epoch.close)
        reused_epoch.remember(self.a.actor)
        with self.assertRaisesRegex(RecoveryRequired, "counter-regression"):
            self.sync(self.a, reused_epoch, compare=True)
        fresh = self.c
        self.sync(self.a, fresh, compare=True)
        self.assertEqual(fresh.projection(compacted).status, "deleted")
        self.assertEqual(fresh.projection(compacted).pending, 0)
        self.assertEqual(sum(entry.witness for entry in fresh.entries()), 2)

    def test_duplicate_and_interrupted_delivery_preserve_cut_boundaries(self):
        record = uid(56)
        self.change(self.a, record, "create", "base", (self.b,))
        link = MemoryLink(self.a, self.b)
        offer = link.offer(compare=True)
        with self.assertRaises(Interrupted):
            link.deliver(offer, cut="before")
        self.assertEqual(self.b.projection(record).status, "missing")
        with self.assertRaises(Interrupted):
            link.deliver(offer, cut="after")
        self.assertEqual(self.b.projection(record).status, "visible")
        link.deliver(offer)
        link.deliver(offer)
        self.assertEqual(len(self.b.history(record)), 1)

    def test_three_links_deliver_in_different_order_without_sharing_derivatives(self):
        for seed in range(10):
            rng = random.Random(seed)
            records = [uid(2000 + seed * 3 + index) for index in range(3)]
            devices = (self.a, self.b, self.c)
            for record, author in zip(records, devices):
                self.change(author, record, "create", f"only from {author.actor}",
                            tuple(peer for peer in devices if peer is not author))
            links = [MemoryLink(sender, recipient) for sender in devices for recipient in devices
                     if sender is not recipient]
            pending = [(link, link.offer(compare=True)) for link in links]
            rng.shuffle(pending)
            for link, offer in pending:
                if rng.randrange(2):
                    with self.assertRaises(Interrupted):
                        link.deliver(offer, cut="after")
                link.deliver(offer)
            for record in records:
                self.assertEqual(self.a.projection(record), self.b.projection(record))
                self.assertEqual(self.a.projection(record), self.c.projection(record))

    def test_seeded_schedules_converge_without_dropping_conflict_heads(self):
        for seed in range(20):
            with self.subTest(seed=seed):
                rng = random.Random(seed)
                record = uid(500 + seed)
                self.change(self.a, record, "create", "origin", (self.b,))
                self.sync(self.a, self.b, compare=True)
                direction = [(self.a, self.b), (self.b, self.a)]
                self.change(self.a, record, "edit", f"left {seed}")
                self.change(self.b, record, "delete" if seed % 2 else "edit",
                            None if seed % 2 else f"right {seed}")
                rng.shuffle(direction)
                for src, dst in direction * 2:
                    link = MemoryLink(src, dst)
                    if rng.randrange(2):
                        dst.lose_checkpoint(src.actor)
                    try:
                        offer = link.offer()
                    except CompareRequired:
                        offer = link.offer(compare=True)
                    cut = rng.choice(("before", "after", None))
                    try:
                        link.deliver(offer, cut=cut, lose_ack=True)
                    except Interrupted:
                        pass
                    link.deliver(offer)
                    if rng.randrange(2):
                        link.deliver(offer)
                state = self.a.projection(record)
                self.assertEqual(state, self.b.projection(record))
                self.assertEqual(state.status, "deletion-conflict" if seed % 2 else "edit-conflict")
                self.assertEqual(len(state.heads), 2)
