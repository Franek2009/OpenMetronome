package org.openmetronome.sync.isolated

import org.json.JSONArray
import org.json.JSONObject
import org.openmetronome.data.ConfigCodec
import java.security.MessageDigest
import java.util.UUID

internal fun uuid(value: String): String = UUID.fromString(value).toString().also { require(it == value) }
internal fun hash(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
internal fun json(vararg value: Any?): JSONArray = JSONArray().apply {
    value.forEach { put(it ?: JSONObject.NULL) }
}
internal fun JSONArray.long(index: Int): Long = when (val item = get(index)) {
    is Long -> item
    is Int -> item.toLong()
    else -> throw IllegalArgumentException("Expected a JSON integer")
}
internal fun JSONArray.text(index: Int): String = get(index) as? String
    ?: throw IllegalArgumentException("Expected a JSON string")
internal const val EMPTY = "-"
internal fun chain(previous: String, fingerprint: String): String = hash(json(previous, fingerprint).toString())

data class PresetValue(val name: String, val config: String) {
    internal fun encode() = json(name, config).toString()

    internal fun normalize(knownSamples: Set<String> = emptySet(), portable: Boolean = false): Pair<PresetValue, Boolean> {
        val label = name.trim()
        require(label.isNotEmpty() && label.length <= 120)
        require(config.length <= 16_384)
        val decoded = ConfigCodec.decode(config)
        val canonical = ConfigCodec.encode(decoded)
        val keys = config.lineSequence().filter { it.isNotBlank() }.map { it.substringBefore('=') }.toList()
        val accepted = canonical.lineSequence().map { it.substringBefore('=') }.toSet()
        require(keys.distinct().size == keys.size && keys.all { it in accepted })
        val sample = decoded.sound.customSampleId
        if (sample != null) require(!portable && sample in knownSamples)
        val normalized = PresetValue(label, canonical)
        if (portable) require(normalized == this)
        return normalized to (sample == null)
    }

    internal companion object {
        fun decode(encoded: String): PresetValue = JSONArray(encoded).let {
            require(it.length() == 2)
            PresetValue(it.text(0), it.text(1)).also { value -> require(value.encode() == encoded) }
        }
    }
}

enum class ChangeKind { CREATE, EDIT, DELETE, RESTORE }

internal fun encodeBase(base: Map<String, Long>): String = JSONArray().apply {
    base.toSortedMap().forEach { (actor, rev) -> put(json(actor, rev)) }
}.toString()

internal fun decodeBase(text: String): Map<String, Long> {
    val array = JSONArray(text)
    require(array.length() <= 3)
    val map = buildMap {
        for (i in 0 until array.length()) {
            val entry = array.getJSONArray(i)
            require(entry.length() == 2)
            val actor = uuid(entry.text(0))
            val revision = entry.long(1)
            require(revision > 0 && put(actor, revision) == null)
        }
    }
    require(encodeBase(map) == text)
    return map
}

internal val EventRow.changeKind get() = ChangeKind.valueOf(kind)
internal fun EventRow.digest() = hash(json(record, author, revision, kind, base, contentHash).toString())
internal fun EventRow.covers(other: EventRow) = (decodeBase(base)[other.author] ?: 0) >= other.revision
internal fun EventRow.encode() = json(record, author, revision, kind, base, contentHash, value).toString()

internal fun decodeEvent(payload: String): EventRow {
    val a = JSONArray(payload)
    require(a.length() == 7)
    return EventRow(record = uuid(a.text(0)), author = uuid(a.text(1)), revision = a.long(2),
        kind = a.text(3), base = a.text(4), contentHash = a.text(5),
        value = if (a.isNull(6)) null else a.text(6)).also {
        require(it.encode() == payload)
        it.validate()
    }
}

internal fun EventRow.validate() {
    val dependencies = decodeBase(base)
    require(revision > 0 && (dependencies[author] ?: 0) == revision - 1)
    require((changeKind == ChangeKind.CREATE) == dependencies.isEmpty())
    if (changeKind == ChangeKind.DELETE) {
        require(value == null && contentHash == EMPTY)
    } else {
        require(contentHash.matches(Regex("[a-f0-9]{64}")))
        value?.let {
            require(contentHash == hash(it))
            PresetValue.decode(it).normalize(portable = true)
        }
    }
}

@ConsistentCopyVisibility
data class PresetProjection internal constructor(val status: String, val values: List<PresetValue>, val revision: String)

internal data class Frontier(val heads: List<EventRow>, val pending: Int) {
    fun projection(): PresetProjection {
        val dead = heads.count { it.changeKind == ChangeKind.DELETE }
        val status = when {
            pending > 0 || heads.any { it.value == null && it.changeKind != ChangeKind.DELETE } -> "pending"
            heads.isEmpty() -> "missing"
            dead == heads.size -> "deleted"
            dead > 0 -> "deletion-conflict"
            heads.size > 1 -> "edit-conflict"
            else -> "visible"
        }
        val values = if (status == "visible" || status == "edit-conflict")
            heads.mapNotNull { it.value?.let(PresetValue::decode) } else emptyList()
        return PresetProjection(status, values, hash(json(pending, JSONArray(heads.map(EventRow::digest))).toString()))
    }
}

internal fun frontier(history: List<EventRow>): Frontier {
    // At most the approved authors of this record. Advance only after exact causal dependencies.
    val approved = linkedMapOf<Pair<String, Long>, EventRow>()
    val waiting = history.toMutableList()
    do {
        val previous = waiting.size
        val iterator = waiting.iterator()
        while (iterator.hasNext()) {
            val event = iterator.next()
            val base = decodeBase(event.base)
            if (base.all { (author, rev) -> approved[author to rev]?.let { parent ->
                    decodeBase(parent.base).all { (actor, counter) -> (base[actor] ?: 0) >= counter }
                } == true }) {
                approved[event.author to event.revision] = event
                iterator.remove()
            }
        }
    } while (waiting.size < previous && waiting.isNotEmpty())
    val ordered = approved.values.toList()
    val deleted = ordered.filter { it.changeKind == ChangeKind.DELETE }
    val revived = ordered.filter { op -> op.changeKind == ChangeKind.RESTORE && deleted.any(op::covers) }
    val admitted = ordered.filter { op ->
        when (op.changeKind) {
            ChangeKind.CREATE, ChangeKind.DELETE -> true
            ChangeKind.RESTORE -> op in revived
            ChangeKind.EDIT -> deleted.all { tomb ->
                !op.covers(tomb) || revived.any { revive -> op.covers(revive) && revive.covers(tomb) }
            }
        }
    }
    val dominated = mutableMapOf<String, Long>()
    admitted.forEach { op -> decodeBase(op.base).forEach { (actor, rev) ->
        dominated[actor] = maxOf(dominated[actor] ?: 0, rev)
    } }
    return Frontier(admitted.filter { (dominated[it.author] ?: 0) < it.revision }
        .sortedWith(compareBy(EventRow::author, EventRow::revision)), history.size - admitted.size)
}
