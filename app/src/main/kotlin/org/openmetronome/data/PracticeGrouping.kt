package org.openmetronome.data

import java.time.Instant

@ConsistentCopyVisibility
data class PracticeGroupingPreview internal constructor(
    val change: PracticeGroupingChange, val before: List<PracticeGroup>, val after: List<PracticeGroup>,
    internal val correctionsToReset: Set<String>, internal val gap: PracticeGroupingGap, internal val at: Instant,
) {
    val resetCount: Int get() = correctionsToReset.size
}

/** Preserve the original Instant when AppData rechecks a preview inside its transaction. */
internal class PracticeGrouping(
    playbacks: List<GroupingPlayback>, corrections: List<GroupingCorrection>,
    private val gap: PracticeGroupingGap, private val at: Instant,
) {
    private val rules = PracticeGroupingRules(playbacks, corrections, gap, at.toEpochMilli())

    fun summarize(): PracticeGroupingSummary = rules.summarize()

    data class Plan(val preview: PracticeGroupingPreview, val addition: GroupingCorrection?)

    fun plan(change: PracticeGroupingChange): Plan {
        val plan = rules.plan(change)
        val preview = PracticeGroupingPreview(change, plan.before, plan.after, plan.correctionsToReset, gap, at)
        return Plan(preview, plan.addition)
    }
}
