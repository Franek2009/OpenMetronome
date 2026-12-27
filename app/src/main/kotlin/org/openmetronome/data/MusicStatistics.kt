package org.openmetronome.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class MusicStatisticsPreferences(
    val zone: ZoneId = ZoneId.systemDefault(),
    val activeDayMinutes: Int = 5,
    val weeklyGoalDays: Int? = null,
) {
    init {
        require(activeDayMinutes in 0..1440)
        require(weeklyGoalDays == null || weeklyGoalDays in 1..7)
    }

    companion object {
        const val SUGGESTED_WEEKLY_GOAL_DAYS = 5
    }
}

sealed interface MusicStatisticsState {
    data object Loading : MusicStatisticsState
    data object Unavailable : MusicStatisticsState
    data class Ready(val summary: MusicStatisticsSummary) : MusicStatisticsState
}

data class MusicDay(val date: LocalDate, val durationMs: Long, val active: Boolean)
data class MusicWeek(val monday: LocalDate, val activeDays: Int, val goalDays: Int?)

data class MusicStatisticsSummary(
    val preferences: MusicStatisticsPreferences,
    val today: LocalDate,
    val days: List<MusicDay>,
    val totalMs: Long,
    val todayMs: Long,
    val weekMs: Long,
    val monthMs: Long,
    val activeDays: Int,
    val averageCalendarDayMs: Long?,
    val averageActiveDayMs: Long?,
    val dayStreak: MusicStreak,
    val weekStreak: MusicStreak,
    val currentWeek: MusicWeek,
)

internal object MusicStatisticsCalculator {
    fun calculate(ranges: List<MusicStatisticsRange>, preferences: MusicStatisticsPreferences, now: Instant,
        checkActive: () -> Unit = {}): MusicStatisticsSummary {
        val zone = preferences.zone
        val today = now.atZone(zone).toLocalDate()
        val totals = MusicStatisticsCore.calculate(
            ranges, now.toEpochMilli(), today.toEpochDay(), today.withDayOfMonth(1).toEpochDay(),
            preferences.activeDayMinutes, preferences.weeklyGoalDays, checkActive,
        ) { cursor ->
            val instant = Instant.ofEpochMilli(cursor)
            val day = instant.atZone(zone).toLocalDate()
            val nextDay = day.plusDays(1).atStartOfDay(zone)
            val midnight = (if (nextDay.toInstant() > instant) nextDay else nextDay.withLaterOffsetAtOverlap()).toInstant().toEpochMilli()
            // Some transitions move the local clock back across midnight.
            val transition = zone.rules.nextTransition(instant)?.instant?.toEpochMilli() ?: Long.MAX_VALUE
            MusicDaySlice(day.toEpochDay(), minOf(midnight, transition))
        }
        val week = totals.currentWeek
        return MusicStatisticsSummary(
            preferences, today, totals.days.map { MusicDay(LocalDate.ofEpochDay(it.date), it.durationMs, it.active) },
            totals.totalMs, totals.todayMs, totals.weekMs, totals.monthMs, totals.activeDays,
            totals.averageCalendarDayMs, totals.averageActiveDayMs, totals.dayStreak, totals.weekStreak,
            MusicWeek(LocalDate.ofEpochDay(week.monday), week.activeDays, week.goalDays),
        )
    }
}
