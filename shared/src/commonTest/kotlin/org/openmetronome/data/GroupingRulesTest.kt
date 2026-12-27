package org.openmetronome.data

import kotlin.random.Random
import kotlin.test.*

class GroupingRulesTest {
    private fun id(n: Int) = "00000000-0000-0000-0000-" + n.toString().padStart(12, '0')
    private fun playback(n: Int) = GroupingPlayback(id(n), n * 600_000L, 10_000, true)

    @Test
    fun competingRangesMatchAnIndependentScanOfEveryBoundary() {
        val history = List(48, ::playback)
        val random = Random(247)
        repeat(30) {
            val rules = List(90) { i ->
                val from = random.nextInt(0, history.lastIndex)
                val to = random.nextInt(from + 1, history.size)
                val kind = GroupingCorrectionKind.entries.random(random)
                GroupingCorrection(id(100 + i), i + 1L, kind, id(from),
                    if (kind == GroupingCorrectionKind.JOIN) id(to) else null,
                    if (random.nextInt(4) == 0) 1L else null)
            }
            val positions = history.mapIndexed { index, p -> p.id to index }.toMap()
            val expected = (1..history.lastIndex).filter { boundary ->
                val winner = rules.lastOrNull { rule ->
                    val anchor = positions.getValue(rule.playbackId)
                    rule.deletedAt == null && when (rule.kind) {
                        GroupingCorrectionKind.JOIN -> boundary in (anchor + 1)..positions.getValue(rule.otherPlaybackId!!)
                        GroupingCorrectionKind.SPLIT_BEFORE -> boundary == anchor
                        GroupingCorrectionKind.FINISH_AFTER -> boundary == anchor + 1
                    }
                }
                winner?.kind != GroupingCorrectionKind.JOIN
            }
            val actual = PracticeGroupingRules(history.reversed(), rules.shuffled(random), PracticeGroupingGap.DISABLED, 0)
                .summarize().groups
            assertEquals(expected.map(::id), actual.drop(1).map { it.playbackIds.first() })
            assertEquals(history.map { it.id }, actual.flatMap { it.playbackIds })
        }
    }

    @Test
    fun explicitSplitSurvivesGapChangesAndRetriesUntilOverridden() {
        val history = listOf(playback(1), playback(2))
        fun rules(vararg corrections: GroupingCorrection, gap: PracticeGroupingGap = PracticeGroupingGap.MINUTES_5) =
            PracticeGroupingRules(history, corrections.toList(), gap, 0)
        val split = PracticeGroupingChange.SplitBefore(id(2))
        val first = assertNotNull(rules().plan(split).addition)
        assertEquals(2, rules(first, gap = PracticeGroupingGap.MINUTES_30).summarize().groups.size)
        val retry = rules(first).plan(split)
        assertNull(retry.addition)
        assertTrue(retry.before.isEmpty() && retry.after.isEmpty())
        val join = assertNotNull(rules(first).plan(PracticeGroupingChange.Join(id(1), id(2))).addition)
        val renewed = assertNotNull(rules(first, join).plan(split).addition)
        assertTrue(renewed.sequenceNumber > join.sequenceNumber)
        assertNull(rules(first, join, renewed).plan(split).addition)
    }

    @Test
    fun joinAndResetPreserveElapsedPlaybackAndValidateAnchors() {
        val history = listOf(playback(1), playback(2))
        val engine = PracticeGroupingRules(history, emptyList(), PracticeGroupingGap.MINUTES_5, 0)
        val join = engine.plan(PracticeGroupingChange.Join(id(1), id(2)))
        assertEquals(20_000L, join.after.single().playbackMs)
        assertEquals(610_000L, join.after.single().spanMs)
        val correction = assertNotNull(join.addition)
        val updated = PracticeGroupingRules(history, listOf(correction), PracticeGroupingGap.MINUTES_5, 0)
        val reset = updated.plan(PracticeGroupingChange.ResetGroup(id(2)))
        assertEquals(setOf(correction.id), reset.correctionsToReset)
        assertEquals(2, reset.after.size)
        assertFailsWith<IllegalArgumentException> { correction.copy(playbackId = "invalid") }
        assertFailsWith<IllegalArgumentException> { correction.copy(otherPlaybackId = id(1)) }
        assertFailsWith<ArithmeticException> { playback(1).copy(startedAt = Long.MAX_VALUE).endedAt }
        assertFailsWith<ArithmeticException> { join.after.single().copy(startedAt = Long.MIN_VALUE).spanMs }
    }
}
