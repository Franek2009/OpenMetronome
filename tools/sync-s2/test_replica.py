import dataclasses
import itertools
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from uuid import UUID

from replica import Interrupted, Operation, ProtocolError, Replica, reconcile, transfer


def uid(n):
    return str(UUID(int=n))


class ReplicationTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.root = Path(directory.name)
        self.peers = [self.device(i) for i in range(1, 5)]
        self.a, self.b, self.c, self.d = self.peers
        for source in self.peers:
            for other in self.peers:
                if source is not other:
                    source.remember(other.actor)

    def device(self, number):
        device = Replica(self.root / f"{number}.db", uid(number))
        self.addCleanup(device.close)
        return device

    def change(self, peer, record, kind, value=None, **options):
        expected = peer.projection(record)
        return peer.mutate(record, kind, value, expected=expected, **options)

    def create(self, owner, record, value, *audience):
        return self.change(owner, record, "create", value,
                           audience=(owner.actor, *(other.actor for other in audience)))

    def test_existing_collections_first_and_incremental_transfers(self):
        self.create(self.a, uid(91), "A fixture", self.b)
        self.create(self.b, uid(92), "B fixture", self.a)
        self.assertEqual(transfer(self.a, self.b), 1)
        self.assertEqual(transfer(self.b, self.a), 1)
        for record in (uid(91), uid(92)):
            self.assertEqual(self.a.projection(record), self.b.projection(record))
        self.assertEqual(transfer(self.a, self.b), 0)
        edit = self.change(self.a, uid(92), "edit", "author A edit")
        self.assertEqual(transfer(self.a, self.b), 1)
        self.assertEqual(self.b.projection(uid(92)).heads, (edit,))
        self.assertEqual(transfer(self.b, self.a), 0)

    def test_lost_ack_deduplicates_and_only_acks_offered_batches(self):
        records = [uid(100 + index) for index in range(3)]
        for record in records:
            self.create(self.a, record, "fixture", self.b)
        self.assertEqual(transfer(self.a, self.b, lose_ack=True), 3)
        self.assertEqual(self.a.cursor(self.b.actor)[1], 0)
        self.assertEqual(transfer(self.a, self.b, limit=1), 1)
        self.assertEqual(self.a.cursor(self.b.actor)[1], 1)
        self.assertEqual(transfer(self.a, self.b), 2)
        self.assertEqual(transfer(self.a, self.b), 0)
        self.assertTrue(all(len(self.b.history(record)) == 1 for record in records))
        with self.assertRaises(ProtocolError):
            self.a.acknowledge(self.b.actor, 4, offered_through=3)

    def test_parallel_edits_need_explicit_resolution_and_stale_ui_is_rejected(self):
        record = uid(90)
        self.create(self.a, record, "original", self.b)
        transfer(self.a, self.b)
        before = self.a.projection(record)
        self.change(self.a, record, "edit", "left")
        self.change(self.b, record, "edit", "right")
        transfer(self.a, self.b)
        transfer(self.b, self.a)
        state = self.a.projection(record)
        self.assertEqual(state.status, "edit-conflict")
        self.assertEqual({op.value for op in state.heads}, {"left", "right"})
        with self.assertRaises(ProtocolError):
            self.a.mutate(record, "edit", "stale view", expected=before)
        chosen = self.change(self.a, record, "edit", "user selected")
        transfer(self.a, self.b)
        self.assertEqual(self.b.projection(record).heads, (chosen,))

    def test_delete_edit_conflict_late_edit_and_explicit_restore(self):
        record = uid(90)
        self.create(self.a, record, "original", self.b, self.c)
        transfer(self.a, self.b)
        transfer(self.a, self.c)
        self.change(self.a, record, "delete")
        self.change(self.b, record, "edit", "concurrent retained")
        self.change(self.c, record, "edit", "stale offline edit")
        transfer(self.b, self.a)
        transfer(self.a, self.b)
        self.assertEqual(self.a.projection(record).status, "deletion-conflict")
        with self.assertRaises(ProtocolError):
            self.change(self.a, record, "edit", "must not resurrect")
        transfer(self.c, self.a)
        self.assertEqual(self.a.projection(record).status, "deletion-conflict")
        restored = self.change(self.a, record, "restore", "explicit revival")
        transfer(self.a, self.c)
        self.assertEqual(self.c.projection(record).status, "deletion-conflict")
        self.assertEqual(self.c.projection(record).pending, 1)
        transfer(self.b, self.c)
        self.assertEqual(self.c.projection(record).heads, (restored,))
        # Old replays and cursor reconciliation do not change a revived lineage.
        reconcile(self.b, self.a)
        self.assertEqual(self.a.projection(record).heads, (restored,))
        self.assertEqual(sum(op.kind == "delete" for op in self.a.history(record)), 1)

    def test_incoming_edit_cannot_bypass_known_tombstone(self):
        record = uid(93)
        original = self.create(self.a, record, "first", self.b)
        deletion = self.change(self.a, record, "delete")
        operation = Operation(self.b.actor, 1, record, original.audience, "edit",
                              "old import", ((self.a.actor, deletion.counter),))
        self.a.receive(self.b.actor, ((1, operation.encode()),))
        result = self.a.projection(record)
        self.assertEqual(result.status, "deleted")
        self.assertEqual(result.heads, (deletion,))
        self.assertEqual(result.pending, 1)

    def test_three_remembered_peers_keep_independent_cursors_and_scopes(self):
        first = self.create(self.b, uid(93), "B only shares with A", self.a)
        self.create(self.a, uid(94), "A explicitly shares with C", self.c)
        self.create(self.d, uid(95), "D detached history", self.a)
        transfer(self.b, self.a)
        self.change(self.a, uid(93), "edit", "valid A-B scope only")
        transfer(self.a, self.c, lose_ack=True)
        self.assertEqual(self.a.cursor(self.c.actor), (1, 0, 0))
        self.assertEqual(self.a.cursor(self.b.actor), (1, 0, 1))
        self.assertEqual(self.a.cursor(self.d.actor), (0, 0, 0))
        transfer(self.a, self.b)
        transfer(self.d, self.a)
        reconcile(self.a, self.c)
        self.assertEqual(self.c.projection(uid(93)).status, "missing")
        self.assertEqual(self.c.projection(uid(95)).status, "missing")
        self.assertEqual(self.a.cursor(self.c.actor), (1, 1, 0))
        self.assertEqual(self.a.cursor(self.b.actor), (1, 1, 1))
        with self.assertRaises(ProtocolError):
            self.c.receive(self.a.actor, ((2, first.encode()),))

    def test_reconciliation_after_loss_on_both_sides_preserves_deleted_and_local_rows(self):
        record = uid(95)
        self.create(self.a, record, "stale original", self.b)
        transfer(self.a, self.b)
        self.change(self.a, record, "delete")
        transfer(self.a, self.b)
        self.create(self.b, uid(96), "independent local record", self.a)
        for incoming in (False, True):
            peer = self.b if incoming else self.a
            other = self.a if incoming else self.b
            peer.lose_cursor(other.actor, incoming=incoming)
        reconcile(self.a, self.b)
        self.assertEqual(self.b.projection(record).status, "deleted")
        self.assertEqual(self.b.projection(uid(96)).status, "visible")
        self.assertEqual(len(self.b.history(record)), 2)

    def test_gap_tampering_invalid_second_operation_cannot_partially_commit(self):
        first = self.create(self.a, uid(95), "A", self.b)
        second = self.create(self.a, uid(96), "B", self.b)
        batch = self.a.offer(self.b.actor)
        for invalid in (
            (batch[1],),
            (batch[0], (2, dataclasses.replace(second, audience=(self.a.actor, self.c.actor)).encode())),
            (batch[0], (2, first.encode())),
        ):
            with self.assertRaises(ProtocolError):
                self.b.receive(self.a.actor, invalid)
            self.assertEqual(self.b.cursor(self.a.actor)[2], 0)
            self.assertEqual(self.b.projection(uid(95)).status, "missing")
        transfer(self.a, self.b)
        with self.assertRaises(ProtocolError):
            self.b.receive(self.a.actor, ((1, dataclasses.replace(first, value="tamper").encode()),))

    def test_interrupted_transactions_roll_back_receipts_cursors_and_author_counter(self):
        with self.assertRaises(Interrupted):
            self.a.mutate(uid(90), "create", "local batch", audience=(self.a.actor, self.b.actor), fault=True)
        first = self.create(self.a, uid(91), "committed", self.b)
        self.assertEqual(first.counter, 1)
        self.create(self.a, uid(92), "committed too", self.b)
        with self.assertRaises(Interrupted):
            self.b.receive(self.a.actor, self.a.offer(self.b.actor), fault_after=1)
        reopened = self.device(2)
        self.assertEqual(reopened.cursor(self.a.actor)[2], 0)
        self.assertEqual(reopened.projection(uid(91)).status, "missing")
        transfer(self.a, reopened)
        self.assertEqual(reopened.cursor(self.a.actor)[2], 2)

    def test_process_exit_before_commit_and_after_commit_before_ack(self):
        op = self.create(self.a, uid(90), "from isolated fixture", self.b)
        script = """
import os, sys
from pathlib import Path
from replica import Replica
peer = Replica(Path(sys.argv[1]), sys.argv[2])
fault = (lambda: os._exit(47)) if sys.argv[5] == 'before' else None
peer.receive(sys.argv[3], ((1, sys.argv[4]),), before_commit=fault)
os._exit(47)
"""
        for phase in ("before", "after"):
            result = subprocess.run([sys.executable, "-c", script, str(self.root / "2.db"),
                                     self.b.actor, self.a.actor, op.encode(), phase],
                                    cwd=Path(__file__).parent, check=False)
            self.assertEqual(result.returncode, 47)
            restarted = self.device(2)
            self.assertEqual(restarted.cursor(self.a.actor)[2], int(phase == "after"))
            self.assertEqual(len(restarted.history(uid(90))), int(phase == "after"))
        self.assertEqual(transfer(self.a, restarted), 1)
        self.assertEqual(restarted.history(uid(90)), (op,))

    def test_order_permutations_for_dependencies_crossing_three_direct_links(self):
        record = uid(97)
        self.create(self.a, record, "origin", self.b, self.c)
        transfer(self.a, self.b)
        transfer(self.a, self.c)
        self.change(self.a, record, "delete")
        self.change(self.b, record, "edit", "concurrent")
        transfer(self.b, self.a)
        restored = self.change(self.a, record, "restore", "reviewed")
        self.change(self.c, record, "edit", "independent")
        transfer(self.c, self.a)
        expected = self.a.projection(record)
        self.assertEqual(expected.status, "edit-conflict")
        self.assertIn(restored, expected.heads)
        for candidate in itertools.permutations(self.a.history(record)):
            self.assertEqual(Replica.resolve(candidate), expected)

    def test_three_offline_edits_converge_without_automatic_forwarding(self):
        record = uid(98)
        group = (self.a, self.b, self.c)
        self.create(self.a, record, "initial", self.b, self.c)
        for peer in group[1:]:
            transfer(self.a, peer)
        edited = tuple(self.change(peer, record, "edit", f"fixture revision {i}")
                       for i, peer in enumerate(group))
        for source, target in itertools.permutations(group, 2):
            self.assertEqual(transfer(source, target), 1)
        for peer in group:
            state = peer.projection(record)
            self.assertEqual(state.status, "edit-conflict")
            self.assertEqual(state.heads, edited)
            self.assertEqual(transfer(peer, self.d), 0)

    def test_identity_epoch_and_log_truncation_fail_closed(self):
        self.create(self.a, uid(91), "record", self.b)
        transfer(self.a, self.b)
        with self.assertRaises(ProtocolError):
            Replica(self.root / "1.db", uid(6))
        self.a.db.executescript("DELETE FROM outbox; UPDATE peers SET sent=0,ack=0;")
        with self.assertRaisesRegex(ProtocolError, "truncated"):
            reconcile(self.a, self.b)
        self.assertEqual(self.b.projection(uid(91)).status, "visible")


if __name__ == "__main__":
    unittest.main()
