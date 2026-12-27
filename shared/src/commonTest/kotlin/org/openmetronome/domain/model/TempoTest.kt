package org.openmetronome.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TempoTest {
    @Test
    fun acceptsAllSupportedTempos() {
        assertEquals(120, Tempo.DEFAULT_BPM)
        for (bpm in 20..300) assertEquals(bpm, Tempo(bpm).bpm)
    }

    @Test
    fun rejectsOutOfRangeValues() {
        for (bpm in listOf(Int.MIN_VALUE, -1, 0, 19, 301, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { Tempo(bpm) }
        }
    }

    @Test
    fun percentagesRetainExactQuarterBeatsAndDisplay() {
        assertEquals(listOf(100, 75, 50, 25), TempoPercent.entries.map { it.percent })
        val suffixes = listOf("", ".25", ".5", ".75")
        for (base in 20..300) for (factor in TempoPercent.entries) {
            val quarters = base * factor.percent / 25
            assertEquals(quarters * factor.denominator, base * factor.numerator * 4)
            assertEquals((quarters / 4).toString() + suffixes[quarters % 4], factor.display(base))
        }
    }

    @Test
    fun persistedNamesRemainStable() {
        assertEquals(listOf("NEXT_BAR", "NEXT_BEAT"), TempoChange.entries.map { it.name })
        assertEquals(
            listOf("FULL", "THREE_QUARTERS", "HALF", "QUARTER"),
            TempoPercent.entries.map { it.name },
        )
    }
}
