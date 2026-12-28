package org.openmetronome.data

import kotlin.test.*
import kotlin.uuid.Uuid
import kotlinx.cinterop.ExperimentalForeignApi
import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.*
import platform.Foundation.*

@OptIn(ExperimentalForeignApi::class)
class AppleFitFileTest {
    @Test
    fun reopenPreservesIdentityIntervalsSettingsAndUnreadableFiles() {
        val id = Uuid.random().toString()
        val storage = AppleStorage(id)
        val path = storage.path("fit-activities.json")
        val settingsPath = storage.path("statistics.json")
        val preferences = JournalPreferences(StatisticsPreferences(30, 10), "Europe/Warsaw", 15, 3)
        val summary = FitSessionSummary(0, 120_000, 120_000, 60_000, null, 0, null)
        val session = FitSession.Complete(0, summary, fitIntervals(0, "0-30\n90-120"))
        val batch = listOf(FitImportCandidate("a".repeat(64), session))
        val description = FitDescription(MusicActivityKind.OTHER, "UTC", note = "Żółć 🎵")
        try {
            val selection = FitImportSelection(0, storage.fit().preview(batch).single(), description)
            val row = storage.fit().commit(batch, listOf(selection)).single()
            val opened = AppleStorage(id)
            assertEquals(row, opened.fit().read().single())
            assertEquals(row.id, opened.fit().preview(batch).single().exact?.activityId)
            assertTrue(opened.journal().read().isEmpty())
            storage.saveJournalPreferences(JournalPreferences(), preferences)
            assertEquals(preferences, opened.loadJournalPreferences())
            assertTrue(NSData().writeToFile(path, atomically = true))
            assertFails { storage.fit().update(row, null) }
            assertEquals(0uL, readAppleFile(path)?.length)
            assertTrue(NSData().writeToFile(settingsPath, atomically = true))
            assertFails { storage.saveJournalPreferences(preferences, JournalPreferences()) }
            assertEquals(0uL, readAppleFile(settingsPath)?.length)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
            NSFileManager.defaultManager.removeItemAtPath(settingsPath, error = null)
        }
    }
}
