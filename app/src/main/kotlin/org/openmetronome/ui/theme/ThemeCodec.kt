package org.openmetronome.ui.theme

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.UUID

internal object ThemeCodec {
    fun newId() = "user-" + UUID.randomUUID()
    private fun palette(value: Palette) = JSONObject().apply {
        put("name", value.name)
        put("colors", JSONArray(value.colors.map { "#%06X".format(it and 0xffffff) }))
    }
    private fun read(item: JSONObject, id: String): Palette {
        val array = item.getJSONArray("colors")
        require(array.length() == 4)
        return Palette(id, (item.get("name") as String).trim(), List(4) { rgb(array.get(it) as String) })
    }

    fun export(value: Palette) = palette(value).put("format", "OpenMetronomeTheme").put("version", 1).toString(2)
    fun import(text: String): Palette {
        val reader = JSONTokener(text)
        val root = reader.nextValue() as JSONObject
        require(reader.nextClean().code == 0 && root.get("format") == "OpenMetronomeTheme" && root.get("version") == 1)
        return read(root, newId())
    }

    fun encode(settings: Appearance) = JSONObject().apply {
        put("manual", settings.manual)
        put("day", settings.day)
        put("night", settings.night)
        put("automatic", settings.automatic)
        put("custom", JSONArray(settings.custom.map { palette(it).put("id", it.id) }))
    }.toString()

    fun decode(text: String): Appearance {
        val root = JSONObject(text)
        val array = root.getJSONArray("custom")
        val custom = List(array.length()) {
            val item = array.getJSONObject(it)
            val id = item.getString("id")
            require(id.startsWith("user-"))
            read(item, id)
        }
        require(custom.distinctBy { it.id }.size == custom.size)
        return Appearance(root.getString("manual"), root.getString("day"), root.getString("night"),
            root.getBoolean("automatic"), custom)
    }
}
