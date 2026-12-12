"""S3b fixture. Only the local library and serialized messages are available."""
import hashlib
import json
import shutil
import time
from uuid import uuid4

from replica import Operation, ProtocolError, canonical_uuid
from scoped import Entry, digest

FRAME = 16_384
STAGING = 128 * 1024
COUNT = 96
PAGE = 8
FREE = 512 * 1024
TTL = 120
TRANSFERS = 2
ZERO = "-"
SLOT = 100_000


def wire(value):
    return json.dumps(value, ensure_ascii=False, sort_keys=True, separators=(",", ":"))


def mark(value):
    return hashlib.sha256(wire(value).encode()).hexdigest()


def extend(anchor, entries):
    for entry in entries:
        anchor = mark([anchor, entry])
    return anchor


def need(condition, reason):
    if not condition:
        raise ProtocolError(reason)


def parse(text):
    need(len(text.encode()) <= FRAME, "frame budget")
    try:
        value = json.loads(text)
        need(isinstance(value, dict) and wire(value) == text, "noncanonical frame")
        return value
    except (ValueError, RecursionError) as failure:
        raise ProtocolError("invalid frame") from failure


class Endpoint:
    def __init__(self, library, store, boot, clock=time.monotonic, free=None):
        self.lib, self.db, self.actor = library, library.db, library.actor
        self.boot, self.clock = boot, clock
        self.free = free or (lambda: shutil.disk_usage(store.parent).free)
        self.db.executescript("""
          CREATE TABLE IF NOT EXISTS s3b_scope(
            peer TEXT, grant TEXT, scope TEXT, records TEXT, rev INTEGER,
            fingerprint TEXT, gen TEXT, remote_rev INTEGER DEFAULT -1,
            remote_gen TEXT DEFAULT '', PRIMARY KEY(peer,grant,scope));
          CREATE TABLE IF NOT EXISTS s3b_cursor(
            direction TEXT, binding TEXT, anchor TEXT, count INTEGER,
            PRIMARY KEY(direction,binding));
          CREATE TABLE IF NOT EXISTS s3b_active(
            key TEXT, direction TEXT, expires REAL, boot TEXT, payload TEXT,
            PRIMARY KEY(key,direction));
          CREATE TABLE IF NOT EXISTS s3b_committed(
            key TEXT, direction TEXT, payload TEXT, PRIMARY KEY(key,direction));
          CREATE TABLE IF NOT EXISTS s3b_alias(
            author TEXT, record TEXT, slot INTEGER, PRIMARY KEY(author,record), UNIQUE(author,slot));
        """)

    def enroll(self, peer, grant, scope, records):
        for identifier in (peer, grant, scope, *records):
            canonical_uuid(identifier)
        need(0 < len(records) <= COUNT and len(set(records)) == len(records), "scope record budget")
        self.lib.remember(peer)
        with self.lib.tx():
            self.db.execute("INSERT INTO s3b_scope(peer,grant,scope,records,rev,fingerprint,gen) VALUES (?,?,?,?,0,'','')",
                            (peer, grant, scope, wire(sorted(records))))

    def _key(self, peer, grant, scope):
        return wire([self.actor, peer, grant, scope])

    def _policy(self, peer, grant, scope):
        self.lib.check()
        row = self.db.execute("SELECT records,rev,fingerprint,gen FROM s3b_scope "
                              "WHERE peer=? AND grant=? AND scope=?", (peer, grant, scope)).fetchone()
        need(row is not None, "unknown scope")
        need(not self.lib.policy(peer)[1], "grant revoked")
        records, rev, prior, generation = row
        allowed = [r for r in json.loads(records) if not self.lib.get_local(r) and not self.db.execute(
            "SELECT 1 FROM withdrawal WHERE peer=? AND record=?", (peer, r)).fetchone()]
        fingerprint = mark(allowed)
        if fingerprint != prior:
            generation = str(uuid4())
            with self.lib.tx():
                self.db.execute("UPDATE s3b_scope SET rev=?,fingerprint=?,gen=? "
                                "WHERE peer=? AND grant=? AND scope=?",
                                (rev + 1, fingerprint, generation, peer, grant, scope))
                self.db.execute("DELETE FROM s3b_active WHERE key=?", (self._key(peer, grant, scope),))
        return allowed, generation

    def refresh(self):
        for peer, grant, scope in self.db.execute("SELECT peer,grant,scope FROM s3b_scope").fetchall():
            if not self.lib.policy(peer)[1]:
                try:
                    self._policy(peer, grant, scope)
                except ProtocolError:
                    # An uncertain library may still be edited locally.
                    pass

    def _version(self, peer, grant, scope):
        return self.db.execute("SELECT rev FROM s3b_scope WHERE peer=? AND grant=? AND scope=?",
                               (peer,grant,scope)).fetchone()[0]

    def _observe_remote(self, message, version, generation):
        scope = tuple(message[k] for k in ("sender", "grant", "scope"))
        rev, gen = self.db.execute("SELECT remote_rev,remote_gen FROM s3b_scope "
                                   "WHERE peer=? AND grant=? AND scope=?",scope).fetchone()
        need(type(version) is int and 0 <= version < 2**63 and
             (version > rev or version == rev and generation == gen), "remote scope rollback")
        if version > rev:
            with self.lib.tx():
                self.db.execute("UPDATE s3b_scope SET remote_rev=?,remote_gen=? "
                                "WHERE peer=? AND grant=? AND scope=?", (version,generation,*scope))

    def _remote_current(self, m, version, gen):
        scope = tuple(m[k] for k in ("sender", "grant", "scope"))
        row = self.db.execute("SELECT remote_rev,remote_gen FROM s3b_scope "
                              "WHERE peer=? AND grant=? AND scope=?",scope).fetchone()
        need(row == (version,gen), "remote scope changed")

    def _sweep(self):
        with self.lib.tx():
            self.db.execute("DELETE FROM s3b_active WHERE boot<>? OR expires<=? OR expires>?",
                            (self.boot, self.clock(), self.clock() + TTL))

    def _read(self, table, key, direction):
        row = self.db.execute(f"SELECT payload FROM {table} WHERE key=? AND direction=?",
                              (key, direction)).fetchone()
        return json.loads(row[0]) if row else None

    def _slot(self, key, direction, value):
        text = wire(value)
        need(len(text.encode()) <= STAGING, "transfer byte budget")
        need(self.free() >= FREE + 2 * len(text.encode()), "free-space budget")
        with self.lib.tx():
            current = self.db.execute("SELECT expires FROM s3b_active WHERE key=? AND direction=?",
                                      (key, direction)).fetchone()
            need(current or self.db.execute("SELECT count(*) FROM s3b_active").fetchone()[0] < TRANSFERS,
                 "parallel transfer budget")
            self.db.execute("INSERT OR REPLACE INTO s3b_active VALUES (?,?,?,?,?)",
                            (key, direction, current[0] if current else self.clock() + TTL, self.boot, text))

    def _remove(self, key, direction=None):
        self.db.execute("DELETE FROM s3b_active WHERE key=? AND (? IS NULL OR direction=?)",
                        (key, direction, direction))

    def _revoke(self, peer):
        self.lib.revoke(peer)
        with self.lib.tx():
            for grant, scope in self.db.execute("SELECT grant,scope FROM s3b_scope WHERE peer=?", (peer,)).fetchall():
                self._remove(self._key(peer, grant, scope))

    @staticmethod
    def msg(kind, sender, target, grant, scope, **fields):
        return dict(kind=kind, sender=sender, target=target, grant=grant, scope=scope, **fields)

    def send_want(self, peer, grant, scope):
        self._sweep()
        allowed, gen = self._policy(peer, grant, scope)
        key = self._key(peer, grant, scope)
        staged = self._read("s3b_active", key, "in")
        if staged:
            return staged["want"]
        done = self._read("s3b_committed", key, "in")
        cursor = done["ack"] if done and done["ack"]["receiver_generation"] == gen else {}
        desire = self.msg("WANT", self.actor, peer, grant, scope, allow=allowed,
                          receiver_generation=gen, receiver_version=self._version(peer,grant,scope),
                          request=str(uuid4()), anchor=cursor.get("anchor", ZERO),
                          sender_generation=cursor.get("sender_generation", ZERO))
        self._slot(key, "in", dict(want=desire))
        return desire

    def cancel(self, peer, grant, scope, *, revoke=False):
        self._policy(peer, grant, scope)
        key = self._key(peer, grant, scope)
        if revoke:
            self._revoke(peer)
            return self.msg("REVOKE", self.actor, peer, grant, scope)
        stage = self._read("s3b_active", key, "in")
        need(stage, "no inbound transfer")
        with self.lib.tx():
            self._remove(key, "in")
        return self.msg("CANCEL", self.actor, peer, grant, scope, request=stage["want"]["request"])

    def _own(self, record):
        return [op.counter for op in self.lib.history(record) if op.author == self.actor]

    def _alias(self, author, record, create=False):
        result = self.db.execute("SELECT slot FROM s3b_alias WHERE author=? AND record=?",
                                 (author, record)).fetchone()
        if result is None and create:
            need(not any(op.author == author for op in self.lib.history(record)),
                 "causal alias lost; reconciliation required")
            slot = self.db.execute("SELECT COALESCE(MAX(slot),0)+1 FROM s3b_alias WHERE author=?",
                                   (author,)).fetchone()[0]
            need(slot < 10**9, "alias budget")
            self.db.execute("INSERT INTO s3b_alias VALUES (?,?,?)", (author, record, slot))
            return slot
        need(result is not None, "missing causal alias")
        return result[0]

    def _revision(self, actor, record, counter):
        if actor == self.actor:
            return self._own(record).index(counter) + 1
        revision = counter - self._alias(actor, record) * SLOT
        need(0 < revision < SLOT, "invalid causal mapping")
        return revision

    def _entry(self, op):
        result = dict(record=op.record, rev=self._revision(op.author, op.record, op.counter),
                      audience=list(op.audience), kind=op.kind, value=op.value,
                      basis=[[author, self._revision(author, op.record, counter)] for author, counter in op.basis])
        return result

    def _decode_entry(self, peer, data, allowed):
        need(set(data) == {"record","rev","audience","kind","value","basis"}, "entry fields")
        record, revision = data["record"], data["rev"]
        need(record in allowed and type(revision) is int and 0 < revision < SLOT, "entry outside scope")
        slot = self._alias(peer, record, create=True)
        basis = []
        for author, number in data["basis"]:
            need(author in {peer, self.actor} and type(number) is int and 0 < number < SLOT,
                 "third-party or invalid causal dependency")
            if author == peer:
                need(number < revision, "future revision")
                counter = slot * SLOT + number
            else:
                history = self._own(record)
                need(number <= len(history), "local causal history missing")
                counter = history[number - 1]
            basis.append((author, counter))
        op = Operation(peer, slot * SLOT + revision, record, tuple(data["audience"]),
                       data["kind"], data["value"], tuple(basis))
        op.validate()
        need(self.actor in op.audience and self.lib.accepts_from(peer, op), "entry forbidden")
        need(all(any(x.unique_id() == dot for x in self.lib.history(record)) for dot in op.basis),
             "causal history missing")
        self.lib._merge(Entry(op, digest(op.encode()), False))

    def _route(self, message):
        sender, grant, scope = (message[k] for k in ("sender", "grant", "scope"))
        return sender, grant, scope, self._key(sender, grant, scope)

    def _reply(self, m, kind, **fields):
        return self.msg(kind, self.actor, m["sender"], m["grant"], m["scope"], **fields)

    def receive(self, authenticated_peer, serialized):
        m = parse(serialized)
        need(m.get("target") == self.actor and m.get("sender") == authenticated_peer, "wrong channel identity")
        shape = {
            "WANT": {"allow","receiver_generation","receiver_version","request","anchor","sender_generation"},
            "BEGIN": {"request","sender_generation","sender_version","receiver_generation","id","base","anchor","count","pages","root"},
            "PAGE": {"id","index","previous","entries"},
            "PAGE_ACK": {"id","index","head"},
            "FINISH": {"id","challenge","root"},
            "COMMIT_ACK": {"id","challenge","root","anchor","sender_generation","sender_version","receiver_generation"},
            "CANCEL": {"request"}, "REVOKE": set(),
        }
        kind = m.get("kind")
        need(isinstance(kind,str) and kind in shape and set(m) == shape[kind] |
             {"kind","sender","target","grant","scope"}, "unexpected message fields")
        try:
            self._sweep()
            peer, grant, scope, key = self._route(m)
            allowed, own_gen = self._policy(peer, grant, scope)
            if kind == "REVOKE":
                self._revoke(peer)
                return None
            if kind == "CANCEL":
                state = self._read("s3b_active", key, "out")
                if state and state["begin"]["request"] == m["request"]:
                    with self.lib.tx():
                        self._remove(key, "out")
                return None
            if kind == "WANT":
                return self._want(m, key, allowed, own_gen)
            if kind in {"PAGE_ACK", "COMMIT_ACK"}:
                return self._sender(m, key, own_gen)
            return self._receiver(m, key, allowed, own_gen)
        except (KeyError, TypeError, IndexError, ValueError, RecursionError) as problem:
            if isinstance(problem, ProtocolError):
                raise
            raise ProtocolError("malformed fields") from problem

    def _want(self, m, key, allowed, own_gen):
        canonical_uuid(m["request"])
        canonical_uuid(m["receiver_generation"])
        need(isinstance(m["allow"],list) and m["allow"] == sorted(set(m["allow"]))
             and len(m["allow"]) <= COUNT, "receiver scope")
        self._observe_remote(m,m["receiver_version"],m["receiver_generation"])
        current = self._read("s3b_active", key, "out")
        if current:
            if current["want"] == m:
                return current["begin"]
            need(m["receiver_version"] > current["want"]["receiver_version"],
                 "cancel active snapshot before replacing request")
            with self.lib.tx():
                self._remove(key, "out")
        peer = m["sender"]
        entries = []
        shared = sorted(set(allowed).intersection(m["allow"]))
        placeholders = ",".join("?" for _ in shared)
        rows = self.db.execute("SELECT body,original FROM operations LEFT JOIN witnesses USING(author,counter) "
                               f"WHERE author=? AND record IN ({placeholders}) ORDER BY counter",
                               (self.actor,*shared)) if shared else ()
        for body, witness in rows:
            op = Operation.decode(body)
            if op.record in allowed and op.record in m["allow"] and self.lib.visible_to(peer, op):
                need(witness is None, "compacted payload requires a separately qualified comparison")
                need(len(entries) < COUNT, "record budget")
                entries.append(self._entry(op))
        anchor = extend(ZERO, entries)
        committed = self._read("s3b_committed", key, "out")
        base = ZERO
        if committed and m["anchor"] == committed["anchor"] and m["sender_generation"] == own_gen:
            known = self._cursor("out", self._binding(m, own_gen, m["receiver_generation"]))
            if known and extend(ZERO, entries[:known[1]]) == known[0] == m["anchor"]:
                entries = entries[known[1]:]
                base = known[0]
                previous_count = known[1]
        if base == ZERO:
            previous_count = 0
        pages, root, sid = [], ZERO, str(uuid4())
        for lower in range(0, len(entries), PAGE):
            page = self._reply(m,"PAGE",id=sid,index=len(pages),previous=root,entries=entries[lower:lower+PAGE])
            need(len(wire(page).encode()) <= FRAME, "page frame budget")
            pages.append(page)
            root = mark(page)
        begin = self._reply(m,"BEGIN",request=m["request"],sender_generation=own_gen,
                            sender_version=self._version(m["sender"],m["grant"],m["scope"]),
                            receiver_generation=m["receiver_generation"],id=sid,base=base,
                            anchor=anchor,count=len(entries),pages=len(pages),root=root)
        self._slot(key,"out",dict(want=m,begin=begin,pages=pages,acked=-1,
                                   total=previous_count+len(entries),challenge=str(uuid4()),sent=-1,finished=False))
        return begin

    def _binding(self, m, source_gen, target_gen):
        return wire([self.actor,m["sender"],m["grant"],m["scope"],source_gen,target_gen])

    def _cursor(self, direction, binding):
        return self.db.execute("SELECT anchor,count FROM s3b_cursor WHERE direction=? AND binding=?",
                               (direction,binding)).fetchone()

    def _set_cursor(self, direction, binding, anchor, count):
        self.db.execute("INSERT OR REPLACE INTO s3b_cursor VALUES (?,?,?,?)",
                        (direction,binding,anchor,count))

    def pull(self, peer, grant, scope):
        self._sweep()
        _, own_gen = self._policy(peer,grant,scope)
        key = self._key(peer,grant,scope)
        state = self._read("s3b_active",key,"out")
        need(state and state["begin"]["sender_generation"] == own_gen, "no outbound snapshot")
        self._remote_current(state["want"],state["want"]["receiver_version"],state["want"]["receiver_generation"])
        begin, next_page = state["begin"], state["acked"] + 1
        if next_page < len(state["pages"]):
            if next_page > state["sent"]:
                state["sent"] = next_page
                self._slot(key,"out",state)
            return state["pages"][next_page]
        if not state["finished"]:
            state["finished"] = True
            self._slot(key,"out",state)
        return self.msg("FINISH",self.actor,peer,grant,scope,id=begin["id"],
                        challenge=state["challenge"],root=begin["root"])

    def _sender(self, m, key, own_gen):
        state = self._read("s3b_active",key,"out")
        if not state:
            need(m["kind"] == "COMMIT_ACK" and m == self._read("s3b_committed",key,"out")
                 and m["sender_generation"] == own_gen, "stale or unsolicited ACK")
            remote = self.db.execute("SELECT remote_gen FROM s3b_scope WHERE peer=? AND grant=? AND scope=?",
                                     (m["sender"],m["grant"],m["scope"])).fetchone()
            need(remote == (m["receiver_generation"],), "remote scope changed")
            return None
        begin, pages = state["begin"],state["pages"]
        self._remote_current(m,state["want"]["receiver_version"],begin["receiver_generation"])
        need(m["id"] == begin["id"] and begin["sender_generation"] == own_gen, "stale ACK")
        if m["kind"] == "PAGE_ACK":
            index = m["index"]
            need(type(index) is int and 0 <= index < len(pages) and index <= state["acked"]+1 and index <= state["sent"]
                 and m["head"] == mark(pages[index]), "invalid PAGE_ACK")
            state["acked"] = max(state["acked"],index)
            self._slot(key,"out",state)
        else:
            need(state["finished"] and state["acked"] + 1 == len(pages)
                 and m["challenge"] == state["challenge"] and all(m[k] == begin[k] for k in
                 ("anchor","root","sender_generation","sender_version","receiver_generation")),
                 "invalid COMMIT_ACK")
            binding=self._binding(m,m["sender_generation"],m["receiver_generation"])
            with self.lib.tx():
                self._set_cursor("out",binding,m["anchor"],state["total"])
                self.db.execute("INSERT OR REPLACE INTO s3b_committed VALUES (?,'out',?)",(key,wire(m)))
                self._remove(key,"out")
        return None

    def _receiver(self, m, key, allowed, own_gen):
        done = self._read("s3b_committed",key,"in")
        if (m["kind"] == "FINISH" and done and
            all(done["ack"][k] == m[k] for k in ("id","challenge","root"))
            and done["ack"]["receiver_generation"] == own_gen):
            self._remote_current(m,done["ack"]["sender_version"],done["ack"]["sender_generation"])
            return done["ack"]
        state = self._read("s3b_active",key,"in")
        need(state, "no inbound stage")
        want = state["want"]
        if m["kind"] == "BEGIN":
            canonical_uuid(m["id"])
            canonical_uuid(m["sender_generation"])
            need(m["receiver_generation"] == own_gen and m["request"] == want["request"]
                 and m["base"] in {ZERO,want["anchor"]}, "stale manifest")
            need(type(m["count"]) is int and 0 <= m["count"] <= COUNT and type(m["pages"]) is int
                 and m["pages"] == (m["count"]+PAGE-1)//PAGE, "manifest record budget")
            self._observe_remote(m,m["sender_version"],m["sender_generation"])
            if "begin" in state:
                need(state["begin"] == m, "manifest changed")
            else:
                state.update(begin=m,pages=[])
                self._slot(key,"in",state)
            return None
        begin = state.get("begin")
        need(begin and begin["id"] == m["id"] and begin["receiver_generation"] == own_gen,
             "wrong inbound snapshot")
        self._remote_current(m,begin["sender_version"],begin["sender_generation"])
        if m["kind"] == "PAGE":
            index = m["index"]
            need(type(index) is int and 0 <= index < begin["pages"] and index <= len(state["pages"]),
                 "invalid page order")
            if index < len(state["pages"]):
                need(m == state["pages"][index], "changed replay")
            else:
                prior = mark(state["pages"][-1]) if state["pages"] else ZERO
                need(m["previous"] == prior and isinstance(m["entries"],list) and
                     len(m["entries"]) == min(PAGE,begin["count"]-index*PAGE), "invalid page")
                state["pages"].append(m)
                self._slot(key,"in",state)
            return self._reply(m,"PAGE_ACK",id=m["id"],index=index,head=mark(m))
        canonical_uuid(m["challenge"])
        root = mark(state["pages"][-1]) if state["pages"] else ZERO
        need(len(state["pages"]) == begin["pages"] and m["root"] == begin["root"] == root,
             "incomplete or damaged comparison")
        need(self.free() >= FREE + 2 * len(wire(state).encode()), "free-space budget")
        binding = self._binding(m,begin["sender_generation"],own_gen)
        cursor = self._cursor("in",binding)
        need(begin["base"] == ZERO or cursor and cursor[0] == begin["base"], "base unknown locally")
        ack=self._reply(m,"COMMIT_ACK",id=m["id"],challenge=m["challenge"],root=root,
                        anchor=begin["anchor"],sender_generation=begin["sender_generation"],
                        sender_version=begin["sender_version"],receiver_generation=own_gen)
        with self.lib.tx():
            last = ZERO
            anchor = begin["base"]
            compare_prefix = cursor if begin["base"] == ZERO else None
            compared_count = 0
            for index,page in enumerate(state["pages"]):
                need(page["index"] == index and page["previous"] == last, "torn stage")
                for entry in page["entries"]:
                    anchor = extend(anchor,(entry,))
                    compared_count += 1
                    if compare_prefix and compared_count == compare_prefix[1]:
                        need(anchor == compare_prefix[0], "known scoped history diverged")
                    self._decode_entry(m["sender"],entry,allowed)
                last = mark(page)
            need(not compare_prefix or compared_count >= compare_prefix[1],
                 "known scoped history was truncated")
            need(anchor == begin["anchor"], "content anchor mismatch")
            count = begin["count"] + (cursor[1] if begin["base"] != ZERO else 0)
            self.lib._seal()
            self._set_cursor("in",binding,begin["anchor"],count)
            self.db.execute("INSERT OR REPLACE INTO s3b_committed VALUES (?,'in',?)",
                            (key,wire(dict(ack=ack))))
            self._remove(key,"in")
        return ack
