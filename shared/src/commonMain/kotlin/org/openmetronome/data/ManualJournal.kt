package org.openmetronome.data

import kotlin.time.Clock
import kotlin.uuid.Uuid
import org.openmetronome.domain.model.*

internal interface ManualJournalFile {
    fun read(): List<MusicActivity>
    fun replace(rows: List<MusicActivity>)
}

/** The Apple UI serializes calls. Only manual, single-interval entries belong in this file. */
class ManualJournal internal constructor(private val file: ManualJournalFile) {
    private fun all(): List<MusicActivity> = file.read().also { rows ->
        val ids = mutableSetOf<String>()
        for (row in rows) {
            require(ids.add(row.id))
            validate(row.details)
        }
    }

    private fun validate(details: MusicActivityDetails) = with(details) {
        require(source == MusicActivitySource.MANUAL && intervalResolutionMs == 1L)
        require(intervals.single() == MusicActivityInterval(startAt, endAt))
    }

    private fun visible(rows: List<MusicActivity>) =
        rows.filter { it.deletedAt == null }.sortedByDescending { it.details.startAt }

    fun read(): List<MusicActivity> = visible(all())

    fun save(details: MusicActivityDetails, previous: MusicActivity?): List<MusicActivity> {
        val now = Clock.System.now().toEpochMilliseconds()
        validate(details)
        require(details.timerDurationMs <= 604_800_000L && details.endAt <= now)
        val changed = if (previous == null) MusicActivity(Uuid.random().toString(), details, now, now)
            else previous.copy(details = details, updatedAt = maxOf(previous.updatedAt, now))
        return commit(previous, changed)
    }

    fun delete(previous: MusicActivity): List<MusicActivity> {
        val removed = maxOf(previous.updatedAt, Clock.System.now().toEpochMilliseconds())
        return commit(previous, previous.copy(updatedAt = removed, deletedAt = removed))
    }

    private fun commit(previous: MusicActivity?, changed: MusicActivity): List<MusicActivity> {
        val rows = all().toMutableList()
        if (previous == null) rows.add(changed)
        else {
            val index = rows.indexOf(previous)
            check(index >= 0 && previous.deletedAt == null) { "Activity changed since it was opened" }
            rows[index] = changed
        }
        file.replace(rows)
        return visible(rows)
    }
}

fun manualJournalTotals(rows: List<MusicActivity>, now: Long, zoneId: String,
    sliceAt: (Long) -> MusicDaySlice): MusicTotals = journalTotals(rows, emptyList(), now, zoneId, sliceAt = sliceAt)

fun journalTotals(rows: List<MusicActivity>, sessions: List<PlaybackSummary>, now: Long, zoneId: String,
    preferences: JournalPreferences = JournalPreferences(),
    sliceAt: (Long) -> MusicDaySlice): MusicTotals {
    val ranges = (rows.filter { it.deletedAt == null }.flatMap { row ->
        row.details.intervals.map { MusicStatisticsRange(it.startAt, it.endAt, false) }
    } + sessions.map { MusicStatisticsRange(it.startedAt, it.durationMs, true) }).sortedBy { it.startAt }
    val today = sliceAt(now).epochDay
    val monthStart = today + 1 - journalTime(now, zoneId).date.takeLast(2).toInt()
    return MusicStatisticsCore.calculate(ranges, now, today, monthStart, preferences.musicDayMinutes,
        weeklyGoalDays = preferences.weeklyGoalDays, sliceAt = sliceAt)
}
