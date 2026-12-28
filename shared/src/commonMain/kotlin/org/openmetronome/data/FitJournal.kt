package org.openmetronome.data

import kotlin.time.Clock
import kotlin.uuid.Uuid
import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.*

internal data class FitRecord(val activity: MusicActivity, val origin: FitImportIdentity, val reason: FitSessionProblem?) {
    init {
        val details = activity.details
        require(details.source == MusicActivitySource.FIT)
        require(details.startAt == origin.summary.startAt && details.endAt == origin.summary.endAt &&
            details.timerDurationMs == origin.summary.reportedTimerMs)
        require(origin.ordinal >= 0 && origin.fingerprint.matches(HEX) && origin.fileSha256.matches(HEX))
        require((reason == null) == (origin.intervalResolutionMs != null))
        if (reason == null) require(details.intervals.isNotEmpty())
    }

    fun match() = StoredFitMatch(activity.id, origin.key, activity.deletedAt, activity.updatedAt)

    companion object { private val HEX = Regex("[0-9a-f]{64}") }
}

internal interface FitFile {
    fun read(): List<FitRecord>
    fun replace(rows: List<FitRecord>)
}

/** A single writer serializes edits and commits. Never retain the source file or its URL. */
class FitJournal internal constructor(private val file: FitFile) {
    private fun all() = file.read().also { rows ->
        require(rows.distinctBy { it.activity.id }.size == rows.size)
        require(rows.distinctBy { it.origin.key }.size == rows.size)
    }

    private fun visible(rows: List<FitRecord>) = rows.map { it.activity }.filter { it.deletedAt == null }
    fun read() = visible(all())
    fun origin(id: String): Pair<Long, FitSessionProblem?> = all().single { it.activity.id == id }.let {
        it.origin.summary.reportedElapsedMs to it.reason
    }
    fun matches(ids: List<String>): List<MusicActivity> {
        val wanted = ids.toSet()
        return all().map { it.activity }.filter { it.id in wanted }
    }

    private fun preview(rows: List<FitRecord>, candidates: List<FitImportCandidate>): List<FitImportPreview> {
        val index = rows.associateBy { it.origin.key }
        return FitImportRules.preview(candidates, { index[it]?.match() }) { identity ->
            rows.filter { it.origin.possiblyMatches(identity) }.map { it.match() }.sortedBy { it.importKey }
        }
    }

    fun preview(candidates: List<FitImportCandidate>) = preview(all(), candidates)

    fun commit(candidates: List<FitImportCandidate>, selections: List<FitImportSelection>): List<MusicActivity> {
        require(selections.isNotEmpty())
        val rows = all().toMutableList()
        val accepted = FitImportRules.validate(preview(rows, candidates), selections)
        val now = Clock.System.now().toEpochMilliseconds()
        for ((choice, match) in accepted) {
            val existing = match.exact
            if (existing != null) {
                val index = rows.indexOfFirst { it.activity.id == existing.activityId }
                val record = rows[index]
                rows[index] = record.copy(activity = record.activity.copy(deletedAt = null,
                    updatedAt = maxOf(now, record.activity.updatedAt)))
            } else {
                val (digest, session) = candidates[choice.index]
                val origin = FitImportIdentity.from(digest, session)
                val details = with(choice.description) {
                    MusicActivityDetails(kind, MusicActivitySource.FIT, origin.summary.startAt, origin.summary.endAt,
                        zoneId, origin.summary.reportedTimerMs, origin.intervalResolutionMs,
                        (session as? FitSession.Complete)?.intervals.orEmpty(), instrument, note)
                }
                rows.add(FitRecord(MusicActivity(Uuid.random().toString(), details, now, now), origin, match.problem))
            }
        }
        file.replace(rows)
        return visible(rows)
    }

    /** Null deletes. Changes to time are limited to filling a summary's missing intervals once. */
    fun update(previous: MusicActivity, details: MusicActivityDetails?): List<MusicActivity> {
        val rows = all().toMutableList()
        val index = rows.indexOfFirst { it.activity == previous }
        check(index >= 0 && previous.deletedAt == null)
        val now = maxOf(previous.updatedAt, Clock.System.now().toEpochMilliseconds())
        val changed = if (details == null) previous.copy(updatedAt = now, deletedAt = now)
        else {
            val old = previous.details
            val edited = old.copy(kind = details.kind, instrument = details.instrument, note = details.note)
            require(details == edited || (old.intervals.isEmpty() && details.intervals.isNotEmpty() &&
                details == old.copy(intervals = details.intervals, intervalResolutionMs = 1_000)))
            previous.copy(details = details, updatedAt = now)
        }
        rows[index] = rows[index].copy(activity = changed)
        file.replace(rows)
        return visible(rows)
    }
}

fun fitIntervals(startAt: Long, text: String): List<MusicActivityInterval> {
    fun timestamp(part: String): Long {
        val seconds = part.trim().toLong()
        require(seconds in 0..Long.MAX_VALUE / 1000)
        return addExact(startAt, seconds * 1000)
    }
    return text.lineSequence().filter { it.isNotBlank() }.take(MusicActivityDetails.MAX_INTERVALS + 1).map { line ->
        val values = line.split("-")
        require(values.size == 2)
        MusicActivityInterval(timestamp(values[0]), timestamp(values[1]))
    }.toList().also { require(it.size in 1..MusicActivityDetails.MAX_INTERVALS) }
}
