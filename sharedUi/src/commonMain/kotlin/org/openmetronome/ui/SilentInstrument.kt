package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.time.TimeSource
import org.openmetronome.audio.*
import org.openmetronome.domain.model.*
import org.openmetronome.ui.theme.Appearance
import org.openmetronome.ui.theme.PaletteTheme

/** Foreground-only preview for the Apple app. No audio device, storage or session recorder. */
@Composable
fun SilentInstrument(active: Boolean, reduceMotion: Boolean) {
    var config by remember { mutableStateOf(MetronomeConfig()) }
    var audio by remember { mutableStateOf(AudioEngineState()) }
    var fullscreen by remember { mutableStateOf(false) }
    val tap = remember { TapTempoEstimator() }
    val clock = remember { TimeSource.Monotonic.markNow() }
    fun setTempo(bpm: Int) { config = config.copy(tempo = Tempo(bpm)) }
    fun adjust(delta: Int) = setTempo((config.tempo.bpm + delta).coerceIn(Tempo.MIN_BPM, Tempo.MAX_BPM))
    fun stop() { audio = AudioEngineState() }

    val state = MetronomeState(config, audio)
    LaunchedEffect(active, state.keepsScreenOn) {
        if (!active) {
            tap.reset()
            stop()
            return@LaunchedEffect
        }
        if (!state.keepsScreenOn) return@LaunchedEffect
        val initial = config
        val session = withContext(Dispatchers.Default) { SilentPractice(initial) }
        var previous = withFrameNanos { it }
        while (true) {
            val now = withFrameNanos { it }
            val requested = config
            val next = withContext(Dispatchers.Default) { session.advance(now - previous, requested) }
            if (audio.status == PlaybackStatus.STOPPED) break
            audio = next
            previous = now
        }
    }

    @Composable
    fun controls(locked: Boolean) {
        PlaybackBar(state, { audio = AudioEngineState(PlaybackStatus.STARTING) }, ::stop,
            buttonLabel = if (state.keepsScreenOn) "Stop" else "Start",
            message = if (state.hasPendingChanges) "Symulacja bez dźwięku · oczekiwanie na zmianę"
                else "Symulacja bez dźwięku",
            startEnabled = active && !locked,
            tap = if (fullscreen) null else ({ tap.tap(clock.elapsedNow().inWholeNanoseconds)?.let(::setTempo) }))
    }

    val appearance = remember { Appearance(automatic = true) }
    PaletteTheme(appearance.current(androidx.compose.foundation.isSystemInDarkTheme())) {
        Surface {
            if (fullscreen) {
                PracticeDisplay(state, { fullscreen = false }, reduceMotion) { controls(it) }
            } else {
                BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding().consumeWindowInsets(WindowInsets.safeDrawing)) {
                    InstrumentScreen(
                        state = state, windowHeightDp = maxHeight.value, reduceMotion = reduceMotion,
                        labels = InstrumentLabels("OpenMetronome", "${state.displayedConfig.tempo.bpm} BPM"),
                        onTempoChange = ::setTempo, onIncreaseTempo = { adjust(1) }, onDecreaseTempo = { adjust(-1) },
                        onTimeSignatureChange = { config = config.withTimeSignature(it) },
                        onConfigChange = { config = it }, onResetTapTempo = tap::reset,
                        onAdjustTempo = ::adjust, onBeatAccent = { config = config.cycleBeatAccent(it) },
                        onFullscreen = { fullscreen = true }, playback = { controls(false) },
                    )
                }
            }
        }
    }
}
