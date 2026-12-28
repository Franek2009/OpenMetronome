@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import kotlin.io.encoding.Base64
import kotlin.uuid.Uuid
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.ClickSound
import platform.Foundation.*

data class SampleLibrarySnapshot(val items: List<CustomSampleItem>, val bank: Map<String, ShortArray>)
data class ImportedSample(val library: SampleLibrarySnapshot, val id: String, val trimmed: Boolean)
class SampleInPreset : IllegalStateException()

/** Serialize library edits with preset and configuration writes. Only the canonical click is kept. */
class AppleSamplesFile internal constructor(private val storage: AppleStorage) {
    private val path get() = storage.path("samples.json")

    private data class Row(val id: String, val name: String, val wav: String, val createdAt: Long = 0L) {
        fun pcm(): ShortArray? = try {
            require(wav.length <= 5200)
            SamplePcm.decodeCanonical(Base64.decode(wav))
        } catch (_: IllegalArgumentException) { null }
    }

    private fun rows(): List<Row> {
        val data = readAppleFile(path) ?: return emptyList()
        val document = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(document.keys == setOf("version", "samples") && document["version"] == "1")
        val samples = document["samples"] as List<*>
        require(samples.size <= 32)
        val ids = mutableSetOf<String>()
        return samples.map {
            val row = it as Map<*, *>
            val id = row["id"] as String
            val name = row["name"] as String
            require((row.size == 3 || (row.size == 4 && "createdAt" in row)) && Uuid.parse(id).toString() == id && ids.add(id))
            require(name.isNotBlank() && name.length <= 80)
            Row(id, name, row["wav"] as String, if ("createdAt" in row) (row["createdAt"] as String).toLong() else 0L)
        }
    }

    private fun snapshot(rows: List<Row>): SampleLibrarySnapshot {
        val bank = mutableMapOf<String, ShortArray>()
        val items = rows.map { row ->
            row.pcm()?.let { bank[row.id] = it }
            CustomSampleItem(row.id, row.name, row.id in bank)
        }
        return SampleLibrarySnapshot(items, bank)
    }

    internal fun backupSamples(): Pair<List<BackupSample>, Map<String, ByteArray>> {
        val rows = rows()
        val samples = rows.map { BackupSample(it.id, it.name, it.createdAt) }
        return samples to rows.associate { it.id to SamplePcm.encodeCanonical(checkNotNull(it.pcm())) }
    }

    internal fun restore(backup: PortableBackup) {
        replace(backup.metadata.samples.map {
            Row(it.id, it.name, Base64.encode(backup.sampleFiles.getValue(it.id)), it.createdAt)
        })
    }

    fun read() = snapshot(rows())
    internal fun available(id: String) = rows().find { it.id == id }?.pcm() != null

    private fun replace(rows: List<Row>): SampleLibrarySnapshot {
        val next = snapshot(rows)
        val document = mapOf("version" to "1", "samples" to rows.map {
            val fields = mapOf("id" to it.id, "name" to it.name, "wav" to it.wav)
            if (it.createdAt == 0L) fields else fields + ("createdAt" to it.createdAt.toString())
        })
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(document, options = 0u, error = null))
        check(data.writeToFile(path, atomically = true))
        return next
    }

    fun importSample(url: NSURL): ImportedSample {
        val rows = rows()
        require(rows.size < 32)
        val result = SamplePcm.prepare(decodeAppleSample(url))
        val bytes = SamplePcm.encodeCanonical(result.pcm)
        SamplePcm.decodeCanonical(bytes)
        val name = url.lastPathComponent.orEmpty().substringBeforeLast('.').trim().take(80).ifBlank { "Mój sample" }
        val id = Uuid.random().toString()
        return ImportedSample(replace(rows + Row(id, name, Base64.encode(bytes))), id, result.trimmed)
    }

    fun rename(id: String, name: String): SampleLibrarySnapshot {
        val rows = rows()
        require(rows.any { it.id == id } && name.trim().length in 1..80)
        return replace(rows.map { if (it.id == id) it.copy(name = name.trim()) else it })
    }

    fun delete(id: String): SampleLibrarySnapshot {
        val rows = rows()
        require(rows.any { it.id == id })
        if (storage.presets().read().any { ConfigCodec.decode(it.config).sound.customSampleId == id }) {
            throw SampleInPreset()
        }
        // A failed second write may leave an extra sample, never a dangling selection.
        val current = storage.loadConfiguration()
        if (current.sound.customSampleId == id) {
            storage.saveConfiguration(current.copy(sound = current.sound.copy(
                customSampleId = null, clickSound = ClickSound.IMPULSE_FULL)))
        }
        return replace(rows.filterNot { it.id == id })
    }
}
