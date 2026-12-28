package org.openmetronome.data

import kotlin.math.abs
import kotlin.uuid.Uuid
import org.openmetronome.domain.fit.FitSessionProblem

fun FitSessionProblem.fitSummaryCode(): Int = when (this) {
    FitSessionProblem.MISSING_TIMER_BOUNDARY -> 1
    FitSessionProblem.AMBIGUOUS_TIMER -> 2
    FitSessionProblem.OVERLAPPING_SESSIONS -> 3
    FitSessionProblem.SUMMARY_END_MISMATCH -> 4
    FitSessionProblem.TIMER_TOTAL_MISMATCH -> 5
    FitSessionProblem.TOO_MANY_INTERVALS -> 6
    FitSessionProblem.INVALID_SUMMARY, FitSessionProblem.MISSING_SUMMARY ->
        error("Invalid FIT session has no importable summary")
}

data class BackupFitOrigin(
    val activityId: String,
    val importKey: String,
    val fingerprintVersion: Int,
    val fingerprint: String,
    val originalStartAt: Long,
    val originalEndAt: Long,
    val reportedEndAt: Long?,
    val reportedElapsedMs: Long,
    val reportedTimerMs: Long,
    val originalResolutionMs: Long?,
    val sport: Int?,
    val subSport: Int?,
    val summaryReasonCode: Int? = null,
)

const val FIT_SECTION = 0x46495431
// Legacy FIT1 started with a positive row count. -1 selects the layout with reason codes.
const val FIT_REASON_LAYOUT = -1

private val fitKey = Regex("fit-sha256:v1:[0-9a-f]{64}:(0|[1-9][0-9]{0,9})")
private val fingerprintHex = Regex("[0-9a-f]{64}")

fun BackupFitOrigin.validate() {
    require(Uuid.parse(activityId).toString() == activityId)
    require(fitKey.matches(importKey) && importKey.substringAfterLast(':').toIntOrNull() != null)
    require(fingerprintVersion == 1 && fingerprintHex.matches(fingerprint))
    require(originalStartAt >= 0 && originalEndAt > originalStartAt)
    val window = originalEndAt - originalStartAt
    require(reportedTimerMs in 1..reportedElapsedMs && reportedElapsedMs <= window)
    require(reportedEndAt == null || reportedEndAt >= 0)
    require(summaryReasonCode == null || summaryReasonCode in 1..6)
    if (originalResolutionMs == null) {
        require(window == reportedElapsedMs)
    } else {
        require(originalResolutionMs == 1_000L && summaryReasonCode == null)
        require(window - reportedElapsedMs <= originalResolutionMs)
        require(reportedEndAt == null || abs(reportedEndAt - (originalStartAt + reportedElapsedMs)) <= originalResolutionMs)
    }
    require(sport == null || sport in 0..254)
    require(subSport == null || subSport in 0..254)
}

internal fun BackupOutput.writeFitOrigin(origin: BackupFitOrigin) = with(origin) {
    validate()
    writeIdentifier(activityId)
    writeIdentifier(importKey)
    writeInt(fingerprintVersion)
    writeIdentifier(fingerprint)
    writeLong(originalStartAt)
    writeLong(originalEndAt)
    writeLong(reportedEndAt ?: -1)
    writeLong(reportedElapsedMs)
    writeLong(reportedTimerMs)
    writeLong(originalResolutionMs ?: -1)
    writeInt(sport ?: -1)
    writeInt(subSport ?: -1)
    writeInt(summaryReasonCode ?: 0)
}

internal fun BackupInput.readFitOrigin(withReason: Boolean): BackupFitOrigin {
    return BackupFitOrigin(readIdentifier(36), readIdentifier(90), readInt(), readIdentifier(64), readLong(), readLong(),
        readLong().takeUnless { it == -1L }, readLong(), readLong(), readLong().takeUnless { it == -1L },
        readInt().takeUnless { it == -1 }, readInt().takeUnless { it == -1 },
        if (withReason) readInt().takeUnless { it == 0 } else null).also { it.validate() }
}

fun BackupFitOrigin.requireFits(start: Long, end: Long, timer: Long, resolution: Long?, lastStop: Long?) {
    require(originalStartAt == start && originalEndAt == end && reportedTimerMs == timer)
    if (originalResolutionMs != null) {
        require(originalResolutionMs == resolution && lastStop != null)
        require(originalEndAt == maxOf(originalStartAt + reportedElapsedMs, lastStop))
    }
}
