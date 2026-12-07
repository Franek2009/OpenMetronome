package org.openmetronome.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Uses anchored elapsed audio duration, not a possibly adjusted wall clock. */
object PracticeTimeline {
    fun days(sessionId: String, startedAt: Long, durationMs: Long, zone: ZoneId, maxDays: Int = 100_000): List<PracticeDay> {
        val days = mutableListOf<PracticeDay>()
        visitDays(sessionId, startedAt, durationMs, zone, maxDays, days::add)
        return days
    }

    internal fun visitDays(sessionId: String, startedAt: Long, durationMs: Long, zone: ZoneId,
        maxDays: Int, visit: (PracticeDay) -> Unit): Int = visitDates(startedAt, durationMs, zone, maxDays) { date, ms ->
        visit(PracticeDay(sessionId, date.toString(), ms))
    }

    internal fun visitDates(startedAt: Long, durationMs: Long, zone: ZoneId,
        maxDays: Int, visit: (LocalDate, Long) -> Unit): Int {
        require(durationMs >= 0)
        val end = Math.addExact(startedAt, durationMs)
        var cursor = startedAt
        var count = 0
        while (cursor < end) {
            if (count >= maxDays) throw BackupCapacityExceeded("Session timeline exceeds supported backup size")
            val day = Instant.ofEpochMilli(cursor).atZone(zone).toLocalDate()
            val midnight = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val until = minOf(end, midnight)
            require(until > cursor)
            visit(day, until - cursor)
            count++
            cursor = until
        }
        return count
    }
}
