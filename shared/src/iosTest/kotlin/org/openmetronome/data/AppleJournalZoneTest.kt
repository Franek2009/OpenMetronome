package org.openmetronome.data

import kotlin.test.*

class AppleJournalZoneTest {
    @Test
    fun foundationOffsetsMatchWarsawDayLengthsAndTransitions() {
        val zone = AppleJournalZone("Europe/Warsaw")
        checkWarsawChange("2025-03-29T23:00:00Z", "2025-03-30T22:00:00Z", 23, zone::sliceAt)
        checkWarsawChange("2025-10-25T22:00:00Z", "2025-10-26T23:00:00Z", 25, zone::sliceAt)
        val boundary = ms("2025-10-26T01:00:00Z")
        assertEquals(boundary, zone.sliceAt(boundary - 1).untilMs)
        assertEquals(ms("2025-10-26T23:00:00Z"), zone.sliceAt(boundary).untilMs)
        assertFailsWith<IllegalArgumentException> { AppleJournalZone("Invalid/Zone") }
    }
}
