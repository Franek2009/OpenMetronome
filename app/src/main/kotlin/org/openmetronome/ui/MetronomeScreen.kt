package org.openmetronome.ui

import android.annotation.SuppressLint
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import org.openmetronome.R
import org.openmetronome.audio.MetronomeState
import org.openmetronome.domain.model.*

@Composable
fun MetronomeScreen(
    state: MetronomeState,
    onTempoChange: (Int) -> Unit,
    onIncreaseTempo: () -> Unit,
    onDecreaseTempo: () -> Unit,
    onTimeSignatureChange: (TimeSignature) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onConfigChange: (MetronomeConfig) -> Unit = {},
    onTapTempo: () -> Unit = {},
    onResetTapTempo: () -> Unit = {},
    showPlaybackControls: Boolean = true,
    onAdjustTempo: (Int) -> Unit = { onTempoChange((state.config.tempo.bpm + it).coerceIn(20, 300)) },
    onBeatAccent: (Int) -> Unit = { onConfigChange(state.config.cycleBeatAccent(it)) },
    onFullscreen: (() -> Unit)? = null,
    onFinishSession: (() -> Unit)? = null,
    customSamples: List<org.openmetronome.data.CustomSampleItem> = emptyList(),
) {
    // Form-factor classification only, not pixel sizing. Content height changes with IME.
    @SuppressLint("ConfigurationScreenWidthHeight")
    val windowHeightDp = LocalConfiguration.current.screenHeightDp.toFloat()
    InstrumentScreen(
        state, windowHeightDp, InstrumentLabels(
            name = stringResource(R.string.app_name),
            tempo = stringResource(R.string.tempo_value, state.displayedConfig.tempo.bpm),
            decrease = stringResource(R.string.decrease_tempo),
            increase = stringResource(R.string.increase_tempo),
            slider = stringResource(R.string.tempo_slider),
            eighth = stringResource(R.string.tempo_eighth),
            quarter = stringResource(R.string.tempo_quarter),
        ),
        onTempoChange, onIncreaseTempo, onDecreaseTempo, onTimeSignatureChange,
        onConfigChange, onResetTapTempo, onAdjustTempo, onBeatAccent, onFullscreen, onFinishSession,
        sounds = { SoundControls(state.config, onConfigChange, customSamples = customSamples) },
        playback = { if (showPlaybackControls) PlaybackControls(state, onStart, onStop, tap = onTapTempo) },
    )
}

@Preview(name = "Telefon", widthDp = 360, heightDp = 800)
@Preview(name = "Tablet", widthDp = 800, heightDp = 600)
@Preview(name = "Duży tekst", widthDp = 360, heightDp = 800, fontScale = 1.6f)
@Composable
private fun InstrumentPreview() {
    org.openmetronome.ui.theme.OpenMetronomeTheme {
        MetronomeScreen(MetronomeState(), {}, {}, {}, {}, {}, {})
    }
}
