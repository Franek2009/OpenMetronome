package org.openmetronome.domain.audio

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.openmetronome.domain.model.*

class SharedBeatSchedulerTest {
    @Test
    fun changesAtEveryPulseKeepTripletsAndDottedNotesOnTheExactFrame() {
        val changes = listOf(
            137 to TempoPercent.THREE_QUARTERS, 299 to TempoPercent.FULL,
            20 to TempoPercent.QUARTER, 233 to TempoPercent.HALF,
            300 to TempoPercent.THREE_QUARTERS, 137 to TempoPercent.FULL,
        )
        // Exact rational positions for start, 1/3, 3/4 and end. No per-pulse rounding.
        val expected = mapOf(
            44100 to listOf(
                listOf(0L, 8583L, 19313L, 25751L), listOf(25751L, 28701L, 32388L, 34601L),
                listOf(34601L, 211001L, 431501L, 563801L), listOf(563801L, 571372L, 580835L, 586513L),
                listOf(586513L, 590433L, 595333L, 598273L), listOf(598273L, 604711L, 612759L, 617587L),
            ),
            48000 to listOf(
                listOf(0L, 9343L, 21021L, 28029L), listOf(28029L, 31239L, 35253L, 37661L),
                listOf(37661L, 229661L, 469661L, 613661L), listOf(613661L, 621901L, 632202L, 638382L),
                listOf(638382L, 642649L, 647982L, 651182L), listOf(651182L, 658189L, 666948L, 672204L),
            ),
        )
        for ((rate, positions) in expected) {
            val scheduler = BeatScheduler(rate, MetronomeConfig())
            changes.forEachIndexed { index, (bpm, factor) ->
                scheduler.updateConfig(MetronomeConfig(
                    tempo = Tempo(bpm), tempoPercent = factor, tempoChange = TempoChange.NEXT_BEAT,
                ))
                assertEquals(positions[index], listOf(
                    scheduler.nextBeat().frame, scheduler.subdivisionFrame(1, 3),
                    scheduler.subdivisionFrame(3, 4), scheduler.nextFrame,
                ))
            }
        }
    }

    @Test
    fun wholeDaysAtFractionalIntervalsRemainExact() {
        for (rate in listOf(44100, 48000)) {
            val scheduler = BeatScheduler(rate, MetronomeConfig(tempo = Tempo(137)))
            repeat(137 * 60 * 24) { scheduler.nextBeat() }
            assertEquals(86400L * rate, scheduler.nextFrame)
        }
    }

    @Test
    fun everySupportedTempoClosesItsFractionalCycle() {
        for (bpm in Tempo.MIN_BPM..Tempo.MAX_BPM) for (percent in TempoPercent.entries) {
            val scheduler = BeatScheduler(44100, MetronomeConfig(tempo = Tempo(bpm), tempoPercent = percent))
            repeat(bpm * percent.numerator) { scheduler.nextBeat() }
            assertEquals(44100L * 60 * percent.denominator, scheduler.nextFrame)
        }
    }

    @Test
    fun invalidOffsetsAreRejected() {
        val scheduler = BeatScheduler(48000, MetronomeConfig())
        scheduler.nextBeat()
        for ((n, d) in listOf(-1 to 4, 4 to 4, 0 to 0)) {
            assertFailsWith<IllegalArgumentException> { scheduler.subdivisionFrame(n, d) }
        }
    }
}
