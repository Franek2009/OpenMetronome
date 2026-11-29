package org.openmetronome.data

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionSummary
import org.openmetronome.domain.model.MusicActivityInterval

internal data class FitImportIdentity(
    val fileSha256: String,
    val ordinal: Int,
    val fingerprint: String,
    val summary: FitSessionSummary,
    val intervalResolutionMs: Long?,
) {
    val key: String get() = "fit-sha256:v1:$fileSha256:$ordinal"

    fun possiblyMatches(other: FitImportIdentity): Boolean =
        fingerprint == other.fingerprint ||
            (withinOneSecond(summary.startAt, other.summary.startAt) &&
                withinOneSecond(summary.reportedElapsedMs, other.summary.reportedElapsedMs) &&
                withinOneSecond(summary.reportedTimerMs, other.summary.reportedTimerMs))

    companion object {
        private val sha256 = Regex("[0-9a-f]{64}")

        fun from(fileSha256: String, session: FitSession): FitImportIdentity {
            require(sha256.matches(fileSha256) && session.ordinal >= 0)
            val summary: FitSessionSummary
            val intervals: List<MusicActivityInterval>
            val resolution: Long?
            when (session) {
                is FitSession.Complete -> {
                    summary = session.summary
                    intervals = session.intervals
                    resolution = session.intervalResolutionMs
                }
                is FitSession.SummaryOnly -> {
                    summary = session.summary
                    intervals = emptyList()
                    resolution = null
                }
                is FitSession.Invalid -> error("Invalid FIT session")
            }
            val bytes = ByteArrayOutputStream()
            DataOutputStream(bytes).use { out ->
                out.write("OpenMetronome/FIT/fingerprint/v1\u0000".toByteArray(Charsets.US_ASCII))
                out.writeLong(summary.startAt)
                out.writeLong(summary.endAt)
                out.writeLong(summary.reportedElapsedMs)
                out.writeLong(summary.reportedTimerMs)
                out.writeBoolean(summary.reportedEndAt != null)
                summary.reportedEndAt?.let(out::writeLong)
                out.writeInt(summary.sport ?: -1)
                out.writeInt(summary.subSport ?: -1)
                out.writeLong(resolution ?: 0)
                out.writeInt(intervals.size)
                for (interval in intervals) {
                    out.writeLong(interval.startAt)
                    out.writeLong(interval.endAt)
                }
            }
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes.toByteArray())
            return FitImportIdentity(fileSha256, session.ordinal,
                digest.joinToString("") { "%02x".format(it.toInt() and 255) }, summary, resolution)
        }

        private fun withinOneSecond(first: Long, second: Long): Boolean {
            val smaller = minOf(first, second)
            return maxOf(first, second) <= smaller.coerceAtMost(Long.MAX_VALUE - 1_000) + 1_000
        }
    }
}
