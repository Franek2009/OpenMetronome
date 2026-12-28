package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.*

class BackupProjectionTest {
    private val id = "00000000-0000-0000-0000-000000000001"
    private val playback = PlaybackSummary(id, -1000L, 3000L, "UTC", true, true)
    private val timeline = SessionTimeline(false, listOf(SessionConfiguration(0, "version=1\nbpm=87"),
        SessionConfiguration(900, "version=1\nbpm=126")))

    @Test fun preserveInitialConfigurationTimelineAndSplitAtMidnight() {
        val session = playback.forBackup(timeline)
        assertTrue(session.interrupted)
        assertEquals(2000L, session.checkpointAt)
        assertEquals(timeline.changes.first().config, session.config)
        assertEquals(timeline, SessionTimelineCodec.decode(checkNotNull(session.timeline), session.durationMs))
        val days = backupDays(listOf(session)) { zone, at ->
            assertEquals("UTC", zone)
            journalDaySlice(at, 0, if (at == 0L) 400L else null)
        }
        assertEquals(listOf(BackupDay(id, "1969-12-31", 1000), BackupDay(id, "1970-01-01", 2000)), days)
    }

    @Test fun rejectUnfinishedOrInconsistentHistoryInsteadOfInventingSettings() {
        assertFails { playback.copy(finished = false, interrupted = false).forBackup(timeline) }
        assertFails { playback.forBackup(SessionTimeline(false, timeline.changes.drop(1))) }
        assertFails { playback.forBackup(SessionTimeline(false, timeline.changes.reversed())) }
        assertFails { backupDays(listOf(playback.forBackup(timeline))) { _, at -> MusicDaySlice(0L, at) } }
    }

    @Test fun preserveDeletedFitIdentityAndSummaryReason() {
        val origin = FitImportIdentity("a".repeat(64), 7, "b".repeat(64),
            FitSessionSummary(1000, 3000, 2000, 1500, 3100, 2, null), null)
        val details = MusicActivityDetails(MusicActivityKind.LESSON, MusicActivitySource.FIT,
            1000, 3000, "UTC", 1500, null, emptyList(), note = "Próba")
        val item = MusicActivity(id, details, 4L, 8L, 8L)
        val record = FitRecord(item, origin, FitSessionProblem.OVERLAPPING_SESSIONS)
        val metadata = BackupMetadata(3, "version=1", emptyList(), emptyList(), emptyList(), emptyList(),
            musicActivities = listOf(item), fitOrigins = listOf(record.backupOrigin()))
        val restored = BackupZip.read(BackupZip.write(PortableBackup(metadata, emptyMap()))).metadata
        assertEquals(metadata, restored)
        fun plan(value: BackupMetadata) = JournalRestore(PortableBackup(value, emptyMap()))
        assertEquals(record, plan(restored).fit.single())
        assertFails { plan(restored.copy(fitOrigins = emptyList())) }
        assertFails { plan(restored.copy(fitOrigins = listOf(record.backupOrigin().copy(summaryReasonCode = null)))) }
        assertEquals(3, restored.fitOrigins.single().summaryReasonCode)
        assertEquals(origin.key, restored.fitOrigins.single().importKey)
    }

    @Test fun restoreOldCheckpointWithoutInventingTimelineOrResettingOptionalSettings() {
        val row = playback.forBackup(timeline).copy(finished = false, interrupted = false, timeline = null, checkpointAt = 0)
        val old = BackupMetadata(1, "version=1", emptyList(), listOf(row), emptyList(), emptyList())
        fun restore(value: BackupMetadata) = JournalRestore(BackupZip.read(BackupZip.write(PortableBackup(value, emptyMap()))))
        val plan = restore(old)
        assertEquals(row.copy(finished = true, interrupted = true, checkpointAt = 2000), plan.sessions.single())
        val previous = JournalPreferences(StatisticsPreferences(30, 10), "UTC", 20, 4)
        assertEquals(previous, plan.settings(previous))
        val prefs = BackupPreferences(musicStatistics = BackupMusicPreferences("UTC", 15, null))
        assertEquals(JournalPreferences(musicZone = "UTC", musicDayMinutes = 15),
            restore(old.copy(version = 3, preferences = BackupPreferencesCodec.encode(prefs))).settings(previous))
        assertFails { restore(old.copy(sessions = listOf(row.copy(id = "../other")))) }
        assertFails { restore(old.copy(sessions = listOf(row.copy(durationMs = 0)))) }
    }
}
