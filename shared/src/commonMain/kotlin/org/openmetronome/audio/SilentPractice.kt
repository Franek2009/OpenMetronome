package org.openmetronome.audio

import org.openmetronome.domain.audio.PcmRenderer
import org.openmetronome.domain.model.MetronomeConfig

/** Simulation only. The renderer owns the musical clock and all samples are discarded. */
class SilentPractice(config: MetronomeConfig, customSamples: Map<String, ShortArray> = emptyMap()) {
    private val scratch = ShortArray(960)
    private var pulse: PlaybackPulse? = null
    private val renderer = PcmRenderer(48_000, config, customSamples = customSamples) { event, silent ->
        pulse = PlaybackPulse(event.frame, event.barIndex, event.beatInBar, silent)
    }

    /** Bound catch-up after a stalled UI frame. Do not replay a long suspension. */
    fun advance(elapsedNanos: Long, requested: MetronomeConfig): AudioEngineState {
        val elapsed = elapsedNanos.coerceIn(0L, 100_000_000L)
        val scaled = elapsed * 48_000 + remainder
        remainder = scaled % 1_000_000_000L
        var frames = (scaled / 1_000_000_000L).toInt()
        while (frames > 0) {
            val count = minOf(frames, scratch.size)
            renderer.render(scratch, count, requested)
            frames -= count
        }
        return AudioEngineState(PlaybackStatus.PLAYING, renderer.activeConfig,
            pulse = pulse, appliedConfig = renderer.appliedConfig)
    }

    private var remainder = 0L
}
