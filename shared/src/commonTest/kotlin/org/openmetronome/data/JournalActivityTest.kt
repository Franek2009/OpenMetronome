package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.model.*

class JournalActivityTest {
    @Test
    fun manualEntriesKeepCanonicalIdsZonesAndTrimmedDetails() {
        for (zone in listOf("Europe/Warsaw", "UTC", "Z", "+05:45", "-03:30")) {
            val details = MusicActivityDetails.manual(MusicActivityKind.CONCERT, 1_000, 61_000, zone,
                "  Kontrabas  ", "  Próba  ")
            val entry = MusicActivity("b12a13ec-572a-41f0-846c-569bdbf4616f", details, 0, 100)
            assertEquals(60_000L, entry.details.timerDurationMs)
            assertEquals(zone, entry.details.zoneId)
            assertEquals("Kontrabas", entry.details.instrument)
            assertEquals("Próba", entry.details.note)
            assertFailsWith<IllegalArgumentException> { entry.copy(id = entry.id.uppercase()) }
            assertFailsWith<IllegalArgumentException> { entry.copy(deletedAt = 101) }
            assertFails { details.copy(zoneId = "Invalid/Zone") }
        }
    }

    @Test
    fun fitGapsPreserveTimerResolutionAndCannotBeCountedAsManualPractice() {
        val fit = MusicActivityDetails(MusicActivityKind.LESSON, MusicActivitySource.FIT,
            0, 12_000, "UTC", 8_100, 100, listOf(MusicActivityInterval(0, 4_000), MusicActivityInterval(8_000, 12_000)))
        assertFailsWith<IllegalArgumentException> { fit.copy(timerDurationMs = 8_201) }
        assertFailsWith<IllegalArgumentException> { fit.copy(source = MusicActivitySource.MANUAL) }
        assertFailsWith<ArithmeticException> { MusicActivityInterval(Long.MIN_VALUE, Long.MAX_VALUE) }
    }
}
