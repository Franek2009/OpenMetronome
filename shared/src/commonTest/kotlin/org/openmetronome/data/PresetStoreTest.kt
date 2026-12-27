package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.model.*

class PresetStoreTest {
    private class MemoryFile : PresetFile {
        var rows = emptyList<StoredPreset>()
        var failWrite = false
        override fun read() = rows
        override fun replace(rows: List<StoredPreset>) {
            check(!failWrite)
            this.rows = rows.toList()
        }
    }

    private val file = MemoryFile()
    private fun reopen() = PresetStore(file)
    private val config = MetronomeConfig(tempo = Tempo(93), countInBars = 1)

    @Test
    fun reopenRenameReplaceAndDeletePreserveIdentityAndOtherRows() {
        val first = reopen().save("  Próba 🎵  ", config, null).single()
        assertEquals("Próba 🎵", first.name)
        assertEquals(config, ConfigCodec.decode(reopen().read().single().config))
        val second = reopen().save(first.name, config, null).first()
        assertNotEquals(first.id, second.id)
        val renamed = reopen().rename(first, "Bis").first()
        assertEquals(first.config, renamed.config)
        val next = config.copy(tempo = Tempo(210))
        val replaced = reopen().save(renamed.name, next, renamed).first()
        assertEquals(first.id, replaced.id)
        assertEquals(first.createdAt, replaced.createdAt)
        assertEquals(next, ConfigCodec.decode(replaced.config))
        reopen().delete(replaced)
        assertEquals(listOf(second), reopen().read())
    }

    @Test
    fun rejectedEditsAndFailedWritesLeaveTheLastGoodSnapshotIntact() {
        val first = reopen().save("Test", config, null).single()
        val current = reopen().rename(first, "Test 2").single()
        assertFails { reopen().delete(first) }
        assertFails { reopen().rename(current, "  ") }
        assertFails { reopen().save("Sampl", config.copy(sound = SoundConfig(
            customSampleId = "00000000-0000-0000-0000-000000000001")), current) }
        file.failWrite = true
        assertFails { reopen().delete(current) }
        assertFails { reopen().save("Nowy", config, null) }
        assertEquals(listOf(current), reopen().read())
    }

    @Test
    fun unknownConfigSurvivesOtherEditsAndDuplicateIdsBlockOverwrite() {
        val unknown = StoredPreset("1", "Test", "version=999", 1, 2)
        file.rows = listOf(unknown)
        assertEquals(unknown, reopen().save("Próba", config, null).last())
        file.rows = listOf(unknown, unknown)
        assertFails { reopen().save("Próba", config, null) }
        assertEquals(listOf(unknown, unknown), file.rows)
    }
}
