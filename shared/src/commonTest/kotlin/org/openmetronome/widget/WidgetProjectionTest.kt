package org.openmetronome.widget

import kotlin.test.*
import org.openmetronome.audio.*
import org.openmetronome.data.*
import org.openmetronome.domain.model.*

class WidgetProjectionTest {
    @Test fun widgetSnapshotContainsOnlySummariesAndIncludesShortSessionsAcrossMidnight() {
        val id = "00000000-0000-0000-0000-000000000001"
        val rows = listOf(PlaybackSummary(id, -1_000, 6_000, "UTC", true, false))
        val snapshot = practiceWidget(rows, 0, 0, StatisticsPreferences()) { _, at ->
            if (at < 0) MusicDaySlice(-1, 0) else MusicDaySlice(0, 86_400_000)
        }.fields(86_400_000)
        assertEquals("5000", snapshot["today"])
        assertEquals("0", snapshot["week"])
        assertEquals("86400000", snapshot["until"])
        assertEquals("0,0,0,0,0,0,0", snapshot["chart"])
        assertEquals(setOf("today", "week", "active", "goal", "streak", "chart", "until", "hasData"), snapshot.keys)
        assertFalse(snapshot.values.any { id in it })
        val controls = WidgetModel.playback(MetronomeState()).fields()
        assertEquals(setOf("bpm", "base", "percent", "pending", "status", "running"), controls.keys)
        assertEquals("false", controls["running"])
    }

    @Test fun widgetIntentOnlySuppliesValidDraftValues() {
        for (kind in MusicActivityKind.entries) {
            assertEquals(WidgetShortcut(kind, "Altówka", 45), WidgetShortcut.fromIntent(kind.name, " Altówka ", 45))
        }
        assertEquals(1, WidgetShortcut.fromIntent("OTHER", "", 1)?.durationMinutes)
        assertEquals(10_080, WidgetShortcut.fromIntent("LESSON", "a".repeat(120), 10_080)?.durationMinutes)
        assertNull(WidgetShortcut.fromIntent("UNKNOWN", "", 30))
        assertNull(WidgetShortcut.fromIntent("CONCERT", "a".repeat(121), 30))
        assertNull(WidgetShortcut.fromIntent("CONCERT", "", 0))
        assertNull(WidgetShortcut.fromIntent("CONCERT", "", 10_081))
    }

    @Test fun changingPercentKeepsAppliedTempoUntilPlaybackCatchesUp() {
        val base = MetronomeConfig(tempo = Tempo(123), ramp = TempoRamp(enabled = true))
        assertEquals(setOf("start", "stop", "100", "75", "50", "25", "minus", "plus"), WidgetModel.commands)
        for ((command, bpm) in mapOf("25" to "30.75", "50" to "61.5", "75" to "92.25", "100" to "123")) {
            val selected = WidgetModel.edit(base, command)
            val audio = AudioEngineState(PlaybackStatus.PLAYING, activeConfig = base, appliedConfig = base)
            val pending = WidgetModel.playback(MetronomeState(selected, audio))
            assertEquals("123", pending.bpm)
            assertEquals(command.toInt(), pending.percent)
            assertEquals(command != "100", pending.pending)
            assertTrue(selected.ramp.enabled)
            val applied = WidgetModel.playback(MetronomeState(selected, audio.copy(appliedConfig = selected)))
            assertEquals(bpm, applied.bpm)
            assertFalse(applied.pending)
            assertTrue(applied.running)
        }
        assertFalse(WidgetModel.edit(base, "minus").ramp.enabled)
        assertEquals(base, WidgetModel.edit(base, "unknown"))
    }

    @Test fun templateAndPartialShortcutConfigurationKeepIndependentValues() {
        val first = WidgetShortcut(MusicActivityKind.CONCERT, "Kontrabas", 90)
        val config = WidgetConfiguration(category = MusicActivityKind.LESSON, instrument = "Altówka",
            durationMinutes = 40, shortcuts = listOf(first))
        assertEquals(WidgetShortcut(MusicActivityKind.LESSON, "Altówka", 40), config.template())
        assertEquals(first, config.shortcut(0))
        assertEquals(WidgetShortcut(MusicActivityKind.LESSON, durationMinutes = 45), config.shortcut(1))
        assertEquals(WidgetShortcut(MusicActivityKind.ENSEMBLE_REHEARSAL, durationMinutes = 60), config.shortcut(2))
        assertEquals(WidgetShortcut(MusicActivityKind.OTHER, durationMinutes = 15), config.shortcut(3))
        assertEquals(WidgetShortcut(), WidgetConfiguration().shortcut(0))
        assertFailsWith<IllegalArgumentException> { config.shortcut(-1) }
        assertFailsWith<IllegalArgumentException> { config.shortcut(4) }
        assertFailsWith<IllegalArgumentException> { config.copy(shortcuts = List(5) { first }) }
        assertFailsWith<IllegalArgumentException> { first.copy(instrument = "a".repeat(121)) }
        assertFailsWith<IllegalArgumentException> { config.copy(durationMinutes = 10_081) }
    }

    @Test fun practiceKeepsShortSavedTimeAndHidesFutureDaysAcrossNewYear() {
        // Epoch day zero is Thursday, 1970-01-01.
        val overview = PracticeOverview(JournalDurations(0, 360_000, 0, 960_000), 2,
            PracticeStatsSummary(0, 1, null, 0), mapOf(-3L to 300_000L, -2L to 60_000L, 1L to 600_000L), 3, 0)
        val result = WidgetStatisticsProjector.metronome(10_000, overview, StatisticsPreferences())
        assertEquals(10_000L, result.todayMs)
        assertEquals(360_000L, result.weekMs)
        assertEquals((-3L..3L).toList(), result.week.map { it.date })
        assertEquals(1, result.activeDays)
        assertEquals(listOf(100, 20, 0, 0, 0, 0, 0), result.chartPercentages())
        assertNull(result.goalPercent)
        val empty = WidgetStatisticsProjector.metronome(0, 0, 0, 0, emptyList())
        assertFalse(empty.hasData)
        assertEquals(List(7) { 0 }, empty.chartPercentages())
        assertTrue(WidgetStatisticsProjector.metronome(0, 1, 0, 0, emptyList()).hasData)
    }

    @Test fun musicUsesUnionOfIntervalsAndCapsGoalProgress() {
        val totals = MusicStatisticsCore.calculate(listOf(
            MusicStatisticsRange(0, 120_000, false), MusicStatisticsRange(60_000, 180_000, false),
            MusicStatisticsRange(86_400_000, 86_400_001, false),
        ), 86_400_002, 1, 0, 0, 1) { at -> MusicDaySlice(at / 86_400_000, at + 86_400_000) }
        val result = WidgetStatisticsProjector.music(totals)
        assertEquals(180_001L, result.weekMs)
        assertEquals(1L, result.todayMs)
        assertEquals(2, result.activeDays)
        assertEquals(2, result.streakDays)
        assertEquals(100, result.goalPercent)
        assertEquals(66, result.copy(weeklyGoal = 3).goalPercent)
        assertEquals(listOf(0, 0, 0, 100, 1, 0, 0), result.chartPercentages())
    }
}
