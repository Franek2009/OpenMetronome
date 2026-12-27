@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import platform.Foundation.*

fun applePresetStore(): PresetStore {
    val directory = checkNotNull(NSFileManager.defaultManager.URLForDirectory(NSApplicationSupportDirectory,
        NSUserDomainMask, appropriateForURL = null, create = true, error = null))
    return PresetStore(ApplePresetFile(checkNotNull(directory.path) + "/presets.json"))
}

internal class ApplePresetFile(private val path: String) : PresetFile {
    override fun read(): List<StoredPreset> = memScoped {
        val error = alloc<ObjCObjectVar<NSError?>>()
        val data = NSData.dataWithContentsOfFile(path, options = 0u, error = error.ptr)
        if (data == null) {
            val cause = checkNotNull(error.value)
            check(cause.domain == NSCocoaErrorDomain && cause.code == NSFileReadNoSuchFileError)
            return@memScoped emptyList()
        }
        val document = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(document.keys == setOf("version", "presets") && document["version"] == "1")
        (document["presets"] as List<*>).map {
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
