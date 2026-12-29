package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openmetronome.data.AppleStorage
import org.openmetronome.data.loadAppearance
import org.openmetronome.data.saveAppearance
import org.openmetronome.ui.theme.ThemeEditor
import org.openmetronome.data.ConfigurationWriter
import kotlin.time.TimeSource
import org.openmetronome.audio.*
import org.openmetronome.domain.model.*
import org.openmetronome.ui.theme.Appearance
import org.openmetronome.ui.theme.PaletteTheme
import org.openmetronome.widget.WidgetModel

/** Both playback paths share the instrument. Only the simulator advances via display frames. */
@Composable
internal fun ApplePractice(active: Boolean, reduceMotion: Boolean, nativeAudio: Boolean, storage: AppleStorage,
    widgets: AppleWidgets, restored: (AppleStorage) -> Unit) {
    var initial by remember(storage) { mutableStateOf<MetronomeConfig?>(null) }
    var loadFailed by remember(storage) { mutableStateOf(false) }
    LaunchedEffect(storage, loadFailed) {
        if (loadFailed || initial != null) return@LaunchedEffect
        try {
            initial = withContext(Dispatchers.Default) { storage.loadConfiguration() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    val scope = rememberCoroutineScope()
    var appearance by remember(storage) { mutableStateOf(Appearance(automatic = true)) }
    var ready by remember(storage) { mutableStateOf(false) }
    var failed by remember(storage) { mutableStateOf(false) }
    LaunchedEffect(storage, failed) {
        if (failed || ready) return@LaunchedEffect
        try {
            appearance = withContext(Dispatchers.Default) { storage.loadAppearance() }
            ready = true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { failed = true }
    }
    fun save(value: Appearance) = scope.async {
        val previous = appearance
        try {
            withContext(Dispatchers.Default) { storage.saveAppearance(previous, value) }
            appearance = value
            true
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { false }
    }
    PaletteTheme(appearance.current(androidx.compose.foundation.isSystemInDarkTheme())) {
        Surface {
            val loaded = initial
            when {
                loaded != null -> PracticeContent(active, reduceMotion, nativeAudio, storage, loaded, widgets, restored) { close ->
                    when {
                        failed -> TextButton({ failed = false }) { Text("Nie odczytano motywów. Ponów odczyt") }
                        ready -> ThemeEditor(appearance, ::save, close) { _, imported, error ->
                            AppleThemeFiles(imported, error)
                        }
                        else -> Text("Wczytywanie motywów…")
                    }
                }
                loadFailed -> Column(Modifier.safeDrawingPadding().padding(16.dp)) {
                    Text("Nie udało się odczytać ustawień. Zapis jest wstrzymany.")
                    TextButton({ loadFailed = false }) { Text("Spróbuj ponownie") }
                }
                else -> Text("Wczytywanie ustawień…", Modifier.safeDrawingPadding().padding(16.dp))
            }
        }
    }
}

@Composable
private fun PracticeContent(active: Boolean, reduceMotion: Boolean, nativeAudio: Boolean,
    storage: AppleStorage, initial: MetronomeConfig, widgets: AppleWidgets, restored: (AppleStorage) -> Unit,
    themes: @Composable (() -> Unit) -> Unit) {
    var config by remember { mutableStateOf(initial) }
    var audio by remember { mutableStateOf(AudioEngineState()) }
    var fullscreen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }
    val storageLock = remember(storage) { Mutex() }
    val writer = remember(storage, scope) {
        ConfigurationWriter(initial, write = { value, done ->
            saving = true
            scope.launch {
                val success = try {
                    storageLock.withLock { withContext(Dispatchers.Default) { storage.saveConfiguration(value) } }
                    true
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    false
                }
                saving = false
                done(success)
            }
        }, onFailure = { saveFailed = it })
    }
    fun change(value: MetronomeConfig) {
        config = value
        writer.submit(value)
    }
    fun stopped() = audio.status == PlaybackStatus.STOPPED || audio.status == PlaybackStatus.ERROR
    val samples = remember(scope, storage) { AppleSamples(scope, storage, storageLock, ::stopped, { config }, ::change) }
    LaunchedEffect(samples) { samples.load() }
    val presets = remember(scope, storage) { ApplePresets(scope, storage, storageLock) }
    val journal = remember(scope, storage) { AppleJournal(scope, storage, storageLock, restored) { config } }
    var page by remember { mutableStateOf("Metronom") }
    LaunchedEffect(active, widgets.activity.value) {
        val template = widgets.activity.value ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        widgets.activity.value = null
        // Never bypass the practice lock or interrupt a backup or an existing activity edit.
        if (fullscreen || journal.restoring || journal.csv.busy || journal.backup.busy ||
            journal.initialTemplate != null || journal.saveState == ActivitySaveState.SAVING) return@LaunchedEffect
        journal.requestNewActivity = template
        page = "Statystyki"
    }
    val tap = remember { TapTempoEstimator() }
    val clock = remember { TimeSource.Monotonic.markNow() }
    fun setTempo(bpm: Int) = change(config.copy(tempo = Tempo(bpm)))
    fun adjust(delta: Int) = setTempo((config.tempo.bpm + delta).coerceIn(Tempo.MIN_BPM, Tempo.MAX_BPM))
    val player = remember(nativeAudio, journal) {
        if (nativeAudio) ApplePlayback(journal.history) { audio = it } else null
    }
    DisposableEffect(player) { onDispose { player?.stop() } }
    fun canStart() = !journal.csv.busy && !journal.backup.busy && !journal.restoring &&
        !samples.busy && (samples.library != null || samples.notice != null) && !samples.missing(config)
    fun start() {
        if (!canStart()) return
        audio = AudioEngineState(PlaybackStatus.STARTING)
        player?.start(config, samples.bank)
    }
    fun stop() {
        if (player == null) audio = AudioEngineState() else player.stop()
    }

    val state = MetronomeState(config, audio)
    val projection by remember { derivedStateOf { WidgetModel.playback(MetronomeState(config, audio)) } }
    WidgetUpdates(widgets, journal, active, projection)
    LaunchedEffect(active, widgets.command, samples.library != null, samples.notice) {
        val command = widgets.command ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        if (command == "start" && samples.library == null && samples.notice == null) return@LaunchedEffect
        widgets.command = null
        if (command == "stop") {
            if (!stopped()) stop()
            return@LaunchedEffect
        }
        if (fullscreen || journal.restoring || journal.csv.busy || journal.backup.busy ||
            journal.initialTemplate != null || samples.busy) return@LaunchedEffect
        when (command) {
            "music", "practice" -> {
                journal.requestPractice = command == "practice"
                page = "Statystyki"
            }
            "start" -> if (stopped()) {
                page = "Metronom"
                start()
            }
            else -> if (command in WidgetModel.commands) {
                val next = WidgetModel.edit(config, command)
                if (next != config) change(next)
            }
        }
    }
    LaunchedEffect(active) { if (!active) tap.reset() }
    LaunchedEffect(config) { player?.update(config) }
    if (player == null) LaunchedEffect(active, state.keepsScreenOn) {
        if (!active) {
            stop()
            return@LaunchedEffect
        }
        if (!state.keepsScreenOn) return@LaunchedEffect
        val initial = config
        val bank = samples.bank
        val session = withContext(Dispatchers.Default) { SilentPractice(initial, bank) }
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
            samples.busy -> "Przygotowywanie biblioteki…"
            samples.missing(config) -> "Brak wybranego sampla. Wybierz inne brzmienie."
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
            startEnabled = active && !locked && canStart(),
            tap = if (fullscreen || page != "Metronom") null else ({ tap.tap(clock.elapsedNow().inWholeNanoseconds)?.let(::setTempo) }))
    }

    if (fullscreen) {
        PracticeDisplay(state, { fullscreen = false }, reduceMotion) { controls(it) }
    } else {
        Column(Modifier.fillMaxSize().safeDrawingPadding().consumeWindowInsets(WindowInsets.safeDrawing).imePadding()) {
            if (journal.sessionWriteFailed) {
                TextButton(journal.history::retry) { Text("Nie zapisano sesji. Ponów zapis") }
            }
            if (saveFailed) {
                TextButton({ writer.submit(config) }) { Text("Nie zapisano ustawień. Spróbuj ponownie") }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (page == "Motywy") {
                    themes { page = "Metronom" }
                } else if (page == "Statystyki") {
                    AppleJournalScreen(journal, active, !stopped(), backupReady = !saving && !saveFailed && !samples.busy)
                } else if (page == "Presety") {
                    ApplePresetEditor(presets, config, samples) {
                        change(it)
                        page = "Metronom"
                    }
                } else {
                    InstrumentScreen(
                        state = state, windowHeightDp = maxHeight.value, reduceMotion = reduceMotion,
                        labels = InstrumentLabels("OpenMetronome", "${state.displayedConfig.tempo.bpm} BPM"),
                        onTempoChange = ::setTempo, onIncreaseTempo = { adjust(1) }, onDecreaseTempo = { adjust(-1) },
                        onTimeSignatureChange = { change(config.withTimeSignature(it)) },
                        onConfigChange = ::change, onResetTapTempo = tap::reset,
                        onAdjustTempo = ::adjust, onBeatAccent = { change(config.cycleBeatAccent(it)) },
                        sounds = { AppleSoundControls(samples, config, stopped(), ::change) },
                        onFullscreen = { fullscreen = true }, playback = {},
                    )
                }
            }
            controls(false)
            AppNavigation(page, listOf("Metronom" to "Metronom", "Presety" to "Presety", "Statystyki" to "Dziennik",
                "Motywy" to "Motywy")) { page = it }
        }
    }
}
