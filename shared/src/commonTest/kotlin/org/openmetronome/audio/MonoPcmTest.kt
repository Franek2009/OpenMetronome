package org.openmetronome.audio

import kotlin.test.*
import org.openmetronome.domain.audio.PcmRenderer
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.Tempo

class MonoPcmTest {
    @Test
    fun allSignedSamplesRoundTripExactly() {
        val input = ShortArray(65536) { (it + Short.MIN_VALUE).toShort() }
        val output = FloatArray(input.size)
        input.copyMonoPcmToFloat(input.size, output.size) { i, sample -> output[i] = sample }
        assertEquals(-1f, output.first())
        assertEquals(0f, output[32768])
        assertEquals(32767f / 32768f, output.last())
        assertContentEquals(input, ShortArray(input.size) { (output[it] * 32768f).toInt().toShort() })
    }

    @Test
    fun invalidBoundsFailBeforeWritingAndEmptyBlocksWriteNothing() {
        val pcm = shortArrayOf(1, 2)
        for ((frames, capacity) in listOf(-1 to 2, 3 to 3, 2 to 1)) {
            assertFailsWith<IllegalArgumentException> {
                pcm.copyMonoPcmToFloat(frames, capacity) { _, _ -> fail("Out-of-range write") }
            }
        }
        pcm.copyMonoPcmToFloat(0, 2) { _, _ -> fail("Unexpected write") }
    }

    @Test
    fun unevenBlocksPreserveEveryFrameAcrossBeatsAtBothRates() {
        val config = MetronomeConfig(tempo = Tempo(137))
        for (rate in listOf(44_100, 48_000)) {
            val expected = ShortArray(rate)
            PcmRenderer(rate, config).render(expected, requested = config)
            val actual = ShortArray(rate)
            val renderer = PcmRenderer(rate, config)
            val block = ShortArray(511)
            var cursor = 0
            while (cursor < rate) {
                val count = minOf(block.size, rate - cursor)
                renderer.render(block, count, config)
                block.copyMonoPcmToFloat(count, block.size) { index, sample ->
                    actual[cursor + index] = (sample * 32768f).toInt().toShort()
                }
                cursor += count
            }
            assertContentEquals(expected, actual)
            assertEquals(rate.toLong(), renderer.renderedFrames)
        }
    }
}
