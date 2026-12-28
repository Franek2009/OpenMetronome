@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.*
import platform.Foundation.*

internal class AppleFitFile(private val path: String) : FitFile {
    override fun read(): List<FitRecord> {
        val data = readAppleFile(path) ?: return emptyList()
        val document = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(document.keys == setOf("version", "activities") && document["version"] == "1")
        return (document["activities"] as List<*>).map { raw ->
            val row = raw as Map<*, *>
            fun field(key: String) = row[key] as String
            fun optional(key: String) = field(key).takeIf { it.isNotEmpty() }
            require(row.size == 22)
            val summary = FitSessionSummary(field("start").toLong(), field("end").toLong(), field("elapsed").toLong(),
                field("timer").toLong(), optional("reportedEnd")?.toLong(), optional("sport")?.toInt(),
                optional("subSport")?.toInt())
            val origin = FitImportIdentity(field("sha256"), field("ordinal").toInt(), field("fingerprint"),
                summary, optional("originalResolution")?.toLong())
            val intervals = (row["intervals"] as List<*>).map { element ->
                val pair = element as List<*>
                require(pair.size == 2)
                MusicActivityInterval((pair[0] as String).toLong(), (pair[1] as String).toLong())
            }
            val details = MusicActivityDetails(MusicActivityKind.valueOf(field("kind")), MusicActivitySource.FIT,
                summary.startAt, summary.endAt, field("zone"), summary.reportedTimerMs,
                optional("resolution")?.toLong(), intervals, optional("instrument"), optional("note"))
            val activity = MusicActivity(field("id"), details, field("created").toLong(), field("updated").toLong(),
                optional("deleted")?.toLong())
            FitRecord(activity, origin, optional("reason")?.let(FitSessionProblem::valueOf))
        }
    }

    override fun replace(rows: List<FitRecord>) {
        val document = mapOf("version" to "1", "activities" to rows.map { (activity, origin, reason) ->
            val summary = origin.summary
            with(activity.details) {
                mapOf("id" to activity.id, "kind" to kind.name, "zone" to zoneId, "start" to startAt.toString(),
                    "end" to endAt.toString(), "timer" to timerDurationMs.toString(),
                    "elapsed" to summary.reportedElapsedMs.toString(), "reportedEnd" to summary.reportedEndAt?.toString().orEmpty(),
                    "sport" to summary.sport?.toString().orEmpty(), "subSport" to summary.subSport?.toString().orEmpty(),
                    "instrument" to instrument.orEmpty(), "note" to note.orEmpty(), "resolution" to intervalResolutionMs?.toString().orEmpty(),
                    "intervals" to intervals.map { listOf(it.startAt.toString(), it.endAt.toString()) },
                    "created" to activity.createdAt.toString(), "updated" to activity.updatedAt.toString(),
                    "deleted" to activity.deletedAt?.toString().orEmpty(), "sha256" to origin.fileSha256,
                    "ordinal" to origin.ordinal.toString(), "fingerprint" to origin.fingerprint,
                    "originalResolution" to origin.intervalResolutionMs?.toString().orEmpty(), "reason" to reason?.name.orEmpty())
            }
        })
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(document, options = 0u, error = null))
        check(data.writeToFile(path, atomically = true))
    }
}
