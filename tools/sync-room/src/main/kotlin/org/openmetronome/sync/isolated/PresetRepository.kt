package org.openmetronome.sync.isolated

import org.json.JSONArray

internal class PresetRepository(val db: SyncDatabase, val actor: String) {
    val dao = db.dao()

    init {
        uuid(actor)
        db.tx {
            val current = dao.identity()
            if (current == null) {
                val reason = if (dao.count() > 0) "missing identity" else null
                dao.identity(Identity(actor = actor, blocked = reason))
            } else require(current.actor == actor)
        }
    }

    fun authorized() = check(dao.identity()?.blocked == null && dao.identity() != null) {
        "Replication is quarantined pending reviewed recovery"
    }

    fun quarantine(reason: String) = db.tx {
        dao.identity(requireNotNull(dao.identity()).copy(blocked = reason))
        dao.slots().forEach(::clear)
    }

    fun project(record: String): PresetProjection {
        val local = dao.local(record)
        return if (local != null) PresetProjection("local", listOfNotNull(local.value?.let(PresetValue::decode)),
            hash(json(record, local.value, local.quarantined).toString()))
        else frontier(dao.history(record)).projection()
    }

    fun save(record: String, value: PresetValue, expected: String? = null,
             restore: Boolean = false, samples: Set<String> = emptySet()) = db.tx {
        uuid(record)
        val (normalized, portable) = value.normalize(samples)
        require(project(record).revision == expected || expected == null && project(record).status == "missing")
        val shadow = dao.local(record)
        val held = dao.identity()?.blocked != null || shadow?.quarantined == true
        if (!portable || held) {
            if (!held) require(project(record).status in setOf("missing", "visible", "local"))
            dao.local(LocalPreset(record, normalized.encode(), held))
            if (shadow == null) invalidateRecord(record)
        } else {
            val history = dao.history(record)
            val state = frontier(history).projection().status
            require(state != "pending")
            val deleted = state in setOf("deleted", "deletion-conflict")
            require(deleted == restore && (!restore || history.isNotEmpty()))
            val kind = when {
                restore -> ChangeKind.RESTORE
                history.isEmpty() -> ChangeKind.CREATE
                else -> ChangeKind.EDIT
            }
            append(record, kind, normalized.encode(), history)
            if (shadow != null) {
                dao.clearLocal(record)
                invalidateRecord(record)
            }
        }
        project(record)
    }

    fun delete(record: String, expected: String) = db.tx {
        require(project(record).revision == expected)
        val shadow = dao.local(record)
        val history = dao.history(record)
        if (dao.identity()?.blocked != null || shadow?.quarantined == true) {
            dao.local(LocalPreset(record, null, true))
            if (shadow == null) invalidateRecord(record)
        } else {
            require(frontier(history).projection().status != "pending")
            if (history.isNotEmpty()) append(record, ChangeKind.DELETE, null, history)
            if (shadow != null) {
                dao.clearLocal(record)
                invalidateRecord(record)
            }
        }
    }

    private fun append(record: String, kind: ChangeKind, value: String?, history: List<EventRow>) {
        val base = history.groupingBy { it.author }.fold(0L) { num, event -> maxOf(num, event.revision) }
        val revision = Math.addExact(base[actor] ?: 0, 1)
        dao.insert(EventRow(record = record, author = actor, revision = revision, kind = kind.name,
            base = encodeBase(base), contentHash = value?.let(::hash) ?: EMPTY, value = value).also(EventRow::validate))
    }

    fun reviewImport(record: String, fresh: String, destinationEpoch: String): String {
        require(uuid(fresh) != uuid(record))
        val held = requireNotNull(dao.local(record))
        require(held.quarantined && held.value != null)
        PresetValue.decode(held.value).normalize(portable = true)
        return hash(json(actor,record,held.value,fresh,uuid(destinationEpoch)).toString())
    }

    fun exportReviewed(record: String, fresh: String, destinationEpoch: String, confirmation: String): PresetValue = db.tx {
        require(reviewImport(record, fresh, destinationEpoch) == confirmation)
        PresetValue.decode(requireNotNull(dao.local(record)?.value))
    }

    fun merge(event: EventRow) {
        event.validate()
        val history = dao.history(event.record)
        val existing = history.firstOrNull { it.author == event.author && it.revision == event.revision }
        if (existing != null) {
            require(existing.digest() == event.digest()) { "Operation identity changed contents" }
        } else {
            require(decodeBase(event.base).all { (author, rev) ->
                history.any { it.author == author && it.revision == rev && event.covers(it) &&
                    decodeBase(it.base).all { (parent, count) -> (decodeBase(event.base)[parent] ?: 0) >= count } }
            }) { "Missing causal history" }
            dao.insert(event)
        }
    }

    fun compact(record: String): Int = db.tx {
        authorized()
        val history = dao.history(record)
        val state = frontier(history)
        if (state.pending != 0 || history.any { it.author != actor } || state.heads.size != 1)
            return@tx 0
        val head = state.heads.single()
        val obsolete = history.filter { it.value != null && it != head && head.covers(it) }
        obsolete.forEach { dao.strip(it.ordinal) }
        obsolete.size
    }

    fun allowed(policy: Policy): List<String> = strings(policy.allowed).filter { dao.local(it) == null }

    fun clear(slot: Slot) {
        dao.clearPages(slot.id)
        dao.clearSlot(slot.id)
    }

    fun invalidate(policy: Policy, changed: Policy = policy) {
        dao.policy(changed.copy(generation = Math.addExact(policy.generation, 1)))
        dao.slots().filter { it.route == policy.route }.forEach(::clear)
        dao.clearReceipts(policy.route)
    }

    private fun invalidateRecord(record: String) {
        dao.policies().filter { record in strings(it.allowed) }.forEach { invalidate(it) }
    }
}

internal fun strings(text: String): List<String> = JSONArray(text).let { array ->
    List(array.length()) { array.text(it) }.also {
        require(it == it.distinct().sorted())
        require(JSONArray(it).toString() == text)
    }
}
