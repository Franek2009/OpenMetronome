package org.openmetronome.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import java.util.UUID
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionProblem
import org.openmetronome.domain.model.MusicActivity
import org.openmetronome.domain.model.MusicActivityDetails
import org.openmetronome.domain.model.MusicActivitySource

internal data class StoredFitMatch(
    val activityId: String,
    val importKey: String?,
    val deletedAt: Long?,
    val updatedAt: Long,
)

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

internal data class FitImportCandidate(val fileSha256: String, val session: FitSession)

internal data class FitDescription(
    val kind: org.openmetronome.domain.model.MusicActivityKind,
    val zoneId: String,
    val instrument: String? = null,
    val note: String? = null,
)

internal data class FitBatchMatch(val index: Int, val key: String, val exact: StoredFitMatch?)

internal data class FitImportPreview(
    val key: String?,
    val summaryOnly: Boolean,
    val exact: StoredFitMatch?,
    val exactInBatch: Boolean,
    val possible: List<StoredFitMatch>,
    /** Candidate indices distinguish repeated occurrences of the same key. */
    val possibleInBatch: List<FitBatchMatch>,
    val problem: FitSessionProblem? = null,
) {
    val selectedByDefault: Boolean get() = key != null && !summaryOnly && exact == null && !exactInBatch &&
        possible.isEmpty() && possibleInBatch.isEmpty()
}

internal data class FitImportSelection(
    val index: Int,
    val expected: FitImportPreview,
    val description: FitDescription,
    val confirmPossible: Boolean = false,
    val confirmSummaryOnly: Boolean = false,
    val restoreDeleted: Boolean = false,
)

internal class FitImportConflict : IllegalStateException("FIT import preview is no longer valid")

internal class FitImportRepository(private val origins: FitOriginDao, private val activities: MusicActivityDao) {
    suspend fun preview(candidates: List<FitImportCandidate>): List<FitImportPreview> {
        require(candidates.size <= 100)
        val identities = candidates.map {
            if (it.session is FitSession.Invalid) null else FitImportIdentity.from(it.fileSha256, it.session)
        }
        val exactMatches = identities.map { identity -> identity?.let { origins.exact(it.key) } }
        return identities.mapIndexed { index, identity ->
            if (identity == null) {
                FitImportPreview(null, false, null, false, emptyList(), emptyList(),
                    (candidates[index].session as FitSession.Invalid).reason)
            } else {
                val summary = identity.summary
                val exact = exactMatches[index]
                val possible = origins.possible(identity.fingerprint, summary.startAt, summary.reportedElapsedMs,
                    summary.reportedTimerMs).filter { it.importKey != identity.key }
                FitImportPreview(identity.key, candidates[index].session is FitSession.SummaryOnly, exact,
                    (0 until index).any { identities[it]?.key == identity.key }, possible,
                    identities.mapIndexedNotNull { otherIndex, other ->
                        if (otherIndex != index && other != null && other.key != identity.key && identity.possiblyMatches(other)) {
                            FitBatchMatch(otherIndex, other.key, exactMatches[otherIndex])
                        } else null
                    }, (candidates[index].session as? FitSession.SummaryOnly)?.reason)
            }
        }
    }

    /** Caller holds the Room transaction and the live-data reservation for the entire batch. */
    suspend fun apply(
        candidates: List<FitImportCandidate>,
        selections: List<FitImportSelection>,
        now: Long,
        checkCapacity: suspend () -> Unit,
    ): List<String> {
        require(selections.map { it.index }.distinct().size == selections.size)
        val current = preview(candidates)
        val selected = selections.map {
            val row = current.getOrNull(it.index) ?: throw FitImportConflict()
            if (row != it.expected) throw FitImportConflict()
            if (row.key == null || row.exactInBatch || (row.exact != null && row.exact.deletedAt == null)) {
                throw FitImportConflict()
            }
            if (row.exact != null) {
                check(it.restoreDeleted)
            } else {
                check(!it.restoreDeleted)
                check(!row.summaryOnly || it.confirmSummaryOnly)
                check((row.possible.isEmpty() && row.possibleInBatch.isEmpty()) || it.confirmPossible)
            }
            it to row
        }
        check(selected.map { it.second.key }.distinct().size == selected.size)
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
