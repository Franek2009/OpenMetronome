package org.openmetronome.audio

import kotlin.test.*
import org.openmetronome.domain.model.*

class SilentPracticeTest {
    @Test
    fun frameRemaindersAndPendingEditsFollowTheRealRenderer() {
        val start = MetronomeConfig(tempo = Tempo(120), tempoChange = TempoChange.NEXT_BAR)
        val session = SilentPractice(start)
        val changed = start.copy(tempo = Tempo(150))
        var state = session.advance(16_666_666, start)
        repeat(29) { state = session.advance(16_666_666, changed) }
        assertEquals(0, state.pulse?.beat)
        state = session.advance(21_000, changed)
        assertEquals(24_000L, state.pulse?.frame)
        assertTrue(MetronomeState(changed, state).hasPendingChanges)
        repeat(15) { state = session.advance(100_000_000, changed) }
        assertEquals(1L, state.pulse?.bar)
        assertEquals(changed.tempo, state.activeConfig?.tempo)
        assertFalse(MetronomeState(changed, state).hasPendingChanges)
    }

    @Test
    fun longStallsAreBoundedAndRestartUsesFreshCountIn() {
        val config = MetronomeConfig(countInBars = 1)
        val session = SilentPractice(config)
        assertEquals(-1L, session.advance(Long.MAX_VALUE, config).pulse?.bar)
        repeat(20) { session.advance(100_000_000, config) }
        assertEquals(0L, session.advance(0, config).pulse?.bar)
        assertEquals(-1L, SilentPractice(config).advance(1_000_000, config).pulse?.bar)
    }
}
