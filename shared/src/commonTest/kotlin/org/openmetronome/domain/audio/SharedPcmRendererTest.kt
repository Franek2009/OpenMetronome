package org.openmetronome.domain.audio

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.openmetronome.domain.model.*

class SharedPcmRendererTest {
    @Test
    fun countInIsAudibleBeforeMutedPracticeAndExcludesPracticeHistory() {
        val config = MetronomeConfig(
            tempo = Tempo(300), countInBars = 1, timeSignature = TimeSignature.TWO_FOUR,
            silence = SilenceConfig(100), sound = SoundConfig(clickSound = ClickSound.SAMPLE_NATURAL),
        )
        val pulses = mutableListOf<Pair<Long, Boolean>>()
        val history = mutableListOf<Long>()
        val renderer = PcmRenderer(48000, config, Random(5),
            onConfiguration = { frame, _ -> history.add(frame) },
            onPulse = { beat, silent -> pulses.add(beat.frame to silent) })
        val pcm = ShortArray(28800)
        renderer.render(pcm, requested = config)
        assertEquals(19200L, renderer.countInFrames)
        assertEquals(listOf(0L to false, 9600L to false, 19200L to true), pulses)
        assertEquals(listOf(19200L), history)
        val accent = ClickGenerator.generate(48000, true, ClickSound.SAMPLE_NATURAL)
        assertContentEquals(accent, pcm.copyOfRange(0, accent.size))
        assertTrue(accent.any { it.toInt() != 0 })
        assertTrue((19200 until pcm.size).all { pcm[it].toInt() == 0 })
    }

    @Test
    fun blockSizeDoesNotAffectRandomSilenceTrainingOrSubdivisions() {
        val config = MetronomeConfig(
            tempo = Tempo(271), timeSignature = TimeSignature.THREE_FOUR,
            ramp = TempoRamp(true, 271, 291, 5, 1), rhythm = RhythmConfig(Subdivision.TRIPLETS),
            silence = SilenceConfig(30, true, 1, 1), sound = SoundConfig(65, ClickSound.SAMPLE_LOW),
        )
        fun render(block: Int): ShortArray {
            val renderer = PcmRenderer(44100, config, Random(123))
            val output = ShortArray(88200)
            val buffer = ShortArray(block)
            for (offset in output.indices step block) {
                val count = minOf(block, output.size - offset)
                renderer.render(buffer, count, config)
                buffer.copyInto(output, offset, 0, count)
            }
            assertEquals(output.size.toLong(), renderer.renderedFrames)
            assertTrue(output.any { it.toInt() != 0 })
            return output
        }
        assertContentEquals(render(127), render(4096))
    }

    @Test
    fun resamplingRejectsInvalidRatesAndSegmentsBeyondFortyMilliseconds() {
        assertFailsWith<IllegalArgumentException> { SampleResampler.normalize(doubleArrayOf(1.0), 0) }
        assertFailsWith<IllegalArgumentException> { SampleResampler.normalize(DoubleArray(1765), 44100) }
        assertFailsWith<IllegalArgumentException> { SampleResampler.normalize(DoubleArray(0), 48000) }
    }

    @Test
    fun customClickUsesPreparedSamplesAndMissingIdsFail() {
        val id = "01234567-89ab-cdef-0123-456789abcdef"
        val config = MetronomeConfig(accentFirstBeat = false, sound = SoundConfig(customSampleId = id))
        assertFailsWith<MissingSampleException> { PcmRenderer(48000, config) }
        val click = ShortArray(240) { if (it in 10..110) 8000 else 0 }
        val pcm = ShortArray(click.size)
        val renderer = PcmRenderer(48000, config, customSamples = mapOf(id to click))
        renderer.render(pcm, requested = config)
        assertContentEquals(click, pcm)
    }
}
