package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openmetronome.data.*
import org.openmetronome.domain.model.*
import org.openmetronome.widget.WidgetShortcut

/** The coordinator outlives tab changes. A successful disk write precedes every list update. */
internal class AppleJournal(
    private val scope: CoroutineScope,
    val storage: AppleStorage,
    private val storageLock: Mutex,
    private val restored: (AppleStorage) -> Unit,
    currentConfig: () -> MetronomeConfig,
) {
    val fit = AppleFit(scope, storage, storageLock)
    var rows by mutableStateOf<List<MusicActivity>?>(null)
        private set
    var sessions by mutableStateOf<List<PlaybackSummary>?>(null)
        private set
    var sessionReadFailed by mutableStateOf(false)
        private set
    var sessionWriteFailed by mutableStateOf(false)
        private set
    var grouping by mutableStateOf<JournalGrouping?>(null)
        private set
    var groupingBusy by mutableStateOf(false)
        private set
    var groupingFailed by mutableStateOf(false)
    var groupingEdit by mutableStateOf<GroupingEdit?>(null)
    val history = AppleSessionHistory(storage, loaded = { snapshot, failed, read ->
        if (read) sessionReadFailed = snapshot == null
        sessions = snapshot
        sessionWriteFailed = failed
    }, groupingLoaded = {
        grouping = it
        groupingFailed = it == null
    })

    val csv = AppleFileExport(false, history::exportCsv)
    val backup = AppleFileExport(true) { done ->
        // The history queue serializes grouping and playback. Other writers use storageLock.
        if (!storageLock.tryLock()) done(null)
        else history.exportBackup(currentConfig()) { result ->
            storageLock.unlock()
            done(result)
        }
    }

    var restoring by mutableStateOf(false)
        private set

    fun restore(plan: AppleRestorePlan, failed: () -> Unit) {
        if (restoring || backup.busy || csv.busy || groupingBusy || sessionWriteFailed || !storageLock.tryLock()) {
            failed()
            return
        }
        restoring = true
        history.restore(plan) { next ->
            storageLock.unlock()
            if (next != null) restored(next) else {
                restoring = false
                failed()
            }
        }
    }

    fun preview(change: PracticeGroupingChange) {
        val current = grouping ?: return
        val rows = sessions ?: return
        if (groupingBusy || sessionWriteFailed) return
        groupingBusy = true
        scope.launch {
            try {
                val value = withContext(Dispatchers.Default) { current.preview(rows, nowMs(), change) }
                if (value.plan.addition == null && value.plan.correctionsToReset.isEmpty()) {
                    error = "Brak korekt do zmiany."
                } else groupingEdit = value
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = "Nie udało się przygotować podglądu grupowania."
            } finally {
                groupingBusy = false
            }
        }
    }

    fun confirm(value: GroupingEdit) {
        groupingEdit = null
        try {
            check(!sessionWriteFailed)
            saveGrouping(value.apply(checkNotNull(grouping), checkNotNull(sessions), nowMs()))
        } catch (_: Exception) {
            error = "Historia uległa zmianie. Otwórz podgląd ponownie."
        }
    }

    fun saveGrouping(next: JournalGrouping) {
        val current = grouping ?: return
        val rows = sessions ?: return
        if (groupingBusy || current == next) return
        groupingBusy = true
        history.saveGrouping(current, next, rows) { ok ->
            groupingBusy = false
            if (!ok) error = "Nie zapisano grupowania. Sprawdź historię i spróbuj ponownie."
        }
    }

    var preferences by mutableStateOf<JournalPreferences?>(null)
        private set
    var preferencesBusy by mutableStateOf(false)
        private set
    var preferencesError by mutableStateOf<String?>(null)
    fun settings(next: JournalPreferences? = null) {
        if (preferencesBusy) return
        val previous = preferences
        preferencesBusy = true
        scope.launch {
            try {
                preferences = withContext(Dispatchers.Default) {
                    if (next == null) storage.loadJournalPreferences()
                    else {
                        storageLock.withLock { storage.saveJournalPreferences(checkNotNull(previous), next) }
                        next
                    }
                }
                preferencesError = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                preferencesError = if (next == null) "Nie udało się odczytać ustawień Dziennika."
                    else "Nie zapisano ustawień Dziennika."
            } finally { preferencesBusy = false }
        }
    }

    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var saveState by mutableStateOf(ActivitySaveState.IDLE)
        private set
    var editing by mutableStateOf<MusicActivity?>(null)
        private set
    var requestPractice by mutableStateOf<Boolean?>(null)
    var requestNewActivity by mutableStateOf<WidgetShortcut?>(null)
    var initialTemplate by mutableStateOf<WidgetShortcut?>(null)
        private set

    fun edit(item: MusicActivity?, template: WidgetShortcut = WidgetShortcut()) {
        if (busy) return
        editing = item
        initialTemplate = template
        saveState = ActivitySaveState.IDLE
    }

    fun closeEditor() {
        initialTemplate = null
        editing = null
        saveState = ActivitySaveState.IDLE
    }

    fun load() = runOperation { read() }
    fun delete(item: MusicActivity) = runOperation { delete(item) }
    fun save(details: MusicActivityDetails) {
        val previous = editing
        runOperation(saving = true) { save(details, previous) }
    }

    private fun runOperation(saving: Boolean = false, action: ManualJournal.() -> List<MusicActivity>) {
        if (busy) return
        busy = true
        if (saving) saveState = ActivitySaveState.SAVING
        scope.launch {
            try {
                rows = storageLock.withLock { withContext(Dispatchers.Default) { storage.journal().action() } }
                error = null
                if (saving) saveState = ActivitySaveState.SAVED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (saving) saveState = ActivitySaveState.FAILED
                else error = if (rows == null) "Nie udało się odczytać aktywności." else "Nie udało się usunąć aktywności."
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun AppleJournalScreen(model: AppleJournal, active: Boolean, playing: Boolean, backupReady: Boolean) {
    val fit = model.fit
    val manualRows = model.rows
    val fitRows = fit.rows
    val rows = remember(manualRows, fitRows) {
        if (manualRows == null || fitRows == null) null
        else (manualRows + fitRows).sortedByDescending { it.details.startAt }
    }
    val settings = model.preferences
    var showSettings by remember { mutableStateOf(false) }
    val sessions = model.sessions
    var practiceOnly by remember { mutableStateOf(false) }
    var page by remember { mutableStateOf("Podsumowanie") }
    var calendar by remember(practiceOnly, page) { mutableStateOf(false) }
    var day by remember(practiceOnly, page, calendar) { mutableStateOf<Long?>(null) }
    var status by remember(practiceOnly, page, calendar) { mutableIntStateOf(0) }
    val ready = active && !playing && !model.restoring && !model.sessionWriteFailed && sessions != null
    val csvEnabled = ready && !model.backup.busy
    val backupEnabled = ready && backupReady && !model.csv.busy && !model.busy && !fit.busy &&
        !model.preferencesBusy && !model.groupingBusy
    val historyVisible = practiceOnly && page == "Historia"
    val exportCsv = rememberExportAction(model.csv, csvEnabled && historyVisible)
    val exportBackup = rememberExportAction(model.backup, backupEnabled && historyVisible)
    var showBackup by remember { mutableStateOf(false) }
    if (showBackup) AppleBackupDialog(model, backupEnabled && historyVisible && !model.backup.busy, exportBackup) {
        showBackup = false
    }
    val filtering = calendar && (day != null || status != 0)
    val filtered = remember(sessions, day, status) {
        if (!filtering) emptyList() else {
            val zones = mutableMapOf<String, AppleJournalZone>()
            sessions.orEmpty().filter { row ->
                val matches = when (status) {
                    1 -> row.finished && !row.interrupted
                    2 -> row.interrupted
                    else -> true
                }
                matches && (day?.let { selected ->
                    row.includesDay(selected, zones.getOrPut(row.zoneId) { AppleJournalZone(row.zoneId) }::sliceAt)
                } ?: true)
            }
        }
    }
    val grouping = model.grouping
    val groups = rememberGroups(sessions, grouping, active && page != "Podsumowanie") { model.groupingFailed = true }
    val byId = remember(sessions) { sessions.orEmpty().associateBy { it.id } }
    var deleting by remember { mutableStateOf<MusicActivity?>(null) }
    var totals by remember(rows, sessions, practiceOnly, settings) { mutableStateOf<JournalDurations?>(null) }
    var practice by remember(sessions, settings) { mutableStateOf<PracticeOverview?>(null) }
    var music by remember(rows, sessions, settings) { mutableStateOf<MusicTotals?>(null) }
    var analysis by remember(sessions, page, practiceOnly, settings) { mutableStateOf<PracticeAnalysis?>(null) }
    var calculationFailed by remember(rows, sessions, practiceOnly, settings) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(fitRows, fit.screen == FitImportScreen.Closed) {
        if (fit.rows == null && fit.screen == FitImportScreen.Closed && fit.error == null) fit.load()
    }
    LaunchedEffect(model) {
        if (model.preferences == null) model.settings()
        if (model.rows == null) model.load()
        if (model.sessions == null) model.history.load()
    }
    DisposableEffect(model) {
        onDispose {
            model.requestNewActivity = null
            model.requestPractice = null
        }
    }
    LaunchedEffect(model.requestPractice) {
        val practice = model.requestPractice ?: return@LaunchedEffect
        model.requestPractice = null
        if (!showSettings && !showBackup && deleting == null && model.initialTemplate == null &&
            model.groupingEdit == null && fit.screen == FitImportScreen.Closed && fit.editing == null && fit.completing == null) {
            practiceOnly = practice
            page = "Podsumowanie"
        }
    }
    LaunchedEffect(model.requestNewActivity, active, manualRows, model.busy, model.error) {
        val template = model.requestNewActivity ?: return@LaunchedEffect
        if (!active) return@LaunchedEffect
        if (manualRows == null && model.error == null) return@LaunchedEffect
        model.requestNewActivity = null
        if (manualRows != null && !model.busy && model.initialTemplate == null && !showSettings && !showBackup &&
            deleting == null && model.groupingEdit == null && fit.screen == FitImportScreen.Closed &&
            fit.editing == null && fit.completing == null) {
            practiceOnly = false
            model.edit(null, template)
        }
    }
    LaunchedEffect(rows, sessions, practiceOnly, active, retry, page, settings, calendar) {
        if (settings == null || sessions == null || !active || (page == "Historia" && !calendar) || (!practiceOnly && rows == null)) return@LaunchedEffect
        if (practiceOnly && page == "Analiza") {
            calculationFailed = false
            try {
                analysis = withContext(Dispatchers.Default) { model.storage.analyze(sessions, settings.practice) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                calculationFailed = true
            }
            return@LaunchedEffect
        }
        while (true) {
            calculationFailed = false
            val until = try {
                val now = Clock.System.now().toEpochMilliseconds()
                val id = if (practiceOnly) journalZoneId() else settings.musicZone ?: journalZoneId()
                val zone = AppleJournalZone(id)
                if (practiceOnly) {
                    val overview = withContext(Dispatchers.Default) {
                        val today = zone.sliceAt(now).epochDay
                        val month = today + 1 - journalTime(now, id).date.takeLast(2).toInt()
                        val zones = mutableMapOf<String, AppleJournalZone>()
                        playbackOverview(sessions, today, month, settings.practice) { name, at ->
                            zones.getOrPut(name) { AppleJournalZone(name) }.sliceAt(at)
                        }
                    }
                    practice = overview
                    totals = overview.durations
                } else {
                    val all = withContext(Dispatchers.Default) {
                        journalTotals(checkNotNull(rows), sessions, now, id, settings, zone::sliceAt)
                    }
                    music = all
                    totals = JournalDurations(all.todayMs, all.weekMs, all.monthMs, all.totalMs)
                }
                zone.sliceAt(now).untilMs
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                calculationFailed = true
                return@LaunchedEffect
            }
            delay((until - Clock.System.now().toEpochMilliseconds()).coerceAtLeast(1))
        }
    }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Dziennik", Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium)
                Button({ model.edit(null) }, enabled = manualRows != null && !model.busy) { Text("+ Dodaj") }
            }
        }
        model.error?.let { message ->
            item {
                Text(message, color = MaterialTheme.colorScheme.error)
                if (manualRows == null) TextButton(model::load, enabled = !model.busy) { Text("Ponów odczyt aktywności") }
                else TextButton({ model.error = null }) { Text("Zamknij komunikat") }
            }
        }
        fit.error?.let { message -> item {
            Text(message, color = MaterialTheme.colorScheme.error)
            TextButton(fit::load, enabled = !fit.busy) { Text("Ponów odczyt FIT") }
        } }
        model.preferencesError?.let { message -> item {
            Text(message, color = MaterialTheme.colorScheme.error)
            TextButton({ model.settings() }, enabled = !model.preferencesBusy) { Text("Wczytaj ustawienia ponownie") }
        } }
        if (model.sessionReadFailed) item {
            Text("Nie udało się odczytać sesji metronomu.", color = MaterialTheme.colorScheme.error)
            TextButton(model.history::load) { Text("Ponów odczyt sesji") }
        }
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(practiceOnly, { practiceOnly = true }, label = { Text("Metronom") },
                    modifier = Modifier.testTag("journal-practice"))
                FilterChip(!practiceOnly, { practiceOnly = false }, label = { Text("Cała aktywność") })
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("Podsumowanie", "Historia", "Analiza").forEach { label ->
                    FilterChip(page == label, { page = label }, label = { Text(label) },
                        modifier = Modifier.testTag("journal-$label"))
                }
            }
        }
        if ((rows == null && (model.busy || fit.busy)) || (sessions == null && !model.sessionReadFailed)) {
            item { Text("Wczytywanie aktywności…") }
        }
        if (model.groupingFailed) item {
            Text("Nie udało się odczytać grupowania.", color = MaterialTheme.colorScheme.error)
            TextButton(model.history::load) { Text("Ponów odczyt grupowania") }
        }
        if (page == "Historia") {
            if (!practiceOnly) item { AppleFitButton(fit) }
            val activities = if (practiceOnly) emptyList() else rows ?:
                (manualRows.orEmpty() + fitRows.orEmpty()).sortedByDescending { it.details.startAt }
            if (activities.isEmpty() && sessions?.isEmpty() == true && (practiceOnly || rows != null)) {
                item { Text("Brak aktywności muzycznych.", Modifier.testTag("journal-empty")) }
            }
            if (practiceOnly && sessions != null) item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (settings != null) {
                        TextButton({ calendar = !calendar }, Modifier.testTag("journal-calendar")) {
                            Text(if (calendar) "Zamknij kalendarz i wyczyść filtry" else "Kalendarz i filtry")
                        }
                    }
                    AppleExportButton(model.csv, csvEnabled, exportCsv)
                    AppleExportButton(model.backup, backupEnabled) { showBackup = true }
                }
            }
            if (practiceOnly && sessions != null && settings != null) {
                if (calendar) {
                    if (calculationFailed) item {
                        TextButton({ retry++ }) { Text("Ponów odczyt kalendarza") }
                    } else practice?.let { overview ->
                        item {
                            val activeDays = remember(overview, settings) {
                                overview.days.filterValues { it >= settings.practice.activeDayMinutes * 60_000L }.keys
                            }
                            JournalCalendar(overview.today, activeDays, day, { day = it }, status, { status = it })
                        }
                    }
                }
            }
            if (filtering) {
                if (filtered.isEmpty()) item { Text("Brak sesji dla tych filtrów.") }
                journalHistory(model, emptyList(), filtered) {}
            } else if (practiceOnly && grouping != null && groups != null) {
                groupedSessions(model, byId, grouping, groups.groups, playing)
            } else if (!practiceOnly || model.groupingFailed) {
                journalHistory(model, activities, sessions.orEmpty()) { if (!model.busy && !fit.busy) deleting = it }
            }
        } else {
            if (page == "Podsumowanie" && rows != null) item { QuickActivities { model.edit(null, WidgetShortcut(durationMinutes = it)) } }
            if (page == "Podsumowanie" && settings != null) item {
                TextButton({ showSettings = true }, enabled = !model.preferencesBusy) {
                    Text(if (practiceOnly) "Progi · sesja ${settings.practice.minimumSessionSeconds} s · dzień ${settings.practice.activeDayMinutes} min"
                        else "Ustawienia aktywności muzycznej")
                }
            }
            if (calculationFailed) item {
                Text("Nie udało się przeliczyć statystyk.", color = MaterialTheme.colorScheme.error)
                TextButton({ retry++ }) { Text("Spróbuj ponownie") }
            } else if (page == "Analiza") {
                if (practiceOnly && sessions != null) item {
                    analysis?.let { PracticeAnalysisPanel(it) } ?: Text("Wczytywanie analizy…")
                }
                else if (!practiceOnly) music?.let { summary ->
                    item { DurationSummaryCard("Średnia na dzień", summary.averageCalendarDayMs, Modifier.fillMaxWidth()) }
                    item { DurationSummaryCard("Średnia na aktywny dzień", summary.averageActiveDayMs, Modifier.fillMaxWidth()) }
                    item { SummaryCard("Najdłuższa seria dni", summary.dayStreak.longest.toString(), Modifier.fillMaxWidth()) }
                    if (groups != null) item {
                        DurationSummaryCard("Średni czas metronomu na zakończoną sesję",
                            groups.averageCompletedPlaybackMs, Modifier.fillMaxWidth())
                    }
                }
            } else totals?.let { value ->
                item { DurationSummaryCard("Dzisiaj", value.todayMs, Modifier.fillMaxWidth()) }
                item { DurationSummaryCard("Ten tydzień", value.weekMs, Modifier.fillMaxWidth()) }
                item { DurationSummaryCard("Ten miesiąc", value.monthMs, Modifier.fillMaxWidth()) }
                item { DurationSummaryCard("Łącznie", value.totalMs, Modifier.fillMaxWidth()) }
                if (practiceOnly) practice?.let { overview ->
                    item { SummaryCard("Sesje spełniające próg", overview.sessions.toString(), Modifier.fillMaxWidth()) }
                    item { DurationSummaryCard("Średnia sesja", overview.stats.averageSessionMs, Modifier.fillMaxWidth()) }
                    item { DurationSummaryCard("Najlepszy dzień", overview.stats.bestDay?.durationMs,
                        Modifier.fillMaxWidth(), overview.stats.bestDay?.date) }
                    item { ActivityStats(overview.activeDays, overview.stats.currentStreak, overview.stats.longestStreak,
                        overview.days, overview.today) }
                } else music?.let { summary ->
                    summary.currentWeek.goalDays?.let { goal ->
                        item { SummaryCard("Cel tygodniowy", "${summary.currentWeek.activeDays}/$goal dni",
                            Modifier.fillMaxWidth(), "Seria tygodni · ${summary.weekStreak.current}") }
                    }
                    item { ActivityStats(summary.activeDays, summary.dayStreak.current, summary.dayStreak.longest,
                        summary.days.associate { it.date to it.durationMs }, summary.today) }
                }
            }
        }
    }
    if (showSettings && settings != null) {
        if (practiceOnly) StatisticsThresholdDialog(settings.practice, { showSettings = false }) {
            model.settings(settings.copy(practice = it))
        } else JournalMusicSettings(settings, { showSettings = false }) {
            model.settings(it)
            showSettings = false
        }
    }
    AppleFitDialog(fit)
    AppleFitEditors(fit, model.storage)
    model.groupingEdit?.let { edit ->
        if (playing && edit.plan.addition?.kind == GroupingCorrectionKind.FINISH_AFTER) {
            LaunchedEffect(edit) { model.groupingEdit = null }
        } else GroupingPreviewDialog(edit.plan.before, edit.plan.after, edit.plan.correctionsToReset.size,
            close = { model.groupingEdit = null }, confirm = { model.confirm(edit) })
    }
    model.initialTemplate?.let { template ->
        ManualActivityDialog(model.editing, template.durationMinutes, template.category, template.instrument,
            saveState = model.saveState, save = model::save, close = model::closeEditor,
            pickers = { current, start, setDate, setTime -> AppleActivityPickers(current, start, setDate, setTime) })
    }
    deleting?.let { row ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Usunąć aktywność?") },
            confirmButton = { TextButton({
                if (row.details.source == MusicActivitySource.FIT) fit.delete(row) else model.delete(row)
                deleting = null
            }) { Text("Usuń") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Anuluj") } })
    }
}

@Composable
private fun ActivityStats(activeDays: Int, streak: Int, longest: Int, days: Map<Long, Long>, today: Long) {
    var period by remember { mutableStateOf(StatisticsPeriod.DAYS_7) }
    SummaryCard("Aktywne dni", activeDays.toString(), Modifier.fillMaxWidth())
    SummaryCard("Aktualna seria dni", streak.toString(), Modifier.fillMaxWidth(), "Najdłuższa · $longest")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        StatisticsPeriod.entries.forEach { option ->
            FilterChip(period == option, { period = option }, label = {
                Text(when (option) {
                    StatisticsPeriod.DAYS_7 -> "7 dni"
                    StatisticsPeriod.DAYS_30 -> "30 dni"
                    StatisticsPeriod.WEEKS_12 -> "12 tygodni"
                })
            })
        }
    }
    val bars = remember(days, period, today) {
        PracticeStatsCore.chart(days, period, today) {
            Instant.fromEpochMilliseconds(it * 86_400_000L).toString().substringBefore('T').takeLast(5)
                .split('-').reversed().joinToString(".")
        }
    }
    PracticeBarChart(bars, if (period == StatisticsPeriod.WEEKS_12) "min/tydzień" else "min/dzień")
}

internal fun journalDate(at: Long, zone: String): String {
    val local = journalTime(at, zone)
    return local.date.split('-').reversed().joinToString(".") + " " + local.time.take(5)
}

// Both sources are newest first. Merge them without making playback entries editable.
private fun androidx.compose.foundation.lazy.LazyListScope.journalHistory(
    model: AppleJournal, activities: List<MusicActivity>, sessions: List<PlaybackSummary>, delete: (MusicActivity) -> Unit,
) {
    var index = 0
    fun activitiesUntil(time: Long) {
        val start = index
        while (index < activities.size && activities[index].details.startAt >= time) index++
        if (index > start) items(activities.subList(start, index), key = { it.id }) { row ->
            val date = remember(row) { journalDate(row.details.startAt, row.details.zoneId) }
            JournalActivityCard(row, date, edit = {
                if (row.details.source == MusicActivitySource.FIT) model.fit.editing = row else model.edit(row)
            }, delete = { delete(row) }, complete = { model.fit.completing = row })
        }
    }
    for (row in sessions) {
        activitiesUntil(row.startedAt)
        item(key = "playback-" + row.id) {
            val date = remember(row) { journalDate(row.startedAt, row.zoneId) }
            val status = when {
                row.interrupted -> " · przerwana"
                !row.finished -> " · ostatni zapis"
                else -> ""
            }
            DurationSummaryCard("Metronom · $date$status", row.durationMs, Modifier.fillMaxWidth())
        }
    }
    activitiesUntil(Long.MIN_VALUE)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppleActivityPickers(current: JournalTime, start: JournalTime,
    setDate: (String) -> Unit, setTime: (String) -> Unit) {
    var calendar by remember { mutableStateOf(false) }
    var clock by remember { mutableStateOf(false) }
    FlowRow {
        TextButton({ calendar = true }) { Text("Wybierz datę") }
        TextButton({ clock = true }) { Text("Wybierz godzinę") }
    }
    if (calendar) {
        fun midnight(date: String) = Instant.parse(date + "T00:00:00Z").toEpochMilliseconds()
        val initial = runCatching { midnight(current.date) }.getOrElse { midnight(start.date) }
        val year = Instant.fromEpochMilliseconds(initial).toString().substringBefore('-').toIntOrNull()
        val state = rememberDatePickerState(initialSelectedDateMillis =
            initial.takeIf { year != null && year in DatePickerDefaults.YearRange })
        DatePickerDialog(onDismissRequest = { calendar = false }, confirmButton = {
            TextButton({
                state.selectedDateMillis?.let { setDate(Instant.fromEpochMilliseconds(it).toString().substringBefore('T')) }
                calendar = false
            }, enabled = state.selectedDateMillis != null) { Text("Zastosuj") }
        }, dismissButton = { TextButton({ calendar = false }) { Text("Anuluj") } }) { DatePicker(state) }
    }
    if (clock) {
        val valid = Regex("([01][0-9]|2[0-3]):[0-5][0-9](:[0-5][0-9])?")
        val time = current.time.takeIf { valid.matches(it) } ?: start.time
        val state = rememberTimePickerState(time.take(2).toInt(), time.substring(3, 5).toInt(), is24Hour = true)
        AlertDialog(onDismissRequest = { clock = false }, text = { TimeInput(state) },
            confirmButton = { TextButton({
                setTime(state.hour.toString().padStart(2, '0') + ":" + state.minute.toString().padStart(2, '0'))
                clock = false
            }) { Text("Zastosuj") } },
            dismissButton = { TextButton({ clock = false }) { Text("Anuluj") } })
    }
}
