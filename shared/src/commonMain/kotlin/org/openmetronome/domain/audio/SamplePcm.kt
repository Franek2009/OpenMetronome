package org.openmetronome.domain.audio

import kotlin.math.*

/** Shared PCM preparation. No decoder, filesystem, Android types, or playback. */
object SamplePcm {
    /** Exact private-library WAV invariants, shared by loading and backup validation. */
    fun decodeCanonical(bytes: ByteArray): ShortArray {
        require(bytes.size in 46..(44 + MAX_FRAMES * 2))
        val audio = decodeWav(bytes)
        require(audio.rate == RATE && audio.mono.size in 48..MAX_FRAMES)
        val pcm = ShortArray(audio.mono.size) { (audio.mono[it] * 32768).toInt().toShort() }
        require(pcm.first() == 0.toShort() && pcm.last() == 0.toShort())
        require(pcm.any { it != 0.toShort() })
        require(pcm.all { kotlin.math.abs(it.toInt()) <= ClickGenerator.PEAK_SAMPLE })
        require(kotlin.math.abs(pcm.map { it.toDouble() }.average()) < 655)
        require(bytes.contentEquals(encodeCanonical(pcm)))
        return pcm
    }

    const val RATE = SampleResampler.RATE
    const val MAX_BYTES = 10 * 1024 * 1024
    const val MAX_SECONDS = 10
    const val MAX_FRAMES = SampleResampler.MAX_FRAMES
    data class Audio(val rate: Int, val mono: DoubleArray)
    data class Prepared(val pcm: ShortArray, val trimmed: Boolean)

    fun prepare(audio: Audio): Prepared {
        require(audio.rate in 8000..192000 && audio.mono.isNotEmpty()) { "Nieobsługiwane próbkowanie lub pusty plik." }
        require(audio.mono.size <= audio.rate * MAX_SECONDS) { "Sample może mieć najwyżej 10 sekund." }
        require(audio.mono.all { it.isFinite() }) { "Nieprawidłowe wartości PCM." }
        val mean = audio.mono.average()
        val centered = DoubleArray(audio.mono.size) { audio.mono[it] - mean }
        val peak = centered.maxOf { abs(it) }
        require(peak > 1e-7) { "Plik nie zawiera słyszalnego sygnału." }
        val onset = (centered.indexOfFirst { abs(it) >= peak * .01 } - (audio.rate * .00025).toInt()).coerceAtLeast(0)
        val frames = min(centered.size - onset, audio.rate * 40 / 1000)
        require(frames >= audio.rate / 1000) { "Sample jest za krótki (minimum 1 ms)." }
        val segment = centered.copyOfRange(onset, onset + frames)
        val result = SampleResampler.normalize(segment, audio.rate)
        return Prepared(result, onset > 0 || onset + frames < centered.size)
    }

    fun click(canonical: ShortArray, rate: Int, accented: Boolean): ShortArray =
        SampleResampler.click(canonical, rate, accented)

    /** Bounded RIFF/WAVE reader: PCM 8/16/24/32-bit and IEEE float32, mono or stereo. */
    fun decodeWav(bytes: ByteArray): Audio {
        require(bytes.size in 44..MAX_BYTES) { "Nieprawidłowy lub za duży WAV." }
        fun tag(offset: Int) = bytes.decodeToString(offset, offset + 4)
        fun u16(pos: Int) = (bytes[pos].toInt() and 255) or ((bytes[pos + 1].toInt() and 255) shl 8)
        fun i32(pos: Int) = u16(pos) or (u16(pos + 2) shl 16)
        require(tag(0) == "RIFF" && tag(8) == "WAVE") { "Nieobsługiwany format WAV." }
        val end = 8L + (i32(4).toLong() and 0xffffffffL)
        require(end in 44..bytes.size.toLong()) { "Uszkodzony nagłówek WAV." }
        var format = 0; var channels = 0; var rate = 0; var bits = 0; var align = 0
        var dataOffset = -1; var dataLength = 0
        var cursor = 12L
        while (cursor + 8 <= end) {
            val pos = cursor.toInt()
            val length = i32(pos + 4).toLong() and 0xffffffffL
            val next = cursor + 8 + length
            require(next <= end) { "Uszkodzony fragment WAV." }
            when (tag(pos)) {
                "fmt " -> {
                    require(length >= 16)
                    format = u16(pos + 8)
                    channels = u16(pos + 10)
                    rate = i32(pos + 12)
                    align = u16(pos + 20)
                    bits = u16(pos + 22)
                }
                "data" -> { require(dataOffset == -1); dataOffset = pos + 8; dataLength = length.toInt() }
            }
            cursor = next + (length and 1)
        }
        require(format == 1 || format == 3) { "WAV wymaga liniowego PCM lub float32." }
        require(channels in 1..2 && rate in 8000..192000) { "Wymagany dźwięk mono/stereo, 8–192 kHz." }
        require((format == 1 && bits in listOf(8, 16, 24, 32)) || (format == 3 && bits == 32)) { "Nieobsługiwana rozdzielczość WAV." }
        require(align == channels * bits / 8 && dataOffset >= 0 && dataLength % align == 0)
        require(dataLength / align in 1..rate * MAX_SECONDS) { "Sample może mieć najwyżej 10 sekund." }
        var offset = dataOffset
        val frames = dataLength / align
        val mono = DoubleArray(frames) {
            var sum = 0.0
            repeat(channels) {
                val pos = offset
                offset += bits / 8
                sum += when {
                    format == 3 -> Float.fromBits(i32(pos)).toDouble()
                    bits == 8 -> ((bytes[pos].toInt() and 255) - 128) / 128.0
                    bits == 16 -> u16(pos).toShort() / 32768.0
                    bits == 24 -> (u16(pos) or (bytes[pos + 2].toInt() shl 16)) / 8388608.0
                    else -> i32(pos) / 2147483648.0
                }
            }
            sum / channels
        }
        require(mono.all { it.isFinite() }) { "Nieprawidłowe wartości PCM." }
        return Audio(rate, mono)
    }

    fun encodeCanonical(pcm: ShortArray): ByteArray {
        require(pcm.size in 1..MAX_FRAMES)
        val bytes = ByteArray(44 + pcm.size * 2)
        var offset = 0
        fun putShort(value: Int) {
            bytes[offset++] = value.toByte()
            bytes[offset++] = (value ushr 8).toByte()
        }
        fun putInt(value: Int) {
            putShort(value)
            putShort(value ushr 16)
        }
        fun tag(name: String) {
            for (char in name) bytes[offset++] = char.code.toByte()
        }
        tag("RIFF"); putInt(36 + pcm.size * 2); tag("WAVEfmt ")
        putInt(16); putShort(1); putShort(1); putInt(RATE); putInt(RATE * 2); putShort(2); putShort(16)
        tag("data"); putInt(pcm.size * 2)
        pcm.forEach { putShort(it.toInt()) }
        return bytes
    }
}
