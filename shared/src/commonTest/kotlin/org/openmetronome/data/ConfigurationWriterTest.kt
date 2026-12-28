package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.model.*

class ConfigurationWriterTest {
    private val initial = MetronomeConfig()
    private var disk = ConfigCodec.encode(initial)
    private var failed = false
    private val writes = mutableListOf<Int>()
    private val callbacks = ArrayDeque<(Boolean) -> Unit>()
    private val writer = ConfigurationWriter(initial, { value, done ->
        assertTrue(callbacks.isEmpty(), "Overlapping writes")
        writes += value.tempo.bpm
        callbacks.addLast { ok ->
            if (ok) disk = ConfigCodec.encode(value)
            done(ok)
        }
    }, { failed = it })

    @Test
    fun slowWriteKeepsTheLastCompleteConfiguration() {
        writer.submit(initial)
        writer.submit(initial.copy(tempo = Tempo(122)))
        for (bpm in 123..145) writer.submit(initial.copy(tempo = Tempo(bpm)))
        val last = initial.withTimeSignature(TimeSignature.SEVEN_EIGHT).copy(tempo = Tempo(146),
            countInBars = 2, ramp = TempoRamp(enabled = true), silence = SilenceConfig(30),
            rhythm = RhythmConfig(Subdivision.TRIPLETS), tempoPercent = TempoPercent.HALF)
        writer.submit(last)
        callbacks.removeFirst()(true)
        callbacks.removeFirst()(true)
        assertEquals(listOf(122, 146), writes)
        assertEquals(last, ConfigCodec.decode(disk))
        assertFalse(failed)
    }

    @Test
    fun undoDuringSavePersistsTheOriginalValueAgain() {
        writer.submit(initial.copy(tempo = Tempo(180)))
        writer.submit(initial)
        callbacks.removeFirst()(true)
        callbacks.removeFirst()(true)
        assertEquals(initial, ConfigCodec.decode(disk))
        assertEquals(listOf(180, 120), writes)
    }

    @Test
    fun failedWriteCanBeRetriedWithoutLosingPreviousSettings() {
        val edited = initial.copy(countInBars = 2)
        writer.submit(edited)
        callbacks.removeFirst()(false)
        assertTrue(failed)
        assertTrue(callbacks.isEmpty())
        assertEquals(initial, ConfigCodec.decode(disk))
        writer.submit(edited)
        callbacks.removeFirst()(true)
        assertEquals(edited, ConfigCodec.decode(disk))
        assertFalse(failed)
    }
}
