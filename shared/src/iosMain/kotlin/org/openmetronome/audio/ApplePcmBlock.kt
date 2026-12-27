package org.openmetronome.audio

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer

/** One reusable slot for a producer. Fill only while the block is not queued for playback. */
@OptIn(ExperimentalForeignApi::class)
internal class ApplePcmBlock(sampleRate: Int, capacity: Int) {
    init {
        require(sampleRate in 8_000..192_000)
        require(capacity in 1..sampleRate)
    }

    private val format = AVAudioFormat(standardFormatWithSampleRate = sampleRate.toDouble(), channels = 1u)
    val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = capacity.toUInt()).apply {
        frameLength = 0u
    }

    fun fill(pcm: ShortArray, frames: Int = pcm.size) {
        buffer.frameLength = 0u
        val channel = checkNotNull(buffer.floatChannelData?.get(0))
        pcm.copyMonoPcmToFloat(frames, buffer.frameCapacity.toInt()) { index, sample ->
            channel[index] = sample
        }
        buffer.frameLength = frames.toUInt()
    }
}
