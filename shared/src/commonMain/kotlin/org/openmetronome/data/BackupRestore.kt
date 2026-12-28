package org.openmetronome.data

import org.openmetronome.domain.fit.FitSessionProblem
import org.openmetronome.domain.fit.FitSessionSummary
import org.openmetronome.domain.model.*

/** A file-backed journal can only accept records that it can also export without guessing. */
internal class JournalRestore(val backup: PortableBackup) {
    private val source = backup.metadata
    val preferences = source.preferences?.let(BackupPreferencesCodec::decode)
    val sessions = source.sessions.map { row ->
        // Validate the canonical UUID before it can become a file name. No live writer owns a restored checkpoint.
        val summary = PlaybackSummary(row.id, row.startedAt, row.durationMs, row.zoneId, true,
            row.interrupted || !row.finished)
        row.copy(checkpointAt = addExact(summary.startedAt, summary.durationMs), finished = true,
            interrupted = summary.interrupted, timeline = row.timeline?.let {
                SessionTimelineCodec.encode(SessionTimelineCodec.decode(it, row.durationMs))
            })
    }
    val manual = source.musicActivities.filter { it.details.source == MusicActivitySource.MANUAL }
    val fit: List<FitRecord>

    init {
        require(source.presets.all { it.id.isNotBlank() })
        manual.forEach { row ->
            with(row.details) {
                require(intervalResolutionMs == 1L && timerDurationMs == endAt - startAt)
                require(intervals.single() == MusicActivityInterval(startAt, endAt))
            }
        }
        val origins = source.fitOrigins.associateBy { it.activityId }
        fit = source.musicActivities.filter { it.details.source == MusicActivitySource.FIT }.map { row ->
            val origin = requireNotNull(origins[row.id])
            val key = origin.importKey.split(':')
            val summary = with(origin) { FitSessionSummary(originalStartAt, originalEndAt, reportedElapsedMs,
                reportedTimerMs, reportedEndAt, sport, subSport) }
            val identity = FitImportIdentity(key[2], key[3].toInt(), origin.fingerprint, summary, origin.originalResolutionMs)
            val reason = origin.summaryReasonCode?.let { code ->
                FitSessionProblem.entries.single { it != FitSessionProblem.INVALID_SUMMARY &&
                    it != FitSessionProblem.MISSING_SUMMARY && it.fitSummaryCode() == code }
            }
            FitRecord(row, identity, reason).also { require(it.backupOrigin() == origin) }
        }
    }

    fun settings(previous: JournalPreferences): JournalPreferences {
        val prefs = preferences ?: return previous
        val music = prefs.musicStatistics ?: return previous.copy(practice = prefs.statistics)
        return JournalPreferences(prefs.statistics, music.zone, music.activeDayMinutes, music.weeklyGoalDays)
    }

    fun grouping(previous: JournalGrouping) =
        JournalGrouping(preferences?.groupingGap ?: previous.gap, source.groupingCorrections)
}
