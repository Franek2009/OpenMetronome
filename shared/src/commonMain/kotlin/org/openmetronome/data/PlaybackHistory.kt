package org.openmetronome.data

import kotlin.uuid.Uuid
import org.openmetronome.audio.PlaybackCheckpoint

data class PlaybackSummary(
    val id: String, val startedAt: Long, val durationMs: Long, val zoneId: String,
    val finished: Boolean, val interrupted: Boolean,
) {
    init {
        require(Uuid.parse(id).toString() == id && durationMs > 0 && (!interrupted || finished))
        addExact(startedAt, durationMs)
        requireJournalZone(zoneId)
    }
}

internal data class RecordedPlayback(val summary: PlaybackSummary, val timeline: SessionTimeline)

/** Serialized off the audio producer. Failed snapshots are superseded only by the same session. */
internal class PlaybackHistory(private val write: (RecordedPlayback) -> Unit) {
    private val pending = linkedMapOf<String, RecordedPlayback>()
    private var current: PlaybackSummary? = null
    val activeId: String? get() = current?.id
    private val changes = mutableListOf<SessionConfiguration>()
    private var bytes = 9
    private var complete = true

    fun accept(point: PlaybackCheckpoint): List<PlaybackSummary> {
        val previous = current
        if (previous == null) {
            changes.clear()
            bytes = 9
            complete = true
        }
        val summary = PlaybackSummary(previous?.id ?: Uuid.random().toString(), point.startedAt, point.durationMs,
            previous?.zoneId ?: journalZoneId(), point.finished, point.interrupted)
        current = summary.takeUnless { it.finished }
        complete = complete && point.complete
        for (change in point.changes) {
            val offset = (change.frame - point.countInFrames).coerceAtLeast(0) * 1000 / point.sampleRate
            val config = ConfigCodec.encode(change.config)
            val size = config.encodeToByteArray().size + 12
            if (changes.size >= 4096 || bytes + size > 512 * 1024) {
                complete = false
                continue
            }
            if (changes.lastOrNull()?.offsetMs == offset) {
                bytes -= changes.removeAt(changes.lastIndex).config.encodeToByteArray().size + 12
            }
            changes.add(SessionConfiguration(offset, config))
            bytes += size
        }
        val timeline = SessionTimeline(complete && changes.firstOrNull()?.offsetMs == 0L, changes.toList())
        pending[summary.id] = RecordedPlayback(summary, timeline)
        return retry()
    }

    val failed: Boolean get() = pending.isNotEmpty()

    fun retry(): List<PlaybackSummary> = buildList {
        val iterator = pending.values.iterator()
        while (iterator.hasNext()) {
            val row = iterator.next()
            try {
                write(row)
            } catch (_: Exception) {
                continue
            }
            iterator.remove()
            add(row.summary)
        }
    }
}

data class JournalDurations(val todayMs: Long, val weekMs: Long, val monthMs: Long, val totalMs: Long)

/** Like Android's practice view, retain the recording zone per session and filter only the summary. */
data class PracticeOverview(
    val durations: JournalDurations, val activeDays: Int, val stats: PracticeStatsSummary,
    val days: Map<Long, Long>, val sessions: Long, val today: Long,
)

fun playbackOverview(sessions: List<PlaybackSummary>, today: Long, monthStart: Long,
    preferences: StatisticsPreferences = StatisticsPreferences(),
    sliceAt: (String, Long) -> MusicDaySlice): PracticeOverview {
    val days = mutableMapOf<Long, Long>()
    var count = 0L
    val monday = mondayOf(today)
    var day = 0L
    var week = 0L
    var month = 0L
    var total = 0L
    for (row in sessions) {
        if (row.durationMs < preferences.minimumSessionSeconds * 1000L) continue
        count++
        total = addExact(total, row.durationMs)
        var cursor = row.startedAt
        val end = addExact(cursor, row.durationMs)
        var slices = 0
        while (cursor < end) {
            require(++slices <= 100_000)
            val (date, boundary) = sliceAt(row.zoneId, cursor)
            val until = minOf(boundary, end)
            require(until > cursor)
            val duration = until - cursor
            days[date] = addExact(days[date] ?: 0L, duration)
            if (date == today) day += duration
            if (date in monday..today) week += duration
            if (date in monthStart..today) month += duration
            cursor = until
        }
    }
    val totals = days.map { (date, ms) -> DayTotal(kotlin.time.Instant.fromEpochMilliseconds(
        date * 86_400_000L).toString().substringBefore('T'), ms) }
    val dates = totals.zip(days.keys).associate { it.first.date to it.second }
    val active = totals.filter { it.durationMs >= preferences.activeDayMinutes * 60_000L }
    val recorded = PracticeTotal(count, total)
    val streak = PracticeStatsCore.summary(active, recorded, today, dates::getValue)
    val stats = PracticeStatsCore.summary(totals, recorded, today, dates::getValue).copy(
        currentStreak = streak.currentStreak, longestStreak = streak.longestStreak)
    return PracticeOverview(JournalDurations(day, week, month, total), active.size, stats, days, count, today)
}
