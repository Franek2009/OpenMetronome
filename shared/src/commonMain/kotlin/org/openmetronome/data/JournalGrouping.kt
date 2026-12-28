package org.openmetronome.data

/** A correction changes boundaries only. The original playback files are never rewritten. */
data class JournalGrouping(
    val gap: PracticeGroupingGap = PracticeGroupingGap.DEFAULT,
    val corrections: List<GroupingCorrection> = emptyList(),
) {
    init {
        require(corrections.distinctBy { it.id }.size == corrections.size)
        require(corrections.distinctBy { it.sequenceNumber }.size == corrections.size)
    }

    private fun rules(rows: List<PlaybackSummary>, at: Long) = PracticeGroupingRules(
        rows.map { GroupingPlayback(it.id, it.startedAt, it.durationMs, it.finished) }, corrections, gap, at)

    fun summarize(rows: List<PlaybackSummary>, at: Long) = rules(rows, at).summarize()

    fun preview(rows: List<PlaybackSummary>, at: Long, change: PracticeGroupingChange): GroupingEdit {
        val plan = rules(rows, at).plan(change)
        return GroupingEdit(this, rows, plan)
    }
}

class GroupingEdit internal constructor(
    private val source: JournalGrouping, private val rows: List<PlaybackSummary>,
    val plan: PracticeGroupingRules.Plan,
) {
    fun apply(current: JournalGrouping, sessions: List<PlaybackSummary>, at: Long): JournalGrouping {
        check(source == current && rows == sessions) { "History changed since the preview" }
        val updated = current.corrections.map {
            if (it.id in plan.correctionsToReset) it.copy(deletedAt = at) else it
        }
        return current.copy(corrections = updated + listOfNotNull(plan.addition))
    }
}

/** With an inclusive gap, the last group closes one millisecond after the boundary. */
fun PracticeGroupingSummary.nextClosure(gap: PracticeGroupingGap): Long? {
    val end = groups.lastOrNull()?.takeUnless { it.completed }?.endedAt ?: return null
    val delay = (gap.minutes ?: return null) * 60_000L + 1
    return if (end > Long.MAX_VALUE - delay) null else end + delay
}
