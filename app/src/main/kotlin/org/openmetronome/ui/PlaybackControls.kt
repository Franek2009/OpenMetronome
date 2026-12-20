package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import org.openmetronome.ui.theme.LocalPalette
import org.openmetronome.ui.theme.foreground
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.openmetronome.R
import org.openmetronome.audio.*

/** Outside scrolling settings; the same actions remain available on every tab. */
@Composable
fun PlaybackControls(state: MetronomeState, onStart: () -> Unit, onStop: () -> Unit,
    startEnabled: Boolean = true, savingSession: Boolean = false, tap: (() -> Unit)? = null, compact: Boolean = false) {
    val waitingForSave = savingSession && !state.keepsScreenOn
    Surface() {
        BoxWithConstraints {
        val expanded = maxWidth >= 600.dp && maxHeight >= 600.dp
        Column(Modifier.fillMaxWidth().then(if (compact) Modifier else Modifier.navigationBarsPadding()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.widthIn(max = 900.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val panel = LocalPalette.current.panel
            if (tap != null) Button(tap, Modifier.weight(1f).heightIn(min = 56.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(panel), contentColor = Color(foreground(panel))),
                contentPadding = PaddingValues(4.dp), shape = MaterialTheme.shapes.medium) {
                Text(stringResource(R.string.tap_tempo), style = MaterialTheme.typography.titleMedium)
            }
            Button(shape = MaterialTheme.shapes.medium, onClick = if (state.keepsScreenOn) onStop else onStart,
                enabled = !waitingForSave && state.audio.status != PlaybackStatus.STOPPING && (state.keepsScreenOn || startEnabled),
                modifier = Modifier.weight(1f)
                    .sizeIn(minHeight = if (expanded) 64.dp else 56.dp)) {
                if (!waitingForSave && state.audio.status in listOf(PlaybackStatus.PLAYING, PlaybackStatus.STOPPED)) {
                    val ink = LocalContentColor.current
                    androidx.compose.foundation.Canvas(Modifier.size(14.dp)) {
                        if (state.keepsScreenOn) drawRect(ink)
                        else drawPath(androidx.compose.ui.graphics.Path().apply {
                            moveTo(0f, 0f); lineTo(size.width, center.y); lineTo(0f, size.height); close()
                        }, ink)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Text(stringResource(if (waitingForSave) R.string.saving_session else when (state.audio.status) {
                    PlaybackStatus.STARTING, PlaybackStatus.PLAYING -> R.string.stop
                    PlaybackStatus.STOPPING -> R.string.stopping
                    PlaybackStatus.ERROR -> R.string.retry
                    PlaybackStatus.STOPPED -> R.string.start
                }), style = MaterialTheme.typography.titleMedium)
            }
            }
            if (!waitingForSave && (state.keepsScreenOn || state.audio.status == PlaybackStatus.ERROR)) Text(if (state.audio.diagnostics?.let { it.countInFrames > 0 && it.framesPlayed < it.countInFrames } == true)
                "Odliczanie przed praktyką" else if (state.hasPendingChanges && state.config.tempoChange == org.openmetronome.domain.model.TempoChange.NEXT_BEAT)
                "Tempo od następnego możliwego pulsu; pozostałe zmiany od taktu" else stringResource(when {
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
            }), modifier = Modifier.widthIn(max = 560.dp), maxLines = 2,
                overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall)
        }
        }
    }
}
