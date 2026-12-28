package org.openmetronome.data

import kotlin.test.*
import kotlin.uuid.Uuid
import kotlinx.cinterop.ExperimentalForeignApi
import org.openmetronome.domain.model.*
import platform.Foundation.*

@OptIn(ExperimentalForeignApi::class)
class AppleJournalFileTest {
    @Test
    fun isolatedJournalSurvivesReopeningAndRejectsUnreadableFile() {
        val id = Uuid.random().toString()
        val path = AppleStorage(id).path("manual-activities.json")
        fun open() = AppleStorage(id).journal()
        val details = MusicActivityDetails.manual(MusicActivityKind.LESSON, 0, 60000,
            "Europe/Warsaw", note = "Żółć 🎵\nPróba")
        try {
            val item = open().save(details, null).single()
            assertEquals(item, open().read().single())
            val changed = open().save(details.copy(instrument = "Bas", note = "  Próba 🎵  "), item).single()
            assertEquals(changed, open().read().single())
            val zone = AppleJournalZone("Europe/Warsaw")
            fun total() = manualJournalTotals(open().read(), 120_000L, "Europe/Warsaw", zone::sliceAt).totalMs
            assertEquals(60_000L, total())
            open().delete(changed)
            assertTrue(open().read().isEmpty())
            assertEquals(0L, total())
            assertNotNull(AppleJournalFile(path).read().single().deletedAt)
            assertTrue(NSData().writeToFile(path, atomically = true))
            assertFails { open().save(details, null) }
            assertEquals(0uL, readAppleFile(path)?.length)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }
}
