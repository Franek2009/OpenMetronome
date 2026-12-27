package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.*
import kotlinx.coroutines.launch
import java.time.format.DateTimeFormatter
import org.openmetronome.data.*
import org.openmetronome.R
import org.openmetronome.diagnostics.*
import android.os.Build
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.BackHandler
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.geometry.Offset
import org.openmetronome.ui.theme.ThemePicker
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.text.font.FontWeight
import androidx.core.net.toUri
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.TempoPercent
import org.openmetronome.domain.model.TempoChange
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import org.openmetronome.widget.WidgetConfiguration
import org.openmetronome.widget.WidgetShortcut

@Composable
fun OpenMetronomeApp(model: MetronomeViewModel, data: AppData, widgetStatistics: Boolean = false, widgetRequest: Int = 0, onWidgetRequestHandled: (Int) -> Unit = {}, notificationPermission: (() -> Unit)? = null, widgetMusicScope: Boolean = false, widgetActivityTemplate: String? = null) {
    val state by model.state.collectAsStateWithLifecycle()
    val error by data.error.collectAsStateWithLifecycle()
    val sampleWorking by data.sampleWorking.collectAsStateWithLifecycle()
    val backupReserved by data.backupReservation.collectAsStateWithLifecycle(data.backupLiveReserved)
    val recoveryRequired by data.recoveryRequired.collectAsStateWithLifecycle()
    val storageReady by data.storageReady.collectAsStateWithLifecycle()
    val historyExporting by data.exporting.collectAsStateWithLifecycle()
    val playbackBusy by data.playbackBusy.collectAsStateWithLifecycle()
    val playbackFinalizing by data.playbackFinalizing.collectAsStateWithLifecycle()
    val sessionWriteFailed by data.sessionWriteFailed.collectAsStateWithLifecycle()
    val activityEditorVisible by data.activityEditorVisible.collectAsStateWithLifecycle()
    val latestSessions by data.sessions.collectAsStateWithLifecycle(initialValue = emptyList())
    val scope = rememberCoroutineScope()
    val display by data.displayPreferences.collectAsStateWithLifecycle(initialValue = PracticeDisplayPreferences())
    val customSamples by data.samples.items.collectAsStateWithLifecycle()
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var page by rememberSaveable { mutableStateOf("Metronom") }
    val currentGroup = if (page == "Metronom" && !fullscreen) {
        val source = remember(data) { data.observePracticeGrouping() }
        source.collectAsStateWithLifecycle(initialValue = null).value?.getOrNull()?.groups?.lastOrNull()
    } else null
    var report by rememberSaveable { mutableStateOf<String?>(null) }
    var activityTemplate by rememberSaveable { mutableStateOf<String?>(null) }
    var handledWidgetRequest by rememberSaveable { mutableIntStateOf(0) }
    LaunchedEffect(widgetRequest, activityTemplate, activityEditorVisible) {
        if (widgetRequest > 0 && widgetRequest != handledWidgetRequest && activityTemplate == null && !activityEditorVisible) {
            fullscreen = false
            report = null
            if (widgetActivityTemplate != null) activityTemplate = widgetActivityTemplate
            else page = if (widgetStatistics) "Statystyki" else "Metronom"
            if (widgetStatistics) { data.saveMusicScope(widgetMusicScope); data.awaitWrites() }
            handledWidgetRequest = widgetRequest
            onWidgetRequestHandled(widgetRequest)
        }
    }
    val view = LocalView.current
    DisposableEffect(view, fullscreen, state.keepsScreenOn, display.keepFullscreenAwake) {
        val old = view.keepScreenOn
        view.keepScreenOn = state.keepsScreenOn && (!fullscreen || display.keepFullscreenAwake)
        onDispose { view.keepScreenOn = old }
    }
    DisposableEffect(view, fullscreen) {
        val activity = view.context as? android.app.Activity
        val bars = activity?.let { WindowInsetsControllerCompat(it.window, view) }
        if (fullscreen) {
            bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars?.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose { if (fullscreen) bars?.show(WindowInsetsCompat.Type.systemBars()) }
    }
    val context = LocalContext.current
    val request by data.backupDocumentRequest.collectAsStateWithLifecycle()
    val backupExport = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val resolver = context.contentResolver
        data.completeBackupDocument(uri?.let { { checkNotNull(resolver.openOutputStream(it, "wt")) } })
    }
    LaunchedEffect(request) {
        if (request != null) data.takeBackupDocumentRequest()?.let { version ->
            val suffix = if (version == 3) "" else "-v$version"
            try { backupExport.launch("OpenMetronome$suffix-${LocalDate.now()}.ombak") }
            catch (error: RuntimeException) { data.completeBackupDocument { throw error } }
        }
    }
    val canStart = storageReady && !sampleWorking && !backupReserved && !recoveryRequired && !historyExporting
    if (fullscreen) {
        FullscreenPractice(state, model::start, model::stop, { fullscreen = false }, canStart, display.reduceMotion, playbackFinalizing)
        return
    }
    BackHandler(enabled = page != "Metronom" && report == null) { page = "Metronom" }
    val diagnosticsTitle = stringResource(R.string.diagnostics_title)
    val messages = remember { SnackbarHostState() }
    Scaffold(modifier = Modifier.imePadding(), snackbarHost = { SnackbarHost(messages) }, bottomBar = {
        Column(Modifier.navigationBarsPadding()) {
            PlaybackControls(state, model::start, model::stop, startEnabled = canStart,
                savingSession = playbackFinalizing, tap = if (page == "Metronom") model::tapTempo else null,
                compact = true)
            HorizontalDivider()
            AppNavigation(page) { page = it }
        }
    }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            error?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
                TextButton({ data.error.value = null }) { Text("Zamknij komunikat") }
            }
            Box(Modifier.weight(1f)) {
                if (!storageReady) {
                    Text(if (recoveryRequired) "Dane wymagają odzyskania. Start i edycja są zablokowane."
                        else "Przygotowywanie danych…", modifier = Modifier.padding(16.dp))
                } else when (page) {
                    "Presety" -> PresetsScreen(data, model) { title, value ->
                        page = "Metronom"
                        val status = if (model.state.value.hasPendingChanges) "Oczekuje na zastosowanie" else "Wczytano"
                        scope.launch { messages.showSnackbar("$status $title · ${value.effectiveBpmLabel} BPM · ${value.timeSignature.numerator}/${value.timeSignature.denominator}") }
                    }
                    "Motywy" -> ThemePicker(data) { page = "Ustawienia" }
                    "Statystyki" -> StatisticsScreen(data, model)
                    "Ustawienia" -> SettingsScreen(model, data, notificationPermission, { page = "Motywy" }) {
                        @Suppress("DEPRECATION")
                        val info = context.packageManager.getPackageInfo(context.packageName, 0)
                        @Suppress("DEPRECATION")
                        val code = info.versionCode.toLong()
                        report = DiagnosticReport.format(DiagnosticDeviceInfo(info.versionName ?: "?", code,
                            Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, Build.VERSION.SDK_INT), model.state.value)
                    }
                    else -> MetronomeScreen(
                        state, model::setTempo, model::increaseTempo, model::decreaseTempo,
                        model::setTimeSignature, model::start, model::stop, model::setConfig,
                        onTapTempo = model::tapTempo, onResetTapTempo = model::resetTapTempo,
                        showPlaybackControls = false,
                        onAdjustTempo = model::adjustTempo,
                        onBeatAccent = model::cycleBeatAccent,
                        onFullscreen = { fullscreen = true },
                        customSamples = customSamples,
                        onFinishSession = currentGroup?.takeIf { !it.completed && !playbackBusy && !sessionWriteFailed && !state.keepsScreenOn }
                            ?.playbackIds?.lastOrNull()?.takeIf { id -> latestSessions.any { it.id == id && it.finished } }?.let { id ->
                            { scope.launch { runCatching { data.previewPracticeGrouping(PracticeGroupingChange.FinishAfter(id), Instant.now()) }
                                .onSuccess { data.applyPracticeGrouping(it) }.onFailure { data.error.value = "Nie udało się zakończyć sesji." } } }
                        },
                    )
                }
            }
        }
    }
    report?.let { snapshot ->
        DiagnosticsDialog(snapshot, { report = null }) { text ->
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
                ClipData.newPlainText(diagnosticsTitle, text))
        }
    }
    activityTemplate?.takeIf { storageReady }?.let { encoded ->
        val value = remember(encoded) { WidgetConfiguration.decode(encoded) }
        ActivityDialog(null, data, WidgetShortcut(value.category, value.instrument, value.durationMinutes)) { activityTemplate = null }
    }
}

@Composable
internal fun AppNavigation(page: String, select: (String) -> Unit) {
    val items = listOf("Metronom" to "Metronom", "Presety" to "Presety", "Statystyki" to "Dziennik", "Ustawienia" to "Więcej")
    val largeText = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.25f
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { index, (target, title) ->
            val active = page == target || (page == "Motywy" && target == "Ustawienia")
            val ink = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            Column(Modifier.weight(if (largeText && index == 0) 1.22f else 1f).testTag("navigation-$target")
                .clickable(role = Role.Tab) { select(target) }.semantics {
                    selected = active
                    if (target == "Presety") contentDescription = title
                }.padding(vertical = 5.dp).heightIn(min = 48.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                if (!largeText) Canvas(Modifier.size(22.dp)) {
                    val u = size.width / 24
                    fun line(a: Int, b: Int, c: Int, d: Int) =
                        drawLine(ink, Offset(a*u, b*u), Offset(c*u, d*u), 1.8f*u)
                    when (index) {
                        0 -> { line(4,21,9,3); line(9,3,14,3); line(15,7,19,21); line(4,21,19,21); line(5,17,18,17); line(11,14,18,3) }
                        1 -> { line(2,7,21,7); line(2,17,21,17)
                            drawCircle(ink, 3*u, Offset(16*u,7*u)); drawCircle(ink, 3*u, Offset(8*u,17*u)) }
                        2 -> { drawRect(ink, Offset(5*u,3*u), androidx.compose.ui.geometry.Size(15*u,18*u), style = Stroke(1.7f*u))
                            for (y in listOf(8,12,16)) { line(3,y,6,y); line(9,y,16,y) } }
                        else -> for (x in listOf(4,12,20)) drawCircle(ink, 2*u, Offset(x*u,12*u))
                    }
                }
                Text(title, style = MaterialTheme.typography.labelMedium, color = ink,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium)
                Spacer(Modifier.padding(top = 3.dp).size(32.dp, 3.dp).background(if (active) ink else Color.Transparent))
            }
        }
    }
}

@Composable
private fun PresetsScreen(data: AppData, model: MetronomeViewModel, loaded: (String, MetronomeConfig) -> Unit) {
    val presets by data.presets.collectAsStateWithLifecycle(initialValue = emptyList())
    var name by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = presets.firstOrNull { it.id == selectedId }
    var deleting by remember { mutableStateOf<Preset?>(null) }
    val editorFocus = remember { FocusRequester() }
    val writer = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    fun write(action: () -> kotlinx.coroutines.Deferred<Boolean>) {
        if (saving || name.isBlank()) return
        saving = true
        val pending = action()
        writer.launch {
            try {
                if (pending.await()) {
                    name = ""
                    selectedId = null
                }
            } finally { saving = false }
        }
    }
    fun load(title: String, config: MetronomeConfig?) {
        when {
            config == null -> data.error.value = "Nie można odczytać tego presetu. Nie został zmieniony."
            model.trySetConfig(config) -> loaded(title, config)
            else -> data.error.value = "Nie można teraz wczytać presetu. Spróbuj ponownie po zakończeniu operacji."
        }
    }
    // Keep Done within Compose: Oreo can restore cleared window focus to its sole editor.
    Column(Modifier.fillMaxSize().focusRequester(editorFocus).focusable().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Presety", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(name, { name = it.take(PresetRules.MAX_NAME_LENGTH) }, enabled = !saving, label = { Text("Nazwa presetu") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { editorFocus.requestFocus() }))
        Button({ write { data.savePreset(name, model.state.value.config) } }, enabled = !saving && name.isNotBlank()) { Text("Zapisz jako nowy") }
        selected?.let { preset ->
            Text("Edytujesz: ${preset.name}")
            TextButton({ write { data.renamePreset(preset, name) } }, enabled = !saving && name.isNotBlank()) { Text("Zmień nazwę") }
            TextButton({ write { data.savePreset(name, model.state.value.config, preset) } }, enabled = !saving && name.isNotBlank()) { Text("Zastąp bieżącymi ustawieniami") }
        }
        if (presets.isEmpty()) Text("Nie zapisano jeszcze presetów.")
        presets.forEach { preset ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    val value = remember(preset.config) { runCatching { ConfigCodec.decode(preset.config) }.getOrNull() }
                    Column(Modifier.fillMaxWidth().clickable(enabled = value != null) {
                        load(preset.name, value)
                    }.heightIn(min = 48.dp)) {
                        Text(preset.name, style = MaterialTheme.typography.titleMedium)
                        value?.let { Text("${it.effectiveBpmLabel} BPM · ${it.timeSignature.numerator}/${it.timeSignature.denominator}") }
                    }
                    Row {
                        TextButton({ load(preset.name, value) }) { Text("Wczytaj") }
                        TextButton({ selectedId = preset.id; name = preset.name }, enabled = !saving) { Text("Edytuj") }
                        TextButton({ deleting = preset }, enabled = !saving) { Text("Usuń") }
                    }
                }
            }
        }
    }
    deleting?.let { preset ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Usunąć preset?") },
            text = { Text("${preset.name}\nHistoria ćwiczeń pozostanie zachowana.") },
            confirmButton = { TextButton({ data.deletePreset(preset); deleting = null; if (selectedId == preset.id) selectedId = null }) { Text("Usuń") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Anuluj") } })
    }
}

@Composable
private fun StatisticsScreen(data: AppData, model: MetronomeViewModel) {
    val exporting by data.exporting.collectAsStateWithLifecycle()
    val notice by data.exportNotice.collectAsStateWithLifecycle()
    val backupWorking by data.backupWorking.collectAsStateWithLifecycle()
    val backupNotice by data.backupNotice.collectAsStateWithLifecycle()
    val playbackBusy by data.playbackBusy.collectAsStateWithLifecycle()
    val sampleWorking by data.sampleWorking.collectAsStateWithLifecycle()
    val recoveryRequired by data.recoveryRequired.collectAsStateWithLifecycle()
    val audioState by model.state.collectAsStateWithLifecycle()
    val backupEnabled = !backupWorking && !exporting && !playbackBusy && !sampleWorking &&
        !recoveryRequired && audioState.audio.status in listOf(org.openmetronome.audio.PlaybackStatus.STOPPED, org.openmetronome.audio.PlaybackStatus.ERROR)
    val resolver = LocalContext.current.contentResolver
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri != null) data.exportCsv { checkNotNull(resolver.openOutputStream(uri, "wt")) { "Cannot open document" } }
    }
    var legacyWarning by rememberSaveable { mutableIntStateOf(0) }
    var pendingImportPath by rememberSaveable { mutableStateOf<String?>(null) }
    val backupImport = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> pendingImportPath = uri?.toString() }
    var statisticsPage by rememberSaveable { mutableIntStateOf(0) }
    var historyRetry by remember { mutableIntStateOf(0) }
    var groupingRetry by remember { mutableIntStateOf(0) }
    val history = if (statisticsPage == 1) key(data, historyRetry) {
        val source = remember { data.statisticsHistory() }
        source.collectAsStateWithLifecycle(initialValue = StatisticsHistory.Loading).value
    } else null
    val preferencesSource = remember(data, historyRetry) { data.statisticsPreferences() }
    val preferenceState by preferencesSource.collectAsStateWithLifecycle(initialValue = null)
    val preferences = preferenceState?.getOrNull()
    val today by rememberPracticeDate()
    val musicScope by data.settings.musicScope.collectAsStateWithLifecycle(initialValue = false)
    val musicState = if (musicScope && statisticsPage != 1) key(data, today, historyRetry) {
        val clock = remember { kotlinx.coroutines.flow.flow { while (true) { emit(Instant.now()); kotlinx.coroutines.delay(60_000) } } }
        val source = remember { data.observeMusicStatistics(clock) }
        source.collectAsStateWithLifecycle(initialValue = MusicStatisticsState.Loading).value
    } else null
    val summaryState = if (!musicScope && statisticsPage == 0 && preferences != null) key(data, preferences, today, historyRetry) {
        val source = remember { data.observePracticeSummary(preferences, today) }
        source.collectAsStateWithLifecycle(initialValue = null).value
    } else null
    val analysisState = if (!musicScope && statisticsPage == 2 && preferences != null) key(data, preferences, historyRetry) {
        val source = remember { data.observePracticeAnalysis(preferences) }
        source.collectAsStateWithLifecycle(initialValue = null).value
    } else null
    val groupingState = if (statisticsPage == 1 || (musicScope && statisticsPage == 2)) key(data, groupingRetry) {
        val source = remember { data.observePracticeGrouping() }
        source.collectAsStateWithLifecycle(initialValue = null).value
    } else null
    val grouping = groupingState?.getOrNull()
    val overview = summaryState?.getOrNull()
    val analysis = analysisState?.getOrNull()
    var thresholdsOpen by rememberSaveable { mutableStateOf(false) }
    val days = overview?.days.orEmpty()
    val weeks = remember(days) { days.groupBy { LocalDate.parse(it.date).with(java.time.temporal.TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) }
        .mapValues { (_, entries) -> entries.sumOf { it.durationMs } }.toSortedMap(compareByDescending { it }) }
    fun dayCount(value: Int) = if (value == 1) "1 dzień" else "$value dni"

    var periodName by rememberSaveable { mutableStateOf(StatisticsPeriod.DAYS_7.name) }
    val period = StatisticsPeriod.valueOf(periodName)
    var quickMinutes by rememberSaveable { mutableIntStateOf(0) }
    if (quickMinutes > 0) ActivityDialog(null, data, WidgetShortcut(durationMinutes = quickMinutes)) { quickMinutes = 0 }
    val chart = remember(days, period, today) { PracticeStats.chart(days, period, today) }
    Column(Modifier.fillMaxSize().testTag("statistics-content").verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Dziennik", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
            Button({ quickMinutes = 30 }, shape = MaterialTheme.shapes.medium) { Text("+ Dodaj") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!musicScope, { data.saveMusicScope(false) }, label = { Text("Metronom") })
            FilterChip(musicScope, { data.saveMusicScope(true) }, label = { Text("Cała aktywność") })
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Podsumowanie", "Historia", "Analiza").forEachIndexed { index, label ->
                FilterChip(statisticsPage == index, { statisticsPage = index }, label = { Text(label) })
            }
        }
        if (statisticsPage == 0) {
            Text("Szybki wpis · ćwiczenia", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(15, 30, 45, 60).forEach { amount ->
                    FilledTonalButton({ quickMinutes = amount }, shape = MaterialTheme.shapes.medium,
                        contentPadding = PaddingValues(horizontal = 8.dp)) { Text("$amount min") }
                }
            }
        }
        if (!musicScope && statisticsPage == 0) DailyPracticeCard(data, today)
        if (!musicScope) TextButton({ thresholdsOpen = true }, enabled = preferences != null) {
            Text(preferences?.let { "Progi: sesja ${it.minimumSessionSeconds} s · dzień ${it.activeDayMinutes} min" } ?: "Odczytywanie progów…")
        }
        if (musicScope) {
            when (val current = musicState) {
                null -> Unit
                MusicStatisticsState.Loading -> Text("Wczytywanie statystyk…")
                MusicStatisticsState.Unavailable -> {
                    Text("Nie udało się odczytać statystyk.", color = MaterialTheme.colorScheme.error)
                    TextButton({ historyRetry++ }) { Text("Ponów odczyt statystyk") }
                }
                is MusicStatisticsState.Ready -> if (statisticsPage == 0) {
                    val summary = current.summary
                    if (summary.days.isEmpty()) Text("Brak aktywności.")
                    DurationSummaryCard("Dzisiaj", summary.todayMs, Modifier.fillMaxWidth())
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DurationSummaryCard("Ten tydzień", summary.weekMs, Modifier.weight(1f))
                        DurationSummaryCard("Ten miesiąc", summary.monthMs, Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DurationSummaryCard("Łącznie", summary.totalMs, Modifier.weight(1f))
                        SummaryCard("Aktywne dni", summary.activeDays.toString(), Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        SummaryCard("Seria dni", summary.dayStreak.current.toString(), Modifier.weight(1f))
                        SummaryCard("Seria tygodni", summary.currentWeek.goalDays?.let { summary.weekStreak.current.toString() } ?: "—", Modifier.weight(1f))
                    }
                    Text("Ten tydzień", style = MaterialTheme.typography.titleMedium)
                    val weekly = summary.days.filter { it.date in summary.currentWeek.monday..summary.today }
                        .map { DayTotal(it.date.toString(), it.durationMs) }
                    PracticeBarChart(PracticeStats.chart(weekly, StatisticsPeriod.DAYS_7, summary.today), "min/dzień")
                    summary.currentWeek.goalDays?.let { goal ->
                        Text("Cel tygodniowy: ${summary.currentWeek.activeDays}/$goal dni")
                        LinearProgressIndicator(progress = { (summary.currentWeek.activeDays.toFloat() / goal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    }
                } else if (statisticsPage == 2) {
                    val summary = current.summary
                    Text("Analiza całej aktywności", style = MaterialTheme.typography.titleLarge)
                    Text("Średnia na dzień: ${summary.averageCalendarDayMs?.let(::statisticsDuration) ?: "—"}")
                    Text("Średnia na aktywny dzień: ${summary.averageActiveDayMs?.let(::statisticsDuration) ?: "—"}")
                    Text("Najdłuższa seria dni: ${summary.dayStreak.longest}")
                    Text("Najdłuższa seria tygodni: ${summary.weekStreak.longest}")
                    when {
                        groupingState == null -> Text("Wczytywanie średniej sesji…")
                        groupingState.isFailure -> {
                            Text("Nie udało się odczytać średniej sesji.", color = MaterialTheme.colorScheme.error)
                            TextButton({ groupingRetry++ }) { Text("Ponów odczyt sesji") }
                        }
                        else -> Text("Średni czas metronomu na zakończoną sesję: ${grouping?.averageCompletedPlaybackMs?.let(::statisticsDuration) ?: "—"}")
                    }
                    val activityDays = summary.days.map { DayTotal(it.date.toString(), it.durationMs) }
                    PracticeBarChart(PracticeStats.chart(activityDays, StatisticsPeriod.DAYS_30, summary.today), "min/dzień")
                }
            }
        }
        if (!musicScope && (history == StatisticsHistory.Unavailable || summaryState?.isFailure == true ||
            analysisState?.isFailure == true || preferenceState?.isFailure == true)) {
            Text("Nie udało się odczytać lub przeliczyć statystyk. To nie oznacza zerowego czasu.", color = MaterialTheme.colorScheme.error)
            TextButton({ historyRetry++ }) { Text("Ponów odczyt statystyk") }
        } else if (!musicScope && ((statisticsPage == 0 && overview == null) ||
            (statisticsPage == 2 && analysis == null) || history == StatisticsHistory.Loading)) {
            Text("Wczytywanie statystyk…")
        }
        if (overview != null) {
        val summary = overview.summary
        Text("Zaliczony czas dzisiaj: ${statisticsDuration(overview.todayMs)} · ${if (today in overview.activeDates) "dzień aktywny" else "próg dnia jeszcze nieosiągnięty"}")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DurationSummaryCard("Łącznie", overview.total.durationMs, Modifier.weight(1f), "Zaliczony czas")
            SummaryCard("Sesje", overview.total.sessions.toString(), Modifier.weight(1f), "Spełniają próg sesji")
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SummaryCard("Aktualna seria", dayCount(summary.currentStreak), Modifier.weight(1f))
            SummaryCard("Najdłuższa", dayCount(summary.longestStreak), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DurationSummaryCard("Średnia sesja", summary.averageSessionMs, Modifier.weight(1f))
            DurationSummaryCard("Najlepszy dzień", summary.bestDay?.durationMs, Modifier.weight(1f),
                summary.bestDay?.date)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DurationSummaryCard("Ten tydzień", overview.weekMs, Modifier.weight(1f))
            DurationSummaryCard("Ten miesiąc", overview.monthMs, Modifier.weight(1f))
        }
        Text("Aktywność", style = MaterialTheme.typography.titleLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(StatisticsPeriod.DAYS_7 to "7 dni", StatisticsPeriod.DAYS_30 to "30 dni",
                StatisticsPeriod.WEEKS_12 to "12 tygodni").forEach { (target, label) ->
                FilterChip(selected = period == target, onClick = { periodName = target.name }, label = { Text(label) })
            }
        }
        PracticeBarChart(chart, if (period == StatisticsPeriod.WEEKS_12) "min/tydzień" else "min/dzień")
        Text("Tygodniowo (od poniedziałku)", style = MaterialTheme.typography.titleLarge)
        weeks.entries.take(8).forEach { (week, value) ->
            Card(Modifier.fillMaxWidth()) { Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Od $week", color = MaterialTheme.colorScheme.onSurfaceVariant); Text(statisticsDuration(value), fontWeight = FontWeight.SemiBold)
            } }
        }
        }
        if (statisticsPage == 1) {
            if (musicScope) MusicActivityHistory(data)
            if (history is StatisticsHistory.Ready) GroupedHistory(data, history.sessions, groupingState) { groupingRetry++ }
        }
        analysis?.let { PracticeAnalysisPanel(it) }
        val emptyHistory = overview?.hasHistory == false || analysis?.hasHistory == false ||
            (history is StatisticsHistory.Ready && history.sessions.isEmpty())
        if (!musicScope && emptyHistory) Text("Rozpocznij ćwiczenie, aby zapisać pierwszą sesję.")
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        Text("Dane", style = MaterialTheme.typography.titleLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ export.launch("OpenMetronome-sesje-${LocalDate.now()}.csv") }, enabled = !exporting && !backupWorking) {
                Text(if (exporting) "Zapisywanie…" else "Eksportuj CSV")
            }
            OutlinedButton({ data.prepareBackupDocument(3) }, enabled = backupEnabled) {
                Text(if (backupWorking) "Przetwarzanie…" else "Kopia zapasowa")
            }
            OutlinedButton({ backupImport.launch(arrayOf("application/octet-stream", "application/zip", "*/*")) }, enabled = backupEnabled) {
                Text("Przywróć kopię")
            }
        }
        TextButton({ legacyWarning = 2 }, enabled = backupEnabled) { Text("Kopia zgodna z 1.1–1.2 (v2)") }
        TextButton({ legacyWarning = 1 }, enabled = backupEnabled) { Text("Kopia zgodna z 1.0 (v1)") }
        if (!backupEnabled && !backupWorking && !recoveryRequired) Text("Zatrzymaj metronom i poczekaj na zakończenie zapisu oraz innych operacji, aby użyć kopii zapasowej.")
        notice?.let { Text(it) }; backupNotice?.let { Text(it) }
    }
    if (thresholdsOpen && preferences != null) StatisticsThresholdDialog(preferences, { thresholdsOpen = false }, data::saveStatisticsPreferences)
    if (legacyWarning != 0) {
        val version = legacyWarning
        AlertDialog(onDismissRequest = { legacyWarning = 0 }, title = { Text("Kopia kompatybilna v$version") },
            text = {
                Text(if (version == 1)
                    "Format v1 pomija aktywności muzyczne, grupowanie, przebieg konfiguracji, progi i ustawienia ekranu. Aplikacja 1.0 ignoruje procenty i odliczanie. Nowe metra i nowe brzmienia mogą zablokować eksport v1. Pełne dane zachowuje kopia v3."
                else "Kopia v2 zachowuje odtworzenia metronomu. Aktywności, ich ustawienia i korekty grupowania zachowuje pełna kopia v3.")
            },
            confirmButton = { TextButton({
                legacyWarning = 0
                data.prepareBackupDocument(version)
            }) { Text("Eksportuj v$version z pominięciami") } },
            dismissButton = { TextButton({ legacyWarning = 0 }) { Text("Anuluj") } })
    }
    pendingImportPath?.let { path ->
        val uri = path.toUri()
        AlertDialog(onDismissRequest = { pendingImportPath = null }, title = { Text("Przywrócić kopię?") },
            text = { Text("Przywrócenie zastąpi obecne dane. Kopie v1/v2 pomijają aktywności i korekty grupowania. Najpierw warto zapisać obecną kopię v3.") },
            confirmButton = { TextButton({
                pendingImportPath = null
                data.importBackup({ checkNotNull(resolver.openInputStream(uri)) }, model::setConfig)
            }, enabled = backupEnabled) { Text("Przywróć") } }, dismissButton = { TextButton({ pendingImportPath = null }) { Text("Anuluj") } })
    }
}

private fun statisticsDuration(ms: Long, unitSpace: String = " "): String {
    fun quantity(value: Long, unit: String) = "$value$unitSpace$unit"
    return when {
        ms >= 3_600_000 -> "${quantity(ms / 3_600_000, "h")} ${quantity((ms / 60_000) % 60, "min")}"
        ms >= 60_000 -> "${quantity(ms / 60_000, "min")} ${quantity((ms / 1000) % 60, "s")}"
        else -> quantity(ms / 1000, "s")
    }
}

@Composable
internal fun DurationSummaryCard(label: String, durationMs: Long?, modifier: Modifier = Modifier, detail: String? = null) {
    val value = durationMs?.let { statisticsDuration(it, unitSpace = "\u00A0") } ?: "—"
    SummaryCard(label, value, modifier, detail)
}

@Composable
private fun SummaryCard(label: String, value: String, modifier: Modifier = Modifier, detail: String? = null) {
    Card(modifier) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        detail?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall) }
    } }
}

@Composable
private fun PracticeBarChart(bars: List<PracticeChartBar>, unit: String) {
    val max = bars.maxOfOrNull { it.durationMs }?.coerceAtLeast(1) ?: 1
    val primary = MaterialTheme.colorScheme.primary
    val quiet = MaterialTheme.colorScheme.surfaceVariant
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription =
            bars.joinToString(", ") { "${it.label}: ${it.durationMs / 60000} minut" } }) {
            val gap = if (bars.size > 20) 2.dp.toPx() else 4.dp.toPx()
            val width = (size.width - gap * (bars.size - 1)) / bars.size
            bars.forEachIndexed { index, bar ->
                val fraction = bar.durationMs.toFloat() / max.toFloat()
                val height = if (bar.durationMs == 0L) 3.dp.toPx() else (size.height * fraction).coerceAtLeast(6.dp.toPx())
                drawRoundRect(if (bar.durationMs == 0L) quiet else primary,
                    topLeft = androidx.compose.ui.geometry.Offset(index * (width + gap), size.height - height),
                    size = androidx.compose.ui.geometry.Size(width, height), cornerRadius = CornerRadius(4.dp.toPx()))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(bars.firstOrNull()?.label.orEmpty(), style = MaterialTheme.typography.labelSmall)
            Text(unit, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(bars.lastOrNull()?.label.orEmpty(), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun SettingsScreen(model: MetronomeViewModel, data: AppData,
    notificationPermission: (() -> Unit)?, themes: () -> Unit, diagnostics: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    val config = state.config
    val onChange = model::setConfig
    val samples by data.samples.items.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("Ustawienia", style = MaterialTheme.typography.headlineMedium)
        OutlinedButton(themes, Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium) {
            Text("Motywy", Modifier.weight(1f))
            Text(org.openmetronome.ui.theme.LocalPalette.current.name, Modifier.weight(1f))
        }
        val display by data.displayPreferences.collectAsStateWithLifecycle(initialValue = PracticeDisplayPreferences())
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Nie wygaszaj pełnego ekranu podczas odtwarzania", Modifier.weight(1f))
            Switch(display.keepFullscreenAwake, { data.saveDisplayPreferences(display.copy(keepFullscreenAwake = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Ogranicz animacje pełnego ekranu", Modifier.weight(1f))
            Switch(display.reduceMotion, { data.saveDisplayPreferences(display.copy(reduceMotion = it)) })
        }
        Text("Zmiana tempa", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TempoChange.entries.forEach { mode ->
                FilterChip(config.tempoChange == mode, { onChange(config.copy(tempoChange = mode)) },
                    label = { Text(if (mode == TempoChange.NEXT_BAR) "Od następnego taktu" else "Od następnego pulsu") })
            }
        }
        GroupingSettings(data)
        SoundControls(config, onChange, customSamples = samples)
        SampleLibraryControls(model, data)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Wizualny puls", Modifier.weight(1f))
            Switch(config.visualPulse, { onChange(config.copy(visualPulse = it)) },
                Modifier.semantics { contentDescription = "Wizualny puls" })
        }
        notificationPermission?.let { TextButton(it) { Text("Zezwól na powiadomienia") } }
        OutlinedButton(diagnostics) { Text(stringResource(R.string.diagnostics_open)) }
        DistributionDiagnostics(data)
    }
}
