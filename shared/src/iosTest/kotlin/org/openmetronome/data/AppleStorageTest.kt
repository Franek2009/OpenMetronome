package org.openmetronome.data

import kotlin.test.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.model.*
import platform.Foundation.*
import kotlinx.cinterop.ExperimentalForeignApi

@OptIn(ExperimentalForeignApi::class)
class AppleStorageTest {
    @Test
    fun configurationReopensInItsOwnNamespaceAndSurvivesPresetDeletion() {
        val id = Uuid.random().toString()
        val store = AppleStorage(id)
        val other = AppleStorage(Uuid.random().toString())
        val config = MetronomeConfig(tempo = Tempo(143), countInBars = 2, ramp = TempoRamp(enabled = true))
        try {
            assertEquals(MetronomeConfig(), store.loadConfiguration())
            store.saveConfiguration(config)
            val preset = store.presets().save("Próba", config, null).single()
            assertTrue(other.presets().read().isEmpty())
            assertEquals(MetronomeConfig(), other.loadConfiguration())
            store.presets().delete(preset)
            assertEquals(config, AppleStorage(id).loadConfiguration())
            assertTrue(NSData().writeToFile(store.path("configuration.json"), atomically = true))
            assertFails { AppleStorage(id).loadConfiguration() }
            assertEquals(0uL, readAppleFile(store.path("configuration.json"))?.length)
        } finally {
            for (file in listOf("configuration.json", "presets.json")) {
                NSFileManager.defaultManager.removeItemAtPath(store.path(file), error = null)
            }
        }
    }
}
