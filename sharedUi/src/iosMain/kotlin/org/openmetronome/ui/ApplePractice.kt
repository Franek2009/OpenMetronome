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

/** Both playback paths share the instrument. Only the simulator advances via display frames. */
@Composable
internal fun ApplePractice(active: Boolean, reduceMotion: Boolean, nativeAudio: Boolean) {
    var config by remember { mutableStateOf(MetronomeConfig()) }
    var audio by remember { mutableStateOf(AudioEngineState()) }
    var fullscreen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val presets = remember(scope) { ApplePresets(scope) }
    var page by remember { mutableStateOf("Metronom") }
    val tap = remember { TapTempoEstimator() }
    val clock = remember { TimeSource.Monotonic.markNow() }
    fun setTempo(bpm: Int) { config = config.copy(tempo = Tempo(bpm)) }
    fun adjust(delta: Int) = setTempo((config.tempo.bpm + delta).coerceIn(Tempo.MIN_BPM, Tempo.MAX_BPM))
    val player = remember {
        if (nativeAudio) ApplePlayback { audio = it } else null
    }
    DisposableEffect(player) { onDispose { player?.stop() } }
    fun start() {
        audio = AudioEngineState(PlaybackStatus.STARTING)
        player?.start(config)
    }
    fun stop() {
        if (player == null) audio = AudioEngineState() else player.stop()
    }

    val state = MetronomeState(config, audio)
    LaunchedEffect(active) { if (!active) tap.reset() }
    LaunchedEffect(config) { player?.update(config) }
    if (player == null) LaunchedEffect(active, state.keepsScreenOn) {
        if (!active) {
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
        val message = when {
            player == null -> if (state.hasPendingChanges) "Symulacja bez dźwięku · oczekiwanie na zmianę"
                else "Symulacja bez dźwięku"
            audio.failure == AudioFailure.DEVICE_LOST -> "Odtwarzanie przerwane. Sprawdź wyjście audio."
            audio.status == PlaybackStatus.ERROR -> "Problem z odtwarzaniem. Spróbuj ponownie."
            audio.status == PlaybackStatus.STARTING -> "Uruchamianie…"
            state.hasPendingChanges -> "Oczekiwanie na zmianę"
            else -> null
        }
        PlaybackBar(state, ::start, ::stop,
            buttonLabel = if (state.keepsScreenOn) "Stop" else "Start",
            message = message,
            startEnabled = active && !locked,
            tap = if (fullscreen || page != "Metronom") null else ({ tap.tap(clock.elapsedNow().inWholeNanoseconds)?.let(::setTempo) }))
    }

    val appearance = remember { Appearance(automatic = true) }
    PaletteTheme(appearance.current(androidx.compose.foundation.isSystemInDarkTheme())) {
        Surface {
            if (fullscreen) {
                PracticeDisplay(state, { fullscreen = false }, reduceMotion) { controls(it) }
            } else {
                Column(Modifier.fillMaxSize().safeDrawingPadding().consumeWindowInsets(WindowInsets.safeDrawing).imePadding()) {
                    BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                        if (page == "Presety") {
                            ApplePresetEditor(presets, config) {
                                config = it
                                page = "Metronom"
                            }
                        } else {
                            InstrumentScreen(
                                state = state, windowHeightDp = maxHeight.value, reduceMotion = reduceMotion,
                                labels = InstrumentLabels("OpenMetronome", "${state.displayedConfig.tempo.bpm} BPM"),
                                onTempoChange = ::setTempo, onIncreaseTempo = { adjust(1) }, onDecreaseTempo = { adjust(-1) },
                                onTimeSignatureChange = { config = config.withTimeSignature(it) },
                                onConfigChange = { config = it }, onResetTapTempo = tap::reset,
                                onAdjustTempo = ::adjust, onBeatAccent = { config = config.cycleBeatAccent(it) },
                                onFullscreen = { fullscreen = true }, playback = {},
                            )
                        }
                    }
                    controls(false)
                    AppNavigation(page, listOf("Metronom" to "Metronom", "Presety" to "Presety")) { page = it }
                }
            }
        }
    }
}
