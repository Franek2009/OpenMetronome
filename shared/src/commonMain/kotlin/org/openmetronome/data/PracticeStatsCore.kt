package org.openmetronome.data

data class DayTotal(val date: String, val durationMs: Long)
data class PracticeTotal(val sessions: Long, val durationMs: Long)

enum class StatisticsPeriod { DAYS_7, DAYS_30, WEEKS_12 }

data class PracticeStatsSummary(
    val currentStreak: Int,
    val longestStreak: Int,
    val bestDay: DayTotal?,
    val averageSessionMs: Long,
)

data class PracticeChartBar(val label: String, val durationMs: Long)

/** Locale-independent calculations kept outside Compose and Room. */
object PracticeStatsCore {
    fun summary(days: List<DayTotal>, total: PracticeTotal, today: Long, epochDay: (String) -> Long): PracticeStatsSummary {
        val positive = days.filter { it.durationMs > 0 }.mapTo(mutableSetOf()) { epochDay(it.date) }
        val currentStart = if (today in positive) today else today - 1
        var cursor = currentStart
        var current = 0
        while (cursor in positive) { current++; cursor-- }

        var longest = 0
        var run = 0
        var previous: Long? = null
        positive.sorted().forEach { date ->
            run = if (previous == date - 1) run + 1 else 1
            if (run > longest) longest = run
            previous = date
        }
        val best = days.filter { it.durationMs > 0 }.maxWithOrNull(
            compareBy<DayTotal> { it.durationMs }.thenBy { it.date })
        return PracticeStatsSummary(current, longest, best,
            if (total.sessions == 0L) 0 else total.durationMs / total.sessions)
    }

    fun chart(values: Map<Long, Long>, period: StatisticsPeriod, today: Long,
        label: (Long) -> String): List<PracticeChartBar> {
        val count = when (period) {
            StatisticsPeriod.DAYS_7 -> 7
            StatisticsPeriod.DAYS_30 -> 30
            StatisticsPeriod.WEEKS_12 -> 12
        }
        val step = if (period == StatisticsPeriod.WEEKS_12) 7 else 1
        val last = if (step == 7) mondayOf(today) else today
        return List(count) { index ->
            val start = last - (count - 1 - index) * step
            val duration = (0 until step).sumOf { values[start + it] ?: 0L }
            PracticeChartBar(label(start), duration)
        }
    }
}

// Epoch day zero (1970-01-01) was a Thursday.
internal fun mondayOf(day: Long): Long = day - (day + 3).mod(7L)
