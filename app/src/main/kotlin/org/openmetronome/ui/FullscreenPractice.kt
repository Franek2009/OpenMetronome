package org.openmetronome.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import org.openmetronome.audio.MetronomeState

@Composable
internal fun FullscreenPractice(state: MetronomeState, onStart: () -> Unit, onStop: () -> Unit,
    onExit: () -> Unit, startEnabled: Boolean, reduceMotion: Boolean, savingSession: Boolean = false) {
    PracticeDisplay(state, onExit, reduceMotion, backHandler = { BackHandler(onBack = it) }) { locked ->
        PlaybackControls(state, onStart, onStop, startEnabled && !locked, savingSession)
    }
}
