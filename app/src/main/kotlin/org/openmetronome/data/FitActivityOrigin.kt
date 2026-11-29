package org.openmetronome.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.openmetronome.domain.fit.FitSessionProblem
import kotlin.math.abs

@Entity(
    tableName = "fit_activity_origins",
    foreignKeys = [ForeignKey(
        entity = MusicActivityRow::class,
        parentColumns = ["id"],
        childColumns = ["activityId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [
        Index(value = ["importKey"], unique = true),
        Index(value = ["fingerprintVersion", "fingerprint"]),
        Index(value = ["originalStartAt"]),
    ],
)
data class FitActivityOrigin(
    @PrimaryKey val activityId: String,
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

internal const val FIT_SECTION = 0x46495431
// Legacy FIT1 started with a positive row count. -1 selects the layout with reason codes.
internal const val FIT_REASON_LAYOUT = -1

internal fun FitSessionProblem.fitSummaryCode(): Int = when (this) {
    FitSessionProblem.MISSING_TIMER_BOUNDARY -> 1
    FitSessionProblem.AMBIGUOUS_TIMER -> 2
    FitSessionProblem.OVERLAPPING_SESSIONS -> 3
    FitSessionProblem.SUMMARY_END_MISMATCH -> 4
    FitSessionProblem.TIMER_TOTAL_MISMATCH -> 5
    FitSessionProblem.TOO_MANY_INTERVALS -> 6
    FitSessionProblem.INVALID_SUMMARY, FitSessionProblem.MISSING_SUMMARY ->
        error("Invalid FIT session has no importable summary")
}
private val fitKey = Regex("fit-sha256:v1:[0-9a-f]{64}:(0|[1-9][0-9]{0,9})")
private val fingerprintHex = Regex("[0-9a-f]{64}")

internal fun FitActivityOrigin.validate() {
    require(java.util.UUID.fromString(activityId).toString() == activityId)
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

internal fun java.io.DataOutputStream.writeFitOrigin(origin: FitActivityOrigin) = with(origin) {
    validate()
    writeUTF(activityId)
    writeUTF(importKey)
    writeInt(fingerprintVersion)
    writeUTF(fingerprint)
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

internal fun java.io.DataInputStream.readFitOrigin(withReason: Boolean): FitActivityOrigin {
    fun text(max: Int): String {
        val size = readUnsignedShort()
        require(size in 1..max)
        return ByteArray(size).also(::readFully).decodeToString(throwOnInvalidSequence = true)
    }
    return FitActivityOrigin(text(36), text(90), readInt(), text(64), readLong(), readLong(),
        readLong().takeUnless { it == -1L }, readLong(), readLong(), readLong().takeUnless { it == -1L },
        readInt().takeUnless { it == -1 }, readInt().takeUnless { it == -1 },
        if (withReason) readInt().takeUnless { it == 0 } else null).also { it.validate() }
}

internal fun FitActivityOrigin.requireFits(start: Long, end: Long, timer: Long, resolution: Long?, lastStop: Long?) {
    require(originalStartAt == start && originalEndAt == end && reportedTimerMs == timer)
    if (originalResolutionMs != null) {
        require(originalResolutionMs == resolution && lastStop != null)
        require(originalEndAt == maxOf(originalStartAt + reportedElapsedMs, lastStop))
    }
}

internal const val FIT_ORIGIN_PROJECTION = "activityId,importKey,fingerprintVersion,fingerprint,originalStartAt,originalEndAt,reportedEndAt,reportedElapsedMs,reportedTimerMs,originalResolutionMs,sport,subSport,summaryReasonCode"

internal fun android.database.Cursor.fitOrigin(): FitActivityOrigin {
    fun optional(index: Int) = if (isNull(index)) null else getLong(index)
    return FitActivityOrigin(getString(0), getString(1), getInt(2), getString(3), getLong(4), getLong(5),
        optional(6), getLong(7), getLong(8), optional(9), optional(10)?.toInt(), optional(11)?.toInt(), optional(12)?.toInt())
}
