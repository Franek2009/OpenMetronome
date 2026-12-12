"""Preset library fixture over S2. Its JVM child communicates through stdio only."""
from base64 import b64decode, b64encode
from dataclasses import dataclass
import json
import os
from pathlib import Path
import subprocess

from replica import ProtocolError, canonical_uuid
from scoped import RecoveryRequired, ScopedReplica, vector_hash


class PresetError(ProtocolError):
    pass


class Codec:
    def __init__(self):
        runtime = str(Path(os.environ["S3_BUILD"]) / "codec.jar")
        self.process = subprocess.Popen(
            [os.environ["S3_JAVA"], "-XX:+DisableAttachMechanism", "-cp", runtime + os.pathsep + os.environ["S3_STDLIB"],
             "sync.s3.PresetCodecProbeKt"],
            stdin=subprocess.PIPE, stdout=subprocess.PIPE,
            encoding="ascii", text=True,
        )

    def close(self):
        try:
            self.process.stdin.close()
            self.process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.process.kill()
            self.process.wait()
        finally:
            self.process.stdout.close()

    def check(self, mode, record, name, config, sample=""):
        args = (mode, record, name, config, sample)
        line = "\t".join(b64encode(value.encode()).decode("ascii") for value in args)
        if len(line) > 100_000:
            raise PresetError("request exceeds codec fixture limit")
        self.process.stdin.write(line + "\n")
        self.process.stdin.flush()
        result = self.process.stdout.readline().rstrip("\n")
        if result == "REJECTED":
            raise PresetError("configuration or preset rejected by Kotlin validation")
        if not result:
            raise RuntimeError("codec fixture did not respond")
        status, label, payload = (b64decode(field, validate=True).decode() for field in result.split("\t"))
        return status, PresetValue(label, payload)


@dataclass(frozen=True)
class PresetValue:
    name: str
    config: str

    def wire(self):
        return json.dumps([self.name, self.config], ensure_ascii=False, separators=(",", ":"))

    @classmethod
    def parse(cls, body):
        try:
            data = json.loads(body)
            if (not isinstance(data, list) or len(data) != 2 or
                not all(isinstance(value, str) for value in data)):
                raise ValueError("preset envelope")
            value = cls(*data)
            if value.wire() != body:
                raise ValueError("noncanonical envelope")
            return value
        except (ValueError, TypeError) as problem:
            raise PresetError("invalid preset envelope") from problem


class PresetLibrary(ScopedReplica):
    def __init__(self, path, actor, codec):
        self.codec = codec
        super().__init__(path, actor)
        self.db.execute("""CREATE TABLE IF NOT EXISTS local_preset(
            record TEXT PRIMARY KEY, payload TEXT, reason TEXT NOT NULL, audience TEXT NOT NULL
        )""")

    def get_local(self, record):
        return self.db.execute("SELECT payload,reason,audience FROM local_preset WHERE record=?",
                               (record,)).fetchone()

    def accepts_from(self, peer, op):
        return self.get_local(op.record) is None and super().accepts_from(peer, op)

    def _scope_changed(self, audience):
        self.db.executemany("UPDATE scopes SET generation=generation+1 WHERE peer=?",
                            ((peer,) for peer in audience if peer != self.actor))

    def _shadow(self, record, value, reason, audience):
        old = self.get_local(record)
        with self.tx():
            self.db.execute("INSERT OR REPLACE INTO local_preset VALUES (?,?,?,?)",
                            (record, value.wire() if value else None, reason, json.dumps(audience)))
            if old is None:
                self._scope_changed(audience)

    def pause_for_recovery(self, reason):
        self.block(reason)

    def local_options(self, record):
        shadow = self.get_local(record)
        if shadow is not None:
            return (PresetValue.parse(shadow[0]),) if shadow[0] is not None else ()
        state = self.projection(record)
        if state.status in {"deleted", "deletion-conflict"}:
            return ()
        return tuple(PresetValue.parse(op.value) for op in state.heads if op.value is not None)

    def _portable(self, record, body):
        value = PresetValue.parse(body)
        status, confirmed = self.codec.check("import", record, value.name, value.config)
        if status != "portable" or confirmed != value:
            raise PresetError("incoming preset is not portable")

    def _merge(self, entry):
        if not entry.witness and entry.operation.kind != "delete":
            self._portable(entry.operation.record, entry.operation.value)
        super()._merge(entry)

    def _queue_local(self, op, text):
        shadow = self.get_local(op.record)
        if shadow is not None:
            self.db.execute("DELETE FROM local_preset WHERE record=?", (op.record,))
            self._scope_changed(json.loads(shadow[2]))
        super()._queue_local(op, text)

    def mutate(self, record, kind, value=None, **options):
        shadow = self.get_local(record)
        if shadow is not None and shadow[1] == "recovery":
            raise RecoveryRequired("held preset requires reviewed import under another UUID")
        if kind != "delete":
            self._portable(record, value)
        return super().mutate(record, kind, value, **options)

    def save(self, record, name, config, *, audience=(), sample="", expected=None, restore=False):
        status, value = self.codec.check("local", record, name, config, sample)
        shadow, old = self.get_local(record), self.history(record)
        scope = old[0].audience if old else tuple(json.loads(shadow[2])) if shadow else audience
        try:
            self.check()
        except RecoveryRequired:
            self._shadow(record, value, "recovery", scope)
            return "held"
        if shadow and shadow[1] == "recovery":
            self._shadow(record, value, "recovery", scope)
            return "held"
        if status == "local-only":
            state = self.projection(record)
            if old and (state != expected or state.status != "visible"):
                raise PresetError("confirm a single current revision before switching to a custom sample")
            self._shadow(record, value, "sample", scope)
            return "local-only"
        kind = "restore" if restore else "edit" if old else "create"
        return self.mutate(record, kind, value.wire(), audience=scope, expected=expected)

    def remove(self, record, expected):
        shadow, old = self.get_local(record), self.history(record)
        scope = old[0].audience if old else tuple(json.loads(shadow[2])) if shadow else ()
        canonical_uuid(record)
        try:
            self.check()
        except RecoveryRequired:
            self._shadow(record, None, "recovery", scope)
            return
        if shadow and shadow[1] == "recovery":
            self._shadow(record, None, "recovery", scope)
        elif old:
            self.mutate(record, "delete", expected=expected)
        elif shadow:
            with self.tx():
                self.db.execute("DELETE FROM local_preset WHERE record=?", (record,))
                self._scope_changed(scope)

    def review_local_import(self, source, held, fresh, audience):
        self.check()
        canonical_uuid(fresh)
        if held == fresh or self.get_local(fresh) or self.history(fresh):
            raise PresetError("reviewed import requires an unused identity")
        shadow = source.get_local(held)
        if not shadow or shadow[1] != "recovery" or shadow[0] is None:
            raise PresetError("no held preset to import")
        self._portable(held, shadow[0])
        return vector_hash([source.actor, self.actor, held, fresh, audience, shadow, self._seal_value()])

    def import_reviewed(self, source, held, fresh, audience, confirmation):
        if self.review_local_import(source, held, fresh, audience) != confirmation:
            raise PresetError("review changed")
        value = PresetValue.parse(source.get_local(held)[0])
        return self.mutate(fresh, "create", value.wire(), audience=audience)
