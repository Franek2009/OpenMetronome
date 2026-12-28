@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import org.openmetronome.domain.model.*
import platform.Foundation.*

internal class AppleJournalFile(private val path: String) : ManualJournalFile {
    override fun read(): List<MusicActivity> {
        val data = readAppleFile(path) ?: return emptyList()
        val document = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(document.keys == setOf("version", "manual") && document["version"] == "1")
        return (document["manual"] as List<*>).map { raw ->
            val row = raw as Map<*, *>
            fun field(key: String) = row[key] as String
            fun optional(key: String) = field(key).takeIf { it.isNotEmpty() }
            require(row.size == 10)
            // Preserve stored text verbatim. Trimming belongs to an explicit edit only.
            val interval = MusicActivityInterval(field("startAt").toLong(), field("endAt").toLong())
            val details = MusicActivityDetails(MusicActivityKind.valueOf(field("kind")), MusicActivitySource.MANUAL,
                interval.startAt, interval.endAt, field("zoneId"), interval.endAt - interval.startAt,
                1L, listOf(interval), optional("instrument"), optional("note"))
            MusicActivity(field("id"), details, field("createdAt").toLong(),
                field("updatedAt").toLong(), optional("deletedAt")?.toLong())
        }
    }

    override fun replace(rows: List<MusicActivity>) {
        val document = mapOf("version" to "1", "manual" to rows.map { row ->
            with(row.details) {
                mapOf("id" to row.id, "kind" to kind.name, "startAt" to startAt.toString(),
                    "endAt" to endAt.toString(), "zoneId" to zoneId, "instrument" to instrument.orEmpty(),
                    "note" to note.orEmpty(), "createdAt" to row.createdAt.toString(),
                    "updatedAt" to row.updatedAt.toString(), "deletedAt" to row.deletedAt?.toString().orEmpty())
            }
        })
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(document, options = 0u, error = null))
        check(data.writeToFile(path, atomically = true))
    }
}
