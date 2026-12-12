"""Single-point synthetic timing and storage measurement (one process per point)."""
from pathlib import Path
import resource
import sys
from tempfile import TemporaryDirectory
from time import perf_counter
from uuid import UUID

from paging import Staging, make_manifest
from presets import Codec, PresetLibrary
from scoped import MemoryLink


def uid(n):
    return str(UUID(int=n))


def config(bpm):
    return f"version=1\nbpm={bpm}\nclickSound=WOODBLOCK"


def pss(pid):
    path = Path(f"/proc/{pid}/smaps_rollup")
    try:
        for line in path.read_text().splitlines():
            if line.startswith("Pss:"):
                return int(line.split()[1])
    except OSError:
        return None


def disk(folder):
    return tuple(sum(p.stat().st_size for p in folder.glob(pattern)) for pattern in ("*.db", "*-wal"))


records, revisions = map(int, sys.argv[1:])
samples = []
with TemporaryDirectory() as work:
    folder = Path(work)
    codec = Codec()
    source = PresetLibrary(folder / "source.db", uid(1), codec)
    target = PresetLibrary(folder / "target.db", uid(2), codec)
    try:
        source.remember(target.actor)
        target.remember(source.actor)
        codec.check("local", uid(3), "Warm JVM", config(80))
        samples.append(pss(codec.process.pid))
        start = perf_counter()
        for i in range(records):
            record = uid(100 + i)
            for rev in range(revisions):
                source.save(record, f"Fixture {i} revision {rev}", config(20 + (i + rev) % 281),
                            audience=(source.actor, target.actor), expected=source.projection(record))
        populate = perf_counter() - start
        start = perf_counter()
        manifest, pages = make_manifest(MemoryLink(source, target).offer(compare=True))
        prepare = perf_counter() - start
        stage = Staging(target, manifest, lambda current: current == manifest)
        start = perf_counter()
        for page in pages:
            stage.add(page)
        staging = perf_counter() - start
        stage_disk = disk(folder)
        samples.append(pss(codec.process.pid))
        start = perf_counter()
        stage.commit()
        apply = perf_counter() - start
        samples.append(pss(codec.process.pid))
        for peer in (source, target):
            peer.db.execute("PRAGMA wal_checkpoint(TRUNCATE)")
        final_disk, _ = disk(folder)
        assert all(source.local_options(uid(100 + i)) == target.local_options(uid(100 + i))
                   for i in range(records))
        rss = resource.getrusage(resource.RUSAGE_SELF).ru_maxrss
        print(f"presets={records} revisions_each={revisions} entries={manifest.count} pages={len(pages)} "
              f"populate_ms={populate*1000:.1f} manifest_ms={prepare*1000:.1f} "
              f"stage_ms={staging*1000:.1f} apply_ms={apply*1000:.1f} python_peak_rss_kib={rss} "
              f"jvm_pss_sample_kib={samples} staged_db_bytes={stage_disk[0]} staged_wal_bytes={stage_disk[1]} "
              f"final_db_bytes={final_disk}")
    finally:
        source.close()
        target.close()
        codec.close()
