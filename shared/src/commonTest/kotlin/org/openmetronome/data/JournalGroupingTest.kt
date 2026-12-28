package org.openmetronome.data

import kotlin.test.*

class JournalGroupingTest {
    private fun playback(n: Int, start: Long, duration: Long = 60_000) = PlaybackSummary(
        "00000000-0000-0000-0000-" + n.toString().padStart(12, '0'), start, duration, "UTC", true, false)
    private val first = playback(1, 0)
    private val second = playback(2, 1_860_000)
    private val rows = listOf(second, first)
    private val settings = JournalGrouping()

    @Test
    fun inclusiveGapAndAverageFollowTheLastPlayback() {
        val deadline = second.startedAt + second.durationMs + 1_800_001
        val open = settings.summarize(rows, deadline - 1)
        assertEquals(listOf(first.id, second.id), open.groups.single().playbackIds)
        assertEquals(deadline, open.nextClosure(settings.gap))
        assertNull(open.averageCompletedPlaybackMs)
        val closed = settings.summarize(rows, deadline)
        assertEquals(120_000L, closed.averageCompletedPlaybackMs)
        assertNull(closed.nextClosure(settings.gap))
        val active = listOf(second.copy(finished = false), first)
        assertNull(settings.summarize(active, deadline).averageCompletedPlaybackMs)
        assertFails { settings.preview(active, deadline, PracticeGroupingChange.FinishAfter(second.id)) }
    }

    @Test
    fun previewGuardsAndTombstonesPreservePlaybackData() {
        val edit = settings.preview(rows, 0, PracticeGroupingChange.SplitBefore(second.id))
        assertEquals(2, edit.plan.after.size)
        assertFails { edit.apply(settings, rows + playback(3, 5_000_000), 1) }
        assertFails { edit.apply(settings.copy(gap = PracticeGroupingGap.DISABLED), rows, 1) }
        val split = edit.apply(settings, rows, 1)
        val joined = split.preview(rows, 2, PracticeGroupingChange.Join(first.id, second.id))
            .apply(split, rows, 3).copy(gap = PracticeGroupingGap.DISABLED)
        assertEquals(120_000L, joined.summarize(rows, 4).groups.single().playbackMs)
        val reset = joined.preview(rows, 5, PracticeGroupingChange.ResetGroup(second.id)).apply(joined, rows, 6)
        assertEquals(listOf(6L, 6L), reset.corrections.map { it.deletedAt })
        assertEquals(2, reset.summarize(rows, 7).groups.size)
        assertEquals(PracticeGroupingGap.DISABLED, reset.gap)
    }

    @Test
    fun thresholdsSplitAtMidnightAndShortDaysDoNotExtendStreaks() {
        val day = 86_400_000L
        val history = listOf(playback(1, day - 300_000, 600_000), playback(2, day * 2),
            playback(3, day * 3, 10_000))
        val overview = playbackOverview(history, 2, 0) { _, time -> journalDaySlice(time, 0, null) }
        assertEquals(2, overview.activeDays)
        assertEquals(2, overview.stats.currentStreak)
        assertEquals(2, overview.stats.longestStreak)
        assertEquals(330_000L, overview.stats.averageSessionMs)
        assertEquals(60_000L, overview.durations.todayMs)
        assertEquals(660_000L, overview.durations.totalMs)
        assertEquals("1970-01-02", overview.stats.bestDay?.date)
    }
}
