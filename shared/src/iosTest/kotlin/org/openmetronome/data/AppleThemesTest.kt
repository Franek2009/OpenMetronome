package org.openmetronome.data

import kotlin.test.*
import kotlin.uuid.Uuid
import kotlinx.cinterop.ExperimentalForeignApi
import org.openmetronome.ui.theme.*
import platform.Foundation.*

@OptIn(ExperimentalForeignApi::class)
class AppleThemesTest {
    private val android = """{"name":"Żółć 🎵","colors":["#777777","#000000","#80ff80","#FFFFFF"],"format":"OpenMetronomeTheme","version":1}"""

    @Test
    fun androidJsonAndReopeningKeepColorsAndChoices() {
        val storage = AppleStorage(Uuid.random().toString())
        val path = storage.path("appearance.json")
        val item = decodeAppleTheme(android.encodeToByteArray())
        val settings = Appearance(day = item.id, automatic = true, custom = listOf(item))
        val url = exportAppleTheme(item)
        try {
            val imported = importAppleTheme(url)
            assertNotEquals(item.id, imported.id)
            assertEquals(item, imported.copy(id = item.id))
            assertEquals("Żółć 🎵", item.name)
            val original = storage.loadAppearance()
            storage.saveAppearance(original, settings)
            assertEquals(settings, storage.loadAppearance())
            assertEquals(item, storage.loadAppearance().current(false))
            assertEquals(DEFAULT_THEME, storage.loadAppearance().current(true).id)
            assertFails { storage.saveAppearance(original, original) }
            assertTrue(NSData().writeToFile(path, atomically = true))
            assertFails { storage.saveAppearance(settings, original) }
            assertEquals(0uL, readAppleFile(path)?.length)
        } finally {
            NSFileManager.defaultManager.removeItemAtURL(url, error = null)
            NSFileManager.defaultManager.removeItemAtPath(path, error = null)
        }
    }

    @Test
    fun invalidThemesAreRejected() {
        for (text in listOf(android + "bad", android.replace(":1}", ":true}"), android.replace(":1}", ":2}"),
            android.replace("#777777", "#123"), android.replace("OpenMetronomeTheme", "Other"),
            android.replace(",\"#FFFFFF\"", ""), android + " ".repeat(16384))) {
            assertFails { decodeAppleTheme(text.encodeToByteArray()) }
        }
        assertFails { decodeAppleTheme(byteArrayOf(-1)) }
    }
}
