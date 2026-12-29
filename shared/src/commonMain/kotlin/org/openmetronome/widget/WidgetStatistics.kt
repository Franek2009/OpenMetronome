package org.openmetronome.widget

import org.openmetronome.data.*

/** Calendar dates are local epoch days, as in the journal. Only one week leaves the projector. */
data class WidgetStatistics(
    val todayMs: Long,
    val streakDays: Int,
    val weekMs: Long,
    val activeDays: Int,
    val weeklyGoal: Int?,
    val week: List<MusicDayTotal>,
    val hasData: Boolean = true,
) {
    val goalPercent: Int? get() = weeklyGoal?.takeIf { it > 0 }?.let { activeDays.coerceIn(0, it) * 100 / it }

    fun chartPercentages(): List<Int> {
        val maximum = week.maxOfOrNull { it.durationMs } ?: 0L
        return week.map {
            if (it.durationMs <= 0L || maximum <= 0L) 0
            else (it.durationMs.toDouble() / maximum * 100).toInt().coerceIn(1, 100)
        }
    }
}

object WidgetStatisticsProjector {
    /** Today's saved time includes short sessions excluded by the practice analytics threshold. */
    fun metronome(savedTodayMs: Long, summary: PracticeOverview, preferences: StatisticsPreferences) =
        metronome(summary.today, savedTodayMs, summary.stats.currentStreak, summary.durations.weekMs,
            summary.days.map { (day, ms) -> MusicDayTotal(day, ms, ms >= preferences.activeDayMinutes * 60_000L) })

    fun metronome(today: Long, savedTodayMs: Long, streakDays: Int, weekMs: Long,
        days: List<MusicDayTotal>): WidgetStatistics {
        val week = week(mondayOf(today), days, today)
        return WidgetStatistics(savedTodayMs, streakDays, weekMs, week.count { it.active }, null, week,
            days.isNotEmpty() || savedTodayMs > 0)
    }

    fun music(summary: MusicTotals) = music(summary.todayMs, summary.dayStreak.current, summary.weekMs,
        summary.currentWeek, summary.days)

    fun music(todayMs: Long, streakDays: Int, weekMs: Long, current: MusicWeekTotal,
        days: List<MusicDayTotal>) = WidgetStatistics(todayMs, streakDays, weekMs, current.activeDays,
        current.goalDays, week(current.monday, days, current.monday + 6), days.isNotEmpty())

    private fun week(monday: Long, days: List<MusicDayTotal>, through: Long): List<MusicDayTotal> {
        val result = MutableList(7) { MusicDayTotal(monday + it, 0L, false) }
        for (day in days) {
            if (day.date in monday..through) result[(day.date - monday).toInt()] = day
        }
        return result
    }
}
