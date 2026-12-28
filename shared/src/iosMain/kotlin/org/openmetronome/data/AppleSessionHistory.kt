@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import kotlinx.cinterop.autoreleasepool
import org.openmetronome.audio.PlaybackCheckpoint
import org.openmetronome.domain.model.MetronomeConfig
import platform.Foundation.*
import platform.darwin.*

/** Loads and incremental updates arrive on main in the same order as the file operations. */
class AppleSessionHistory(
    private val storage: AppleStorage,
    private val loaded: (List<PlaybackSummary>?, Boolean, Boolean) -> Unit,
    private val groupingLoaded: (JournalGrouping?) -> Unit,
) {
    private val queue = dispatch_queue_create("org.openmetronome.history", null)
    private val files = AppleSessionFiles(storage)
    private val history = PlaybackHistory(files::write)
    private val grouping = AppleGroupingFile(storage)
    private var sessions: List<PlaybackSummary>? = null

    fun load() = dispatch_async(queue) {
        sessions = try {
            // An unfinished checkpoint with no live writer survived a previous process.
            files.read().map {
                if (!it.finished && it.id != history.activeId) it.copy(finished = true, interrupted = true) else it
            }
        } catch (_: Exception) { null }
        publish(read = true)
        val rules = try { grouping.read() } catch (_: Exception) { null }
        dispatch_async(dispatch_get_main_queue()) { groupingLoaded(rules) }
    }

    /** Run after all preceding checkpoints. Never export a partial or still changing history. */
    fun exportCsv(done: (AppleExportFile?) -> Unit) = export(done, files::exportCsv)

    fun exportBackup(expected: MetronomeConfig, done: (AppleExportFile?) -> Unit) = export(done) { rows ->
        storage.exportBackup(expected, rows)
    }

    fun restore(plan: AppleRestorePlan, done: (AppleStorage?) -> Unit) = dispatch_async(queue) {
        val result = try {
            check(!history.failed && history.activeId == null && sessions != null)
            storage.restoreBackup(plan)
        } catch (_: Exception) { null }
        dispatch_async(dispatch_get_main_queue()) { done(result) }
    }

    private fun export(done: (AppleExportFile?) -> Unit, prepare: (List<PlaybackSummary>) -> AppleExportFile) =
        dispatch_async(queue) {
            val export = try {
                check(!history.failed && history.activeId == null)
                prepare(checkNotNull(sessions))
            } catch (_: Exception) { null }
            dispatch_async(dispatch_get_main_queue()) { done(export) }
        }

    fun saveGrouping(expected: JournalGrouping, next: JournalGrouping, rows: List<PlaybackSummary>,
        done: (Boolean) -> Unit) = dispatch_async(queue) {
        val ok = try {
            check(!history.failed && rows == sessions)
            grouping.replace(expected, next)
            true
        } catch (_: Exception) { false }
        dispatch_async(dispatch_get_main_queue()) {
            if (ok) groupingLoaded(next)
            done(ok)
        }
    }

    internal fun record(point: PlaybackCheckpoint) = dispatch_async(queue) { notifySaved(history.accept(point)) }
    fun retry() = dispatch_async(queue) { notifySaved(history.retry()) }

    private fun notifySaved(rows: List<PlaybackSummary>) {
        val current = sessions ?: return publish()
        val ids = rows.mapTo(mutableSetOf()) { it.id }
        sessions = (rows + current.filterNot { it.id in ids }).sortedByDescending { it.startedAt }
        publish()
    }

    private fun publish(read: Boolean = false) {
        val snapshot = sessions
        val failed = history.failed
        dispatch_async(dispatch_get_main_queue()) { loaded(snapshot, failed, read) }
    }
}

/** Each checkpoint atomically replaces just its own session, even after a failed write. */
internal class AppleSessionFiles(private val storage: AppleStorage) {
    private fun directory(): String {
        val path = storage.path("sessions")
        check(NSFileManager.defaultManager.createDirectoryAtPath(path, withIntermediateDirectories = true,
            attributes = null, error = null))
        return path
    }

    fun write(row: RecordedPlayback) = store(row, null)

    fun restore(session: BackupSession) {
        val summary = PlaybackSummary(session.id, session.startedAt, session.durationMs, session.zoneId,
            session.finished, session.interrupted)
        val timeline = session.timeline?.let { SessionTimelineCodec.decode(it, session.durationMs) }
        store(RecordedPlayback(summary, timeline ?: SessionTimeline(false, emptyList())), session)
    }

    private fun store(row: RecordedPlayback, imported: BackupSession?) {
        val session = row.summary
        row.timeline.validateOffsets(session.durationMs)
        val document = mapOf("version" to "1", "id" to session.id, "startedAt" to session.startedAt.toString(),
            "durationMs" to session.durationMs.toString(), "zoneId" to session.zoneId,
            "finished" to session.finished.toString(), "interrupted" to session.interrupted.toString(),
            "complete" to row.timeline.complete.toString(), "changes" to row.timeline.changes.map {
                mapOf("offsetMs" to it.offsetMs.toString(), "config" to it.config)
            }) + if (imported == null) emptyMap() else mapOf("initial" to imported.config,
                "missingTimeline" to (imported.timeline == null).toString())
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(document, options = 0u, error = null))
        check(data.writeToFile(directory() + "/" + session.id + ".json", atomically = true))
    }

    private fun document(path: String, name: String): Map<*, *> {
        val data = checkNotNull(readAppleFile("$path/$name"))
        val doc = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(doc["version"] == "1" && doc["id"] as String + ".json" == name)
        return doc
    }

    fun read(): List<PlaybackSummary> {
        val path = directory()
        val names = checkNotNull(NSFileManager.defaultManager.contentsOfDirectoryAtPath(path, error = null))
        return names.filterIsInstance<String>().filter { it.endsWith(".json") }.map { name ->
            summary(document(path, name))
        }.sortedByDescending { it.startedAt }
    }

    private fun summary(doc: Map<*, *>): PlaybackSummary {
        fun field(key: String) = doc[key] as String
        return PlaybackSummary(field("id"), field("startedAt").toLong(), field("durationMs").toLong(),
            field("zoneId"), field("finished").toBooleanStrict(), field("interrupted").toBooleanStrict())
    }

    private fun timeline(doc: Map<*, *>): SessionTimeline {
        val changes = (doc["changes"] as List<*>).map { raw ->
            val change = raw as Map<*, *>
            SessionConfiguration((change["offsetMs"] as String).toLong(), change["config"] as String)
        }
        return SessionTimeline((doc["complete"] as String).toBooleanStrict(), changes)
    }

    @OptIn(kotlinx.cinterop.BetaInteropApi::class)
    fun backupSessions(rows: List<PlaybackSummary>): List<BackupSession> {
        require(rows.size <= BackupMetadataCodec.MAX_ITEMS)
        val path = directory()
        val names = checkNotNull(NSFileManager.defaultManager.contentsOfDirectoryAtPath(path, error = null))
        val expected = rows.mapTo(mutableSetOf()) { it.id + ".json" }
        check(expected.size == rows.size && names.filterIsInstance<String>().filter { it.endsWith(".json") }.toSet() == expected)
        var remaining = BackupMetadataCodec.MAX_ARCHIVE_BYTES
        return rows.map { row ->
            autoreleasepool {
                val doc = document(path, row.id + ".json")
                val stored = summary(doc)
                // A checkpoint recovered on restart is marked interrupted only in memory.
                check(row == stored || (!stored.finished && row == stored.copy(finished = true, interrupted = true)))
                val timeline = timeline(doc)
                val session = if ("initial" !in doc) row.forBackup(timeline) else {
                    timeline.validateOffsets(row.durationMs)
                    val missing = (doc["missingTimeline"] as String).toBooleanStrict()
                    if (missing) check(!timeline.complete && timeline.changes.isEmpty())
                    BackupSession(row.id, row.startedAt, addExact(row.startedAt, row.durationMs), row.durationMs,
                        row.finished, row.interrupted, row.zoneId, doc["initial"] as String,
                        if (missing) null else SessionTimelineCodec.encode(timeline))
                }
                remaining -= session.config.length + session.timeline.orEmpty().length
                require(remaining >= 0)
                session
            }
        }
    }

    @OptIn(kotlinx.cinterop.BetaInteropApi::class)
    fun writeCsv(rows: List<PlaybackSummary>, write: (String) -> Unit) {
        val path = directory()
        write(SessionCsvFormat.header)
        for (row in rows.sortedWith(compareBy({ it.startedAt }, { it.id }))) autoreleasepool {
            val doc = document(path, row.id + ".json")
            check(doc["durationMs"] == row.durationMs.toString() && doc["startedAt"] == row.startedAt.toString()
                && doc["zoneId"] == row.zoneId)
            val first = (doc["changes"] as? List<*>)?.firstOrNull() as? Map<*, *>
            val initial = doc["initial"] as? String ?: first?.takeIf { it["offsetMs"] == "0" }?.get("config") as? String
            write(SessionCsvFormat.row(row.id, row.startedAt, addExact(row.startedAt, row.durationMs),
                row.zoneId, row.durationMs, row.finished, row.interrupted, initial) {
                if (doc["missingTimeline"] == "true") null else timeline(doc).also { value ->
                    value.validateOffsets(row.durationMs)
                    value.changes.forEach { ConfigCodec.decode(it.config) }
                }
            })
        }
    }

    fun analyze(rows: List<PlaybackSummary>, preferences: StatisticsPreferences): PracticeAnalysis {
        val path = directory()
        val accumulator = PracticeAnalysisAccumulator()
        val threshold = preferences.minimumSessionSeconds * 1000L
        var total = 0L
        for (row in rows) {
            if (row.durationMs < threshold) continue
            total = addExact(total, row.durationMs)
            val doc = document(path, row.id + ".json")
            if (doc["durationMs"] != row.durationMs.toString() || doc["complete"] != "true") continue
            // Invalid or incomplete timelines count as unknown time, just as on Android.
            try {
                accumulator.add(row.durationMs, timeline(doc))
            } catch (_: Exception) { continue }
        }
        return accumulator.result(total, rows.isNotEmpty())
    }
}
