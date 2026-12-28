package org.openmetronome.data

private const val DAY_MS = 86_400_000L

/** The offset is valid only until the next zone transition. Re-evaluate there, even within a day. */
internal fun journalDaySlice(atMs: Long, offsetSeconds: Int, nextTransitionMs: Long?): MusicDaySlice {
    require(offsetSeconds in -86_400..86_400)
    require(nextTransitionMs == null || nextTransitionMs > atMs)
    val local = addExact(atMs, offsetSeconds * 1000L)
    val midnight = addExact(atMs, DAY_MS - local.mod(DAY_MS))
    return MusicDaySlice(local.floorDiv(DAY_MS), minOf(midnight, nextTransitionMs ?: Long.MAX_VALUE))
}

internal expect fun requireJournalZone(zoneId: String)
