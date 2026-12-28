package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.*

class FitJournalTest {
    private val file = object : FitFile {
        var rows = emptyList<FitRecord>()
        var fail = false
        override fun read() = rows
        override fun replace(rows: List<FitRecord>) {
            check(!fail)
            this.rows = rows.toList()
        }
    }
    private val summary = FitSessionSummary(0, 120_000, 120_000, 60_000, 120_000, 0, 0)
    private val session = FitSession.Complete(0, summary, fitIntervals(0, "0-30\n90-120"))
    private val first = FitImportCandidate("a".repeat(64), session)
    private val description = FitDescription(MusicActivityKind.LESSON, "UTC", "Bas", "Próba")
    private val journal = FitJournal(file)

    @Test
    fun exactDuplicatesStalePreviewAndRestoreKeepEditedData() {
        val batch = listOf(first, first)
        val matches = journal.preview(batch)
        assertTrue(matches[0].selectedByDefault)
        assertTrue(matches[1].exactInBatch)
        val choices = listOf(FitImportSelection(0, matches[0], description))
        assertFails { journal.commit(batch, choices + FitImportSelection(1, matches[1], description)) }
        assertTrue(journal.read().isEmpty())
        val original = journal.commit(batch, choices).single()
        assertFailsWith<FitImportConflict> { journal.commit(batch, choices) }
        val edited = journal.update(original, original.details.copy(note = "Zmieniony opis")).single()
        journal.update(edited, null)
        assertTrue(journal.read().isEmpty())
        val restore = FitImportSelection(0, journal.preview(batch).first(), description)
        assertFails { journal.commit(batch, listOf(restore)) }
        val restored = journal.commit(batch, listOf(restore.copy(restoreDeleted = true))).single()
        assertEquals(edited.id, restored.id)
        assertEquals(edited.details, restored.details)
        assertEquals(1, file.rows.size)
    }

    @Test
    fun possibleDuplicatesAndSummaryRequireSeparateConsentBeforeAtomicWrite() {
        val summaryOnly = FitSession.SummaryOnly(0, summary, FitSessionProblem.MISSING_TIMER_BOUNDARY)
        val batch = listOf(first, FitImportCandidate("b".repeat(64), summaryOnly))
        val matches = journal.preview(batch)
        assertTrue(matches.none { it.selectedByDefault })
        val one = FitImportSelection(0, matches[0], description, confirmPossible = true)
        val two = FitImportSelection(1, matches[1], description, confirmPossible = true)
        assertFails { journal.commit(batch, listOf(one, two)) }
        val accepted = listOf(one, two.copy(confirmSummaryOnly = true))
        file.fail = true
        assertFails { journal.commit(batch, accepted) }
        assertTrue(journal.read().isEmpty())
        file.fail = false
        val rows = journal.commit(batch, accepted)
        val summaryRow = rows.single { it.details.intervals.isEmpty() }
        val settings = JournalPreferences(musicDayMinutes = 1, weeklyGoalDays = 1)
        fun totals() = journalTotals(journal.read(), emptyList(), 200_000, "UTC", settings) {
            journalDaySlice(it, 0, null)
        }
        assertEquals(60_000L, totals().totalMs)
        assertEquals(1, totals().currentWeek.activeDays)
        assertEquals(1, totals().weekStreak.current)
        val filled = summaryRow.details.copy(intervals = fitIntervals(0, "30-90"), intervalResolutionMs = 1000)
        journal.update(summaryRow, filled)
        assertEquals(120_000L, totals().totalMs)
        assertFails { journal.update(summaryRow, null) }
        assertEquals(2, journal.read().size)
    }

    @Test
    fun intervalsAndPreferencesRejectInvalidValues() {
        assertFails { fitIntervals(Long.MAX_VALUE, "0-1") }
        assertFails { fitIntervals(0, "1-9223372036854775807") }
        assertFails { fitIntervals(0, "60-20") }
        assertFails { JournalPreferences(musicZone = "Mars/Test") }
        assertFails { JournalPreferences(weeklyGoalDays = 8) }
        assertFails { JournalPreferences(musicDayMinutes = -1) }
    }
}
