package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.model.*

class ManualActivityTest {
    private fun entry(date: String, time: String, hours: String = "0", minutes: String = "30", rest: Long = 0) =
        manualActivity(MusicActivityKind.LESSON, date, time, "Europe/Warsaw", hours, minutes, rest, "  Bas ", " Próba ")

    @Test
    fun rejectsMissingAndAmbiguousTimesAndPreservesElapsedDuration() {
        for (day in listOf("2025-03-30", "2025-10-26")) {
            assertFails { entry(day, "02:30") }
        }
        val activity = entry("2025-03-30", "01:45")
        assertEquals(ms("2025-03-30T00:45:00Z"), activity.startAt)
        assertEquals(JournalTime("2025-03-30", "03:15"), journalTime(activity.endAt, activity.zoneId))
        assertEquals("Bas", activity.instrument)
        assertEquals("Próba", activity.note)
    }

    @Test
    fun candidateOffsetsRequireOneExactMatch() {
        val wall = ms("2025-03-30T02:30:00Z")
        val transition = ms("2025-03-30T01:00:00Z")
        assertFails { resolveJournalTime(wall) { if (it < transition) 3600 else 7200 } }
        assertFails { resolveJournalTime(wall) { if (it < transition) 7200 else 3600 } }
        assertEquals(wall - 20_700_000, resolveJournalTime(wall) { 20700 })
    }

    @Test
    fun validDurationAndExplicitDateSurviveMidnight() {
        val d = "2024-02-29"
        val activity = entry(d, "23:55:01", rest = 23_000)
        assertEquals(JournalTime("2024-03-01", "00:25:24"), journalTime(activity.endAt, activity.zoneId))
        assertEquals(604_800_000L, entry(d, "12:00", "168", "0").timerDurationMs)
        assertFails { entry(d, "12:00", "168", "1") }
        assertFails { entry(d, "12:00", "0", "0") }
        assertFails { entry("2025-02-29", "12:00") }
        assertFails { entry(d, "24:00") }
    }
}
