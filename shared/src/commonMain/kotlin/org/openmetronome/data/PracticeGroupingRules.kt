package org.openmetronome.data

import kotlin.uuid.Uuid

enum class PracticeGroupingGap(val minutes: Int?) {
    DISABLED(null), MINUTES_5(5), MINUTES_15(15), MINUTES_30(30), MINUTES_60(60);

    companion object { val DEFAULT = MINUTES_30 }
}

sealed interface PracticeGroupingChange {
    data class FinishAfter(val playbackId: String) : PracticeGroupingChange
    data class SplitBefore(val playbackId: String) : PracticeGroupingChange
    data class Join(val leftPlaybackId: String, val rightPlaybackId: String) : PracticeGroupingChange
    data class ResetGroup(val playbackId: String) : PracticeGroupingChange
    data object ResetAll : PracticeGroupingChange
}

data class PracticeGroup(
    val playbackIds: List<String>, val startedAt: Long, val endedAt: Long, val playbackMs: Long, val completed: Boolean,
) {
    val spanMs: Long get() = subtractExact(endedAt, startedAt)
}

data class PracticeGroupingSummary(val groups: List<PracticeGroup>) {
    val averageCompletedPlaybackMs: Long? get() = average(groups.asSequence())

    fun averageCompletedPlaybackMsForStarts(fromInclusive: Long, toExclusive: Long): Long? =
        average(groups.asSequence().filter { it.startedAt >= fromInclusive && it.startedAt < toExclusive })

    private fun average(groups: Sequence<PracticeGroup>): Long? {
        var count = 0L
        var total = 0L
        groups.filter { it.completed }.forEach { group -> count++; total = addExact(total, group.playbackMs) }
        return if (count == 0L) null else total / count
    }
}

data class GroupingPlayback(val id: String, val startedAt: Long, val durationMs: Long, val finished: Boolean) {
    val endedAt: Long get() = addExact(startedAt, durationMs)
}

enum class GroupingCorrectionKind { JOIN, SPLIT_BEFORE, FINISH_AFTER }

data class GroupingCorrection(
    val id: String, val sequenceNumber: Long, val kind: GroupingCorrectionKind,
    val playbackId: String, val otherPlaybackId: String? = null, val deletedAt: Long? = null,
) {
    init {
        validateUuid(id)
        validateUuid(playbackId)
        require(sequenceNumber > 0)
        require((kind == GroupingCorrectionKind.JOIN) == (otherPlaybackId != null))
        otherPlaybackId?.let { validateUuid(it); require(it != playbackId) }
    }

    private fun validateUuid(value: String) { require(Uuid.parseHexDash(value).toString() == value) }
}

class PracticeGroupingRules(
    playbacks: List<GroupingPlayback>, private val corrections: List<GroupingCorrection>,
    private val gap: PracticeGroupingGap, private val atMs: Long,
) {
    private val ordered = playbacks.filter { it.durationMs > 0 }.sortedWith(compareBy(GroupingPlayback::startedAt, GroupingPlayback::id))
    private val positions = ordered.mapIndexed { index, playback -> playback.id to index }.toMap()
    private val active = corrections.filter { it.deletedAt == null }

    fun summarize(): PracticeGroupingSummary = project(boundaries(active))

    data class Plan(
        val before: List<PracticeGroup>, val after: List<PracticeGroup>,
        val correctionsToReset: Set<String>, val addition: GroupingCorrection?,
    )

    fun plan(change: PracticeGroupingChange): Plan {
        val current = boundaries(active)
        val before = project(current).groups
        fun index(id: String) = requireNotNull(positions[id]) { "Unknown playback" }
        fun correction(kind: GroupingCorrectionKind, id: String, other: String? = null) =
            GroupingCorrection(Uuid.random().toString(), addExact(corrections.maxOfOrNull { it.sequenceNumber } ?: 0L, 1L), kind, id, other)
        val addition = when (change) {
            is PracticeGroupingChange.FinishAfter -> {
                val playback = index(change.playbackId)
                require(ordered[playback].finished) { "Playback is not finalized" }
                if (current[playback + 1] == GroupingCorrectionKind.FINISH_AFTER) null
                else correction(GroupingCorrectionKind.FINISH_AFTER, change.playbackId)
            }
            is PracticeGroupingChange.SplitBefore -> {
                val boundary = index(change.playbackId)
                require(boundary > 0) { "There is no preceding playback" }
                // A gap alone does not pin the split when the threshold changes.
                if (current[boundary] == GroupingCorrectionKind.SPLIT_BEFORE) null
                else correction(GroupingCorrectionKind.SPLIT_BEFORE, change.playbackId)
            }
            is PracticeGroupingChange.Join -> {
                require(index(change.leftPlaybackId) + 1 == index(change.rightPlaybackId)) { "Playbacks are not adjacent" }
                val left = requireNotNull(before.firstOrNull { it.playbackIds.last() == change.leftPlaybackId }) {
                    "Playbacks are already in one group"
                }
                val right = before.first { it.playbackIds.first() == change.rightPlaybackId }
                correction(GroupingCorrectionKind.JOIN, left.playbackIds.first(), right.playbackIds.last())
            }
            else -> null
        }
        val resets = when (change) {
            PracticeGroupingChange.ResetAll -> active.mapTo(hashSetOf()) { it.id }
            is PracticeGroupingChange.ResetGroup -> {
                val selected = requireNotNull(before.firstOrNull { change.playbackId in it.playbackIds }) { "Unknown playback" }
                val first = index(selected.playbackIds.first())
                val last = index(selected.playbackIds.last()) + 1
                ranges(active).filter { it.first <= last && it.last >= first }.mapTo(hashSetOf()) { it.correction.id }
            }
            else -> emptySet()
        }
        if (addition == null && resets.isEmpty()) return Plan(emptyList(), emptyList(), resets, null)
        val after = project(boundaries(active.filterNot { it.id in resets } + listOfNotNull(addition))).groups
        val beforeSet = before.toHashSet()
        val afterSet = after.toHashSet()
        return Plan(before.filterNot { it in afterSet }, after.filterNot { it in beforeSet }, resets, addition)
    }

    private data class BoundaryRange(val first: Int, val last: Int, val correction: GroupingCorrection)

    private fun ranges(rules: List<GroupingCorrection>) = rules.mapNotNull { rule ->
        val anchor = positions[rule.playbackId] ?: return@mapNotNull null
        when (rule.kind) {
            GroupingCorrectionKind.FINISH_AFTER -> BoundaryRange(anchor + 1, anchor + 1, rule)
            GroupingCorrectionKind.SPLIT_BEFORE -> BoundaryRange(anchor, anchor, rule).takeIf { anchor > 0 }
            GroupingCorrectionKind.JOIN -> rule.otherPlaybackId?.let(positions::get)?.takeIf { it > anchor }
                ?.let { BoundaryRange(anchor + 1, it, rule) }
        }
    }

    /** Newest correction wins. Each boundary is assigned once, even for nested joins. */
    private fun boundaries(rules: List<GroupingCorrection>): Array<GroupingCorrectionKind?> {
        val result = arrayOfNulls<GroupingCorrectionKind>(ordered.size + 1)
        if (rules.isEmpty()) return result
        // Skip already resolved boundaries. The extra slot is the end sentinel.
        val next = IntArray(result.size + 1) { it }
        fun unresolved(start: Int): Int {
            var index = start
            while (next[index] != index) {
                next[index] = next[next[index]]
                index = next[index]
            }
            return index
        }
        for (range in ranges(rules).sortedByDescending { it.correction.sequenceNumber }) {
            var index = unresolved(range.first)
            while (index <= range.last) {
                result[index] = range.correction.kind
                next[index] = unresolved(index + 1)
                index = next[index]
            }
        }
        return result
    }

    private fun project(boundaries: Array<GroupingCorrectionKind?>): PracticeGroupingSummary {
        if (ordered.isEmpty()) return PracticeGroupingSummary(emptyList())
        val groups = mutableListOf<PracticeGroup>()
        val gapMs = gap.minutes?.times(60_000L)
        var first = 0
        var latestEnd = ordered[0].endedAt
        var total = ordered[0].durationMs
        var finalized = ordered[0].finished
        fun append(until: Int, closed: Boolean) {
            groups.add(PracticeGroup(ordered.subList(first, until).map { it.id }, ordered[first].startedAt,
                latestEnd, total, finalized && closed))
        }
        for (index in 1 until ordered.size) {
            val next = ordered[index]
            val split = when (boundaries[index]) {
                GroupingCorrectionKind.JOIN -> false
                GroupingCorrectionKind.SPLIT_BEFORE, GroupingCorrectionKind.FINISH_AFTER -> true
                null -> gapMs == null || afterGap(next.startedAt, latestEnd, gapMs)
            }
            if (split) {
                append(index, closed = true)
                first = index
                latestEnd = next.endedAt
                total = next.durationMs
                finalized = next.finished
            } else {
                latestEnd = maxOf(latestEnd, next.endedAt)
                total = addExact(total, next.durationMs)
                finalized = finalized && next.finished
            }
        }
        val closed = boundaries[ordered.size] == GroupingCorrectionKind.FINISH_AFTER ||
            gapMs == null || afterGap(atMs, latestEnd, gapMs)
        append(ordered.size, closed)
        return PracticeGroupingSummary(groups)
    }

    private fun afterGap(start: Long, end: Long, gapMs: Long) = end <= Long.MAX_VALUE - gapMs && start > end + gapMs
}
