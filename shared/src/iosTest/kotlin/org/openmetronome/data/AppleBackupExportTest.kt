@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import kotlin.test.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.*
import platform.Foundation.*

class AppleBackupExportTest {
    private val storage = AppleStorage(Uuid.random().toString())
    private val files = AppleSessionFiles(storage)
    private val manager = NSFileManager.defaultManager

    private fun isolated(test: () -> Unit) {
        try { test() } finally {
            for (name in listOf("configuration.json", "samples.json", "pulse.wav", "sessions", "presets.json",
                    "statistics.json", "grouping.json", "manual-activities.json", "fit-activities.json")) {
                manager.removeItemAtPath(storage.path(name), error = null)
            }
        }
    }

    @Test fun exportStoredDataAndCleanOnlyTheTemporaryCopy() = isolated {
        val path = storage.path("pulse.wav")
        val wav = SamplePcm.encodeCanonical(ShortArray(480) { (it % 20 * 100).toShort() })
        val data = wav.usePinned { NSData.create(bytes = it.addressOf(0), length = wav.size.toULong()) }
        assertTrue(data.writeToFile(path, atomically = true))
        val sample = storage.samples().importSample(NSURL.fileURLWithPath(path))
        val config = MetronomeConfig(sound = SoundConfig(customSampleId = sample.id))
        storage.saveConfiguration(config)
        val preset = storage.presets().save("Próba", config, null).single()
        val row = PlaybackSummary(Uuid.random().toString(), -10, 50, "UTC", false, false)
        val timeline = SessionTimeline(true, listOf(SessionConfiguration(0, ConfigCodec.encode(config))))
        files.write(RecordedPlayback(row, timeline))
        val recovered = row.copy(finished = true, interrupted = true)
        val correction = GroupingCorrection(Uuid.random().toString(), 1, GroupingCorrectionKind.FINISH_AFTER, row.id)
        AppleGroupingFile(storage).replace(JournalGrouping(), JournalGrouping(PracticeGroupingGap.MINUTES_15, listOf(correction)))
        storage.saveJournalPreferences(JournalPreferences(), JournalPreferences(StatisticsPreferences(30, 10), "UTC", 20, 4))
        val manual = MusicActivity(Uuid.random().toString(),
            MusicActivityDetails.manual(MusicActivityKind.LESSON, 0, 1000, "UTC", note = "Ćwiczenie"), 1, 2, 2)
        AppleJournalFile(storage.path("manual-activities.json")).replace(listOf(manual))
        val summary = FitSessionSummary(0, 120_000, 120_000, 60_000, null, 0, null)
        val session = FitSession.Complete(0, summary, fitIntervals(0, "0-30\n90-120"))
        val batch = listOf(FitImportCandidate("a".repeat(64), session))
        val selection = FitImportSelection(0, storage.fit().preview(batch).single(),
            FitDescription(MusicActivityKind.OTHER, "UTC", note = "Próba FIT"))
        val fit = storage.fit().commit(batch, listOf(selection)).single()
        val export = storage.exportBackup(config, listOf(recovered))
        val target = checkNotNull(export.url.path)
        try {
            assertTrue(target.endsWith(".ombak"))
            val bytes = checkNotNull(readAppleFile(target))
            val restored = BackupZip.read(checkNotNull(bytes.bytes).readBytes(bytes.length.toInt()))
            with(restored.metadata) {
                assertEquals(3, version)
                assertEquals(config, ConfigCodec.decode(settings))
                assertEquals(preset, presets.single())
                assertEquals(recovered.forBackup(timeline), sessions.single())
                assertEquals(listOf(10L, 40L), days.map { it.durationMs })
                assertEquals(listOf(manual, fit), musicActivities)
                assertEquals(fit.id, fitOrigins.single().activityId)
                assertEquals("fit-sha256:v1:" + "a".repeat(64) + ":0", fitOrigins.single().importKey)
                assertEquals(correction, groupingCorrections.single())
                val prefs = BackupPreferencesCodec.decode(checkNotNull(preferences))
                assertEquals(PracticeGroupingGap.MINUTES_15, prefs.groupingGap)
                assertEquals(4, prefs.musicStatistics?.weeklyGoalDays)
                assertEquals(sample.id, samples.single().id)
            }
            val testId = Uuid.random().toString()
            val targetStore = AppleStorage(testId)
            val plan = AppleRestorePlan.read(export.url)
            val next = targetStore.restoreBackup(plan)
            try {
                val reopened = AppleStorage(testId)
                val again = reopened.exportBackup(config, AppleSessionFiles(reopened).read())
                try {
                    val copy = AppleRestorePlan.read(again.url).data.backup
                    assertEquals(restored.metadata, copy.metadata)
                    assertContentEquals(restored.sampleFiles.getValue(sample.id), copy.sampleFiles.getValue(sample.id))
                } finally { again.discard() }
            } finally {
                val folder = next.path("configuration.json").substringBeforeLast('/')
                check(folder.startsWith(targetStore.path("store-")))
                manager.removeItemAtPath(folder, error = null)
                manager.removeItemAtPath(targetStore.path("active-store.json"), error = null)
            }
            assertContentEquals(sample.library.bank.getValue(sample.id),
                SamplePcm.decodeCanonical(restored.sampleFiles.getValue(sample.id)))
        } finally { export.discard() }
        assertFalse(manager.fileExistsAtPath(target))
        assertTrue(manager.fileExistsAtPath(path))
        assertEquals(config, storage.loadConfiguration())
        assertEquals(row, files.read().single())
    }

    @Test fun refuseStaleOrDamagedDataWithoutChangingFiles() = isolated {
        val config = MetronomeConfig()
        val row = PlaybackSummary(Uuid.random().toString(), 0, 500, "UTC", true, false)
        files.write(RecordedPlayback(row, SessionTimeline(true, listOf(SessionConfiguration(0, ConfigCodec.encode(config))))))
        assertFails { storage.exportBackup(config, emptyList()) }
        assertFails { storage.exportBackup(config, listOf(row.copy(durationMs = 501))) }
        assertFails { storage.exportBackup(config.copy(tempo = Tempo(99)), listOf(row)) }
        val library = storage.path("samples.json")
        assertTrue(NSData().writeToFile(library, atomically = true))
        assertFails { storage.exportBackup(config, listOf(row)) }
        assertEquals(0uL, readAppleFile(library)?.length)
        assertEquals(row, files.read().single())
    }
}
