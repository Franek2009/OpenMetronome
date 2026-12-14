"""Isolated replication model. Network and application modules are absent."""
from contextlib import contextmanager
from dataclasses import dataclass
import json
from pathlib import Path
import sqlite3
from uuid import UUID


class ProtocolError(ValueError):
    pass


class Interrupted(RuntimeError):
    pass


def canonical_uuid(value):
    if str(UUID(value)) != value:
        raise ProtocolError("noncanonical UUID")


@dataclass(frozen=True)
class Operation:
    author: str
    counter: int
    record: str
    audience: tuple
    kind: str
    value: str | None
    basis: tuple

    def unique_id(self):
        return self.author, self.counter

    def covers(self, prior):
        return dict(self.basis).get(prior.author, 0) >= prior.counter

    def encode(self):
        return json.dumps(vars(self), ensure_ascii=False, sort_keys=True, separators=(",", ":"))

    @classmethod
    def decode(cls, text):
        data = json.loads(text)
        data["audience"] = tuple(data["audience"])
        data["basis"] = tuple(tuple(entry) for entry in data["basis"])
        return cls(**data)

    def validate(self):
        canonical_uuid(self.author)
        canonical_uuid(self.record)
        if type(self.counter) is not int or not 1 <= self.counter < 2**63:
            raise ProtocolError("operation counter")
        if tuple(sorted(set(self.audience))) != self.audience or not 2 <= len(self.audience) <= 3:
            raise ProtocolError("canonical audience")
        for member in self.audience:
            canonical_uuid(member)
        if self.author not in self.audience:
            raise ProtocolError("author outside audience")
        actors = tuple(author for author, _ in self.basis)
        if tuple(sorted(set(actors))) != actors:
            raise ProtocolError("canonical basis")
        for actor, counter in self.basis:
            if actor not in self.audience or type(counter) is not int or not 1 <= counter < 2**63:
                raise ProtocolError("invalid causal dependency")
            if actor == self.author and counter >= self.counter:
                raise ProtocolError("self dependency")
        if self.kind == "delete":
            if self.value is not None:
                raise ProtocolError("delete carries a value")
        elif self.kind not in {"create", "edit", "restore"} or not isinstance(self.value, str):
            raise ProtocolError("invalid record operation")
        elif len(self.value.encode()) > 4096:
            raise ProtocolError("record exceeds limit")
        if (self.kind == "create") != (not self.basis):
            raise ProtocolError("missing or unexpected basis")


@dataclass(frozen=True)
class Projection:
    status: str
    heads: tuple = ()
    pending: int = 0


class Replica:
    BATCH_LIMIT = 64

    def __init__(self, path: Path, actor: str):
        canonical_uuid(actor)
        self.actor = actor
        self.db = sqlite3.connect(path)
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.execute("PRAGMA synchronous=FULL")
        self.db.executescript("""
            CREATE TABLE IF NOT EXISTS identity(actor TEXT PRIMARY KEY, counter INTEGER NOT NULL);
            CREATE TABLE IF NOT EXISTS peers(
                actor TEXT PRIMARY KEY, sent INTEGER NOT NULL DEFAULT 0,
                ack INTEGER NOT NULL DEFAULT 0, received INTEGER NOT NULL DEFAULT 0
            );
            CREATE TABLE IF NOT EXISTS operations(
                author TEXT NOT NULL, counter INTEGER NOT NULL, record TEXT NOT NULL,
                body TEXT NOT NULL, PRIMARY KEY(author,counter)
            );
            CREATE INDEX IF NOT EXISTS operations_record ON operations(record);
            CREATE TABLE IF NOT EXISTS outbox(
                peer TEXT NOT NULL, seq INTEGER NOT NULL, body TEXT NOT NULL, PRIMARY KEY(peer,seq)
            );
            CREATE TABLE IF NOT EXISTS receipts(
                peer TEXT NOT NULL, seq INTEGER NOT NULL, counter INTEGER NOT NULL, body TEXT NOT NULL,
                PRIMARY KEY(peer,seq), UNIQUE(peer,counter)
            );
        """)
        try:
            with self.tx():
                row = self.db.execute("SELECT actor FROM identity").fetchone()
                if row is None:
                    self.db.execute("INSERT INTO identity VALUES (?,0)", (actor,))
                elif row[0] != actor:
                    raise ProtocolError("database belongs to another installation epoch")
        except BaseException:
            self.db.close()
            raise

    def close(self):
        self.db.close()

    @contextmanager
    def tx(self):
        self.db.execute("BEGIN IMMEDIATE")
        try:
            yield
            self.db.commit()
        except BaseException:
            self.db.rollback()
            raise

    def remember(self, peer):
        canonical_uuid(peer)
        if peer == self.actor:
            raise ProtocolError("self peer")
        with self.tx():
            self.db.execute("INSERT OR IGNORE INTO peers(actor) VALUES (?)", (peer,))

    def cursor(self, peer):
        row = self.db.execute("SELECT sent,ack,received FROM peers WHERE actor=?", (peer,)).fetchone()
        if row is None:
            raise ProtocolError("unknown peer")
        return row

    def history(self, record):
        return tuple(Operation.decode(body) for (body,) in self.db.execute(
            "SELECT body FROM operations WHERE record=? ORDER BY author,counter", (record,)))

    @staticmethod
    def resolve(ops):
        ready = {}
        # An op can precede its direct causal dependencies across different links.
        remaining = list(ops)
        while remaining:
            deferred = []
            for op in remaining:
                if all(dot in ready for dot in op.basis):
                    dependencies = [ready[dot] for dot in op.basis]
                    if any(dep.audience != op.audience or any(
                        dict(op.basis).get(actor, 0) < counter
                        for actor, counter in dep.basis) for dep in dependencies):
                        deferred.append(op)
                    else:
                        ready[op.unique_id()] = op
                else:
                    deferred.append(op)
            if len(deferred) == len(remaining):
                break
            remaining = deferred
        admitted = tuple(ready.values())
        deletes = tuple(op for op in admitted if op.kind == "delete")
        restores = tuple(op for op in admitted if op.kind == "restore"
                         and any(op.covers(tombstone) for tombstone in deletes))
        legal = tuple(op for op in admitted if op.kind in {"create", "delete"} or op in restores
                      or (op.kind == "edit" and all(
                          not op.covers(tombstone) or any(
                              op.covers(revival) and revival.covers(tombstone) for revival in restores)
                          for tombstone in deletes)))
        heads = tuple(op for op in legal if not any(other.covers(op) for other in legal))
        pending = len(ops) - len(legal)
        if not heads:
            return Projection("pending" if pending else "missing", pending=pending)
        dead = any(op.kind == "delete" for op in heads)
        if dead:
            status = "deleted" if all(op.kind == "delete" for op in heads) else "deletion-conflict"
        else:
            status = "visible" if len(heads) == 1 else "edit-conflict"
        return Projection(status, tuple(sorted(heads, key=Operation.unique_id)), pending)

    def projection(self, record):
        return self.resolve(self.history(record))

    def _insert(self, op, text):
        prior = self.db.execute("SELECT body FROM operations WHERE author=? AND counter=?",
                                op.unique_id()).fetchone()
        if prior is not None:
            if prior[0] != text:
                raise ProtocolError("same operation ID with different content")
            return
        old = self.history(op.record)
        if any(previous.audience != op.audience for previous in old):
            raise ProtocolError("immutable record audience")
        if any(previous.author == op.author and
               ((previous.counter < op.counter and not op.covers(previous)) or
                (previous.counter > op.counter and not previous.covers(op)))
               for previous in old):
            raise ProtocolError("forked author history for one record")
        self.db.execute("INSERT INTO operations VALUES (?,?,?,?)",
                        (*op.unique_id(), op.record, text))

    def mutate(self, record, kind, value=None, *, audience=(), expected=None, fault=False):
        with self.tx():
            old = self.history(record)
            state = self.resolve(old)
            if kind == "create":
                if old:
                    raise ProtocolError("record identity already exists")
                for peer in audience:
                    if peer != self.actor:
                        self.cursor(peer)
            else:
                if not old or state.pending:
                    raise ProtocolError("missing or unresolved causal history")
                if expected != state:
                    raise ProtocolError("stale revision or missing user confirmation")
                audience = old[0].audience
                dead = any(head.kind == "delete" for head in state.heads)
                if (kind == "restore" and not dead) or (kind == "edit" and dead):
                    raise ProtocolError("explicit restore is required for tombstones")
            basis = {}
            for op in old:
                basis[op.author] = max(basis.get(op.author, 0), op.counter)
            counter = self.db.execute("SELECT counter FROM identity").fetchone()[0] + 1
            op = Operation(self.actor, counter, record, tuple(sorted(audience)), kind,
                           value, tuple(sorted(basis.items())))
            op.validate()
            text = op.encode()
            self._insert(op, text)
            self.db.execute("UPDATE identity SET counter=?", (counter,))
            self._queue_local(op, text)
            if fault:
                raise Interrupted("before author commit")
            return op

    def _queue_local(self, op, text):
        for peer in op.audience:
            if peer == self.actor:
                continue
            seq = self.cursor(peer)[0] + 1
            self.db.execute("INSERT INTO outbox VALUES (?,?,?)", (peer, seq, text))
            self.db.execute("UPDATE peers SET sent=? WHERE actor=?", (seq, peer))

    def offer(self, peer, *, start=None, limit=BATCH_LIMIT):
        if not 1 <= limit <= self.BATCH_LIMIT:
            raise ProtocolError("batch limit")
        sent, ack, _ = self.cursor(peer)
        offset = ack if start is None else start
        if not 0 <= offset <= sent:
            raise ProtocolError("offset outside retained stream")
        return tuple(self.db.execute("SELECT seq,body FROM outbox WHERE peer=? AND seq>? "
                                     "ORDER BY seq LIMIT ?", (peer, offset, limit)))

    def receive(self, peer, batch, *, fault_after=None, before_commit=None):
        if len(batch) > self.BATCH_LIMIT:
            raise ProtocolError("batch limit")
        with self.tx():
            _, _, received = self.cursor(peer)
            for index, (seq, body) in enumerate(batch, 1):
                if type(seq) is not int or seq <= 0 or len(body.encode()) > 28_000:
                    raise ProtocolError("frame limit")
                if index > 1 and seq != batch[index - 2][0] + 1:
                    raise ProtocolError("batch is not contiguous")
                op = Operation.decode(body)
                op.validate()
                if body != op.encode() or op.author != peer or self.actor not in op.audience:
                    raise ProtocolError("noncanonical or unauthorized forwarding")
                if seq > received + 1:
                    raise ProtocolError("gap requires reconciliation")
                prior = self.db.execute("SELECT body FROM receipts WHERE peer=? AND seq=?",
                                        (peer, seq)).fetchone()
                if prior is not None and prior[0] != body:
                    raise ProtocolError("changed contents at received offset")
                if seq <= received and prior is None:
                    raise ProtocolError("missing receipt for acknowledged offset")
                old_offset = self.db.execute("SELECT seq FROM receipts WHERE peer=? AND counter=?",
                                             (peer, op.counter)).fetchone()
                if old_offset is not None and old_offset[0] != seq:
                    raise ProtocolError("operation ID reused at a different stream offset")
                self._insert(op, body)
                self.db.execute("INSERT OR IGNORE INTO receipts VALUES (?,?,?,?)",
                                (peer, seq, op.counter, body))
                received = max(received, seq)
                if index == fault_after:
                    raise Interrupted("before receive commit")
            self.db.execute("UPDATE peers SET received=? WHERE actor=?", (received, peer))
            if before_commit is not None:
                before_commit()
            return received

    def acknowledge(self, peer, received, *, offered_through):
        with self.tx():
            sent, ack, _ = self.cursor(peer)
            if not 0 <= received <= offered_through <= sent:
                raise ProtocolError("ACK outside this offer")
            self.db.execute("UPDATE peers SET ack=? WHERE actor=?", (max(received, ack), peer))

    def lose_cursor(self, peer, *, incoming):
        """Fixture models a lost cursor separately from durable receipts and history."""
        with self.tx():
            self.cursor(peer)
            name = "received" if incoming else "ack"
            self.db.execute(f"UPDATE peers SET {name}=0 WHERE actor=?", (peer,))


def transfer(source, destination, *, lose_ack=False, limit=Replica.BATCH_LIMIT):
    """Memory-only carrier. Caller supplies an already authorized peer pair."""
    batch = source.offer(destination.actor, limit=limit)
    if not batch:
        if source.cursor(destination.actor)[1] != destination.cursor(source.actor)[2]:
            raise ProtocolError("cursor disagreement requires reconciliation")
        return 0
    received = destination.receive(source.actor, batch)
    if not lose_ack:
        # Receiver can be ahead after a previous ACK was lost. This ACK covers this offer.
        source.acknowledge(destination.actor, min(received, batch[-1][0]), offered_through=batch[-1][0])
    return len(batch)


def reconcile(source, destination):
    """Full replay without treating absence as deletion or trusting an old cursor."""
    cursor = 0
    while batch := source.offer(destination.actor, start=cursor):
        received = destination.receive(source.actor, batch)
        cursor = batch[-1][0]
        source.acknowledge(destination.actor, min(received, cursor), offered_through=cursor)
    if destination.cursor(source.actor)[2] != cursor:
        raise ProtocolError("peer journal was truncated; explicit epoch recovery required")
