package org.openmetronome.data

import org.junit.Assert.*
import org.junit.Test

class FitOriginValidationTest {
    private val origin = FitActivityOrigin("00000000-0000-0000-0000-000000000001",
        "fit-sha256:v1:${"a".repeat(64)}:0", 1, "b".repeat(64),
        10_000, 14_500, 14_000, 4_000, 3_001, 1_000, 0, 0)

    @Test fun acceptsParserStopExtensionButRejectsImpossibleWindows() {
        origin.validate()
        for (invalid in listOf(
            origin.copy(originalEndAt = 13_999),
            origin.copy(originalEndAt = 15_001),
            origin.copy(originalResolutionMs = null),
            origin.copy(reportedTimerMs = 4_001),
            origin.copy(reportedEndAt = 16_000),
        )) assertThrows(IllegalArgumentException::class.java) { invalid.validate() }
    }
    @Test fun extensionMustEndAtLastStopAndSummaryCanBeCompletedLater() {
        origin.requireFits(10_000, 14_500, 3_001, 1_000, 14_500)
        assertThrows(IllegalArgumentException::class.java) {
            origin.requireFits(10_000, 14_500, 3_001, 1_000, 14_499)
        }
        val summary = origin.copy(originalEndAt = 14_000, originalResolutionMs = null, summaryReasonCode = 2)
        summary.validate()
        summary.requireFits(10_000, 14_000, 3_001, 1_000, 13_000)
        assertThrows(IllegalArgumentException::class.java) { origin.copy(summaryReasonCode = 2).validate() }
        assertThrows(IllegalArgumentException::class.java) { summary.copy(summaryReasonCode = 7).validate() }
    }
}
