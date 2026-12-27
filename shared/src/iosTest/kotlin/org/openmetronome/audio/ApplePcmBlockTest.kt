package org.openmetronome.audio

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlin.test.*

@OptIn(ExperimentalForeignApi::class)
class ApplePcmBlockTest {
    @Test
    fun reusableMonoBufferExposesOnlyTheValidPrefixWithoutOpeningAnAudioSession() {
        for (rate in listOf(44_100, 48_000)) {
            val block = ApplePcmBlock(rate, 4)
            val buffer = block.buffer
            assertEquals(rate.toDouble(), buffer.format.sampleRate)
            assertEquals(1u, buffer.format.channelCount)
            assertEquals(0u, buffer.frameLength)
            block.fill(shortArrayOf(Short.MIN_VALUE, 0, Short.MAX_VALUE, 1))
            assertEquals(4u, buffer.frameLength)
            val samples = assertNotNull(buffer.floatChannelData?.get(0))
            assertEquals(-1f, samples[0])
            assertEquals(0f, samples[1])
            assertEquals(32767f / 32768f, samples[2])
            block.fill(shortArrayOf(16384, 100), 1)
            assertSame(buffer, block.buffer)
            assertEquals(1u, buffer.frameLength)
            assertEquals(0.5f, assertNotNull(buffer.floatChannelData?.get(0))[0])
            assertFailsWith<IllegalArgumentException> { block.fill(ShortArray(5)) }
            assertEquals(0u, buffer.frameLength)
        }
    }
}
