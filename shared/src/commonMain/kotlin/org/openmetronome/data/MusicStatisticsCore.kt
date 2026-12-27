package org.openmetronome.data

/** Local calendar dates are epoch days. Interrupt a slice at midnight or a zone transition. */
data class MusicDaySlice(val epochDay: Long, val untilMs: Long)
data class MusicDayTotal(val date: Long, val durationMs: Long, val active: Boolean)
data class MusicStreak(val current: Int, val longest: Int)
data class MusicWeekTotal(val monday: Long, val activeDays: Int, val goalDays: Int?)

data class MusicTotals(
    val today: Long,
    val days: List<MusicDayTotal>,
    val totalMs: Long,
    val todayMs: Long,
    val weekMs: Long,
    val monthMs: Long,
    val activeDays: Int,
    val averageCalendarDayMs: Long?,
    val averageActiveDayMs: Long?,
    val dayStreak: MusicStreak,
    val weekStreak: MusicStreak,
    val currentWeek: MusicWeekTotal,
)

/** Playback uses elapsed audio duration; an activity row already has an absolute end. */
data class MusicStatisticsRange(val startAt: Long, val extent: Long, val playback: Boolean) {
    fun endAt(): Long = if (playback) addExact(startAt, extent) else extent
}

object MusicStatisticsCore {
    fun calculate(
        ranges: List<MusicStatisticsRange>, cutoff: Long, today: Long, monthStart: Long,
        activeDayMinutes: Int, weeklyGoalDays: Int?, checkActive: () -> Unit = {},
        sliceAt: (Long) -> MusicDaySlice,
    ): MusicTotals {
        require(activeDayMinutes in 0..1440 && (weeklyGoalDays == null || weeklyGoalDays in 1..7))
        val totals = mutableMapOf<Long, Long>()
        var start: Long? = null
        var end = 0L
        for (range in ranges) {
            checkActive()
            if (range.startAt >= cutoff) break
            val through = minOf(range.endAt(), cutoff)
            require(through > range.startAt) { "Invalid music statistics interval" }
            val currentStart = start
            if (currentStart == null || range.startAt > end) {
                if (currentStart != null) addDays(currentStart, end, sliceAt, totals, checkActive)
                start = range.startAt
                end = through
            } else {
                require(range.startAt >= currentStart) { "Music statistics intervals must be sorted" }
                end = maxOf(end, through)
            }
        }
        start?.let { addDays(it, end, sliceAt, totals, checkActive) }

        val activeThresholdMs = activeDayMinutes * 60_000L
        val days = totals.keys.sorted().map { date ->
            val duration = totals.getValue(date)
            MusicDayTotal(date, duration, duration >= activeThresholdMs)
        }
        val active = days.filter { it.active }
        val total = days.sumOf { it.durationMs }
        val monday = mondayOf(today)
        val activeByWeek = active.asSequence().takeWhile { it.date <= today }.groupingBy { mondayOf(it.date) }.eachCount()
        val goal = weeklyGoalDays
        val qualifyingWeeks = activeByWeek.filterValues { it >= (goal ?: 1) }.keys.toList()
        val calendarDays = days.firstOrNull()?.let { maxOf(today, days.last().date) - it.date + 1 }
        return MusicTotals(today, days, total, totals[today] ?: 0L,
            days.filter { it.date in monday..today }.sumOf { it.durationMs },
            days.filter { it.date in monthStart..today }.sumOf { it.durationMs }, active.size,
            calendarDays?.let { total / it }, active.takeIf { it.isNotEmpty() }?.let { it.sumOf(MusicDayTotal::durationMs) / it.size },
            streak(active.map { it.date }, today, 1),
            streak(qualifyingWeeks, monday, 7),
            MusicWeekTotal(monday, activeByWeek[monday] ?: 0, goal))
    }

    private fun addDays(start: Long, end: Long, sliceAt: (Long) -> MusicDaySlice,
        totals: MutableMap<Long, Long>, checkActive: () -> Unit) {
        var cursor = start
        while (cursor < end) {
            checkActive()
            val (day, boundary) = sliceAt(cursor)
            val until = minOf(end, boundary)
            require(until > cursor)
            require(day in totals || totals.size < MAX_DAYS) { "Music statistics exceed the supported calendar span" }
            totals[day] = addExact(totals[day] ?: 0, until - cursor)
            cursor = until
        }
    }

    private fun streak(periods: List<Long>, currentPeriod: Long, step: Long): MusicStreak {
        var previous: Long? = null
        var running = 0
        var longest = 0
        for (period in periods) {
            if (period > currentPeriod) break
            running = if (previous == period - step) running + 1 else 1
            longest = maxOf(longest, running)
            previous = period
        }
        return MusicStreak(if (previous == currentPeriod || previous == currentPeriod - step) running else 0, longest)
    }

    private const val MAX_DAYS = 100_000
}
