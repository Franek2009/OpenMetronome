"""Second isolated S2 experiment. Authorization and transport are test fixtures."""
from dataclasses import dataclass, replace
import hashlib
import json

from replica import Interrupted, Operation, ProtocolError, Replica


class RecoveryRequired(ProtocolError):
    pass


class CompareRequired(ProtocolError):
    pass


def digest(value):
    return hashlib.sha256(value.encode()).hexdigest()


def vector_hash(value):
    return digest(json.dumps(value, separators=(",", ":"), sort_keys=True))


@dataclass(frozen=True)
class Entry:
    operation: Operation
    original: str
    witness: bool


@dataclass(frozen=True)
class Offer:
    source: str
    target: str
    scope: tuple
    start: int
    end: int
    complete_comparison: bool
    entries: tuple


class ScopedReplica(Replica):
    def __init__(self, path, actor):
        super().__init__(path, actor)
        self.db.executescript("""
            CREATE TABLE IF NOT EXISTS scopes(
                peer TEXT PRIMARY KEY, generation INTEGER NOT NULL DEFAULT 0,
                revoked INTEGER NOT NULL DEFAULT 0, acknowledged INTEGER NOT NULL DEFAULT 0,
                seen INTEGER, token TEXT, observation INTEGER NOT NULL DEFAULT 0,
                observed_generation INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS withdrawal(
                peer TEXT, record TEXT, PRIMARY KEY(peer,record)
            );
            CREATE TABLE IF NOT EXISTS witnesses(
                author TEXT, counter INTEGER, original TEXT NOT NULL, PRIMARY KEY(author,counter)
            );
            CREATE TABLE IF NOT EXISTS recovery(
                singleton INTEGER PRIMARY KEY CHECK(singleton=1), seal TEXT NOT NULL,
                blocked TEXT, decision TEXT, compacted INTEGER NOT NULL DEFAULT 0
            );
        """)
        with self.tx():
            if self.db.execute("SELECT 1 FROM recovery").fetchone() is None:
                observations = self.db.execute(
                    "SELECT 1 FROM scopes WHERE observation>0 OR seen>0 OR acknowledged>0").fetchone()
                previous_use = self.counter() or self._inventory() or observations
                self.db.execute("INSERT INTO recovery VALUES (1,?,?,NULL,0)",
                                (self._seal_value(), "missing-ledger" if previous_use else None))

    def remember(self, peer):
        super().remember(peer)
        with self.tx():
            self.db.execute("INSERT OR IGNORE INTO scopes(peer) VALUES (?)", (peer,))

    def _inventory(self):
        return {entry.operation.unique_id(): entry.original for entry in self.entries()}

    def _seal_value(self):
        rows = list(self.db.execute("SELECT author,counter,body FROM operations ORDER BY author,counter"))
        witnesses = list(self.db.execute("SELECT * FROM witnesses ORDER BY author,counter"))
        counter = self.db.execute("SELECT counter FROM identity").fetchone()[0]
        return vector_hash([self.actor, counter, rows, witnesses])

    def _seal(self):
        self.db.execute("UPDATE recovery SET seal=?", (self._seal_value(),))

    def block(self, reason):
        with self.tx():
            self.db.execute("UPDATE recovery SET blocked=?,decision=NULL", (reason,))

    def check(self):
        seal, blocked = self.db.execute("SELECT seal,blocked FROM recovery").fetchone()
        if blocked:
            raise RecoveryRequired(blocked)
        if seal != self._seal_value():
            self.block("lineage-integrity")
            raise RecoveryRequired("lineage-integrity")

    def mutate(self, *args, **kwargs):
        self.check()
        return super().mutate(*args, **kwargs)

    def _queue_local(self, op, text):
        # The scoped carrier indexes the author journal directly.
        self._seal()

    def policy(self, peer):
        row = self.db.execute("SELECT generation,revoked,acknowledged,seen,token,observation,observed_generation "
                              "FROM scopes WHERE peer=?", (peer,)).fetchone()
        if row is None:
            raise ProtocolError("unknown recipient")
        return row

    def share(self, peer, record, enabled):
        self.check()
        self.policy(peer)
        history = self.history(record)
        if not history or peer not in history[0].audience:
            raise ProtocolError("recipient was not authorized for this record")
        with self.tx():
            if enabled:
                change = self.db.execute("DELETE FROM withdrawal WHERE peer=? AND record=?", (peer, record))
            else:
                change = self.db.execute("INSERT OR IGNORE INTO withdrawal VALUES (?,?)", (peer, record))
            if change.rowcount:
                self.db.execute("UPDATE scopes SET generation=generation+1 WHERE peer=?", (peer,))

    def revoke(self, peer):
        self.check()
        self.policy(peer)
        with self.tx():
            self.db.execute("UPDATE scopes SET revoked=1,generation=generation+1 WHERE peer=? AND revoked=0",
                            (peer,))

    def lose_checkpoint(self, peer):
        self.policy(peer)
        with self.tx():
            self.db.execute("UPDATE scopes SET seen=NULL,token=NULL WHERE peer=?", (peer,))

    def _legacy_disabled(self, *args, **kwargs):
        raise ProtocolError("use scoped comparison and transport")

    offer = receive = acknowledge = lose_cursor = _legacy_disabled

    def entries(self, author=None):
        rows = self.db.execute(
            "SELECT o.body,w.original FROM operations o LEFT JOIN witnesses w USING(author,counter) "
            "WHERE (? IS NULL OR o.author=?) ORDER BY o.author,o.counter", (author, author))
        return tuple(Entry(Operation.decode(body), original or digest(body), original is not None)
                     for body, original in rows)

    def counter(self):
        return self.db.execute("SELECT counter FROM identity").fetchone()[0]

    def project_for_display(self, record):
        self.check()
        return self.projection(record)

    def visible_to(self, peer, op):
        # A two-party link cannot substantiate a third author's current derivative consent.
        return (peer in op.audience and self.actor in op.audience and self.accepts_from(peer, op)
                and all(author in {self.actor, peer} for author, _ in op.basis))

    def accepts_from(self, peer, op):
        return self.db.execute("SELECT 1 FROM withdrawal WHERE peer=? AND record=?",
                               (peer, op.record)).fetchone() is None

    def compact(self):
        """Keep exact causal headers and never remove a tombstone or a conflict head."""
        self.check()
        removed = 0
        with self.tx():
            by_record = {}
            for entry in self.entries():
                by_record.setdefault(entry.operation.record, []).append(entry)
            for record, entries in by_record.items():
                state = self.projection(record)
                if state.pending or any(head.value is None and head.kind != "delete" for head in state.heads):
                    continue
                for item in entries:
                    op = item.operation
                    # A direct snapshot can always include this same-author successor.
                    if (item.witness or op.kind == "delete" or op in state.heads or
                        any(revision.operation.author != op.author for revision in entries) or
                        not any(head.author == op.author and head.covers(op) for head in state.heads)):
                        continue
                    self.db.execute("INSERT INTO witnesses VALUES (?,?,?)", (*op.unique_id(), item.original))
                    self.db.execute("UPDATE operations SET body=? WHERE author=? AND counter=?",
                                    (replace(op, value=None).encode(), *op.unique_id()))
                    removed += 1
            if removed:
                self.db.execute("UPDATE recovery SET compacted=MAX(compacted,?)", (self.counter(),))
                self._seal()
        return removed

    def _merge(self, entry):
        op = entry.operation
        probe = replace(op, value="") if entry.witness else op
        probe.validate()
        if entry.witness and (op.value is not None or op.kind == "delete"):
            raise ProtocolError("invalid causal witness")
        if not entry.witness and entry.original != digest(op.encode()):
            raise ProtocolError("content digest mismatch")
        old = self.db.execute("SELECT body,original FROM operations LEFT JOIN witnesses USING(author,counter) "
                              "WHERE author=? AND counter=?", op.unique_id()).fetchone()
        if old is not None:
            existing = Operation.decode(old[0])
            if ((old[1] or digest(old[0])) != entry.original or
                replace(existing, value=None) != replace(op, value=None)):
                raise ProtocolError("conflicting operation identity")
            return
        self._insert(op, op.encode())
        if entry.witness:
            self.db.execute("INSERT INTO witnesses VALUES (?,?,?)", (*op.unique_id(), entry.original))

    def recover_review(self, reference):
        """Read-only comparison. Never installs the reference's records."""
        reference.check()
        if self.policy(reference.actor)[1] or reference.policy(self.actor)[1]:
            raise RecoveryRequired("reference grant revoked")
        local = self._inventory()
        shared = lambda replica, other: {
            entry.operation.unique_id(): entry.original for entry in replica.entries()
            if other.actor in entry.operation.audience and replica.actor in entry.operation.audience
            and replica.accepts_from(other.actor, entry.operation)
            and other.accepts_from(replica.actor, entry.operation)
            and all(author in {replica.actor, other.actor} for author, _ in entry.operation.basis)
        }
        local_shared = shared(self, reference)
        remote_shared = shared(reference, self)
        seal = self.db.execute("SELECT seal,blocked FROM recovery").fetchone()
        equivalent = (seal[1] == "restore-review" and bool(local_shared) and
                      local_shared == local == remote_shared and
                      seal[0] == self._seal_value() and
                      reference.policy(self.actor)[5] <= self.counter())
        scope = (self.actor, self.policy(reference.actor), reference.actor, reference.policy(self.actor))
        return vector_hash([seal, scope, sorted(local_shared.items()), sorted(remote_shared.items()),
                            equivalent]), equivalent

    def decide(self, reference, review, *, accept_equivalent=False):
        actual, equivalent = self.recover_review(reference)
        if actual != review:
            raise RecoveryRequired("review changed")
        if accept_equivalent and not equivalent:
            raise RecoveryRequired("original lineage remains uncertain")
        with self.tx():
            if accept_equivalent:
                self.db.execute("UPDATE recovery SET blocked=NULL,decision=?", (review,))
            else:
                self.db.execute("UPDATE recovery SET decision=?", (review,))


class MemoryLink:
    def __init__(self, source, target):
        self.source, self.target = source, target

    def _token(self):
        src, dst = self.source, self.target
        src.check()
        dst.check()
        sent, received = src.policy(dst.actor), dst.policy(src.actor)
        if sent[1] or received[1]:
            raise ProtocolError("device access revoked")
        source_regressed = (received[5] > src.counter() or received[6] > sent[0]
                            or received[2] > sent[5])
        target_regressed = (sent[5] > dst.counter() or sent[6] > received[0]
                            or sent[2] > received[5])
        if source_regressed or target_regressed:
            if source_regressed:
                src.block("counter-regression")
            if target_regressed:
                dst.block("counter-regression")
            raise RecoveryRequired("counter-regression")
        return sent[0], received[0]

    def offer(self, *, compare=False):
        src, dst = self.source, self.target
        token = self._token()
        sent, received = src.policy(dst.actor), dst.policy(src.actor)
        start = min(sent[2], received[3] or 0)
        floor = src.db.execute("SELECT compacted FROM recovery").fetchone()[0]
        if not compare and (received[3] is None or received[4] != json.dumps(token) or start < floor):
            bad = "retention" if start < floor else "scope-or-cursor"
            raise CompareRequired(bad)
        if compare:
            start = 0
        end = src.counter() if compare else min(src.counter(), start + Replica.BATCH_LIMIT)
        return Offer(src.actor, dst.actor, token, start, end, compare, self._entries(start, end))

    def _entries(self, start, end):
        src, dst = self.source, self.target
        return tuple(entry for entry in src.entries(src.actor)
                     if start < entry.operation.counter <= end
                     and src.visible_to(dst.actor, entry.operation)
                     and dst.accepts_from(src.actor, entry.operation))

    def deliver(self, batch, *, lose_ack=False, cut=None):
        src, dst = self.source, self.target
        if batch.scope != self._token():
            raise CompareRequired("scope changed since offer")
        if (batch.source, batch.target) != (src.actor, dst.actor):
            raise ProtocolError("offer belongs to another relation")
        current = self.offer(compare=batch.complete_comparison)
        received = dst.policy(src.actor)[3] or 0
        if not (0 <= batch.start <= batch.end <= current.end and
                (batch.start == current.start or batch.end <= received) and
                batch.entries == self._entries(batch.start, batch.end)):
            raise CompareRequired("offer or source inventory changed")
        with dst.tx():
            for entry in batch.entries:
                dst._merge(entry)
            dst.db.execute("UPDATE scopes SET seen=MAX(COALESCE(seen,0),?),token=?,"
                           "observation=MAX(observation,?),observed_generation=MAX(observed_generation,?) WHERE peer=?",
                           (batch.end, json.dumps(batch.scope), batch.end, batch.scope[0], src.actor))
            dst._seal()
            if cut == "before":
                raise Interrupted("before compared batch commit")
        if cut == "after":
            raise Interrupted("after commit before ACK")
        if not lose_ack:
            with src.tx():
                src.db.execute("UPDATE scopes SET acknowledged=MAX(acknowledged,?) WHERE peer=?",
                               (batch.end, dst.actor))
