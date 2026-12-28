@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import platform.Foundation.*

internal class ApplePresetFile(private val path: String) : PresetFile {
    override fun read(): List<StoredPreset> {
        val data = readAppleFile(path) ?: return emptyList()
        val document = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(document.keys == setOf("version", "presets") && document["version"] == "1")
        return (document["presets"] as List<*>).map {
            val row = it as Map<*, *>
            require(row.size == 5)
            StoredPreset(row["id"] as String, row["name"] as String, row["config"] as String,
                (row["createdAt"] as String).toLong(), (row["updatedAt"] as String).toLong())
        }
    }

    override fun replace(rows: List<StoredPreset>) {
        val document = mapOf("version" to "1", "presets" to rows.map {
            mapOf("id" to it.id, "name" to it.name, "config" to it.config,
                "createdAt" to it.createdAt.toString(), "updatedAt" to it.updatedAt.toString())
        })
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(document, options = 0u, error = null))
        check(data.writeToFile(path, atomically = true))
    }
}
