package org.openmetronome.data

import kotlin.test.*

class MusicStatisticsCoreTest {
    private val day = 86_400_000L

    @Test
    fun unionClipsAtNowAcrossAClockChangeAndMidnight() {
        val hour = 3600000L
        val ranges = listOf(MusicStatisticsRange(0, 23 * hour, true),
            MusicStatisticsRange(12 * hour, 48 * hour, false), MusicStatisticsRange(49 * hour, hour, true))
        val totals = MusicStatisticsCore.calculate(ranges, 47 * hour, 5, 5, 5, 2) { cursor ->
            when {
                cursor < 2 * hour -> MusicDaySlice(4, 2 * hour)
                cursor < 23 * hour -> MusicDaySlice(4, 23 * hour)
                else -> MusicDaySlice(5, 48 * hour)
            }
        }
        assertEquals(listOf(23 * hour, 24 * hour), totals.days.map { it.durationMs })
        assertEquals(47 * hour, totals.totalMs)
        assertEquals(24 * hour, totals.monthMs)
        assertEquals(MusicStreak(2, 2), totals.dayStreak)
        assertEquals(MusicWeekTotal(4, 2, 2), totals.currentWeek)
    }

    @Test
    fun mondayBeforeEpochAndAnOpenWeekDoNotBreakTheStreak() {
        val ranges = listOf(-10L, -9L, -3L, -2L, 4L).map { MusicStatisticsRange(it * day, 60_000, true) }
        val stats = MusicStatisticsCore.calculate(ranges, 5 * day, 5, 0, 1, 2) {
            MusicDaySlice(it / day, it + day)
        }
        assertEquals(MusicStreak(2, 2), stats.weekStreak)
        assertEquals(MusicWeekTotal(4, 1, 2), stats.currentWeek)
        assertEquals(60_000L, stats.weekMs)
        assertEquals(300_000L / 16, stats.averageCalendarDayMs)
    }

    @Test
    fun repeatedDatesAccumulateAndInvalidBoundsFail() {
        val range = MusicStatisticsRange(0, 300, true)
        val stats = MusicStatisticsCore.calculate(listOf(range), 300, 11, 1, 0, null) {
            MusicDaySlice(if (it == 100L) 10 else 11, it + 100)
        }
        assertEquals(listOf(MusicDayTotal(10, 100, true), MusicDayTotal(11, 200, true)), stats.days)
        assertFailsWith<IllegalArgumentException> {
            MusicStatisticsCore.calculate(listOf(range), 300, 11, 1, 0, null) { MusicDaySlice(11, it) }
        }
        assertFailsWith<ArithmeticException> { MusicStatisticsRange(1, Long.MAX_VALUE, true).endAt() }
    }
}
