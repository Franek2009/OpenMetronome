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

internal data class PracticeAnalysis(
    val hasHistory: Boolean,
    val tempoMs: Map<String, Long>, val meterMs: Map<String, Long>,
    val trainingMs: Long, val rampMs: Long, val knownMs: Long, val unknownMs: Long,
)

internal class PracticeAnalysisAccumulator {
    private val tempoLabels = listOf("5–59.99 BPM", "60–89.99 BPM", "90–119.99 BPM", "120–179.99 BPM", "180–300 BPM")
    private val tempos = LongArray(tempoLabels.size)
    private val meters = sortedMapOf<String, Long>()
    private var known = 0L
    private var training = 0L
    private var ramps = 0L

    fun add(durationMs: Long, encodedTimeline: String) {
        val timeline = runCatching { SessionTimelineCodec.decode(encodedTimeline, durationMs) }.getOrNull()
        if (timeline?.complete != true) return
        known = Math.addExact(known, durationMs)
        timeline.changes.forEachIndexed { index, change ->
            val duration = (timeline.changes.getOrNull(index + 1)?.offsetMs ?: durationMs) - change.offsetMs
            val config = ConfigCodec.decode(change.config)
            val n = config.tempo.bpm * config.tempoPercent.numerator
            val d = config.tempoPercent.denominator
            val bucket = when {
                n < 60 * d -> 0
                n < 90 * d -> 1
                n < 120 * d -> 2
                n < 180 * d -> 3
                else -> 4
            }
            tempos[bucket] = Math.addExact(tempos[bucket], duration)
            val meter = "${config.timeSignature.numerator}/${config.timeSignature.denominator}"
            meters[meter] = Math.addExact(meters[meter] ?: 0, duration)
            if (config.silence.probability > 0 || config.silence.cycleEnabled || config.progression.enabled) training += duration
            if (config.ramp.enabled) ramps += duration
        }
    }

    fun result(totalMs: Long, hasHistory: Boolean) = PracticeAnalysis(hasHistory, tempoLabels.zip(tempos.asIterable()).toMap(), meters.toMap(),
        training, ramps, known, totalMs - known)
}
