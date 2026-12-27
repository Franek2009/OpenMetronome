package org.openmetronome.audio

/** Convert only the rendered prefix, writing directly into the destination channel. */
internal inline fun ShortArray.copyMonoPcmToFloat(frames: Int, capacity: Int, write: (Int, Float) -> Unit) {
    require(frames in 0..size && frames <= capacity)
    // Signed 16-bit PCM has one more negative value. Division by 2^15 is exact in Float.
    for (index in 0 until frames) write(index, this[index] / 32768f)
}
