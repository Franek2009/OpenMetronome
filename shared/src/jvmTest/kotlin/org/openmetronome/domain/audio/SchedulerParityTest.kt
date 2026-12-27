package org.openmetronome.domain.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import org.openmetronome.domain.model.*

class SchedulerParityTest {
    @Test
    fun compareWith140AcrossTempoChangesMetersAndEverySubdivision() {
        for (rate in listOf(44100, 48000)) {
            val initial = MetronomeConfig(tempo = Tempo(137), countInBars = 2,
                tempoPercent = TempoPercent.THREE_QUARTERS)
            val reference = ReferenceBeatScheduler140(rate, initial)
            val shared = BeatScheduler(rate, initial)
            assertEquals(reference.countInFrames, shared.countInFrames)
            val offsets = Subdivision.entries.flatMap { it.offsets }.distinct()
            for (factor in TempoPercent.entries) for (bpm in 20..300) {
                val config = MetronomeConfig(
                    tempo = Tempo(bpm), tempoPercent = factor,
                    timeSignature = TimeSignature.entries[bpm % TimeSignature.entries.size],
                    tempoChange = if (bpm % 2 == 0) TempoChange.NEXT_BEAT else TempoChange.NEXT_BAR,
                )
                reference.updateConfig(config)
                shared.updateConfig(config)
                repeat(9) {
                    assertEquals(reference.nextBeat(), shared.nextBeat())
                    assertEquals(reference.nextFrame, shared.nextFrame)
                    assertEquals(reference.activeConfig, shared.activeConfig)
                    assertEquals(reference.appliedConfig, shared.appliedConfig)
                    for ((n, d) in offsets) {
                        assertEquals(reference.subdivisionFrame(n, d), shared.subdivisionFrame(n, d))
                    }
                }
            }
        }
    }

    @Test
    fun largeRatesAndArbitrarySubdivisionDenominatorsAvoidOverflow() {
        val config = MetronomeConfig(tempo = Tempo(20), tempoPercent = TempoPercent.QUARTER)
        val reference = ReferenceBeatScheduler140(Int.MAX_VALUE, config)
        val shared = BeatScheduler(Int.MAX_VALUE, config)
        repeat(30) {
            assertEquals(reference.nextBeat(), shared.nextBeat())
            for (n in listOf(1, 715827882, Int.MAX_VALUE - 1)) {
                assertEquals(reference.subdivisionFrame(n, Int.MAX_VALUE), shared.subdivisionFrame(n, Int.MAX_VALUE))
            }
        }
    }
}
