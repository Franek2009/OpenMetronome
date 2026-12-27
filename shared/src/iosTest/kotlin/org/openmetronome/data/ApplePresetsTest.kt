package org.openmetronome.data

import kotlin.test.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.model.*
import platform.Foundation.*
import kotlinx.cinterop.ExperimentalForeignApi

@OptIn(ExperimentalForeignApi::class)
class ApplePresetsTest {
    @Test
    fun isolatedFileSurvivesReopeningAndRejectsUnreadableData() {
        val path = NSTemporaryDirectory() + "/test-presets-" + Uuid.random() + ".json"
        fun open() = PresetStore(ApplePresetFile(path))
        try {
            assertTrue(open().read().isEmpty())
            val config = MetronomeConfig(tempo = Tempo(137))
            val saved = open().save("Próba 🎵", config, null).single()
            assertEquals(saved, open().read().single())
            assertEquals(config, ConfigCodec.decode(saved.config))
            val renamed = open().rename(saved, "Bis").single()
            assertEquals(renamed, open().read().single())
            open().delete(renamed)
            assertTrue(open().read().isEmpty())
            val invalid = NSData()
            assertTrue(invalid.writeToFile(path, atomically = true))
            assertFails { open().save("Nowy", config, null) }
            assertEquals(0uL, NSData.dataWithContentsOfFile(path)?.length)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }
}
