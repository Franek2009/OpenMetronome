package org.openmetronome.data

import org.openmetronome.domain.model.*

data class JournalTime(val date: String, val time: String)

expect fun journalZoneId(): String
expect fun journalTime(atMs: Long, zoneId: String): JournalTime
internal expect fun journalStart(date: String, time: String, zoneId: String): Long

/** Only an unambiguous local time is valid. Duration is elapsed time, including on DST days. */
fun manualActivity(kind: MusicActivityKind, date: String, time: String, zoneId: String,
    hours: String, minutes: String, remainderMs: Long, instrument: String, note: String): MusicActivityDetails {
    val h = hours.toLong().also { require(it in 0..168) }
    val m = minutes.toLong().also { require(it in 0..59) }
    require(remainderMs in 0..59_999)
    val duration = (h * 60 + m) * 60_000 + remainderMs
    require(duration in 1..604_800_000)
    val start = journalStart(date, time, zoneId)
    return MusicActivityDetails.manual(kind, start, addExact(start, duration), zoneId, instrument, note)
}

// Candidate offsets on each side of a transition must map back to the requested wall time.
internal fun resolveJournalTime(wallMs: Long, offsetAt: (Long) -> Int): Long {
    val day = 86_400_000L
    val offsets = setOf(offsetAt(wallMs - day), offsetAt(wallMs), offsetAt(wallMs + day))
    val valid = offsets.mapNotNull { offset ->
        val instant = wallMs - offset * 1000L
        instant.takeIf { offsetAt(it) == offset }
    }
    require(valid.size == 1)
    return valid.single()
}

fun dailyPracticeDuration(ms: Long): String {
    require(ms >= 0)
    val seconds = (ms / 1000 % 60).toString().padStart(2, '0')
    val minutes = ms / 60_000
    return if (minutes >= 60) "${minutes / 60} h ${(minutes % 60).toString().padStart(2, '0')} min $seconds s"
        else "$minutes min $seconds s"
}
