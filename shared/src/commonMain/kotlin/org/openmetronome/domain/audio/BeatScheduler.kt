package org.openmetronome.domain.audio

import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.ClickAccent
import org.openmetronome.domain.model.TempoChange

data class BeatEvent(
    val frame: Long,
    val barIndex: Long,
    val beatInBar: Int,
    val accented: Boolean,
)

/** Single-producer timeline. All positions are exact until rounded DOWN to an audio frame. */
class BeatScheduler(
    val sampleRate: Int, initialConfig: MetronomeConfig,
    private val configAtBar: (Long, Long, MetronomeConfig) -> MetronomeConfig = { _, _, config -> config },
) {
    var activeConfig: MetronomeConfig = initialConfig
        private set
    private var requestedConfig = initialConfig
    private val timeline = FrameTimeline()
    var appliedConfig = initialConfig
        private set
    private val countIn = CountInPlan(initialConfig, sampleRate)
    val countInFrames: Long get() = countIn.frames
    private var bar = countIn.firstBar
    private var beat = 0
    val nextFrame: Long get() = timeline.frame

    fun updateConfig(config: MetronomeConfig) { requestedConfig = config }

    fun nextBeat(): BeatEvent {
        if (beat == 0) {
            appliedConfig = if (bar < 0) countIn.config else requestedConfig
            activeConfig = if (bar < 0) countIn.config else configAtBar(nextFrame, bar, requestedConfig)
        } else if (bar >= 0 && requestedConfig.tempoChange == TempoChange.NEXT_BEAT) {
            // The next emitted pulse keeps its existing frame. Only its following
            // interval changes; rendered/queued samples are never rewritten.
            appliedConfig = appliedConfig.copy(tempo = requestedConfig.tempo,
                tempoPercent = requestedConfig.tempoPercent, tempoChange = requestedConfig.tempoChange,
                ramp = if (!requestedConfig.ramp.enabled) requestedConfig.ramp else appliedConfig.ramp)
            activeConfig = activeConfig.copy(tempo = if (!requestedConfig.ramp.enabled) requestedConfig.tempo else activeConfig.tempo,
                tempoPercent = requestedConfig.tempoPercent, tempoChange = requestedConfig.tempoChange,
                ramp = appliedConfig.ramp)
        }
        val event = BeatEvent(nextFrame, bar, beat, activeConfig.beatAccentAt(beat) == ClickAccent.ACCENT)
        val factor = activeConfig.tempoPercent
        timeline.advance(sampleRate.toLong() * 60 * factor.denominator, activeConfig.tempo.bpm * factor.numerator)
        beat++
        if (beat == activeConfig.timeSignature.pulsesPerBar) {
            beat = 0
            bar++
        }
        return event
    }

    /** Exact location inside the last emitted pulse, retaining its unrounded phase. */
    fun subdivisionFrame(numerator: Int, denominator: Int): Long =
        timeline.subdivisionFrame(numerator, denominator)
}
