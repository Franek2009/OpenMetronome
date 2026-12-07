package org.openmetronome.data

import androidx.room.withTransaction
import androidx.sqlite.db.SimpleSQLiteQuery
import java.time.LocalDate
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Cursor windows bound the heap even when the history or its configuration timelines are large. */
internal class PracticeStatisticsReader(private val database: PracticeDatabase) {
    suspend fun summary(preferences: StatisticsPreferences, today: LocalDate, checkWritePriority: () -> Unit = {}): PracticeSummary = database.withTransaction {
        val owner = currentCoroutineContext()
        val accumulator = PracticeSummaryAccumulator(preferences)
        var afterRowId: Long? = null
        do {
            owner.ensureActive()
            checkWritePriority()
            val page = afterRowId?.let { query("$summaryColumns WHERE rowid > ? $summaryOrder", it) }
                ?: query("$summaryColumns $summaryOrder")
            val rowsRead = page.use { rows ->
                var count = 0
                while (rows.moveToNext()) {
                    owner.ensureActive()
                    checkWritePriority()
                    afterRowId = rows.getLong(0)
                    accumulator.add(rows.getLong(1), rows.getLong(2), rows.getString(3))
                    count++
                }
                count
            }
        } while (rowsRead == SUMMARY_PAGE_SIZE)
        accumulator.result(today)
    }

    suspend fun analysis(preferences: StatisticsPreferences, checkWritePriority: () -> Unit = {}): PracticeAnalysis = database.withTransaction {
        val owner = currentCoroutineContext()
        checkWritePriority()
        val minimum = preferences.minimumSessionSeconds * 1_000L
        val (total, hasHistory) = query("""SELECT COALESCE(SUM(durationMs), 0), EXISTS(SELECT 1 FROM practice_sessions)
            FROM practice_sessions WHERE $qualifying""", minimum).use {
            check(it.moveToFirst())
            it.getLong(0) to (it.getInt(1) != 0)
        }
        val accumulator = PracticeAnalysisAccumulator()
        owner.ensureActive()
        checkWritePriority()
        // A valid encoded timeline fits in one cursor window. Oversized invalid values still count as unknown time.
        query("""SELECT durationMs, timeline FROM practice_sessions WHERE $qualifying AND timeline IS NOT NULL
            AND length(CAST(timeline AS BLOB)) <= ?""", minimum, (SessionTimelineCodec.MAX_BYTES + 2) / 3 * 4).use { rows ->
            while (rows.moveToNext()) {
                owner.ensureActive()
                checkWritePriority()
                accumulator.add(rows.getLong(0), rows.getString(1))
            }
        }
        accumulator.result(total, hasHistory)
    }

    private fun query(sql: String, vararg args: Any) =
        database.openHelper.writableDatabase.query(SimpleSQLiteQuery(sql, args))

    companion object {
        const val SUMMARY_PAGE_SIZE = 8_192
        private const val summaryColumns = "SELECT rowid, startedAt, durationMs, zoneId FROM practice_sessions"
        private const val summaryOrder = "ORDER BY rowid LIMIT $SUMMARY_PAGE_SIZE"
        private const val qualifying = "durationMs > 0 AND durationMs >= ?"
    }
}
