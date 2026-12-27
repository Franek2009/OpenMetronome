package org.openmetronome.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import org.openmetronome.R
import org.openmetronome.audio.*

/** Outside scrolling settings; the same actions remain available on every tab. */
@Composable
fun PlaybackControls(state: MetronomeState, onStart: () -> Unit, onStop: () -> Unit,
    startEnabled: Boolean = true, savingSession: Boolean = false, tap: (() -> Unit)? = null, compact: Boolean = false) {
    val waitingForSave = savingSession && !state.keepsScreenOn
    val button = stringResource(if (waitingForSave) R.string.saving_session else when (state.audio.status) {
        PlaybackStatus.STARTING, PlaybackStatus.PLAYING -> R.string.stop
        PlaybackStatus.STOPPING -> R.string.stopping
        PlaybackStatus.ERROR -> R.string.retry
        PlaybackStatus.STOPPED -> R.string.start
    })
    val message = when {
        waitingForSave || (!state.keepsScreenOn && state.audio.status != PlaybackStatus.ERROR) -> null
        state.audio.diagnostics?.let { it.countInFrames > 0 && it.framesPlayed < it.countInFrames } == true ->
            "Odliczanie przed praktyką"
        state.hasPendingChanges && state.config.tempoChange == org.openmetronome.domain.model.TempoChange.NEXT_BEAT ->
            "Tempo od następnego możliwego pulsu; pozostałe zmiany od taktu"
        else -> stringResource(when {
            state.audio.status == PlaybackStatus.ERROR -> when (state.audio.failure) {
                AudioFailure.FOCUS_DENIED -> R.string.audio_focus_denied
                AudioFailure.INITIALIZATION -> R.string.audio_initialization_failed
                AudioFailure.DEVICE_LOST -> R.string.audio_device_lost
                AudioFailure.SAMPLE_UNAVAILABLE -> R.string.sample_unavailable
                AudioFailure.LIBRARY_BUSY -> R.string.sample_library_busy
                else -> R.string.audio_playback_failed
            }
            state.hasPendingChanges -> R.string.pending_change
            state.audio.status == PlaybackStatus.STARTING -> R.string.starting
            state.audio.status == PlaybackStatus.PLAYING -> R.string.playing
            else -> R.string.stopping
        })
    }
    PlaybackBar(state, onStart, onStop, button, message, startEnabled, savingSession,
        tap, stringResource(R.string.tap_tempo), compact)
}
