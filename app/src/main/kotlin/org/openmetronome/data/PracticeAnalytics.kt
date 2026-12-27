package org.openmetronome.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

internal sealed interface StatisticsHistory {
    data object Loading : StatisticsHistory
    data class Ready(val sessions: List<PracticeHistoryPlayback>) : StatisticsHistory
    data object Unavailable : StatisticsHistory
}

internal data class PracticeSummary(
    val hasHistory: Boolean, val total: PracticeTotal, val days: List<DayTotal>, val activeDates: Set<LocalDate>,
    val summary: PracticeStatsSummary, val todayMs: Long, val weekMs: Long, val monthMs: Long,
)

internal class PracticeSummaryAccumulator(private val preferences: StatisticsPreferences) {
    private val zones = mutableMapOf<String, ZoneId>()
    private val totals = java.util.TreeMap<LocalDate, Long>()
    private var hasHistory = false
    private var sessions = 0L
    private var duration = 0L

    fun add(startedAt: Long, durationMs: Long, zoneId: String) {
        hasHistory = true
        if (durationMs <= 0 || durationMs < preferences.minimumSessionSeconds * 1_000L) return
        sessions++
        duration = Math.addExact(duration, durationMs)
        PracticeTimeline.visitDates(startedAt, durationMs, zones.getOrPut(zoneId) { ZoneId.of(zoneId) }, 100_000) { date, ms ->
            totals[date] = Math.addExact(totals[date] ?: 0, ms)
        }
    }

    fun result(today: LocalDate): PracticeSummary {
        val days = totals.entries.map { (day, ms) -> DayTotal(day.toString(), ms) }.sortedBy(DayTotal::date)
        val active = days.filter { it.durationMs >= preferences.activeDayMinutes * 60_000L }
        val total = PracticeTotal(sessions, duration)
        val regularity = PracticeStats.summary(active, total, today)
        val summary = PracticeStats.summary(days, total, today).copy(
            currentStreak = regularity.currentStreak, longestStreak = regularity.longestStreak,
        )
        fun sumFrom(first: LocalDate) = totals.subMap(first, true, today, true).values.sum()
        val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        return PracticeSummary(hasHistory, total, days, active.map { LocalDate.parse(it.date) }.toSet(), summary,
            totals[today] ?: 0, sumFrom(monday), sumFrom(today.withDayOfMonth(1)))
    }
}

/** Legacy or unreadable timelines contribute to unknown time, as in 1.4.0. */
internal fun PracticeAnalysisAccumulator.add(durationMs: Long, encodedTimeline: String) {
    val timeline = runCatching { SessionTimelineCodec.decode(encodedTimeline, durationMs) }.getOrNull()
    add(durationMs, timeline)
}
