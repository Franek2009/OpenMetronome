package org.openmetronome.widget

import java.time.LocalDate
import org.openmetronome.data.MusicDayTotal
import org.openmetronome.data.MusicStatisticsSummary
import org.openmetronome.data.MusicWeekTotal
import org.openmetronome.data.PracticeSummary

internal fun WidgetStatisticsProjector.metronome(today: LocalDate, savedTodayMs: Long, summary: PracticeSummary) =
    metronome(today.toEpochDay(), savedTodayMs, summary.summary.currentStreak, summary.weekMs, summary.days.map {
        val date = LocalDate.parse(it.date)
        MusicDayTotal(date.toEpochDay(), it.durationMs, date in summary.activeDates)
    })

internal fun WidgetStatisticsProjector.music(summary: MusicStatisticsSummary): WidgetStatistics {
    val week = summary.currentWeek
    return music(summary.todayMs, summary.dayStreak.current, summary.weekMs,
        MusicWeekTotal(week.monday.toEpochDay(), week.activeDays, week.goalDays),
        summary.days.map { MusicDayTotal(it.date.toEpochDay(), it.durationMs, it.active) })
}
