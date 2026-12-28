package org.openmetronome.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import java.util.UUID
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.model.MusicActivity
import org.openmetronome.domain.model.MusicActivityDetails
import org.openmetronome.domain.model.MusicActivitySource

@Dao
internal interface FitOriginDao {
    @Insert
    suspend fun insert(value: FitActivityOrigin)

    @Query("SELECT * FROM fit_activity_origins WHERE activityId = :id")
    suspend fun origin(id: String): FitActivityOrigin?

    @Query("SELECT * FROM music_activities WHERE id = :id")
    suspend fun activityRow(id: String): MusicActivityRow?

    @Query("""
        SELECT origin.activityId, origin.importKey, activity.deletedAt, activity.updatedAt
        FROM fit_activity_origins AS origin JOIN music_activities AS activity ON activity.id = origin.activityId
        WHERE origin.importKey = :key
    """)
    suspend fun exact(key: String): StoredFitMatch?

    @Query("""
        SELECT origin.activityId, origin.importKey, activity.deletedAt, activity.updatedAt
        FROM fit_activity_origins AS origin JOIN music_activities AS activity ON activity.id = origin.activityId
        WHERE (origin.fingerprintVersion = 1 AND origin.fingerprint = :fingerprint)
          OR (origin.originalStartAt BETWEEN :start - 1000 AND :start + 1000
              AND origin.reportedElapsedMs BETWEEN :elapsed - 1000 AND :elapsed + 1000
              AND origin.reportedTimerMs BETWEEN :timer - 1000 AND :timer + 1000)
        UNION ALL
        SELECT activity.id AS activityId, NULL AS importKey, activity.deletedAt, activity.updatedAt
        FROM music_activities AS activity LEFT JOIN fit_activity_origins AS origin ON activity.id = origin.activityId
        WHERE activity.source = 'FIT' AND origin.activityId IS NULL
          AND activity.startAt BETWEEN :start - 1000 AND :start + 1000
          AND activity.endAt - activity.startAt BETWEEN :elapsed - 1000 AND :elapsed + 1000
          AND activity.timerDurationMs BETWEEN :timer - 1000 AND :timer + 1000
        ORDER BY importKey, activityId
    """)
    suspend fun possible(fingerprint: String, start: Long, elapsed: Long, timer: Long): List<StoredFitMatch>
}

internal class FitImportRepository(private val origins: FitOriginDao, private val activities: MusicActivityDao) {
    suspend fun preview(candidates: List<FitImportCandidate>): List<FitImportPreview> =
        FitImportRules.preview(candidates, { origins.exact(it) }) { identity ->
            val summary = identity.summary
            origins.possible(identity.fingerprint, summary.startAt, summary.reportedElapsedMs, summary.reportedTimerMs)
        }

    /** Caller holds the Room transaction and the live-data reservation for the entire batch. */
    suspend fun apply(
        candidates: List<FitImportCandidate>,
        selections: List<FitImportSelection>,
        now: Long,
        checkCapacity: suspend () -> Unit,
    ): List<String> {
        val selected = FitImportRules.validate(preview(candidates), selections)
        val ids = selected.map { (selection, row) ->
            val existing = row.exact
            if (existing != null) {
                check(activities.reactivateFit(existing.activityId, now) == 1)
                existing.activityId
            } else {
                val candidate = candidates[selection.index]
                val identity = FitImportIdentity.from(candidate.fileSha256, candidate.session)
                val id = UUID.randomUUID().toString()
                val summary = identity.summary
                val description = selection.description
                val intervals = (candidate.session as? FitSession.Complete)?.intervals.orEmpty()
                activities.insert(MusicActivity(id, MusicActivityDetails(description.kind, MusicActivitySource.FIT,
                    summary.startAt, summary.endAt, description.zoneId, summary.reportedTimerMs,
                    identity.intervalResolutionMs, intervals, description.instrument, description.note), now, now))
                origins.insert(FitActivityOrigin(id, identity.key, 1, identity.fingerprint, summary.startAt, summary.endAt,
                    summary.reportedEndAt, summary.reportedElapsedMs, summary.reportedTimerMs,
                    identity.intervalResolutionMs, summary.sport, summary.subSport,
                    (candidate.session as? FitSession.SummaryOnly)?.reason?.fitSummaryCode()).also { it.validate() })
                id
            }
        }
        if (selected.any { it.second.exact == null }) checkCapacity()
        return ids
    }
}
