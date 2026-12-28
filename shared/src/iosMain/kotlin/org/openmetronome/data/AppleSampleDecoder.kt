@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.audio.SamplePcm
import platform.AVFAudio.*
import platform.Foundation.*

internal fun decodeAppleSample(url: NSURL): SamplePcm.Audio {
    val bytes = readAppleDocument(url, SamplePcm.MAX_BYTES)
    require(bytes.size >= 4)
    val suffix = when {
        bytes.decodeToString(0, 4) == "RIFF" -> return SamplePcm.decodeWav(bytes)
        bytes.decodeToString(0, 4) == "OggS" -> ".ogg"
        bytes.decodeToString(0, 3) == "ID3" ||
            (bytes[0] == (-1).toByte() && bytes[1].toInt() and 0xe0 == 0xe0) -> ".mp3"
        else -> throw IllegalArgumentException()
    }

    // Decode the bounded snapshot. Never reopen a mutable provider URL or play the source.
    val path = NSTemporaryDirectory() + "/" + Uuid.random() + suffix
    try {
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        check(data.writeToFile(path, atomically = true))
        val file = AVAudioFile(forReading = NSURL.fileURLWithPath(path), error = null)
        if (suffix == ".mp3") require(file.fileFormat.streamDescription?.pointed?.mFormatID == 0x2e6d7033u)
        return decodeFrames(file)
    } finally { NSFileManager.defaultManager.removeItemAtPath(path, error = null) }
}

internal fun readAppleDocument(url: NSURL, limit: Int): ByteArray {
    val access = url.startAccessingSecurityScopedResource()
    try {
        val stream = checkNotNull(NSInputStream.inputStreamWithURL(url))
        val buffer = ByteArray(limit + 1)
        var size = 0
        stream.open()
        try {
            buffer.usePinned { bytes ->
                while (size < buffer.size) {
                    val count = stream.read(bytes.addressOf(size).reinterpret(), (buffer.size - size).toULong())
                    check(count >= 0)
                    if (count == 0L) break
                    size += count.toInt()
                }
            }
        } finally { stream.close() }
        require(size <= limit)
        return buffer.copyOf(size)
    } finally { if (access) url.stopAccessingSecurityScopedResource() }
}

private fun decodeFrames(file: AVAudioFile): SamplePcm.Audio {
    val format = file.processingFormat
    val rate = format.sampleRate.toInt()
    val channels = format.channelCount.toInt()
    require(rate in 8000..192000 && channels in 1..2 && !format.interleaved)
    val limit = rate * SamplePcm.MAX_SECONDS
    require(file.length in 1..limit.toLong())
    val mono = DoubleArray(limit)
    val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = 4096u)
    var size = 0
    while (true) {
        buffer.frameLength = 0u
        check(file.readIntoBuffer(buffer, error = null))
        val count = buffer.frameLength.toInt()
        if (count == 0) break
        require(count <= limit - size)
        val left = checkNotNull(buffer.floatChannelData?.get(0))
        val right = if (channels == 2) checkNotNull(buffer.floatChannelData?.get(1)) else null
        repeat(count) { index ->
            val value = left[index].toDouble()
            mono[size++] = if (right == null) value else (value + right[index]) / 2
        }
    }
    return SamplePcm.Audio(rate, mono.copyOf(size))
}
