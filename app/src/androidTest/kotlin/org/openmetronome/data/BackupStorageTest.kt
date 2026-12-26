package org.openmetronome.data

import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.*
import java.io.*
import java.util.UUID

/** Real file-backed Room, DataStore and sample files; never production storage or playback. */
@RunWith(AndroidJUnit4::class)
class BackupStorageTest {
    @Test fun csvExportBlocksNewPlaybackUntilItsSnapshotHasFinished(): Unit = runBlocking {
        fixture { data, _ ->
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            try {
                data.exportCsv { object : ByteArrayOutputStream() {
                    override fun write(bytes: ByteArray, offset: Int, count: Int) {
                        entered.countDown(); check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                        super.write(bytes, offset, count)
                    }
                } }
                assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                assertFalse(data.reservePlayback())
            } finally { release.countDown() }
            data.awaitWrites()
            assertFalse(data.exporting.value)
            assertTrue(data.reservePlayback()); data.playbackFinished()
        }
    }

    @Test fun oversizedHistoryIsRejectedBeforeLoadingWholePayloadOrOpeningDestination(): Unit = runBlocking {
        fixture { data, dir ->
            val config = ConfigCodec.encode(MetronomeConfig())
            val payload = SessionTimelineCodec.encode(SessionTimeline(true, List(500) { SessionConfiguration(it.toLong(), config) }))
            val count = BackupArchive.MAX_ARCHIVE_BYTES / payload.toByteArray().size + 2
            check(count <= 100)
            val history = List(count) { PracticeSession("size-$it", 0, 1000, 1000, true, false, "UTC", config, payload) }
            data.dao.insertSessions(history)
            assertTrue(data.dao.backupSessionBytes() > BackupArchive.MAX_ARCHIVE_BYTES)
            data.prepareBackupDocument(3)
            awaitBackup(data)
            assertNull(data.takeBackupDocumentRequest())
            val notice = data.backupNotice.value.orEmpty()
            assertTrue(notice, notice.contains("przekracza limit pojemności"))
            assertTrue(notice.contains("Dane aplikacji pozostały bez zmian"))
            assertTrue(notice, notice.contains("v2") && notice.contains("Pomija aktywności muzyczne (w tym FIT)"))
            assertTrue(notice.contains("CSV") && notice.contains("nie można przywrócić danych"))
            assertFalse(notice.contains("niepełny"))
            assertTrue(File(dir, "backup-staging").listFiles().orEmpty().isEmpty())

            data.prepareBackupDocument(2)
            awaitBackup(data)
            assertNull(data.takeBackupDocumentRequest())
            val v2Notice = data.backupNotice.value.orEmpty()
            assertTrue(v2Notice, v2Notice.contains("przekracza limit pojemności") && v2Notice.contains("CSV"))
            assertFalse(v2Notice.contains("v2"))
            val next = PracticeSession(UUID.randomUUID().toString(), 10_000, 12_000, 2_000, true, false, "UTC", config)
            assertTrue(data.reservePlayback())
            try { data.recordSession(next) } finally { data.playbackFinished() }
            assertEquals((history + next).toSet(), data.dao.sessionsForExport().toSet())
        }
    }

    @Test fun streamingWriterClassifiesByteAndRecordLimits(): Unit = runBlocking {
        fixture { data, dir ->
            val config = ConfigCodec.encode(MetronomeConfig())
            suspend fun limited(limits: BackupStreamLimits, detail: String) {
                val failure = runCatching {
                    data.database.withTransaction {
                        StreamingBackupWriter(data.database.openHelper.writableDatabase, limits) {}
                            .write(File(dir, "limit.ombak"), 3, config, null, { error("No samples") })
                    }
                }.exceptionOrNull()
                assertTrue(failure.toString(), failure is BackupCapacityExceeded)
                assertEquals(detail, failure?.message)
            }
            limited(BackupStreamLimits(expanded = 4), "Backup byte limit exceeded")
            limited(BackupStreamLimits(compressed = 16), "Backup byte limit exceeded")

            val midnight = PracticeSession("midnight", 86_399_999, 86_400_001, 2, true, false, "UTC", config)
            data.dao.insertSessions(listOf(midnight))
            limited(BackupStreamLimits(items = 0), "Backup row limit exceeded: practice_sessions")
            limited(BackupStreamLimits(items = 1), "Session timeline exceeds supported backup size")
        }
    }
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private suspend fun <T> fixture(action: suspend (AppData, File) -> T): T {
        val dir = File(context.cacheDir, "backup-test-${UUID.randomUUID()}").also { check(it.mkdirs()) }
        val data = AppData(context, dir)
        try { data.ready.await(); return action(data, dir) }
        finally { data.closeTestStorage(); dir.deleteRecursively() }
    }
    private fun bytes(snapshot: BackupSnapshot) = ByteArrayOutputStream().also { BackupArchive.write(snapshot, it) }.toByteArray()
    private fun sample(label: String, bpm: Int): BackupSnapshot {
        val id = UUID.randomUUID().toString()
        val config = ConfigCodec.encode(MetronomeConfig(tempo = Tempo(bpm), sound = SoundConfig(customSampleId = id)))
        val wav = SamplePcm.encodeCanonical(ShortArray(96).also { it[20] = 1000; it[21] = -1000 })
        return BackupSnapshot(config, listOf(Preset(label, label, config, 1, 2)),
            listOf(PracticeSession(label, 0, 125000, 125000, true, false, "UTC", config,
                SessionTimelineCodec.encode(SessionTimeline(true, listOf(SessionConfiguration(0, config)))))),
            listOf(PracticeDay(label, "1970-01-01", 125000)), listOf(CustomSampleRecord(id, label, 3)), mapOf(id to wav), AppPreferencesCodec.encode(AppPreferences(PracticeDisplayPreferences(label == "B", label == "B"),
                if (label == "B") StatisticsPreferences(30, 10) else StatisticsPreferences(), groupingGap = PracticeGroupingGap.DEFAULT)))
    }
    private suspend fun imported(data: AppData, value: BackupSnapshot, apply: (MetronomeConfig) -> Unit = {}) {
        data.importBackup({ ByteArrayInputStream(bytes(value)) }, apply)
        data.awaitWrites()
    }
    private suspend fun exported(data: AppData): BackupSnapshot {
        val output = ByteArrayOutputStream()
        data.exportBackup { output }; awaitBackup(data)
        assertEquals("Kopia zapasowa została zapisana.", data.backupNotice.value)
        return BackupArchive.read(ByteArrayInputStream(output.toByteArray()))
    }
    private fun same(expected: BackupSnapshot, actual: BackupSnapshot) {
        assertEquals(expected.copy(sampleFiles = emptyMap()), actual.copy(sampleFiles = emptyMap()))
        assertEquals(expected.sampleFiles.keys, actual.sampleFiles.keys)
        expected.sampleFiles.forEach { (id, bytes) -> assertArrayEquals(bytes, actual.sampleFiles[id]) }
    }

    @Test fun completeRoundTripPersistsAfterReopeningAllStores(): Unit = runBlocking {
        fixture { data, dir ->
            val a = sample("A", 91); val b = sample("B", 137)
            imported(data, a); val archive = exported(data)
            imported(data, b); same(b, exported(data))
            imported(data, archive); same(a, exported(data))
            data.closeTestStorage()
            val reopened = AppData(context, dir)
            try {
                reopened.ready.await(); same(a, exported(reopened))
                assertTrue(reopened.samples.items.value.single().available)
                assertEquals(PracticeTotal(1, 125000), reopened.dao.total().first())
            } finally { reopened.closeTestStorage() }
        }
    }

    @Test fun failuresInFilesDatabaseSettingsAndUiRestorePreviousData(): Unit = runBlocking {
        fixture { data, _ ->
            val a = sample("A", 91); val b = sample("B", 137)
            imported(data, a)
            for (stage in listOf(BackupStage.FILES, BackupStage.DATABASE, BackupStage.SETTINGS)) {
                data.backupFault = { if (it == stage) throw IOException("injected $stage") }
                imported(data, b)
                assertTrue(data.backupNotice.value!!.contains("pozostają bez zmian"))
                assertFalse(data.recoveryRequired.value)
                data.backupFault = {}; same(a, exported(data))
            }
            var visible = ConfigCodec.decode(a.settings)
            imported(data, b) { visible = it; if (it.tempo.bpm == 137) throw IOException("UI") }
            assertEquals(91, visible.tempo.bpm)
            assertTrue(data.backupNotice.value!!.contains("pozostają bez zmian"))
            same(a, exported(data))
        }
    }

    @Test fun rollbackFailureRetainsRecoveryAndBlocksFurtherMutations(): Unit = runBlocking {
        fixture { data, dir ->
            val a = sample("A", 91); imported(data, a)
            data.backupFault = { if (it == BackupStage.SETTINGS || it == BackupStage.ROLLBACK_SETTINGS) throw IOException("injected $it") }
            imported(data, sample("B", 137))
            assertTrue(data.recoveryRequired.value)
            assertTrue(data.backupNotice.value!!.contains("Dane mogą być niepełne"))
            val recovery = DiskRestoreJournal(RestoreJournal(File(dir, "restore-journal")), {}).pending()
            assertFalse(recovery.committed)
            val prefs = data.settings.readRestorePreferences(recovery.snapshot.preferences)
            assertEquals(91, data.settings.restoreConfig(prefs).tempo.bpm)
            assertEquals(a.samples, recovery.snapshot.sampleRecords())
            assertArrayEquals(a.sampleFiles.values.single(), recovery.snapshot.wav(a.samples.single().id))
            assertFalse(data.reservePlayback())
            data.exportBackup { throw AssertionError("Recovery must block export") }
            assertTrue(data.backupNotice.value!!.contains("Dane mogą być niepełne"))
            var edited = false; assertFalse(data.editConfiguration { edited = true }); assertFalse(edited)
        }
    }

    @Test fun fileRollbackFailureRetainsOldDirectoryAndRecoveryArchive(): Unit = runBlocking {
        fixture { data, dir ->
            val a = sample("A", 91); imported(data, a)
            data.backupFault = { if (it == BackupStage.FILES || it == BackupStage.ROLLBACK_FILES) throw IOException("injected $it") }
            imported(data, sample("B", 137))
            assertTrue(data.recoveryRequired.value)
            val saved = File(dir, "restore-journal/active").walkTopDown().single { it.isDirectory && it.name == "old" }
            assertArrayEquals(a.sampleFiles.values.single(), File(saved, "${a.samples.single().id}.wav").readBytes())
            assertTrue(File(dir, "restore-journal/active/before/records.db").isFile)
        }
    }

    @Test fun unreadableInvalidAndFailedExportLeaveDataUnchanged(): Unit = runBlocking {
        fixture { data, _ ->
            val a = sample("A", 91); imported(data, a)
            data.importBackup({ throw SecurityException("denied") }, {}); data.awaitWrites()
            assertTrue(data.backupNotice.value!!.contains("pozostają bez zmian"))
            data.importBackup({ ByteArrayInputStream(byteArrayOf(1, 2)) }, {}); data.awaitWrites()
            same(a, exported(data))
            data.exportBackup { object : OutputStream() {
                override fun write(value: Int) { throw IOException("full") }
            } }; awaitBackup(data)
            assertTrue(data.backupNotice.value!!.contains("Plik może być niepełny"))
            same(a, exported(data))
        }
    }

    @Test fun queuedWritesAreIncludedAndConcurrentActionsAreRejected(): Unit = runBlocking {
        fixture { data, _ ->
            val entered = CompletableDeferred<Unit>(); val release = CompletableDeferred<Unit>()
            data.operation { entered.complete(Unit); release.await() }
            entered.await()
            data.saveSettings(MetronomeConfig(tempo = Tempo(83)))
            data.savePreset("Queued", MetronomeConfig())
            val output = ByteArrayOutputStream(); data.exportBackup { output }
            var secondOpened = false
            try {
            assertTrue(data.backupWorking.value)
            assertFalse(data.reservePlayback())
            var edited = false; assertFalse(data.editConfiguration { edited = true }); assertFalse(edited)
            data.saveSettings(MetronomeConfig(tempo = Tempo(200)))
            data.savePreset("Rejected", MetronomeConfig())
            data.exportBackup { secondOpened = true; ByteArrayOutputStream() }
            } finally { release.complete(Unit) }
            awaitBackup(data)
            assertFalse(secondOpened)
            val restored = BackupArchive.read(ByteArrayInputStream(output.toByteArray()))
            assertEquals(83, ConfigCodec.decode(restored.settings).tempo.bpm)
            assertEquals(listOf("Queued"), restored.presets.map { it.name })
            assertTrue(data.reservePlayback())
            var opened = false; data.exportBackup { opened = true; ByteArrayOutputStream() }
            data.awaitWrites(); assertFalse(opened); data.playbackFinished()
            val lease = data.samples.acquire() // No hardware: verifies actual library exclusion.
            try { data.exportBackup { opened = true; ByteArrayOutputStream() }; data.awaitWrites(); assertFalse(opened) }
            finally { lease.close() }
        }
    }
    private suspend fun awaitBackup(data: AppData) {
        withTimeout(10_000) { data.backupWorking.first { !it } }
        data.awaitWrites()
    }

    @Test fun abandonedDocumentRequestReleasesItsStagingAndIsNotReplayed(): Unit = runBlocking {
        fixture { data, dir ->
            data.prepareBackupDocument(3)
            assertEquals(3, withTimeout(10_000) { data.backupDocumentRequest.first { it != null } })
            assertEquals(3, data.takeBackupDocumentRequest())
            assertNull(data.takeBackupDocumentRequest())
            assertFalse(data.backupLiveReserved)
            assertTrue(File(dir, "backup-staging").walk().any { it.name == "archive.ombak" })
            data.completeBackupDocument(null)
            awaitBackup(data)
            assertTrue(File(dir, "backup-staging").listFiles().orEmpty().isEmpty())
            assertNull(data.backupNotice.value)
        }
    }

    @Test fun slowDestinationReleasesLiveReservationAndPreservesThePreparedSnapshot(): Unit = runBlocking {
        fixture { data, dir ->
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val output = ByteArrayOutputStream()
            data.savePreset("Before", MetronomeConfig())
            data.exportBackup {
                entered.countDown()
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                output
            }
            try {
                assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                assertTrue(data.backupWorking.value)
                assertFalse(data.backupLiveReserved)
                assertTrue(data.reservePlayback())
                data.playbackFinished()
                data.savePreset("During delivery", MetronomeConfig(tempo = Tempo(90)))
                withTimeout(5_000) { data.awaitWrites() }
                assertEquals(2, data.dao.allPresets().size)
            } finally { release.countDown() }
            awaitBackup(data)
            assertEquals(listOf("Before"), BackupArchive.read(output.toByteArray().inputStream()).presets.map { it.name })
            assertTrue(File(dir, "backup-staging").listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun slowValidationReleasesLiveReservationAndBlocksAnotherBackup(): Unit = runBlocking {
        fixture { data, dir ->
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            data.backupExportPhase = { phase ->
                if (phase == BackupExportPhase.VALIDATION) runBlocking {
                    entered.complete(Unit)
                    withTimeout(15_000) { release.await() }
                }
            }
            val output = ByteArrayOutputStream()
            data.savePreset("Before validation", MetronomeConfig())
            data.exportBackup { output }
            try {
                withTimeout(10_000) { entered.await() }
                assertTrue(data.backupWorking.value)
                assertFalse(data.backupLiveReserved)
                assertTrue(data.reservePlayback())
                data.playbackFinished()
                data.savePreset("During validation", MetronomeConfig(tempo = Tempo(90)))
                withTimeout(5_000) { data.awaitWrites() }
                assertEquals(2, data.dao.allPresets().size)
                data.prepareBackupDocument(3)
                var importOpened = false
                data.importBackup({ importOpened = true; ByteArrayInputStream(byteArrayOf()) }, {})
                withTimeout(5_000) { data.awaitWrites() }
                assertFalse(importOpened)
                assertNull(data.takeBackupDocumentRequest())
                assertTrue(data.backupWorking.value)
                assertEquals(0, output.size())
            } finally { release.complete(Unit) }
            awaitBackup(data)
            assertEquals(listOf("Before validation"), BackupArchive.read(output.toByteArray().inputStream()).presets.map { it.name })
            assertFalse(data.backupLiveReserved)
            assertTrue(File(dir, "backup-staging").listFiles().orEmpty().isEmpty())
        }
    }

    @Test fun failedOrCancelledValidationCleansStagingBeforeAnyDocumentRequest(): Unit = runBlocking {
        fixture { data, dir ->
            for (cancelled in listOf(false, true)) {
                data.backupExportPhase = { phase ->
                    if (phase == BackupExportPhase.VALIDATION) {
                        if (cancelled) throw CancellationException("validation cancelled")
                        File(dir, "backup-staging").walk().single { it.name == "archive.ombak" }.writeBytes(byteArrayOf(1, 2))
                    }
                }
                data.prepareBackupDocument(3)
                awaitBackup(data)
                assertNull(data.takeBackupDocumentRequest())
                assertFalse(data.backupLiveReserved)
                assertTrue(File(dir, "backup-staging").listFiles().orEmpty().isEmpty())
                assertTrue(data.reservePlayback())
                data.playbackFinished()
                val notice = data.backupNotice.value.orEmpty()
                val expectedNotice = if (cancelled) "anulowana" else "Nie udało się zweryfikować kopii"
                assertTrue(notice, notice.contains(expectedNotice))
                assertFalse(notice.contains("niepełny"))
            }
        }
    }

    @Test fun stagingFailureAndInterruptedDeliveryDiscardPrivateFiles(): Unit = runBlocking {
        fixture { data, dir ->
            val staging = File(dir, "backup-staging")
            data.backupExportPhase = {
                if (it == BackupExportPhase.ENCODING) {
                    throw IOException("test ENOSPC", android.system.ErrnoException("write", android.system.OsConstants.ENOSPC))
                }
            }
            var opened = false
            data.exportBackup { opened = true; ByteArrayOutputStream() }
            awaitBackup(data)
            assertFalse(opened)
            val notice = data.backupNotice.value.orEmpty()
            assertTrue(notice, notice.contains("Nie udało się przygotować kopii"))
            assertFalse(notice.contains("niepełny") || notice.contains("limit pojemności"))
            assertTrue(staging.listFiles().orEmpty().isEmpty())

            data.backupExportPhase = {}
            var partial = 0
            data.exportBackup {
                object : OutputStream() {
                    override fun write(value: Int) {
                        if (++partial > 8) throw IOException("test interrupted destination")
                    }
                }
            }
            awaitBackup(data)
            assertTrue(partial > 8)
            assertTrue(data.backupNotice.value!!.contains("Plik może być niepełny"))
            assertTrue(staging.listFiles().orEmpty().isEmpty())

            data.exportBackup { throw CancellationException("test cancelled destination") }
            awaitBackup(data)
            assertTrue(data.backupNotice.value!!.contains("anulowana"))
            assertTrue(staging.listFiles().orEmpty().isEmpty())
            assertTrue(data.reservePlayback())
            data.playbackFinished()
        }
    }

    @Test fun restartSweepsOnlyOwnedStagingFiles(): Unit = runBlocking {
        fixture { data, dir ->
            val root = File(dir, "backup-staging")
            val stale = BackupStaging.create(root)
            stale.archive.writeText("interrupted copy")
            stale.index.writeText("interrupted validation")
            val other = File(root, "not-owned.txt").also { it.writeText("keep") }
            data.closeTestStorage()
            val reopened = AppData(context, dir)
            try {
                reopened.ready.await()
                assertFalse(stale.archive.exists()); assertFalse(stale.index.exists())
                assertEquals("keep", other.readText())
            } finally { reopened.closeTestStorage() }
        }
    }

    @Test fun cancelledOperationDoesNotKillWriterQueueOrChangeData(): Unit = runBlocking {
        fixture { data, _ ->
            val a = sample("A", 91); imported(data, a)
            data.importBackup({ throw CancellationException("cancelled read") }, {})
            data.awaitWrites()
            assertFalse(data.backupWorking.value)
            assertTrue(data.backupNotice.value!!.contains("anulowana"))
            same(a, exported(data))
        }
    }

    @Test fun applyingRestoredUiConfigurationDoesNotAdmitEditsFromOtherThreads(): Unit = runBlocking {
        fixture { data, _ ->
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val incoming = sample("A", 91)
            data.importBackup({ ByteArrayInputStream(bytes(incoming)) }) {
                entered.countDown()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
            try {
                assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                var edited = false
                data.editConfiguration { edited = true }
                assertFalse(edited)
                assertFalse(data.reservePlayback())
            } finally { release.countDown() }
            data.awaitWrites()
            same(incoming, exported(data))
        }
    }

    @Test fun failedRuntimeRollbackIsRecoveredBeforeReopenedStorageIsReleased(): Unit = runBlocking {
        fixture { data, dir ->
            val a = sample("A", 91); imported(data, a)
            data.backupFault = { if (it == BackupStage.SETTINGS || it == BackupStage.ROLLBACK_SETTINGS) throw IOException("injected") }
            imported(data, sample("B", 137)); assertTrue(data.recoveryRequired.value)
            data.closeTestStorage()
            val reopened = AppData(context, dir)
            try {
                reopened.ready.await(); assertTrue(reopened.storageReady.value)
                assertTrue(reopened.backupNotice.value!!.startsWith("Cofnięto przerwane"))
                same(a, exported(reopened))
                assertFalse(File(dir, "restore-journal/active").exists())
            } finally { reopened.closeTestStorage() }
        }
    }

    @Test fun committedRestoreIsCompletedAfterReopenAndStartupBlocksConcurrentMutation(): Unit = runBlocking {
        fixture { data, dir ->
            imported(data, sample("A", 91))
            val b = sample("B", 137)
            data.restoreCheckpoint = { if (it == RestoreCheckpoint.COMMITTED) throw IOException("interrupted cleanup") }
            imported(data, b); assertTrue(data.recoveryRequired.value)
            data.closeTestStorage()
            val entered = java.util.concurrent.CountDownLatch(1)
            val release = java.util.concurrent.CountDownLatch(1)
            val reopened = AppData(context, dir) { stage ->
                if (stage == RestoreCheckpoint.RECOVERY_FILES_MOVED) {
                    entered.countDown(); check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                }
            }
            try {
                try {
                    assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
                    assertFalse(reopened.storageReady.value); assertFalse(reopened.ready.isCompleted)
                    assertFalse(reopened.reservePlayback())
                    var edited = false; reopened.editConfiguration { edited = true }; assertFalse(edited)
                    reopened.saveSettings(MetronomeConfig(tempo = Tempo(200)))
                } finally { release.countDown() }
                reopened.ready.await()
                assertTrue(reopened.backupNotice.value!!.startsWith("Dokończono zatwierdzone"))
                same(b, exported(reopened))
            } finally { reopened.closeTestStorage() }
        }
    }

    @Test fun unreadableRecoveryJournalPreservesMaterialsAndBlocksStartup(): Unit = runBlocking {
        fixture { data, dir ->
            val a = sample("A", 91); imported(data, a)
            data.backupFault = { if (it == BackupStage.SETTINGS || it == BackupStage.ROLLBACK_SETTINGS) throw IOException("injected") }
            imported(data, sample("B", 137)); data.closeTestStorage()
            val archive = File(dir, "restore-journal/active/before/records.db")
            archive.writeText("corrupt")
            val reopened = AppData(context, dir)
            try {
                try { reopened.ready.await(); fail("Unreadable journal must not release storage") }
                catch (_: IllegalArgumentException) { }
                assertFalse(reopened.storageReady.value); assertTrue(reopened.recoveryRequired.value)
                assertFalse(reopened.reservePlayback())
                assertEquals("corrupt", archive.readText())
                assertEquals(a.presets, reopened.dao.allPresets())
            } finally { reopened.closeTestStorage() }
        }
    }

    @Test fun legacyJournalRemainsReplayableInAppData(): Unit = runBlocking {
        for (committed in listOf(false, true)) fixture { data, dir ->
            val before = sample("A", 91)
            val after = sample("B", 137)
            imported(data, if (committed) before else after)
            data.closeTestStorage()
            val journal = RestoreJournal(File(dir, "restore-journal"))
            journal.prepare(before, after)
            if (committed) journal.markCommitted()
            val reopened = AppData(context, dir)
            try {
                reopened.ready.await()
                same(if (committed) after else before, exported(reopened))
            } finally { reopened.closeTestStorage() }
        }
    }

    @Test fun sqliteRollbackEndFailureRetainsJournalForRestart(): Unit = runBlocking {
        fixture { data, dir ->
            val before = sample("A", 91)
            imported(data, before)
            data.backupFault = { stage ->
                if (stage == BackupStage.SETTINGS) {
                    // End the underlying transaction so the real Room finalizer fails
                    // when it tries to end the rollback a second time.
                    data.database.openHelper.writableDatabase.endTransaction()
                    throw enospc()
                }
            }
            imported(data, sample("B", 137))
            assertTrue(data.recoveryRequired.value)
            assertTrue(File(dir, "restore-journal/active/ready").isFile)
            assertFalse(File(dir, "restore-journal/active/committed").exists())
            data.closeTestStorage()
            val reopened = AppData(context, dir)
            try {
                reopened.ready.await()
                same(before, exported(reopened))
            } finally { reopened.closeTestStorage() }
        }
    }

    @Test fun corruptDiskManifestAndMarkersKeepBothSnapshotsAndBlockStartup(): Unit = runBlocking {
        for (name in listOf("manifest", "ready", "committed", "missing-ready")) fixture { data, dir ->
            imported(data, sample("A", 91))
            data.restoreCheckpoint = { if (it == RestoreCheckpoint.COMMITTED) throw IOException("keep journal") }
            val after = sample("B", 137)
            imported(data, after)
            assertTrue(data.recoveryRequired.value)
            data.closeTestStorage()
            val journal = File(dir, "restore-journal/active")
            val target = File(journal, name.removePrefix("missing-"))
            assertTrue(target.isFile)
            if (name == "missing-ready") assertTrue(target.delete()) else target.writeText("corrupt $name")
            val blocked = AppData(context, dir)
            try {
                assertTrue(runCatching { blocked.ready.await() }.isFailure)
                assertTrue(blocked.recoveryRequired.value)
                assertFalse(blocked.storageReady.value)
                if (name == "missing-ready") assertFalse(target.exists())
                else assertEquals("corrupt $name", target.readText())
                assertTrue(File(journal, "before/records.db").isFile)
                assertTrue(File(journal, "after/records.db").isFile)
                assertEquals(after.presets, blocked.dao.allPresets())
            } finally { blocked.closeTestStorage() }
        }
    }

    @Test fun restoreCanReplaceHistoryAboveThePublicCapacityAndUndoExactly(): Unit = runBlocking {
        fixture { data, dir ->
            val before = sample("A", 91)
            imported(data, before)
            val opaque = ConfigCodec.encode(MetronomeConfig()) + "\nunused=" + "x".repeat(490_000)
            val sessions = List(36) { index ->
                PracticeSession("large-$index", 0, 111L + index, 20_000, true, false, "UTC", opaque)
            }
            val days = sessions.map { PracticeDay(it.id, "1970-01-01", 777) }
            data.dao.insertSessions(sessions)
            data.dao.insertPracticeDays(days)
            assertTrue(data.dao.backupSessionBytes() > BackupArchive.MAX_ARCHIVE_BYTES)
            data.backupFault = { if (it == BackupStage.SETTINGS || it == BackupStage.ROLLBACK_SETTINGS) throw enospc() }
            imported(data, sample("B", 137))
            assertTrue(data.recoveryRequired.value)
            assertFalse(File(dir, "restore-journal/active/rollback-reserve").exists())
            data.closeTestStorage()

            val blocked = AppData(context, dir) { if (it == RestoreCheckpoint.RECOVERY_RESERVE_RELEASED) throw enospc() }
            try {
                assertTrue(runCatching { blocked.ready.await() }.exceptionOrNull() is IOException)
                assertTrue(blocked.recoveryRequired.value)
                assertTrue(File(dir, "restore-journal/active/ready").isFile)
            } finally { blocked.closeTestStorage() }
            val recovered = AppData(context, dir)
            try {
                recovered.ready.await()
                assertEquals(sessions, recovered.dao.sessionsForExport().filter { it.id.startsWith("large-") }.sortedBy { it.id.removePrefix("large-").toInt() })
                assertEquals(days, recovered.dao.allPracticeDays().filter { it.sessionId.startsWith("large-") }.sortedBy { it.sessionId.removePrefix("large-").toInt() })
                assertEquals(91, recovered.settings.load().tempo.bpm)
                assertArrayEquals(before.sampleFiles.values.single(), File(dir, "samples/${before.samples.single().id}.wav").readBytes())
                val after = sample("B", 137)
                imported(recovered, after)
                same(after, exported(recovered))
            } finally { recovered.closeTestStorage() }
        }
    }

    @Test fun failureToAllocateRollbackReserveLeavesLiveDataAvailable(): Unit = runBlocking {
        fixture { data, dir ->
            val before = sample("A", 91)
            imported(data, before)
            data.restoreReserveAllocator = { file, _ ->
                file.writeText("partial escrow")
                throw enospc()
            }
            imported(data, sample("B", 137))
            assertFalse(data.recoveryRequired.value)
            assertFalse(File(dir, "restore-journal/active").exists())
            same(before, exported(data))
        }
    }

    @Test fun cancellationBeforeReadyDiscardsPreparationAndReleasesStorage(): Unit = runBlocking {
        fixture { data, dir ->
            val before = sample("A", 91)
            imported(data, before)
            data.restoreCheckpoint = {
                if (it == RestoreCheckpoint.RESERVE_DURABLE) throw CancellationException("cancel preparation")
            }
            imported(data, sample("B", 137))
            assertFalse(data.recoveryRequired.value)
            assertTrue(data.backupNotice.value.orEmpty().contains("anulowana"))
            val journal = File(dir, "restore-journal")
            assertFalse(File(journal, "active").exists())
            assertFalse(File(journal, "preparing-v2").exists())
            assertFalse(File(journal, "preparing-v3").exists())
            assertFalse(File(journal, "preparing-v4").exists())
            same(before, exported(data))
        }
    }

    private fun enospc() = IOException("test ENOSPC", android.system.ErrnoException("write", android.system.OsConstants.ENOSPC))

}
