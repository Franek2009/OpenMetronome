"""Repeatable sizing example for the synthetic prototype, with fresh SQLite files."""
from pathlib import Path
from tempfile import TemporaryDirectory
from time import perf_counter
from uuid import UUID

from scoped import MemoryLink, ScopedReplica


def uid(number):
    return str(UUID(int=number))


def size(peer, path):
    peer.db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
    peer.db.execute("VACUUM")
    peer.db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
    return path.stat().st_size


with TemporaryDirectory() as work:
    folder = Path(work)
    body = "p" * 2048
    for records in (40, 100):
        source_file = folder / f"source-{records}.db"
        source = ScopedReplica(source_file, uid(1))
        peer = ScopedReplica(folder / f"target-{records}.db", uid(2))
        source.remember(peer.actor)
        peer.remember(source.actor)
        for index in range(records):
            record = uid(1000 + index)
            source.mutate(record, "create", body, audience=(source.actor, peer.actor))
            for edit in range(3):
                source.mutate(record, "edit", body + str(edit), expected=source.projection(record))
            if index % 4 == 0:
                source.mutate(record, "delete", expected=source.projection(record))
        before = size(source, source_file)
        start = perf_counter()
        compacted = source.compact()
        elapsed = (perf_counter() - start) * 1000
        after = size(source, source_file)
        entries = len(source.entries())
        tombstones = sum(e.operation.kind == "delete" for e in source.entries())
        link = MemoryLink(source, peer)
        start = perf_counter()
        link.deliver(link.offer(compare=True))
        compared = (perf_counter() - start) * 1000
        assert entries == len(peer.entries())
        assert all(source.projection(uid(1000 + i)).status == peer.projection(uid(1000 + i)).status
                   for i in range(records))
        print(f"records={records} operations={entries} witnesses={compacted} tombstones={tombstones} "
              f"sqlite_before_bytes={before} sqlite_after_bytes={after} compact_ms={elapsed:.1f} "
              f"compare_ms={compared:.1f}")
        peer.close()
        source.close()
