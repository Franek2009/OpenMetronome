package org.openmetronome.data

import org.junit.Assert.*
import org.junit.Test
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionProblem
import org.openmetronome.domain.fit.FitSessionSummary
import org.openmetronome.domain.model.MusicActivityInterval

class FitImportIdentityTest {
    private val digest = "a".repeat(64)
    private val summary = FitSessionSummary(10_000, 14_000, 4_000, 3_001, 14_000, 0, 0)
    private val complete = FitSession.Complete(3, summary, listOf(MusicActivityInterval(10_000, 13_000)))

    @Test
    fun canonicalFingerprintIsIndependentOfFileAndOrdinal() {
        val original = FitImportIdentity.from(digest, complete)
        val other = FitImportIdentity.from("b".repeat(64), complete.copy(ordinal = 0))
        assertEquals("fit-sha256:v1:$digest:3", original.key)
        assertEquals("8645c7c65f95903ff2c9780fe347747fb56560e65e93d765e9ce8c20456e6d41", original.fingerprint)
        assertEquals(original.fingerprint, other.fingerprint)
        assertNotEquals(original.key, other.key)
    }

    @Test
    fun possibleMatchToleranceIncludesBoundaryAndTreatsQualitySeparately() {
        val original = FitImportIdentity.from(digest, complete)
        val candidate = FitSession.SummaryOnly(0, summary.copy(startAt = 11_000, endAt = 16_000,
            reportedElapsedMs = 5_000, reportedTimerMs = 4_001), FitSessionProblem.AMBIGUOUS_TIMER)
        val otherDigest = "b".repeat(64)
        val other = FitImportIdentity.from(otherDigest, candidate)
        assertTrue(original.possiblyMatches(other))
        assertNotEquals(original.fingerprint, other.fingerprint)
        assertNull(other.intervalResolutionMs)
        for (outside in listOf(
            candidate.summary.copy(startAt = 11_001),
            candidate.summary.copy(reportedElapsedMs = 5_001),
            candidate.summary.copy(reportedTimerMs = 4_002),
        )) {
            assertFalse(original.possiblyMatches(FitImportIdentity.from(otherDigest, candidate.copy(summary = outside))))
        }
    }
}
