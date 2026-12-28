package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.model.*

class ManualJournalTest {
    private val file = object : ManualJournalFile {
        var rows = emptyList<MusicActivity>()
        var fail = false
        override fun read() = rows
        override fun replace(rows: List<MusicActivity>) {
            check(!fail)
            this.rows = rows.toList()
        }
    }

    private fun open() = ManualJournal(file)
    private val day = ms("2025-01-01T00:00:00Z")
    private fun entry(from: Int, until: Int) = MusicActivityDetails.manual(
        MusicActivityKind.CONCERT, day + from * 60_000L, day + until * 60_000L, "UTC")

    @Test
    fun reopeningEditingAndDeletingPreserveOtherEntriesAndTombstones() {
        val original = open().save(entry(-15, 15), null).single()
        val second = open().save(entry(0, 30), null).first()
        val changed = open().save(entry(-10, 5), original).last()
        assertEquals(original.id, changed.id)
        assertEquals(original.createdAt, changed.createdAt)
        assertFails { open().delete(original) }
        open().delete(changed)
        assertEquals(listOf(second), open().read())
        assertNotNull(file.rows.single { it.id == changed.id }.deletedAt)
        assertFails { open().save(entry(0, 10), changed) }
    }

    @Test
    fun overlapDoesNotDoubleCountAndMidnightSplitsDays() {
        open().save(entry(-15, 15), null)
        open().save(entry(0, 30), null)
        val totals = manualJournalTotals(open().read(), day + 3_600_000, "UTC") { journalDaySlice(it, 0, null) }
        assertEquals(45 * 60_000L, totals.totalMs)
        assertEquals(30 * 60_000L, totals.todayMs)
        assertEquals(30 * 60_000L, totals.monthMs)
    }

    @Test
    fun playbackAndManualRangesShareOneClockButPracticeKeepsItsOwnZoneAndThreshold() {
        val today = journalDaySlice(day, 0, null).epochDay
        fun session(start: Long, duration: Long) = PlaybackSummary(kotlin.uuid.Uuid.random().toString(),
            day + start, duration, "+01:00", finished = true, interrupted = false)
        val sessions = listOf(session(-10_000, 20_000), session(60_000, 19_999))
        open().save(entry(0, 1), null)
        val all = journalTotals(open().read(), sessions, day + 100_000, "UTC") { journalDaySlice(it, 0, null) }
        assertEquals(89_999L, all.totalMs)
        assertEquals(79_999L, all.todayMs)
        val practice = playbackOverview(sessions, today, today) { zone, at ->
            assertEquals("+01:00", zone)
            journalDaySlice(at, 3600, null)
        }
        assertEquals(JournalDurations(20_000, 20_000, 20_000, 20_000), practice.durations)
        assertEquals(1L, practice.sessions)
        assertEquals(0, practice.activeDays)
    }

    @Test
    fun historyAndTotalsStayInSyncAfterEditFailureRetryAndDelete() {
        fun checkSnapshot(expected: List<MusicActivity>, totalMinutes: Long, todayMinutes: Long) {
            val rows = open().read()
            assertEquals(expected, rows)
            val totals = manualJournalTotals(rows, day + 3_600_000, "UTC") { journalDaySlice(it, 0, null) }
            assertEquals(totalMinutes * 60_000, totals.totalMs)
            assertEquals(todayMinutes * 60_000, totals.todayMs)
        }
        val first = open().save(entry(-15, 15), null).single()
        val second = open().save(entry(0, 30), null).first()
        checkSnapshot(listOf(second, first), 45, 30)
        val edited = manualActivity(MusicActivityKind.LESSON, "2025-01-01", "00:20", "UTC",
            "0", "25", 0, "Kontrabas", "Próba")
        file.fail = true
        assertFails { open().save(edited, first) }
        checkSnapshot(listOf(second, first), 45, 30)
        file.fail = false
        val changed = open().save(edited, first).first()
        assertEquals(first.id, changed.id)
        checkSnapshot(listOf(changed, second), 45, 45)
        open().delete(second)
        checkSnapshot(listOf(changed), 25, 25)
        open().delete(changed)
        checkSnapshot(emptyList(), 0, 0)
    }

    @Test
    fun rejectedWritesKeepPreviousData() {
        val current = open().save(entry(0, 15), null).single()
        assertFails { open().save(entry(0, 10_081), null) }
        assertFails { open().save(MusicActivityDetails.manual(MusicActivityKind.CONCERT,
            ms("2099-01-01T00:00:00Z"), ms("2099-01-01T00:01:00Z"), "UTC"), null) }
        file.fail = true
        assertFails { open().delete(current) }
        assertEquals(listOf(current), open().read())
        file.rows = listOf(current, current)
        assertFails { open().read() }
    }
}
