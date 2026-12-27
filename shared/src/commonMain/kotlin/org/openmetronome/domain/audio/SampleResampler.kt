package org.openmetronome.domain.audio

import kotlin.math.*

/** PCM preparation before playback. File containers are handled by the importer. */
object SampleResampler {
    const val RATE = 48000
    const val MAX_FRAMES = RATE * 40 / 1000

    fun normalize(segment: DoubleArray, sourceRate: Int): ShortArray {
        require(sourceRate in 8000..192000 && segment.size in 1..(sourceRate * 40 / 1000))
        return finish(resample(segment, sourceRate.toDouble(), RATE), RATE)
    }

    fun click(canonical: ShortArray, rate: Int, accented: Boolean): ShortArray {
        require(canonical.isNotEmpty() && canonical.size <= MAX_FRAMES && rate in 8000..192000)
        if (!accented && rate == RATE) return canonical.copyOf()
        val input = DoubleArray(canonical.size) { canonical[it].toDouble() }
        return finish(resample(input, RATE * if (accented) 1.22 else 1.0, rate), rate)
    }

    /** Windowed-sinc low-pass interpolation, with reduced cutoff when downsampling/pitching up. */
    private fun resample(input: DoubleArray, sourceRate: Double, targetRate: Int): DoubleArray {
        val ratio = sourceRate / targetRate
        val count = max(1, (input.size / ratio).roundToInt())
        val cutoff = min(1.0, 1.0 / ratio) * .9
        val radius = ceil(24 / cutoff).toInt()
        return DoubleArray(count) { i ->
            val position = i * ratio
            val center = floor(position).toInt()
            var sum = 0.0
            var weights = 0.0
            for (j in max(0, center - radius)..min(input.lastIndex, center + radius)) {
                val distance = position - j
                val x = PI * cutoff * distance
                val sinc = if (abs(x) < 1e-12) 1.0 else sin(x) / x
                val window = .5 + .5 * cos(PI * distance / (radius + 1))
                val weight = cutoff * sinc * window
                sum += input[j] * weight
                weights += weight
            }
            if (abs(weights) > 1e-12) sum / weights else 0.0
        }
    }

    private fun finish(input: DoubleArray, rate: Int): ShortArray {
        val edges = DoubleArray(input.size) { i ->
            min(1.0, i / (rate * .00025)) * min(1.0, (input.lastIndex - i) / (rate * .0015))
        }
        val wave = DoubleArray(input.size) { input[it] * edges[it] }
        require(edges.sum() > 0) { "Sample jest za krótki." }
        val dc = wave.sum() / edges.sum()
        for (i in wave.indices) wave[i] -= dc * edges[i]
        val peak = wave.maxOf { abs(it) }
        require(peak.isFinite() && peak > 1e-9) { "Plik nie zawiera słyszalnego sygnału." }
        return ShortArray(wave.size) { (wave[it] / peak * ClickGenerator.PEAK_SAMPLE).roundToInt().toShort() }
    }
}
