package org.openmetronome.domain.audio

import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.RhythmConfig
import org.openmetronome.domain.model.SilenceConfig
import org.openmetronome.domain.model.Tempo

/** Frozen at session start. Training begins on bar zero, after the last count-in pulse. */
class CountInPlan(initial: MetronomeConfig, sampleRate: Int) {
    init { require(sampleRate > 0) }

    val firstBar = -initial.countInBars.toLong()
    val config = initial.copy(
        tempo = if (initial.ramp.enabled) Tempo(initial.ramp.startBpm) else initial.tempo,
        silence = SilenceConfig(),
        progression = initial.progression.copy(enabled = false),
        ramp = initial.ramp.copy(enabled = false),
        rhythm = RhythmConfig(),
        accentFirstBeat = true,
        beatAccents = emptyList(),
        countInBars = 0,
    )

    // Round down once for the whole prefix, never once per beat.
    val frames: Long = initial.countInBars.toLong() * initial.timeSignature.pulsesPerBar *
        sampleRate * 60 * initial.tempoPercent.denominator /
        (config.tempo.bpm * initial.tempoPercent.numerator)
}
