package org.openmetronome.domain.audio

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.openmetronome.domain.model.*

class PracticeTrainingTest {
    @Test
    fun countInRoundsOnlyOnceAcrossAllMetersAndMultipliers() {
        for (rate in listOf(44100, 48000)) for (meter in TimeSignature.entries) {
            for (percent in TempoPercent.entries) for (bars in 0..2) {
                val initial = MetronomeConfig(
                    tempo = Tempo(137), timeSignature = meter, tempoPercent = percent, countInBars = bars,
                )
                val plan = CountInPlan(initial, rate)
                val pulses = bars.toLong() * meter.numerator
                assertEquals(-bars.toLong(), plan.firstBar)
                assertEquals(pulses * rate * 6000 / (137 * percent.percent), plan.frames)
            }
        }
        assertFailsWith<IllegalArgumentException> { CountInPlan(MetronomeConfig(), 0) }
        assertFailsWith<IllegalArgumentException> { MetronomeConfig(countInBars = 3) }
    }

    @Test
    fun countInIgnoresMutesAndStartsAtRampTempoBeforePractice() {
        val initial = MetronomeConfig(
            countInBars = 2, tempoPercent = TempoPercent.THREE_QUARTERS,
            ramp = TempoRamp(true, 75, 120, 10, 1), progression = SilenceProgression(true),
            silence = SilenceConfig(100, true), beatAccents = List(4) { ClickAccent.MUTE },
            rhythm = RhythmConfig(Subdivision.DOTTED), sound = SoundConfig(volumePercent = 42),
        )
        val plan = CountInPlan(initial, 44100)
        assertEquals(376320L, plan.frames)
        assertEquals(Tempo(75), plan.config.tempo)
        assertEquals(initial.sound, plan.config.sound)
        assertEquals(0, plan.config.countInBars)
        assertEquals(SilenceConfig(), plan.config.silence)
        assertEquals(RhythmConfig(), plan.config.rhythm)
        assertFalse(plan.config.ramp.enabled)
        assertFalse(plan.config.progression.enabled)
        assertEquals(ClickAccent.ACCENT, plan.config.beatAccentAt(0))
        assertEquals(ClickAccent.NORMAL, plan.config.beatAccentAt(1))
        val practice = TrainingController(44100).configAtBar(plan.frames, 0, initial)
        assertEquals(ClickAccent.MUTE, practice.beatAccentAt(0))
        assertEquals(initial.silence, practice.silence)
    }

    @Test
    fun rampsClampAndKeepTheirPhaseAcrossMultiplierChanges() {
        for ((start, target, step) in listOf(Triple(60, 67, 5), Triple(67, 60, -5))) {
            val controller = TrainingController(48000)
            val config = MetronomeConfig(ramp = TempoRamp(true, start, target, 5, 2))
            val slower = config.copy(tempoPercent = TempoPercent.HALF)
            assertEquals(start, controller.configAtBar(0, 0, config).tempo.bpm)
            assertEquals(start, controller.configAtBar(100, 1, slower).tempo.bpm)
            assertEquals(start + step, controller.configAtBar(200, 2, slower).tempo.bpm)
            assertEquals(target, controller.configAtBar(400, 4, slower).tempo.bpm)
            val edited = slower.copy(ramp = slower.ramp.copy(barsPerStep = 3))
            assertEquals(start, controller.configAtBar(500, 5, edited).tempo.bpm)
            assertEquals(5L, controller.startBar)
        }
    }

    @Test
    fun progressionCountsFramesSincePracticeStartedIncludingSilentBars() {
        val config = MetronomeConfig(silence = SilenceConfig(10, true), progression = SilenceProgression(true, 25, 2))
        for (rate in listOf(44100, 48000)) {
            val controller = TrainingController(rate)
            val start = 3_000_000_000L
            fun probability(offset: Long, bar: Long) =
                controller.configAtBar(start + offset, bar, config).silence.probability
            assertEquals(10, probability(0, 0))
            assertEquals(10, probability(2L * rate - 1, 1))
            assertEquals(35, probability(2L * rate, 2))
            assertEquals(100, probability(8L * rate, 8))
        }
    }

    @Test
    fun cyclicSilenceStillConsumesOneRandomDecisionPerPulse() {
        val planner = SilencePlanner(Random(42))
        val reference = Random(42)
        val config = SilenceConfig(40, cycleEnabled = true, audibleBars = 2, silentBars = 1)
        repeat(30) { bar ->
            repeat(7) {
                val muted = reference.nextInt(100) < 40
                assertEquals(muted || bar % 3 == 2, planner.isSilent(bar.toLong(), config))
            }
        }
    }
}
