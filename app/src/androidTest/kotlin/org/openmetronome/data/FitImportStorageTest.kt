package org.openmetronome.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionProblem
import org.openmetronome.domain.fit.FitSessionSummary
import org.openmetronome.domain.model.MusicActivityInterval
import org.openmetronome.domain.model.MusicActivityKind

class FitImportStorageTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    @get:Rule val migration = MigrationTestHelper(instrumentation, PracticeDatabase::class.java)
    private val description = FitDescription(MusicActivityKind.LESSON, "UTC", note = "Test")
    private val time = FitSessionSummary(10_000, 14_000, 4_000, 3_001, 14_000, 0, 0)
    private val intervals = listOf(MusicActivityInterval(10_000, 13_000))
    private val complete = FitSession.Complete(0, time, intervals)

    @Test fun migrationKeepsRoom5ActivityAndCreatesOrigins() {
        val name = "fit-migration-${UUID.randomUUID()}.db"
        try {
            migration.createDatabase(name, 5).use {
                it.execSQL("""
                    INSERT INTO music_activities VALUES
                    ('old','LESSON','MANUAL',10000,13000,'UTC',3000,1,NULL,'Old note',10000,14000,14000)
                """.trimIndent())
                it.execSQL("INSERT INTO music_activity_intervals VALUES ('old',10000,13000)")
            }
            migration.runMigrationsAndValidate(name, 6, true, PracticeDatabase.MIGRATION_5_6).use { db ->
                db.query("SELECT note, deletedAt FROM music_activities").use {
                    assertTrue(it.moveToFirst())
                    assertEquals("Old note", it.getString(0))
                    assertEquals(14_000L, it.getLong(1))
                }
                db.query("SELECT endAt FROM music_activity_intervals").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(13_000L, it.getLong(0))
                }
                db.query("SELECT * FROM fit_activity_origins").use { assertFalse(it.moveToFirst()) }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun room6OriginsSurviveTheAdditiveMigrationWithoutAnInventedReason() {
        val name = "fit-room6-${UUID.randomUUID()}.db"
        try {
            migration.createDatabase(name, 6).use {
                it.execSQL("""
                    INSERT INTO music_activities VALUES
                    ('old','LESSON','FIT',10000,14000,'UTC',3001,NULL,NULL,NULL,1,2,2)
                """.trimIndent())
                it.execSQL("""
                    INSERT INTO fit_activity_origins VALUES
                    ('old','historical-key',1,'old-fingerprint',10000,14000,NULL,4000,3001,NULL,NULL,NULL)
                """.trimIndent())
            }
            migration.runMigrationsAndValidate(name, 7, true, PracticeDatabase.MIGRATION_6_7).use {
                it.query("SELECT importKey,summaryReasonCode FROM fit_activity_origins").use { rows ->
                    assertTrue(rows.moveToFirst())
                    assertEquals("historical-key", rows.getString(0))
                    assertTrue(rows.isNull(1))
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun importRejectsStalePreviewAndDuplicateWithinBatch(): Unit = runBlocking {
        withData { data ->
            val original = FitImportCandidate("a".repeat(64), complete)
            val possible = original.copy(fileSha256 = "b".repeat(64))
            val list = listOf(original, original, possible)
            val preview = data.previewFitImport(list)
            assertTrue(preview[1].exactInBatch)
            assertFalse(preview[0].selectedByDefault)
            assertEquals(listOf(2), preview[0].possibleInBatch.map { it.index })
            assertTrue(runCatching {
                data.commitFitImport(list, listOf(FitImportSelection(1, preview[1], description, confirmPossible = true)))
            }.exceptionOrNull() is FitImportConflict)
            val stale = data.previewFitImport(listOf(possible)).single()
            val exact = data.previewFitImport(listOf(original)).single()
            data.commitFitImport(listOf(original), listOf(FitImportSelection(0, exact, description)))
            assertTrue(runCatching {
                data.commitFitImport(listOf(possible), listOf(FitImportSelection(0, stale, description, confirmPossible = true)))
            }.exceptionOrNull() is FitImportConflict)
            assertEquals(1, data.database.musicActivities().all().size)
        }
    }

    @Test fun summaryCompletionDeletionAndBackupPreserveIdentity(): Unit = runBlocking {
        withData { data ->
            val original = FitImportCandidate("a".repeat(64), FitSession.SummaryOnly(
                0, time.copy(reportedEndAt = 18_000), FitSessionProblem.SUMMARY_END_MISMATCH))
            val reread = original.copy(session = complete.copy(summary = time.copy(reportedEndAt = null)))
            val candidates = listOf(original)
            val preview = data.previewFitImport(candidates).single()
            assertTrue(preview.summaryOnly)
            assertFalse(preview.selectedByDefault)
            val select = FitImportSelection(0, preview, description, confirmSummaryOnly = true)
            val id = data.commitFitImport(candidates, listOf(select)).single()
            val oldOrigin = requireNotNull(data.fitOrigin(id))
            val rereadIdentity = FitImportIdentity.from(reread.fileSha256, reread.session)
            assertEquals(oldOrigin.importKey, rereadIdentity.key)
            assertNotEquals(oldOrigin.fingerprint, rereadIdentity.fingerprint)
            val repeated = data.previewFitImport(listOf(reread)).single()
            assertEquals(id, repeated.exact?.activityId)
            assertFalse(repeated.selectedByDefault)
            assertTrue(runCatching {
                data.commitFitImport(listOf(reread), listOf(FitImportSelection(0, repeated, description)))
            }.exceptionOrNull() is FitImportConflict)
            val changedFile = reread.copy(fileSha256 = "b".repeat(64))
            val possible = data.previewFitImport(listOf(changedFile)).single()
            assertNull(possible.exact)
            assertEquals(id, possible.possible.single().activityId)
            assertFalse(possible.selectedByDefault)
            assertTrue(data.database.musicActivities().all().single().toDomain().details.intervals.isEmpty())

            data.completeFitSummary(id, intervals, 1_000)
            val saved = data.database.musicActivities().all().single().toDomain()
            data.saveMusicActivity(saved.details.copy(note = "Edited", zoneId = "Europe/Warsaw"), id)
            val edited = data.database.musicActivities().all().single().toDomain()
            assertEquals(saved.details.copy(note = "Edited"), edited.details)
            data.deleteMusicActivity(id)
            data.awaitWrites()
            val bytes = ByteArrayOutputStream()
            data.exportBackup { bytes }
            data.awaitBackup()
            val archive = BackupArchive.read(bytes.toByteArray().inputStream())
            val origin = archive.fitOrigins.single()
            assertNull(origin.originalResolutionMs)
            assertEquals(4, origin.summaryReasonCode)
            assertEquals(18_000L, origin.reportedEndAt)
            assertEquals(oldOrigin, origin)
            assertEquals(3_001L, origin.reportedTimerMs)
            assertEquals(id, origin.activityId)
            assertNotNull(archive.musicActivities.single().deletedAt)
            data.importBackup({ bytes.toByteArray().inputStream() }) {}
            data.awaitBackup()
            val roundTrip = ByteArrayOutputStream()
            data.exportBackup { roundTrip }
            data.awaitBackup()
            assertEquals(origin, BackupArchive.read(roundTrip.toByteArray().inputStream()).fitOrigins.single())
            val deleted = data.previewFitImport(listOf(reread)).single()
            assertEquals(id, deleted.exact?.activityId)
            assertNotNull(deleted.exact?.deletedAt)
            assertNotNull(data.previewFitImport(listOf(changedFile)).single().possible.single().deletedAt)
            assertEquals(id, data.commitFitImport(listOf(reread),
                listOf(FitImportSelection(0, deleted, description, restoreDeleted = true))).single())
            assertEquals(edited.details, data.database.musicActivities().all().single().toDomain().details)
            assertEquals(oldOrigin, data.fitOrigin(id))
        }
    }

    @Test fun backupRecoveryKeepsClippedIntervalsAndOriginalTimer(): Unit = runBlocking {
        val summary = FitSessionSummary(100_000, 393_850, 293_850, 192_995, null, 0, 0)
        val reconstructed = listOf(MusicActivityInterval(100_000, 150_000), MusicActivityInterval(250_000, 393_850))
        val candidates = listOf(FitImportCandidate("c".repeat(64), FitSession.Complete(0, summary, reconstructed)))
        for (committed in listOf(false, true)) {
            val directory = File(context.cacheDir, "fit-recovery-${UUID.randomUUID()}")
            try {
                val data = AppData(context, testDirectory = directory)
                val archived = try {
                    data.ready.await()
                    val preview = data.previewFitImport(candidates).single()
                    val id = data.commitFitImport(candidates, listOf(FitImportSelection(0, preview, description))).single()
                    val bytes = ByteArrayOutputStream()
                    data.exportBackup { bytes }
                    data.awaitBackup()
                    val snapshot = BackupArchive.read(bytes.toByteArray().inputStream())
                    val origin = snapshot.fitOrigins.single()
                    assertEquals(id, origin.activityId)
                    assertEquals(192_995L, origin.reportedTimerMs)
                    assertNull(origin.reportedEndAt)
                    assertEquals(reconstructed, snapshot.musicActivities.single().details.intervals)
                    if (committed) {
                        data.deleteMusicActivity(id)
                        data.awaitWrites()
                        data.restoreCheckpoint = {
                            if (it == RestoreCheckpoint.COMMITTED) throw IOException("keep committed FIT journal")
                        }
                    } else {
                        data.backupFault = {
                            if (it == BackupStage.SETTINGS || it == BackupStage.ROLLBACK_SETTINGS) {
                                throw IOException("keep FIT rollback journal")
                            }
                        }
                    }
                    val incoming = if (committed) bytes.toByteArray() else ByteArrayOutputStream().also {
                        BackupArchive.writeStored(snapshot.copy(musicActivities = emptyList(), fitOrigins = emptyList()), it)
                    }.toByteArray()
                    data.importBackup({ incoming.inputStream() }) {}
                    data.awaitBackup()
                    assertTrue(data.recoveryRequired.value)
                    snapshot
                } finally {
                    data.closeTestStorage()
                }

                val reopened = AppData(context, testDirectory = directory)
                try {
                    reopened.ready.await()
                    assertTrue(reopened.storageReady.value)
                    assertFalse(reopened.recoveryRequired.value)
                    assertEquals(archived.musicActivities.single(), reopened.database.musicActivities().all().single().toDomain())
                    assertEquals(archived.fitOrigins.single(), reopened.fitOrigin(archived.musicActivities.single().id))
                } finally {
                    reopened.closeTestStorage()
                }
            } finally {
                directory.deleteRecursively()
            }
        }
    }

    @Test fun overCapacityMixedBatchRollsBackWhileRestoreAloneRemainsAvailable(): Unit = runBlocking {
        withData { data ->
            val a = FitImportCandidate("a".repeat(64), complete)
            val b = a.copy(fileSha256 = "b".repeat(64))
            val first = data.previewFitImport(listOf(a)).single()
            val id = data.commitFitImport(listOf(a), listOf(FitImportSelection(0, first, description))).single()
            data.deleteMusicActivity(id)
            data.awaitWrites()
            val batch = listOf(a, b)
            val preview = data.previewFitImport(batch)
            val restore = FitImportSelection(0, preview[0], description, restoreDeleted = true)
            val append = FitImportSelection(1, preview[1], description, confirmPossible = true)
            val limits = BackupStreamLimits(activities = 0)
            assertTrue(runCatching {
                data.commitFitImport(batch, listOf(restore, append), limits)
            }.isFailure)
            assertTrue(data.musicActivities.first().isEmpty())
            assertNotNull(data.database.musicActivities().all().single().row.deletedAt)
            assertNull(data.database.fitOrigins().exact(requireNotNull(preview[1].key)))
            assertEquals(id, data.commitFitImport(batch, listOf(restore), limits).single())
            assertTrue(data.reservePlayback())
            data.playbackFinished()
        }
    }

    @Test fun failureDuringCapacityEncodingLeavesNoInsertedRowsOrReservation(): Unit = runBlocking {
        withData { data ->
            val batch = listOf(FitImportCandidate("a".repeat(64), complete))
            val preview = data.previewFitImport(batch).single()
            data.backupExportPhase = { phase ->
                if (phase == BackupExportPhase.ENCODING) {
                    assertFalse(data.reservePlayback())
                    throw android.system.ErrnoException("fixture", android.system.OsConstants.ENOSPC)
                }
            }
            val selected = listOf(FitImportSelection(0, preview, description))
            assertTrue(runCatching { data.commitFitImport(batch, selected) }.exceptionOrNull() is android.system.ErrnoException)
            assertTrue(data.database.musicActivities().all().isEmpty())
            assertNull(data.database.fitOrigins().exact(requireNotNull(preview.key)))
            assertTrue(data.reservePlayback())
            data.playbackFinished()
        }
    }

    @Test fun competingCommitAndCancellationDoNotLeavePartialData(): Unit = runBlocking {
        withData { data ->
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            data.backupExportPhase = { phase ->
                if (phase == BackupExportPhase.VALIDATION) {
                    entered.complete(Unit)
                    check(release.await(15, TimeUnit.SECONDS))
                }
            }
            val batch = listOf(FitImportCandidate("a".repeat(64), complete))
            val preview = data.previewFitImport(batch).single()
            val selection = listOf(FitImportSelection(0, preview, description))
            val pending = async { data.commitFitImport(batch, selection) }
            try {
                withTimeout(15_000) { entered.await() }
                assertTrue(runCatching { data.commitFitImport(batch, selection) }.isFailure)
                assertFalse(data.reservePlayback())
                pending.cancelAndJoin()
            } finally {
                release.countDown()
            }
            withTimeout(15_000) { data.awaitBackup() }
            assertTrue(data.database.musicActivities().all().isEmpty())
            data.backupExportPhase = {}
            assertEquals(1, data.commitFitImport(batch, selection).size)
        }
    }

    @Test fun legacyFitTombstoneChangesThePreviewWithoutAnInventedIdentity(): Unit = runBlocking {
        withData { data ->
            val id = UUID.randomUUID().toString()
            val details = org.openmetronome.domain.model.MusicActivityDetails(
                MusicActivityKind.LESSON, org.openmetronome.domain.model.MusicActivitySource.FIT,
                10_000, 14_000, "UTC", 3_001, null, emptyList())
            data.database.musicActivities().insert(org.openmetronome.domain.model.MusicActivity(id, details, 1, 1))
            val batch = listOf(FitImportCandidate("a".repeat(64), complete))
            val before = data.previewFitImport(batch).single()
            assertFalse(before.selectedByDefault)
            assertEquals(id, before.possible.single().activityId)
            assertNull(before.possible.single().importKey)
            data.deleteMusicActivity(id)
            data.awaitWrites()
            assertTrue(runCatching {
                data.commitFitImport(batch, listOf(FitImportSelection(0, before, description, confirmPossible = true)))
            }.exceptionOrNull() is FitImportConflict)
            val after = data.previewFitImport(batch).single()
            assertNotNull(after.possible.single().deletedAt)
            assertNull(after.exact)
        }
    }

    private suspend fun withData(test: suspend (AppData) -> Unit) {
        val directory = File(context.cacheDir, "fit-storage-${UUID.randomUUID()}")
        val data = AppData(context, testDirectory = directory)
        try {
            data.ready.await()
            test(data)
        } finally {
            data.closeTestStorage()
            directory.deleteRecursively()
        }
    }
}
