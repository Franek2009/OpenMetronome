package org.openmetronome.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PracticeConfigTest {
    @Test
    fun metersRetainTheirPulseUnitsAndGroupBoundaries() {
        val expected = listOf("2/4", "3/4", "4/4", "6/8", "5/4", "7/4", "5/8", "7/8")
        assertEquals(expected, TimeSignature.entries.map { "${it.pulsesPerBar}/${it.denominator}" })
        for (meter in TimeSignature.entries) {
            assertEquals(if (meter.denominator == 8) PulseUnit.EIGHTH else PulseUnit.QUARTER, meter.pulseUnit)
            val config = MetronomeConfig().withTimeSignature(meter)
            val groups = when (meter) {
                TimeSignature.FIVE_EIGHT -> listOf(listOf(2, 3), listOf(3, 2))
                TimeSignature.SEVEN_EIGHT -> listOf(listOf(2, 2, 3), listOf(2, 3, 2), listOf(3, 2, 2))
                else -> emptyList()
            }
            assertEquals(groups, meter.accentGroupings)
            if (groups.isEmpty()) {
                assertEquals(ClickAccent.ACCENT, config.beatAccentAt(0))
                continue
            }
            assertEquals(config, config.withAccentGroups(groups.first()))
            for (pattern in groups) {
                val grouped = config.withAccentGroups(pattern)
                val accents = pattern.flatMap { size ->
                    listOf(ClickAccent.ACCENT) + List(size - 1) { ClickAccent.NORMAL }
                }
                assertEquals(accents, grouped.beatAccents)
            }
        }
    }

    @Test
    fun explicitAccentsSurviveChangesOfMeterAndRejectInvalidPatterns() {
        val config = MetronomeConfig(accentFirstBeat = false)
        val accented = config.cycleBeatAccent(1)
        val muted = accented.cycleBeatAccent(1)
        assertEquals(ClickAccent.ACCENT, accented.beatAccentAt(1))
        assertEquals(ClickAccent.MUTE, muted.beatAccentAt(1))
        assertEquals(ClickAccent.NORMAL, muted.cycleBeatAccent(1).beatAccentAt(1))
        val expanded = muted.withTimeSignature(TimeSignature.TWO_FOUR).withTimeSignature(TimeSignature.SIX_EIGHT)
        assertEquals(List(6) { if (it == 1) ClickAccent.MUTE else ClickAccent.NORMAL }, expanded.beatAccents)
        assertFailsWith<IllegalArgumentException> { config.withAccentGroups(listOf(2, 3)) }
        assertFailsWith<IllegalArgumentException> { config.withAccentGroups(listOf(0, 4)) }
        assertFailsWith<IllegalArgumentException> { config.copy(beatAccents = listOf(ClickAccent.NORMAL)) }
    }

    @Test
    fun subdivisionsUseExactFractionsAndIndependentAccents() {
        assertEquals(listOf(
            listOf(0 to 1), listOf(0 to 2, 1 to 2), listOf(0 to 3, 1 to 3, 2 to 3),
            listOf(0 to 4, 1 to 4, 2 to 4, 3 to 4), listOf(0 to 4, 3 to 4),
        ), Subdivision.entries.map { it.offsets })
        val accents = listOf(ClickAccent.ACCENT, ClickAccent.MUTE, ClickAccent.NORMAL)
        val triplets = RhythmConfig(Subdivision.TRIPLETS, accents)
        assertEquals(accents, accents.indices.map(triplets::accentAt))
        assertFailsWith<IllegalArgumentException> { triplets.copy(subdivision = Subdivision.EIGHTHS) }
    }

    @Test
    fun tapTempoFiltersBounceAndOutliersThenRestartsAfterAPause() {
        val taps = TapTempoEstimator()
        fun tap(ms: Long) = taps.tap(ms * 1_000_000L)
        assertNull(tap(0))
        assertNull(tap(30))
        assertEquals(120, tap(500))
        assertEquals(80, tap(1500))
        assertEquals(120, tap(2000))
        assertNull(tap(5001))
        assertEquals(300, tap(5201))
        taps.reset()
        assertNull(tap(6000))
        assertEquals(20, tap(9000))
    }

    @Test
    fun soundSelectionAndCustomSampleValidationMatchSavedSettings() {
        val id = "01234567-89ab-cdef-0123-456789abcdef"
        assertEquals(id, SoundConfig(customSampleId = id).customSampleId)
        assertFailsWith<IllegalArgumentException> { SoundConfig(customSampleId = id.uppercase()) }
        assertFailsWith<IllegalArgumentException> { SoundConfig(volumePercent = 101) }
        assertEquals(9, ClickSound.visible.distinct().size)
        assertEquals(ClickSound.IMPULSE_FULL, SoundConfig().clickSound)
    }
}
