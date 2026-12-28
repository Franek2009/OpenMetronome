package org.openmetronome.data

import kotlin.time.Instant

/** Local calendar dates represented as epoch days. UTC only formats a date, never a playback instant. */
class JournalMonth(day: Long) {
    val first = firstDay(day)
    val next = firstDay(first + 32)
    val label = date(first).substringBeforeLast('-')
    val leading = (first + 3).mod(7)
    val length = (next - first).toInt()
    val weeks = (leading + length + 6) / 7

    companion object {
        fun date(day: Long) = Instant.fromEpochMilliseconds(day * 86_400_000L).toString().substringBefore('T')
        private fun firstDay(day: Long) = day - date(day).takeLast(2).toInt() + 1
    }
}

fun PlaybackSummary.includesDay(day: Long, sliceAt: (Long) -> MusicDaySlice): Boolean {
    val first = sliceAt(startedAt).epochDay
    val last = sliceAt(addExact(startedAt, durationMs - 1)).epochDay
    return day in first..last
}
