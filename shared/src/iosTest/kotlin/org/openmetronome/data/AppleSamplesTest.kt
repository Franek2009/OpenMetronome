@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import kotlin.test.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.*
import platform.Foundation.*

class AppleSamplesTest {
    @Test fun brokenClickDoesNotHideHealthyClicksOrChangeSavedSelection() {
        val store = AppleStorage(Uuid.random().toString())
        val path = store.path("samples.json")
        val missing = Uuid.random().toString()
        val good = Uuid.random().toString()
        val pcm = ShortArray(96).apply { this[1] = -258; this[2] = 258 }
        val wav = kotlin.io.encoding.Base64.encode(SamplePcm.encodeCanonical(pcm))
        fun write(payload: String) {
            val doc = mapOf("version" to "1", "samples" to listOf(
                mapOf("id" to missing, "name" to "A", "wav" to payload),
                mapOf("id" to good, "name" to "B", "wav" to wav)))
            val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(doc, options = 0u, error = null))
            assertTrue(data.writeToFile(path, atomically = true))
        }
        try {
            write(wav)
            val config = MetronomeConfig(sound = SoundConfig(customSampleId = missing))
            store.saveConfiguration(config)
            write("AAAA")
            val snapshot = store.samples().read()
            assertEquals(listOf(false, true), snapshot.items.map { it.available })
            assertEquals(setOf(good), snapshot.bank.keys)
            assertContentEquals(pcm, snapshot.bank.getValue(good))
            assertEquals(config, store.loadConfiguration())
            assertFails { store.presets().save("Brak", config, null) }
            assertTrue(NSData().writeToFile(path, atomically = true))
            assertFails { store.samples().rename(good, "C") }
            assertEquals(0uL, readAppleFile(path)?.length)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
            NSFileManager.defaultManager.removeItemAtPath(store.path("configuration.json"), error = null)
        }
    }

    @Test fun sampleSurvivesReopenProtectsPresetsAndNeverChangesSource() {
        val namespace = Uuid.random().toString()
        val store = AppleStorage(namespace)
        val library = store.samples()
        val path = store.path("pulse.wav")
        val url = NSURL.fileURLWithPath(path)
        val wav = SamplePcm.encodeCanonical(ShortArray(480) { (it % 20 * 100).toShort() })
        try {
            val data = wav.usePinned { NSData.create(bytes = it.addressOf(0), length = wav.size.toULong()) }
            assertTrue(data.writeToFile(path, atomically = true))
            val first = library.importSample(url)
            val second = library.importSample(url)
            assertNotEquals(first.id, second.id)
            assertEquals(2, second.library.items.size)
            assertFails { library.rename(first.id, " ") }
            library.rename(first.id, " Klik ")
            val loaded = AppleStorage(namespace).samples().read()
            assertEquals("Klik", loaded.items.first().name)
            assertContentEquals(SamplePcm.prepare(SamplePcm.decodeWav(wav)).pcm, loaded.bank.getValue(first.id))
            val config = MetronomeConfig(tempo = Tempo(151), sound = SoundConfig(67, customSampleId = first.id))
            store.saveConfiguration(config)
            val preset = store.presets().save("Próba", config, null).single()
            assertFailsWith<SampleInPreset> { library.delete(first.id) }
            assertEquals(config, AppleStorage(namespace).loadConfiguration())
            store.presets().delete(preset)
            assertEquals(second.id, library.delete(first.id).items.single().id)
            assertEquals(config.copy(sound = SoundConfig(67)), store.loadConfiguration())
            assertFails { store.saveConfiguration(config) }
            assertFails { store.presets().save("Brak", config, null) }
            assertTrue(data.isEqualToData(checkNotNull(readAppleFile(path))))
            assertTrue(NSData().writeToFile(path, atomically = true))
            assertFails { library.importSample(url) }
            assertEquals(second.id, library.read().items.single().id)
        } finally {
            for (file in listOf("pulse.wav", "configuration.json", "presets.json", "samples.json")) {
                NSFileManager.defaultManager.removeItemAtPath(store.path(file), error = null)
            }
        }
    }
}
