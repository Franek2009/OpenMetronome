package org.openmetronome.data

import java.time.LocalDate

/** Android date parsing and labels for the shared statistics calculations. */
object PracticeStats {
    fun summary(days: List<DayTotal>, total: PracticeTotal, today: LocalDate): PracticeStatsSummary =
        PracticeStatsCore.summary(days, total, today.toEpochDay()) { LocalDate.parse(it).toEpochDay() }

    fun chart(days: List<DayTotal>, period: StatisticsPeriod, today: LocalDate): List<PracticeChartBar> {
        val values = days.associate { LocalDate.parse(it.date).toEpochDay() to it.durationMs }
        return PracticeStatsCore.chart(values, period, today.toEpochDay()) { LocalDate.ofEpochDay(it).toString().drop(5) }
    }
}
