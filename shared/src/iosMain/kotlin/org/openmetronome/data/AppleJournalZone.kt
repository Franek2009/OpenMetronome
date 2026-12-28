package org.openmetronome.data

import kotlin.math.roundToLong
import platform.Foundation.*

/** Resolve the journal zone once per calculation, including historical offsets. */
class AppleJournalZone(zoneId: String) {
    private val zone = journalZone(zoneId)

    fun sliceAt(atMs: Long): MusicDaySlice {
        val date = NSDate.dateWithTimeIntervalSince1970(atMs / 1000.0)
        val offset = zone.secondsFromGMTForDate(date).toInt()
        val transition = zone.nextDaylightSavingTimeTransitionAfterDate(date)
        return journalDaySlice(atMs, offset, transition?.let { (it.timeIntervalSince1970 * 1000).roundToLong() })
    }
}

internal actual fun requireJournalZone(zoneId: String) {
    journalZone(zoneId)
}

private fun journalZone(id: String): NSTimeZone {
    // Preserve fixed UTC offsets found in Android exports as well as named zones.
    if (id == "Z") return NSTimeZone.timeZoneForSecondsFromGMT(0)
    if (id.startsWith('+') || id.startsWith('-')) {
        val offset = Regex("([+-])([0-9]{2}):([0-9]{2})(?::([0-9]{2}))?").matchEntire(id)
        val (sign, h, m, s) = requireNotNull(offset).destructured
        val minutes = m.toInt()
        val seconds = s.toIntOrNull() ?: 0
        val total = 3600L * h.toInt() + 60L * minutes + seconds
        require(minutes < 60 && seconds < 60 && total <= 18 * 3600)
        return NSTimeZone.timeZoneForSecondsFromGMT(if (sign == "-") -total else total)
    }
    return requireNotNull(NSTimeZone.timeZoneWithName(id))
}

actual fun journalZoneId(): String = NSTimeZone.localTimeZone.name

private fun NSTimeZone.offsetAt(ms: Long): Int =
    secondsFromGMTForDate(NSDate.dateWithTimeIntervalSince1970(ms / 1000.0)).toInt()

actual fun journalTime(atMs: Long, zoneId: String): JournalTime {
    val local = addExact(atMs, journalZone(zoneId).offsetAt(atMs) * 1000L)
    val text = kotlin.time.Instant.fromEpochMilliseconds(local).toString()
    val time = text.substringAfter('T').take(8).removeSuffix(":00")
    return JournalTime(text.substringBefore('T'), time)
}

internal actual fun journalStart(date: String, time: String, zoneId: String): Long {
    val wall = date + "T" + (if (time.length == 5) "$time:00" else time) + "Z"
    val instant = kotlin.time.Instant.parse(wall)
    require(instant.toString() == wall && time.length in listOf(5, 8))
    return resolveJournalTime(instant.toEpochMilliseconds(), journalZone(zoneId)::offsetAt)
}

internal actual fun sessionTimestamp(ms: Long, zoneId: String): String {
    val offset = runCatching { journalZone(zoneId).offsetAt(ms) }.getOrDefault(0)
    val local = kotlin.time.Instant.fromEpochMilliseconds(addExact(ms, offset * 1000L)).toString().removeSuffix("Z")
    val stamp = if ('.' in local) local.trimEnd('0') else local
    if (offset == 0) return stamp + "Z"
    fun two(value: Int) = value.toString().padStart(2, '0')
    val seconds = kotlin.math.abs(offset)
    return stamp + (if (offset < 0) "-" else "+") + two(seconds / 3600) + ":" + two(seconds / 60 % 60) +
        (if (seconds % 60 == 0) "" else ":" + two(seconds % 60))
}

internal actual fun requireBackupDate(date: String) {
    val midnight = date + "T00:00:00Z"
    require(kotlin.time.Instant.parse(midnight).toString() == midnight)
}
