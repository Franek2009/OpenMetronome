package org.openmetronome.data

import kotlin.test.*
import kotlin.time.Instant

internal fun ms(iso: String) = Instant.parse(iso).toEpochMilliseconds()

internal fun checkWarsawChange(start: String, end: String, hours: Int, slice: (Long) -> MusicDaySlice) {
    val from = ms(start)
    val until = ms(end)
    val day = slice(from).epochDay
    val ranges = listOf(
        MusicStatisticsRange(from - 60_000, until + 60_000, false),
        MusicStatisticsRange(from, 3_600_000, true),
    )
    val totals = MusicStatisticsCore.calculate(ranges, until + 60_000, day + 1, day - 28, 1, null, sliceAt = slice)
    assertEquals(listOf(day - 1, day, day + 1), totals.days.map { it.date })
    assertEquals(listOf(60_000L, hours * 3_600_000L, 60_000L), totals.days.map { it.durationMs })
    assertEquals(until - from + 120_000L, totals.totalMs)
}

class JournalDayTest {
    @Test
    fun springForwardAndFallBackCountElapsedTimeOnlyOnce() {
        val spring = ms("2025-03-30T01:00:00Z")
        checkWarsawChange("2025-03-29T23:00:00Z", "2025-03-30T22:00:00Z", 23) {
            if (it < spring) journalDaySlice(it, 3600, spring) else journalDaySlice(it, 7200, null)
        }
        val autumn = ms("2025-10-26T01:00:00Z")
        checkWarsawChange("2025-10-25T22:00:00Z", "2025-10-26T23:00:00Z", 25) {
            if (it < autumn) journalDaySlice(it, 7200, autumn) else journalDaySlice(it, 3600, null)
        }
    }

    @Test
    fun midnightFractionalZonesAndClocksMovingBackAcrossDates() {
        assertEquals(MusicDaySlice(-1, 0), journalDaySlice(-1, 0, null))
        assertEquals(MusicDaySlice(0, 65_700_000), journalDaySlice(0, 20_700, null))
        assertEquals(MusicDaySlice(0, 1_000), journalDaySlice(0, 0, 1_000))
        assertEquals(MusicDaySlice(-1, 3_600_000), journalDaySlice(1_000, -3600, null))
        assertFailsWith<IllegalArgumentException> { journalDaySlice(0, 0, 0) }
    }
}
