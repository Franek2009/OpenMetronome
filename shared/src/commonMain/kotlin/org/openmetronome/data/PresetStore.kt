package org.openmetronome.data

import kotlin.time.Clock
import kotlin.uuid.Uuid
import org.openmetronome.domain.model.MetronomeConfig

data class StoredPreset(val id: String, val name: String, val config: String, val createdAt: Long, val updatedAt: Long)

internal interface PresetFile {
    fun read(): List<StoredPreset>
    fun replace(rows: List<StoredPreset>)
}

/** The caller serializes access. Publish the new list only after atomic replacement succeeds. */
class PresetStore internal constructor(private val file: PresetFile) {
    fun read(): List<StoredPreset> = file.read().also { rows ->
        val ids = mutableSetOf<String>()
        for (row in rows) {
            require(row.id.isNotBlank() && ids.add(row.id) && PresetRules.validStoredName(row.name))
        }
    }.sortedByDescending { it.updatedAt }

    fun save(name: String, config: MetronomeConfig, existing: StoredPreset?): List<StoredPreset> {
        // The Apple sample library is not available yet. Never save a dangling reference.
        require(config.sound.customSampleId == null)
        val title = PresetRules.nameForWrite(name)
        val now = Clock.System.now().toEpochMilliseconds()
        val row = StoredPreset(existing?.id ?: Uuid.random().toString(), title, ConfigCodec.encode(config),
            existing?.createdAt ?: now, now)
        return commit(existing, row)
    }

    fun rename(existing: StoredPreset, name: String): List<StoredPreset> =
        commit(existing, existing.copy(name = PresetRules.nameForWrite(name),
            updatedAt = Clock.System.now().toEpochMilliseconds()))

    fun delete(existing: StoredPreset): List<StoredPreset> = commit(existing, null)

    private fun commit(existing: StoredPreset?, replacement: StoredPreset?): List<StoredPreset> {
        val rows = read().toMutableList()
        if (existing != null) check(rows.remove(existing)) { "Preset changed since it was opened" }
        if (replacement != null) rows.add(0, replacement)
        rows.sortByDescending { it.updatedAt }
        file.replace(rows)
        return rows
    }
}
