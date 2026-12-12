package org.openmetronome.sync.isolated

import org.json.JSONArray
import java.util.UUID

/** An offline state machine. Channel identity is supplied by its caller. */
internal class ReplicaEndpoint(
    private val repo: PresetRepository,
    private val boot: String,
    private val now: () -> Long,
    private val free: () -> Long,
    private val limits: Limits = Limits(),
    private val beforeCommit: () -> Unit = {},
) {
    internal data class Limits(
        val frame: Int = 32 * 1024,
        val bytes: Long = 8L * 1024 * 1024,
        val page: Int = 16,
        val records: Int = 1024,
        val slots: Int = 2,
        val lifetimeMs: Long = 120_000L,
        val receiptsMs: Long = 24 * 60 * 60 * 1000L,
        val reserve: Long = 1024 * 1024L,
    )

    private val dao = repo.dao
    private val actor = repo.actor

    fun enroll(route: Route, records: Set<String>) = repo.db.tx {
        repo.authorized()
        require(route.peer != actor && records.isNotEmpty() && records.size <= limits.records)
        require(dao.policy(route.key) == null)
        dao.policy(Policy(route.key, JSONArray(records.map(::uuid).sorted()).toString(), 1))
    }

    fun share(route: Route, record: String, enabled: Boolean) = repo.db.tx {
        repo.authorized()
        val policy = policy(route)
        val current = strings(policy.allowed).toSet()
        require(uuid(record) == record)
        val updated = if (enabled) current + record else current - record
        require(updated.size <= limits.records)
        if (updated != current) repo.invalidate(policy, policy.copy(allowed = JSONArray(updated.sorted()).toString()))
    }

    private fun policy(route: Route) = requireNotNull(dao.policy(route.key)).also { require(!it.revoked) }
    private fun localFrame(route: Route, kind: String, vararg fields: Any?) =
        Frame.make(kind,actor,route.peer,route.grant,route.scope,*fields)

    private fun cleanup() = repo.db.tx {
        val time = now()
        dao.slots().filter { it.boot != boot || it.expires <= time || it.expires > time + limits.lifetimeMs }
            .forEach(repo::clear)
        dao.expireReceipts(time,boot)
    }

    private fun checkSpace(bytes: Long) {
        require(bytes <= limits.bytes) { "Staging budget exceeded" }
        require(free() >= limits.reserve + 2 * bytes) { "Free-space budget exceeded" }
    }

    private fun roomForSlot() {
        require(dao.slots().size < limits.slots) { "Concurrent transfer limit" }
        checkSpace(dao.slots().sumOf(Slot::bytes))
    }

    private fun storePage(slot: Slot, page: Frame, index: Long): Slot {
        val raw = page.format()
        val bytes = raw.toByteArray().size
        require(bytes <= limits.frame) { "Frame budget exceeded" }
        val sum = dao.slots().sumOf(Slot::bytes) + bytes
        checkSpace(sum)
        dao.page(PageRow(slot.id,index,raw))
        return slot.copy(bytes = slot.bytes + bytes).also(dao::slot)
    }

    private fun sow(route: Route, direction: String, id: String, want: String) =
        Slot(route.key,direction,id,now() + limits.lifetimeMs,boot,want)

    fun want(route: Route): String {
        cleanup()
        return repo.db.tx {
            repo.authorized()
            val policy = policy(route)
            dao.slot(route.key,"in")?.want ?: run {
                roomForSlot()
                val cursor = dao.cursor("in",route.binding(policy.generation,policy.remote))
                val request = UUID.randomUUID().toString()
                val frame = Want(request,policy.generation,policy.remote,cursor?.anchor ?: EMPTY,
                    repo.allowed(policy)).frame(actor,route).format()
                require(frame.toByteArray().size <= limits.frame)
                dao.slot(sow(route,"in",request,frame))
                frame
            }
        }
    }

    fun cancel(route: Route): String = repo.db.tx {
        val slot = requireNotNull(dao.slot(route.key,"in"))
        val request = Want.read(Frame.decode(slot.want,limits.frame)).request
        repo.clear(slot)
        localFrame(route,"CANCEL",request).format()
    }

    fun revoke(route: Route): String = repo.db.tx {
        revokeLocal(route)
        localFrame(route,"REVOKE").format()
    }

    private fun revokeLocal(route: Route) {
        // Device revocation applies to all grants/scopes for the peer.
        dao.policies().filter { it.route.startsWith("${route.peer}/") }.forEach {
            repo.invalidate(it,it.copy(revoked = true))
        }
    }

    fun accept(authenticated: String, raw: String): String? {
        val message = Frame.decode(raw,limits.frame)
        require(message.from == authenticated && message.to == actor) { "Wrong channel identity" }
        cleanup()
        return repo.db.tx {
            repo.authorized()
            val route = message.route
            val policy = policy(route)
            when(message.kind) {
                "REVOKE" -> { revokeLocal(route); null }
                "CANCEL" -> {
                    dao.slot(route.key,"out")?.takeIf {
                        Want.read(Frame.decode(it.want,limits.frame)).request == message.fields.text(0)
                    }?.let(repo::clear)
                    null
                }
                "WANT" -> supply(message,route,policy)
                "PAGE_ACK" -> { checkpoint(message,route,policy); null }
                "COMMIT_ACK" -> { acknowledge(message,route,policy); null }
                "BEGIN" -> { establish(message,route,policy); null }
                "PAGE" -> stage(message,route,policy)
                "FINISH" -> finish(message,route,policy)
                else -> error("Unknown frame")
            }
        }
    }

    private fun ownEvents(route: Route, records: List<String>): Sequence<EventRow> = sequence {
        if (records.isEmpty()) return@sequence
        var offset = 0L
        do {
            val page = dao.authored(offset,actor,records,limits.page)
            if (page.isNotEmpty()) offset = page.last().ordinal
            for (event in page) if (decodeBase(event.base).keys.all { it == actor || it == route.peer }) yield(event)
        } while (page.size == limits.page)
    }

    private fun supply(message: Frame, route: Route, policy: Policy): String {
        val desire = Want.read(message)
        require(desire.allowed.size <= limits.records && desire.receiver >= policy.remote &&
            desire.receiver > 0) { "Remote scope rollback or invalid scope" }
        val previous = dao.slot(route.key,"out")
        if (previous != null) {
            if (previous.want == message.format()) return requireNotNull(previous.begin)
            require(desire.receiver > policy.remote) { "Cancel active request before replacing it" }
            repo.clear(previous)
        }
        observe(route,policy,desire.receiver)
        roomForSlot()
        val active = repo.allowed(policy).intersect(desire.allowed.toSet()).sorted()
        val cursor = dao.cursor("out",route.binding(policy.generation,desire.receiver))
        val testPrefix = cursor?.takeIf { it.anchor == desire.anchor && desire.source == policy.generation }
        val base = testPrefix?.takeIf { known ->
            var found = 0L
            var anchor = EMPTY
            for (entry in ownEvents(route,active)) {
                if (found == known.size) break
                anchor = chain(anchor,entry.digest())
                found++
            }
            known.size == found && known.anchor == anchor
        }
        val id = UUID.randomUUID().toString()
        var slot = sow(route,"out",id,message.format()).copy(challenge = UUID.randomUUID().toString())
        dao.slot(slot)
        var pageNumber = 0L
        var count = 0L
        var root = EMPTY
        var anchor = base?.anchor ?: EMPTY
        var prefix = base?.size ?: 0
        val entries = mutableListOf<String>()

        fun flush() {
            if (entries.isEmpty()) return
            val page = message.reply("PAGE",id,pageNumber,root,JSONArray(entries))
            slot = storePage(slot,page,pageNumber)
            root = hash(page.format())
            pageNumber++
            entries.clear()
        }

        for (entry in ownEvents(route,active)) {
            if (prefix > 0) {
                prefix--
            } else {
                anchor = chain(anchor,entry.digest())
                entries += entry.encode()
                count++
                if (entries.size == limits.page) flush()
            }
        }
        flush()
        val begin = Manifest(desire.request,id,policy.generation,desire.receiver,base?.anchor ?: EMPTY,anchor,
            count,pageNumber,root).frame(message).format()
        dao.slot(slot.copy(begin = begin))
        return begin
    }

    private fun observe(route: Route, policy: Policy, revision: Long) {
        require(revision >= policy.remote)
        if (revision > policy.remote) {
            dao.policy(policy.copy(remote = revision))
            dao.clearReceipts(route.key)
        }
    }

    private fun manifest(slot: Slot) = Manifest.read(Frame.decode(requireNotNull(slot.begin),limits.frame))
    private fun outbound(route: Route, policy: Policy): Pair<Slot,Manifest> {
        val slot = requireNotNull(dao.slot(route.key,"out"))
        val view = manifest(slot)
        require(view.source == policy.generation && view.receiver == policy.remote)
        return slot to view
    }

    fun next(route: Route): String {
        cleanup()
        return repo.db.tx {
            repo.authorized()
            val (slot, view) = outbound(route,policy(route))
            dao.slot(slot.copy(sent = true))
            if (slot.progress < view.pages) requireNotNull(dao.page(slot.id,slot.progress)).frame
            else localFrame(route,"FINISH",slot.id,slot.challenge,view.root).format()
        }
    }

    private fun checkpoint(message: Frame, route: Route, policy: Policy) {
        val (slot,view) = outbound(route,policy)
        val f = message.fields
        val position = f.long(1)
        require(f.text(0) == slot.id && position >= 0 && position < view.pages && position <= slot.progress)
        require(hash(requireNotNull(dao.page(slot.id,position)).frame) == f.text(2))
        if (position == slot.progress) {
            require(slot.sent)
            dao.slot(slot.copy(progress = position + 1, sent = false))
        }
    }

    private fun remember(route: Route, direction: String, local: Long, remote: Long,
                         anchor: String, count: Long, ack: String) {
        val binding = route.binding(local,remote)
        dao.cursor(Cursor(direction,binding,anchor,count))
        dao.pruneCursors(route.prefix + "%",binding,direction)
        dao.receipt(Receipt(route.key,direction,ack,now() + limits.receiptsMs,boot))
    }

    private fun acknowledge(m: Frame, route: Route, policy: Policy) {
        if (dao.slot(route.key,"out") == null) {
            require(dao.receipt(route.key,"out")?.frame == m.format())
            return
        }
        val (slot,view) = outbound(route,policy)
        val f = m.fields
        require(slot.sent && slot.progress == view.pages && f.text(0) == slot.id && f.text(1) == slot.challenge
            && f.text(2) == view.root && f.text(3) == view.anchor
            && f.long(4) == view.source && f.long(5) == view.receiver) { "Invalid COMMIT_ACK" }
        val baseSize = if (view.base == EMPTY) 0 else
            requireNotNull(dao.cursor("out",route.binding(view.source,view.receiver))).size
        remember(route,"out",view.source,view.receiver,view.anchor,Math.addExact(baseSize,view.count),m.format())
        repo.clear(slot)
    }

    private fun establish(m: Frame, route: Route, policy: Policy) {
        val slot = requireNotNull(dao.slot(route.key,"in"))
        val want = Want.read(Frame.decode(slot.want,limits.frame))
        val view = Manifest.read(m)
        require(view.request == want.request && view.receiver == policy.generation && view.source > 0 &&
            (view.base == EMPTY || view.base == want.anchor && view.source == want.source))
        observe(route,policy,view.source)
        if (slot.begin == null) dao.slot(slot.copy(id = view.id,begin = m.format()))
        else require(slot.begin == m.format())
    }

    private fun inbound(route: Route, policy: Policy): Pair<Slot,Manifest> {
        val slot = requireNotNull(dao.slot(route.key,"in"))
        val view = manifest(slot)
        require(view.receiver == policy.generation && view.source == policy.remote)
        return slot to view
    }

    private fun stage(m: Frame, route: Route, policy: Policy): String {
        val (slot,view) = inbound(route,policy)
        val f = m.fields
        val position = f.long(1)
        require(f.text(0) == view.id && position >= 0 && position < view.pages && position <= slot.progress)
        if (position < slot.progress) require(dao.page(slot.id,position)?.frame == m.format())
        else {
            require(f.text(2) == slot.head && f.getJSONArray(3).length() in 1..limits.page)
            val stored = storePage(slot,m,position)
            dao.slot(stored.copy(progress = position + 1, head = hash(m.format())))
        }
        return m.reply("PAGE_ACK",view.id,position,hash(m.format())).format()
    }

    private fun finish(m: Frame, route: Route, policy: Policy): String {
        val f = m.fields
        val challenge = uuid(f.text(1))
        val previous = dao.receipt(route.key,"in")?.let { Frame.decode(it.frame,limits.frame) }
        if (previous != null && previous.fields.text(0) == f.text(0) &&
            previous.fields.text(1) == challenge && previous.fields.text(2) == f.text(2) &&
            previous.fields.long(4) == policy.remote && previous.fields.long(5) == policy.generation)
            return previous.format()
        val (slot,view) = inbound(route,policy)
        require(f.text(0) == view.id && f.text(2) == view.root && slot.progress == view.pages && slot.head == view.root)
        checkSpace(dao.slots().sumOf(Slot::bytes))
        val binding = route.binding(view.receiver,view.source)
        val cursor = dao.cursor("in",binding)
        require(view.base == EMPTY || cursor?.anchor == view.base)
        val allowed = repo.allowed(policy).toSet()
        val touched = linkedSetOf<String>()
        var anchor = view.base
        var root = EMPTY
        var count = 0L
        for (position in 0 until view.pages) {
            val page = Frame.decode(requireNotNull(dao.page(slot.id,position)).frame,limits.frame)
            require(page.fields.text(2) == root)
            root = hash(page.format())
            val entries = page.fields.getJSONArray(3)
            for (i in 0 until entries.length()) {
                val event = decodeEvent(entries.text(i))
                require(event.record in allowed && event.author == route.peer &&
                    decodeBase(event.base).keys.all { it == actor || it == route.peer })
                count++
                anchor = chain(anchor,event.digest())
                if (view.base == EMPTY && cursor?.size == count) require(cursor.anchor == anchor)
                repo.merge(event)
                touched += event.record
            }
        }
        require(root == view.root && anchor == view.anchor && count == view.count)
        require(view.base != EMPTY || cursor == null || count >= cursor.size)
        touched.forEach { record ->
            val frontier = frontier(dao.history(record))
            require(frontier.pending == 0 && frontier.heads.none {
                it.changeKind != ChangeKind.DELETE && it.value == null
            }) { "Unresolved causal dependency or compacted witness without a surviving revision" }
        }
        val total = if (view.base == EMPTY) count else Math.addExact(requireNotNull(cursor).size,count)
        val ack = m.reply("COMMIT_ACK",slot.id,challenge,root,anchor,view.source,view.receiver).format()
        remember(route,"in",view.receiver,view.source,anchor,total,ack)
        repo.clear(slot)
        beforeCommit()
        return ack
    }
}
