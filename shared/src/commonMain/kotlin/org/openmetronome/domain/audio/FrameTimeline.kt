package org.openmetronome.domain.audio

import org.openmetronome.domain.model.Tempo

/**
 * A whole frame and an exact fraction in mixed radix. The product of the radices
 * is lcm(1..MAX_BPM) * 3, the same denominator used in 1.4.0. It covers every
 * supported BPM, including the extra factor of three at 75% tempo.
 *
 * Only the two endpoints of the current pulse are needed. Reuse their storage
 * and keep the clock off the per-sample path.
 */
internal class FrameTimeline {
    var frame = 0L
        private set
    private var startFrame = 0L
    private var start = IntArray(radices.size)
    private var end = IntArray(radices.size)

    fun advance(numerator: Long, denominator: Int) {
        startFrame = frame
        val scratch = start
        start = end
        end = scratch

        // Expand the interval by long division, most significant digit first.
        var remainder = (numerator % denominator).toInt()
        for (i in radices.indices) {
            val scaled = remainder * radices[i]
            end[i] = scaled / denominator
            remainder = scaled % denominator
        }
        check(remainder == 0) { "Unsupported tempo denominator" }

        // Add the previous phase, carrying toward the whole frame.
        var carry = 0
        for (i in radices.lastIndex downTo 0) {
            val sum = start[i] + end[i] + carry
            carry = if (sum >= radices[i]) 1 else 0
            end[i] = sum - carry * radices[i]
        }
        val step = numerator / denominator + carry
        check(step <= Long.MAX_VALUE - frame) { "Audio timeline exceeded Long range" }
        frame += step
    }

    /** Floor of ((d - n) * start + n * end) / d, including both fractional phases. */
    fun subdivisionFrame(n: Int, d: Int): Long {
        require(d > 0 && n in 0 until d)
        if (n == 0) return startFrame
        var carry = 0L
        for (i in radices.lastIndex downTo 0) {
            carry = (carry + (d - n).toLong() * start[i] + n.toLong() * end[i]) / radices[i]
        }
        // Split before multiplying so even Int.MAX_VALUE rates and divisors fit.
        val delta = frame - startFrame
        return startFrame + (delta / d) * n + ((delta % d) * n + carry) / d
    }

    companion object {
        // Each prime contributes its largest power within the tempo range.
        private val radices = buildList {
            for (p in 2..Tempo.MAX_BPM) {
                if ((2 until p).any { p % it == 0 }) continue
                var power = p
                while (power <= Tempo.MAX_BPM / p) power *= p
                add(power)
            }
            add(3)
        }.toIntArray()
    }
}
