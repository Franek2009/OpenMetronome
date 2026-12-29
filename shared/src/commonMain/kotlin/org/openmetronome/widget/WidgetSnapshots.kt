package org.openmetronome.widget

import org.openmetronome.data.*

/** Only totals and visible control values cross the boundary to a widget process. */
fun WidgetPlayback.fields() = mapOf(
    "bpm" to bpm, "base" to base.toString(), "percent" to percent.toString(), "status" to status,
    "running" to running.toString(), "pending" to pending.toString(),
)

fun WidgetStatistics.fields(untilMs: Long) = mapOf(
    "until" to untilMs.toString(), "today" to todayMs.toString(), "week" to weekMs.toString(),
    "streak" to streakDays.toString(), "active" to activeDays.toString(),
    "goal" to weeklyGoal?.toString().orEmpty(), "hasData" to hasData.toString(),
    "chart" to chartPercentages().joinToString(","),
)

fun practiceWidget(sessions: List<PlaybackSummary>, today: Long, monthStart: Long, prefs: StatisticsPreferences,
    sliceAt: (String, Long) -> MusicDaySlice): WidgetStatistics {
    val overview = playbackOverview(sessions, today, monthStart, prefs, sliceAt)
    // Only the sessions below the threshold need a second projection.
    val short = sessions.filter { it.durationMs < prefs.minimumSessionSeconds * 1_000L }
    val extra = if (short.isEmpty()) 0L else playbackOverview(short, today, monthStart,
        prefs.copy(minimumSessionSeconds = 0), sliceAt).durations.todayMs
    return WidgetStatisticsProjector.metronome(addExact(overview.durations.todayMs, extra), overview, prefs)
}
