package org.openmetronome.data

import java.time.ZoneId

internal actual fun requireJournalZone(zoneId: String) {
    ZoneId.of(zoneId)
}

actual fun journalZoneId(): String = ZoneId.systemDefault().id

actual fun journalTime(atMs: Long, zoneId: String): JournalTime {
    val local = java.time.Instant.ofEpochMilli(atMs).atZone(ZoneId.of(zoneId))
    return JournalTime(local.toLocalDate().toString(), local.toLocalTime().withNano(0).toString())
}

internal actual fun journalStart(date: String, time: String, zoneId: String): Long {
    val local = java.time.LocalDateTime.of(java.time.LocalDate.parse(date), java.time.LocalTime.parse(time))
    val offsets = ZoneId.of(zoneId).rules.getValidOffsets(local)
    require(offsets.size == 1)
    return local.toInstant(offsets.single()).toEpochMilli()
}
