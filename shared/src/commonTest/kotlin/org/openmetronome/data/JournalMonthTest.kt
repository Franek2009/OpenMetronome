package org.openmetronome.data

import kotlin.test.*
import kotlin.time.Instant

class JournalMonthTest {
    private fun day(date: String) = Instant.parse(date + "T00:00:00Z").toEpochMilliseconds() / 86_400_000

    @Test
    fun mondayFirstLeapYearsAndYearBoundary() {
        val feb = JournalMonth(day("2024-02-29"))
        assertEquals(29, feb.length)
        assertEquals(3, feb.leading)
        assertEquals(5, feb.weeks)
        assertEquals("2024-03-01", JournalMonth.date(feb.next))
        assertEquals(28, JournalMonth(day("2100-02-01")).length)
        assertEquals(4, JournalMonth(day("2021-02-01")).weeks)
        assertEquals(6, JournalMonth(day("2021-05-01")).weeks)
        val january = JournalMonth(0)
        assertEquals("1969-12", JournalMonth(january.first - 1).label)
        assertEquals("1970-02", JournalMonth(january.next).label)
    }

    @Test
    fun midnightIsExclusiveInRecordingZone() {
        val session = PlaybackSummary("00000000-0000-0000-0000-000000000001", 82_799_000, 1000, "+01:00", true, false)
        fun slice(time: Long) = journalDaySlice(time, 3600, null)
        assertTrue(session.includesDay(0, ::slice))
        assertFalse(session.includesDay(1, ::slice))
        assertTrue(session.copy(durationMs = 1001).includesDay(1, ::slice))
    }
}
