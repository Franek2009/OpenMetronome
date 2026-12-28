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

    @Test
    fun checkpointsSurviveReopeningAndAnUnreadableSessionDoesNotEraseOthers() {
        val id = Uuid.random().toString()
        val path = AppleStorage(id).path("sessions")
        fun open() = AppleSessionFiles(AppleStorage(id))
        val first = PlaybackSummary(Uuid.random().toString(), 1000, 20, "UTC", false, false)
        val final = first.copy(durationMs = 1000, finished = true, interrupted = true)
        val next = first.copy(id = Uuid.random().toString(), startedAt = 3000)
        val timeline = SessionTimeline(true, listOf(SessionConfiguration(0, ConfigCodec.encode(MetronomeConfig()))))
        try {
            assertTrue(open().read().isEmpty())
            open().write(RecordedPlayback(first, timeline))
            assertEquals(first, open().read().single())
            repeat(2) { open().write(RecordedPlayback(final, timeline)) }
            open().write(RecordedPlayback(next, timeline))
            assertEquals(listOf(next, final), open().read())
            val broken = path + "/" + next.id + ".json"
            assertTrue(NSData().writeToFile(broken, atomically = true))
            assertFails { open().read() }
            assertEquals(0uL, readAppleFile(broken)?.length)
            assertTrue(NSFileManager.defaultManager.removeItemAtPath(broken, error = null))
            assertEquals(final, open().read().single())
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    @Test
    fun groupingReopensAndRejectsStaleOrDamagedCorrections() {
        val storage = AppleStorage(Uuid.random().toString())
        val path = storage.path("grouping.json")
        fun open() = AppleGroupingFile(storage)
        try {
            val empty = open().read()
            val one = Uuid.random().toString()
            val two = Uuid.random().toString()
            val joined = JournalGrouping(PracticeGroupingGap.MINUTES_15,
                listOf(GroupingCorrection(Uuid.random().toString(), 1, GroupingCorrectionKind.JOIN, one, two),
                    GroupingCorrection(Uuid.random().toString(), 2, GroupingCorrectionKind.FINISH_AFTER, two,
                        deletedAt = 1234)))
            open().replace(empty, joined)
            assertFails { open().replace(empty, empty) }
            assertEquals(joined, open().read())
            assertTrue(NSData().writeToFile(path, atomically = true))
            assertFails { open().replace(joined, empty) }
            assertEquals(0uL, readAppleFile(path)?.length)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    @Test
    fun analysisExcludesShortPlaybackAndKeepsIncompleteTimeUnknown() {
        val storage = AppleStorage(Uuid.random().toString())
        val files = AppleSessionFiles(storage)
        val config = ConfigCodec.encode(MetronomeConfig(tempo = Tempo(120)))
        fun add(duration: Long, complete: Boolean) {
            val summary = PlaybackSummary(Uuid.random().toString(), 0, duration, "UTC", true, false)
            files.write(RecordedPlayback(summary, SessionTimeline(complete, listOf(SessionConfiguration(0, config)))))
        }
        try {
            add(19_999, true)
            add(20_000, true)
            add(25_000, false)
            val analysis = storage.analyze(files.read())
            assertEquals(20_000L, analysis.knownMs)
            assertEquals(20_000L, analysis.tempoMs["120–179.99 BPM"])
            assertEquals(25_000L, analysis.unknownMs)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(storage.path("sessions"), error = null)
        }
    }
}
