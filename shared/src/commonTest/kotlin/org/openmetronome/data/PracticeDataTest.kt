package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.model.*

class PracticeDataTest {
    @Test
    fun writingTrimsNamesWhileBackupValidationKeepsTheOriginalLimit() {
        val name = "Ć".repeat(120)
        assertEquals(name, PresetRules.nameForWrite("  $name "))
        assertFalse(PresetRules.validStoredName("$name "))
        assertTrue(PresetRules.validStoredName(" Próba "))
        assertFailsWith<IllegalArgumentException> { PresetRules.nameForWrite(" \t ") }
        assertFailsWith<IllegalArgumentException> { PresetRules.nameForWrite(name + "a") }
    }

    @Test
    fun legacyAndCurrentPresetsKeepSoundAndRhythm() {
        val old = ConfigCodec.decode("version=1\r\nbpm=87\r\nmeter=SIX_EIGHT\r\nvibration=true")
        assertEquals(ClickSound.CLASSIC, old.sound.clickSound)
        assertEquals(87, old.tempo.bpm)
        assertEquals(TimeSignature.SIX_EIGHT, old.timeSignature)
        for (sound in ClickSound.entries) {
            val current = old.withTimeSignature(TimeSignature.SEVEN_EIGHT).copy(
                countInBars = 2, tempoPercent = TempoPercent.THREE_QUARTERS,
                sound = SoundConfig(73, sound, "00000000-0000-0000-0000-000000000001"),
                rhythm = RhythmConfig(Subdivision.TRIPLETS, ClickAccent.entries),
            )
            val encoded = ConfigCodec.encode(current)
            assertEquals(current, ConfigCodec.decode(encoded))
            assertEquals(encoded, ConfigCodec.encode(ConfigCodec.decode(encoded)))
        }
        for (bad in listOf("version=2", "version=1\nclickSound=OTHER", "version=1\nbpm=0", "version=1\n" + " ".repeat(16384))) {
            assertFailsWith<IllegalArgumentException> { ConfigCodec.decode(bad) }
        }
    }

    @Test
    fun onlyCompleteTimelinesContributeToTempoAndTraining() {
        val start = MetronomeConfig(tempo = Tempo(119), tempoPercent = TempoPercent.HALF)
        val change = start.copy(tempo = Tempo(120), timeSignature = TimeSignature.THREE_FOUR,
            silence = SilenceConfig(30), ramp = TempoRamp(enabled = true))
        val changes = listOf(SessionConfiguration(0, ConfigCodec.encode(start)),
            SessionConfiguration(7000, ConfigCodec.encode(change)))
        val stats = PracticeAnalysisAccumulator().apply {
            add(12000, SessionTimeline(true, changes))
            add(12000, SessionTimeline(false, changes))
            add(1000, null)
        }.result(25000, true)
        assertEquals(12000L, stats.knownMs)
        assertEquals(13000L, stats.unknownMs)
        assertEquals(listOf(7000L, 5000L, 0L, 0L, 0L), stats.tempoMs.values.toList())
        assertEquals(listOf("3/4", "4/4"), stats.meterMs.keys.toList())
        assertEquals(5000L, stats.rampMs)
        assertEquals(5000L, stats.trainingMs)
    }

    @Test
    fun malformedTimelineCannotPartiallyChangeAccumulatedTotals() {
        val stats = PracticeAnalysisAccumulator()
        val start = SessionConfiguration(0, "version=1")
        fun timeline(vararg offsets: Long) = SessionTimeline(true, offsets.map { start.copy(offsetMs = it) })
        stats.add(10, timeline(0, 10))
        val before = stats.result(10, true)
        for (invalid in listOf(timeline(), timeline(-1), timeline(1), timeline(0, 11),
            timeline(0, 2, 2), timeline(0, 5, 3), SessionTimeline(true, listOf(start, SessionConfiguration(5, "invalid"))))) {
            assertFailsWith<IllegalArgumentException> { stats.add(10, invalid) }
        }
        assertFailsWith<IllegalArgumentException> { stats.add(-1, timeline()) }
        stats.add(0, timeline())
        assertEquals(before, stats.result(10, true))
    }

    @Test
    fun chartsUseCalendarDaysFillGapsAndStartWeeksOnMonday() {
        val values = mapOf(-4L to 30L, -3L to 40L, -1L to 50L, 0L to 10L)
        fun chart(period: StatisticsPeriod) = PracticeStatsCore.chart(values, period, 0) { it.toString() }
        val weeks = chart(StatisticsPeriod.WEEKS_12)
        assertEquals(12, weeks.size)
        assertEquals(PracticeChartBar("-3", 100), weeks.last())
        assertEquals(PracticeChartBar("-10", 30), weeks[10])
        assertEquals(30, chart(StatisticsPeriod.DAYS_30).size)
        assertEquals(listOf(0L, 0L, 30L, 40L, 0L, 50L, 10L), chart(StatisticsPeriod.DAYS_7).map { it.durationMs })
    }

    @Test
    fun currentStreakMayEndYesterdayAndBestDayBreaksTiesByDate() {
        val days = listOf(DayTotal("01", 100), DayTotal("02", 100), DayTotal("03", 100),
            DayTotal("07", 500), DayTotal("08", 500), DayTotal("09", 0))
        for (rows in listOf(days, days.reversed())) {
            val stats = PracticeStatsCore.summary(rows, PracticeTotal(5, 1300), 9) { it.toLong() }
            assertEquals(PracticeStatsSummary(2, 3, DayTotal("08", 500), 260), stats)
        }
    }
}
