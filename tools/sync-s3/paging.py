"""Isolated, resumable full-comparison staging. No remote DB access on apply."""
from dataclasses import dataclass
import json

from replica import Operation, ProtocolError
from scoped import Entry, vector_hash

PAGE_LIMIT = 32


@dataclass(frozen=True)
class Manifest:
    source: str
    target: str
    scope: tuple
    watermark: int
    count: int
    page_size: int
    root: str

    def id(self):
        return vector_hash(vars(self))


@dataclass(frozen=True)
class Page:
    index: int
    previous: str
    entries: tuple

    def mark(self):
        return vector_hash([self.index, self.previous, self.entries])


def make_manifest(offer, size=PAGE_LIMIT):
    if not offer.complete_comparison or not 1 <= size <= PAGE_LIMIT:
        raise ProtocolError("full comparison and fixed page sizes required")
    encoded = tuple((e.operation.encode(), e.original, e.witness) for e in offer.entries)
    root = ""
    result = []
    for offset in range(0, len(encoded), size):
        page = Page(len(result), root, encoded[offset:offset + size])
        root = page.mark()
        result.append(page)
    return Manifest(offer.source, offer.target, offer.scope, offer.end, len(encoded), size, root), tuple(result)


class Staging:
    def __init__(self, library, manifest, authorized):
        self.library = library
        self.manifest = manifest
        self.authorized = authorized
        self.verify()
        if not 1 <= manifest.page_size <= PAGE_LIMIT or not 0 <= manifest.count <= 100_000:
            raise ProtocolError("comparison limit")
        library.db.executescript("""
            CREATE TABLE IF NOT EXISTS s3_snapshots(
                id TEXT PRIMARY KEY, peer TEXT NOT NULL, next_page INTEGER NOT NULL,
                count INTEGER NOT NULL, root TEXT NOT NULL, last_counter INTEGER NOT NULL
            );
            CREATE TABLE IF NOT EXISTS s3_staged(
                id TEXT NOT NULL, page INTEGER NOT NULL, entry TEXT NOT NULL, mark TEXT NOT NULL,
                PRIMARY KEY(id,page)
            );
        """)
        with library.tx():
            live = library.db.execute("SELECT id FROM s3_snapshots WHERE peer=?", (manifest.source,)).fetchall()
            if live and live != [(manifest.id(),)]:
                raise ProtocolError("explicit cancellation of the previous snapshot required")
            library.db.execute("INSERT OR IGNORE INTO s3_snapshots VALUES (?,?,0,0,'',0)",
                               (manifest.id(), manifest.source))

    def verify(self):
        self.library.check()
        local = self.library.policy(self.manifest.source)
        if (self.manifest.target != self.library.actor or local[1] or
            local[0] != self.manifest.scope[1] or not self.authorized(self.manifest) or
            self.manifest.watermark < local[5] or self.manifest.scope[0] < local[6]):
            raise ProtocolError("comparison authorization changed")

    def progress(self):
        state = self.library.db.execute("SELECT next_page,count,root,last_counter FROM s3_snapshots WHERE id=?",
                                        (self.manifest.id(),)).fetchone()
        if state is None:
            raise ProtocolError("no pending snapshot")
        return state

    def add(self, page):
        self.verify()
        expected, seen, prior, last = self.progress()
        serial = json.dumps(page.entries, ensure_ascii=False, separators=(",", ":"))
        if page.index < expected:
            stored = self.library.db.execute("SELECT entry,mark FROM s3_staged WHERE id=? AND page=?",
                                             (self.manifest.id(), page.index)).fetchone()
            if stored != (serial, page.mark()):
                raise ProtocolError("changed replayed page")
            return
        if (page.index != expected or page.previous != prior or
            len(page.entries) != min(self.manifest.page_size, self.manifest.count - seen) or not page.entries or
            len(serial.encode()) > 256_000):
            raise ProtocolError("noncontiguous or oversized page")
        for text, _, _ in page.entries:
            op = Operation.decode(text)
            if (op.author != self.manifest.source or not last < op.counter <= self.manifest.watermark or
                self.library.actor not in op.audience or not self.library.accepts_from(op.author, op) or
                any(author not in {op.author, self.library.actor} for author, _ in op.basis)):
                raise ProtocolError("entry outside authorized snapshot")
            last = op.counter
        with self.library.tx():
            self.library.db.execute("INSERT INTO s3_staged VALUES (?,?,?,?)",
                                    (self.manifest.id(), expected, serial, page.mark()))
            self.library.db.execute("UPDATE s3_snapshots SET next_page=?,count=?,root=?,last_counter=? WHERE id=?",
                                    (expected + 1, seen + len(page.entries), page.mark(), last, self.manifest.id()))

    def _delete(self):
        self.library.db.execute("DELETE FROM s3_staged WHERE id=?", (self.manifest.id(),))
        self.library.db.execute("DELETE FROM s3_snapshots WHERE id=?", (self.manifest.id(),))

    def cancel(self):
        with self.library.tx():
            self._delete()

    def commit(self):
        self.verify()
        _, seen, root, _ = self.progress()
        if (seen, root) != (self.manifest.count, self.manifest.root):
            raise ProtocolError("comparison incomplete or corrupted")
        with self.library.tx():
            self.verify()
            rows = self.library.db.execute("SELECT page,entry,mark FROM s3_staged WHERE id=? ORDER BY page",
                                           (self.manifest.id(),))
            head, count = "", 0
            for expected, (index, body, mark) in enumerate(rows):
                entries = json.loads(body)
                if index != expected or mark != Page(index, head, tuple(entries)).mark():
                    raise ProtocolError("staged page integrity")
                head = mark
                count += len(entries)
                for text, original, witness in entries:
                    self.library._merge(Entry(Operation.decode(text), original, witness))
            if (count, head) != (self.manifest.count, self.manifest.root):
                raise ProtocolError("staged manifest integrity")
            self.library.db.execute("UPDATE scopes SET seen=?,token=?,observation=MAX(observation,?),"
                                    "observed_generation=MAX(observed_generation,?) WHERE peer=?",
                                    (self.manifest.watermark, json.dumps(self.manifest.scope), self.manifest.watermark,
                                     self.manifest.scope[0], self.manifest.source))
            self.library._seal()
            self._delete()
        return self.manifest.id(), self.manifest.watermark
