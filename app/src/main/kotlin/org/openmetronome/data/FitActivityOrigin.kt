package org.openmetronome.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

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
)

internal const val FIT_SECTION = 0x46495431
private val fitKey = Regex("fit-sha256:v1:[0-9a-f]{64}:(0|[1-9][0-9]{0,9})")
private val fingerprintHex = Regex("[0-9a-f]{64}")

internal fun FitActivityOrigin.validate() {
    require(java.util.UUID.fromString(activityId).toString() == activityId)
    require(fitKey.matches(importKey) && importKey.substringAfterLast(':').toIntOrNull() != null)
    require(fingerprintVersion == 1 && fingerprintHex.matches(fingerprint))
    require(originalStartAt >= 0 && originalEndAt > originalStartAt)
    require(reportedTimerMs in 1..reportedElapsedMs && reportedTimerMs <= originalEndAt - originalStartAt)
    require(reportedEndAt == null || reportedEndAt >= 0)
    require(originalResolutionMs == null || originalResolutionMs == 1_000L)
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
}

internal fun java.io.DataInputStream.readFitOrigin(): FitActivityOrigin {
    fun text(max: Int): String {
        val size = readUnsignedShort()
        require(size in 1..max)
        return ByteArray(size).also(::readFully).decodeToString(throwOnInvalidSequence = true)
    }
    return FitActivityOrigin(text(36), text(90), readInt(), text(64), readLong(), readLong(),
        readLong().takeUnless { it == -1L }, readLong(), readLong(), readLong().takeUnless { it == -1L },
        readInt().takeUnless { it == -1 }, readInt().takeUnless { it == -1 }).also { it.validate() }
}

internal fun FitActivityOrigin.requireFits(start: Long, end: Long, timer: Long, resolution: Long?) {
    require(originalStartAt == start && originalEndAt == end && reportedTimerMs == timer)
    require(originalResolutionMs == null || originalResolutionMs == resolution)
}

internal const val FIT_ORIGIN_PROJECTION = "activityId,importKey,fingerprintVersion,fingerprint,originalStartAt,originalEndAt,reportedEndAt,reportedElapsedMs,reportedTimerMs,originalResolutionMs,sport,subSport"

internal fun android.database.Cursor.fitOrigin(): FitActivityOrigin {
    fun optional(index: Int) = if (isNull(index)) null else getLong(index)
    return FitActivityOrigin(getString(0), getString(1), getInt(2), getString(3), getLong(4), getLong(5),
        optional(6), getLong(7), getLong(8), optional(9), optional(10)?.toInt(), optional(11)?.toInt())
}
