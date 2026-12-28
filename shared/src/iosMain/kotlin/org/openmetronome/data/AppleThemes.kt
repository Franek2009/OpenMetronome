@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import kotlin.uuid.Uuid
import org.openmetronome.ui.theme.*
import platform.Foundation.*

private fun document(data: NSData): Map<*, *> =
    NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>

private fun json(value: Map<String, Any>): NSData =
    checkNotNull(NSJSONSerialization.dataWithJSONObject(value, options = 0u, error = null))

private fun Palette.fields() = mapOf("name" to name, "colors" to colors.map {
    "#" + (it and 0xffffff).toString(16).padStart(6, '0').uppercase()
})

private fun palette(fields: Map<*, *>, id: String): Palette {
    val colors = fields["colors"] as List<*>
    require(colors.size == 4)
    return Palette(id, (fields["name"] as String).trim(), colors.map { rgb(it as String) })
}

fun AppleStorage.loadAppearance(): Appearance {
    val data = readAppleFile(path("appearance.json")) ?: return Appearance(automatic = true)
    val root = document(data)
    require(root.keys == setOf("version", "manual", "day", "night", "automatic", "custom") && root["version"] == "1")
    val custom = (root["custom"] as List<*>).map {
        val fields = it as Map<*, *>
        val id = fields["id"] as String
        require(id.startsWith("user-") && fields.size == 3)
        palette(fields, id)
    }
    require(custom.distinctBy { it.id }.size == custom.size)
    val ids = (builtins + custom).mapTo(mutableSetOf()) { it.id }
    require(listOf("manual", "day", "night").all { root[it] in ids })
    return Appearance(root["manual"] as String, root["day"] as String, root["night"] as String,
        (root["automatic"] as String).toBooleanStrict(), custom)
}

fun AppleStorage.saveAppearance(previous: Appearance, value: Appearance) {
    check(loadAppearance() == previous)
    val data = json(mapOf("version" to "1", "manual" to value.manual, "day" to value.day, "night" to value.night,
        "automatic" to value.automatic.toString(), "custom" to value.custom.map { it.fields() + ("id" to it.id) }))
    require(data.length <= 96uL * 1024uL)
    check(data.writeToFile(path("appearance.json"), atomically = true))
}

internal fun decodeAppleTheme(bytes: ByteArray): Palette {
    require(bytes.size in 1..16384)
    require('\u0000' !in bytes.decodeToString(throwOnInvalidSequence = true))
    val root = document(bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) })
    val version = root["version"] as NSNumber
    require(root["format"] == "OpenMetronomeTheme" && version.objCType?.toKString() in listOf("i", "q", "s", "l")
        && version.longLongValue == 1L)
    return palette(root, "user-" + Uuid.random())
}

fun importAppleTheme(url: NSURL): Palette {
    val access = url.startAccessingSecurityScopedResource()
    try {
        val stream = checkNotNull(NSInputStream.inputStreamWithURL(url))
        val buffer = ByteArray(16385)
        var size = 0
        stream.open()
        try {
            buffer.usePinned { bytes ->
                while (size < buffer.size) {
                    val count = stream.read(bytes.addressOf(size).reinterpret(), (buffer.size - size).toULong())
                    check(count >= 0)
                    if (count == 0L) break
                    size += count.toInt()
                }
            }
        } finally { stream.close() }
        return decodeAppleTheme(buffer.copyOf(size))
    } finally { if (access) url.stopAccessingSecurityScopedResource() }
}

/** Only the palette travels. Neither the local identifier nor day/night choices leave the app. */
fun exportAppleTheme(value: Palette): NSURL {
    val data = json(value.fields() + mapOf("format" to "OpenMetronomeTheme", "version" to 1))
    val path = NSTemporaryDirectory() + "/OpenMetronome-" + Uuid.random() + ".json"
    check(data.writeToFile(path, atomically = true))
    return NSURL.fileURLWithPath(path)
}
