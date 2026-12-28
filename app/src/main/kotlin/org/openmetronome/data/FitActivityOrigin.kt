package org.openmetronome.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import org.openmetronome.domain.fit.FitSessionProblem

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
internal fun FitActivityOrigin.forBackup() = BackupFitOrigin(activityId, importKey, fingerprintVersion, fingerprint,
    originalStartAt, originalEndAt, reportedEndAt, reportedElapsedMs, reportedTimerMs, originalResolutionMs,
    sport, subSport, summaryReasonCode)

internal fun BackupFitOrigin.forRoom() = FitActivityOrigin(activityId, importKey, fingerprintVersion, fingerprint,
    originalStartAt, originalEndAt, reportedEndAt, reportedElapsedMs, reportedTimerMs, originalResolutionMs,
    sport, subSport, summaryReasonCode)

internal fun FitActivityOrigin.validate() = forBackup().validate()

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

internal fun FitActivityOrigin.requireFits(start: Long, end: Long, timer: Long, resolution: Long?, lastStop: Long?) =
    forBackup().requireFits(start, end, timer, resolution, lastStop)

internal const val FIT_ORIGIN_PROJECTION = "activityId,importKey,fingerprintVersion,fingerprint,originalStartAt,originalEndAt,reportedEndAt,reportedElapsedMs,reportedTimerMs,originalResolutionMs,sport,subSport,summaryReasonCode"

internal fun android.database.Cursor.fitOrigin(): FitActivityOrigin {
    fun optional(index: Int) = if (isNull(index)) null else getLong(index)
    return FitActivityOrigin(getString(0), getString(1), getInt(2), getString(3), getLong(4), getLong(5),
        optional(6), getLong(7), getLong(8), optional(9), optional(10)?.toInt(), optional(11)?.toInt(), optional(12)?.toInt())
}
