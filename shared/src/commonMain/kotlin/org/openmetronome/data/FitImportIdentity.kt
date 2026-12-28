package org.openmetronome.data

import org.openmetronome.domain.fit.withFitHash
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionSummary
import org.openmetronome.domain.model.MusicActivityInterval

data class FitImportIdentity(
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
            // The v1 identity uses the exact big-endian layout of Android DataOutputStream.
            val prefix = "OpenMetronome/FIT/fingerprint/v1\u0000".encodeToByteArray()
            val bytes = ByteArray(prefix.size + 53 + (if (summary.reportedEndAt != null) 8 else 0) + intervals.size * 16)
            prefix.copyInto(bytes)
            var cursor = prefix.size
            fun number(value: Long, width: Int = 8) {
                for (i in width - 1 downTo 0) bytes[cursor++] = (value ushr (8 * i)).toByte()
            }
            number(summary.startAt)
            number(summary.endAt)
            number(summary.reportedElapsedMs)
            number(summary.reportedTimerMs)
            bytes[cursor++] = if (summary.reportedEndAt == null) 0 else 1
            summary.reportedEndAt?.let { number(it) }
            number((summary.sport ?: -1).toLong(), 4)
            number((summary.subSport ?: -1).toLong(), 4)
            number(resolution ?: 0)
            number(intervals.size.toLong(), 4)
            for (interval in intervals) {
                number(interval.startAt)
                number(interval.endAt)
            }
            check(cursor == bytes.size)
            val fingerprint = withFitHash { it.update(bytes, bytes.size); it.digest().toHexString() }
            return FitImportIdentity(fileSha256, session.ordinal, fingerprint, summary, resolution)
        }

        private fun withinOneSecond(first: Long, second: Long): Boolean {
            val smaller = minOf(first, second)
            return maxOf(first, second) <= smaller.coerceAtMost(Long.MAX_VALUE - 1_000) + 1_000
        }
    }
}
