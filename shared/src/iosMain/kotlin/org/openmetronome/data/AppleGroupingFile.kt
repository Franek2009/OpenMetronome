@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import platform.Foundation.*

internal class AppleGroupingFile(private val storage: AppleStorage) {
    private val path get() = storage.path("grouping.json")

    fun read(): JournalGrouping {
        val data = readAppleFile(path) ?: return JournalGrouping()
        val doc = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(doc.keys == setOf("version", "gap", "corrections") && doc["version"] == "1")
        val corrections = (doc["corrections"] as List<*>).map { raw ->
            val row = raw as Map<*, *>
            fun field(key: String) = row[key] as String
            require(row.size == 6)
            GroupingCorrection(field("id"), field("sequence").toLong(), GroupingCorrectionKind.valueOf(field("kind")),
                field("playback"), field("other").ifEmpty { null }, field("deleted").ifEmpty { null }?.toLong())
        }
        return JournalGrouping(PracticeGroupingGap.valueOf(doc["gap"] as String), corrections)
    }

    fun replace(expected: JournalGrouping, next: JournalGrouping) {
        check(read() == expected)
        val doc = mapOf("version" to "1", "gap" to next.gap.name, "corrections" to next.corrections.map {
            mapOf("id" to it.id, "sequence" to it.sequenceNumber.toString(), "kind" to it.kind.name,
                "playback" to it.playbackId, "other" to it.otherPlaybackId.orEmpty(),
                "deleted" to it.deletedAt?.toString().orEmpty())
        })
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(doc, options = 0u, error = null))
        check(data.writeToFile(path, atomically = true))
    }
}
