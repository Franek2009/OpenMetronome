package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.*
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import org.openmetronome.data.*
import org.openmetronome.domain.model.*
import org.openmetronome.widget.WidgetShortcut

private val historyDateFormat = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
internal fun historyDate(timestamp: Long, zone: ZoneId): String =
    historyDateFormat.format(Instant.ofEpochMilli(timestamp).atZone(zone))

@Composable
internal fun MusicActivityHistory(data: AppData) {
    var retry by remember { mutableIntStateOf(0) }
    val source = remember(data, retry) {
        data.musicActivities.map<List<MusicActivity>, Result<List<MusicActivity>>> { Result.success(it) }
            .catch { error -> if (error is kotlinx.coroutines.CancellationException) throw error else emit(Result.failure(error)) }
    }
    val result by source.collectAsStateWithLifecycle(initialValue = null)
    val activities = result?.getOrNull().orEmpty()
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var completingId by rememberSaveable { mutableStateOf<String?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val editing = activities.firstOrNull { it.id == editingId }
    val intervalEditor: FitIntervalSaveViewModel = viewModel()
    OutlinedButton({ adding = true }) { Text("+ Dodaj aktywność") }
    FitImportEntry(data)
    when {
        result == null -> Text("Wczytywanie aktywności…")
        result?.isFailure == true -> TextButton({ retry++ }) { Text("Ponów odczyt aktywności") }
        activities.isEmpty() -> Text("Brak aktywności muzycznych.")
    }
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
      items(activities, key = { it.id }) { activity ->
        JournalActivityCard(activity, historyDate(activity.details.startAt, ZoneId.of(activity.details.zoneId)),
            edit = { editingId = activity.id }, delete = { deletingId = activity.id },
            complete = { intervalEditor.open(activity); completingId = activity.id })
      }
    }
    if (adding || editing?.details?.source == MusicActivitySource.MANUAL) ActivityDialog(editing, data) { adding = false; editingId = null }
    if (editing?.details?.source == MusicActivitySource.FIT) FitActivityEditDialog(editing, data) { editingId = null }
    val completing = intervalEditor.activity?.takeIf { it.id == completingId }
        ?: activities.firstOrNull { it.id == completingId }
    completing?.let { activity ->
        FitIntervalDialog(activity, data, intervalEditor) {
            completingId = null
            intervalEditor.reset()
        }
    }
    deletingId?.let { id -> AlertDialog(onDismissRequest = { deletingId = null }, title = { Text("Usunąć aktywność?") },
        confirmButton = { TextButton({ data.deleteMusicActivity(id); deletingId = null }) { Text("Usuń") } },
        dismissButton = { TextButton({ deletingId = null }) { Text("Anuluj") } }) }
}

internal class MusicActivitySaveViewModel : ViewModel() {
    val state = MutableStateFlow(ActivitySaveState.IDLE)

    fun save(data: AppData, details: MusicActivityDetails, id: String?) {
        if (state.value == ActivitySaveState.SAVING) return
        state.value = ActivitySaveState.SAVING
        viewModelScope.launch {
            try {
                data.saveMusicActivity(details, id)
                state.value = ActivitySaveState.SAVED
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.value = ActivitySaveState.FAILED
            }
        }
    }

    fun reset() { state.value = ActivitySaveState.IDLE }
}

@Composable
internal fun ActivityDialog(activity: MusicActivity?, data: AppData, template: WidgetShortcut? = null, close: () -> Unit) {
    DisposableEffect(data) {
        data.activityEditorVisible.value = true
        onDispose { data.activityEditorVisible.value = false }
    }
    val context = LocalContext.current
    val editor: MusicActivitySaveViewModel = viewModel()
    val saveState by editor.state.collectAsStateWithLifecycle()
    ManualActivityDialog(
        activity = activity, initialMinutes = template?.durationMinutes ?: 30,
        initialKind = template?.category ?: MusicActivityKind.INDIVIDUAL_PRACTICE,
        initialInstrument = template?.instrument.orEmpty(), saveState = saveState,
        save = { editor.save(data, it, activity?.id) }, close = { editor.reset(); close() },
        pickers = { current, start, setDate, setTime ->
            val fallback = LocalDateTime.of(LocalDate.parse(start.date), LocalTime.parse(start.time))
            Row {
                TextButton({ android.app.DatePickerDialog(context, { _, y, m, d -> setDate(LocalDate.of(y, m + 1, d).toString()) },
                    runCatching { LocalDate.parse(current.date).year }.getOrDefault(fallback.year), runCatching { LocalDate.parse(current.date).monthValue - 1 }.getOrDefault(fallback.monthValue - 1),
                    runCatching { LocalDate.parse(current.date).dayOfMonth }.getOrDefault(fallback.dayOfMonth)).show() }) { Text("Wybierz datę") }
                TextButton({ val selected = runCatching { LocalTime.parse(current.time) }.getOrDefault(fallback.toLocalTime())
                    android.app.TimePickerDialog(context, { _, h, m -> setTime(LocalTime.of(h, m).toString()) }, selected.hour, selected.minute, true).show() }) { Text("Wybierz godzinę") }
            }
        },
    )
}

@Composable
internal fun GroupingSettings(data: AppData) {
    val gap by data.settings.groupingGap.collectAsStateWithLifecycle(initialValue = PracticeGroupingGap.DEFAULT)
    val music by data.settings.musicStatistics.collectAsStateWithLifecycle(initialValue = null)
    var open by rememberSaveable { mutableStateOf(false) }
    var reset by rememberSaveable { mutableStateOf(false) }
    var preview by remember { mutableStateOf<PracticeGroupingPreview?>(null) }
    val scope = rememberCoroutineScope()
    Text("Grupowanie sesji", style = MaterialTheme.typography.titleMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PracticeGroupingGap.entries.forEach { value -> FilterChip(value == gap, { data.savePracticeGroupingGap(value) },
            label = { Text(value.minutes?.let { "$it min" } ?: "Wyłączone") }) }
    }
    TextButton({ open = true }) { Text("Ustawienia aktywności muzycznej") }
    TextButton({ scope.launch { runCatching { data.previewPracticeGrouping(PracticeGroupingChange.ResetAll, Instant.now()) }
        .onSuccess { preview = it; reset = true }.onFailure { data.error.value = "Nie udało się przygotować podglądu." } } }) { Text("Resetuj korekty grupowania") }
    if (open) MusicSettingsDialog(music ?: MusicStatisticsPreferences(), { open = false }) { data.saveMusicStatisticsPreferences(it); open = false }
    if (reset && preview != null) GroupingPreviewDialog(preview!!, { reset = false }, { data.applyPracticeGrouping(preview!!); reset = false })
}

@Composable
private fun MusicSettingsDialog(value: MusicStatisticsPreferences, close: () -> Unit, save: (MusicStatisticsPreferences) -> Unit) {
    JournalMusicSettings(JournalPreferences(musicZone = value.zone.id, musicDayMinutes = value.activeDayMinutes,
        weeklyGoalDays = value.weeklyGoalDays), close) {
        save(MusicStatisticsPreferences(ZoneId.of(it.musicZone), it.musicDayMinutes, it.weeklyGoalDays))
    }
}

@Composable
internal fun GroupingPreviewDialog(preview: PracticeGroupingPreview, close: () -> Unit, confirm: () -> Unit) {
    GroupingPreviewDialog(preview.before, preview.after, preview.resetCount, close, confirm)
}

@Composable
internal fun GroupedHistory(data: AppData, sessions: List<PracticeHistoryPlayback>,
    grouping: Result<PracticeGroupingSummary>?, retryGrouping: () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<PracticeGroupingPreview?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun change(action: PracticeGroupingChange) {
        scope.launch {
            runCatching { data.previewPracticeGrouping(action, Instant.now()) }
                .onSuccess { preview = it }.onFailure { data.error.value = "Nie udało się przygotować zmiany grupowania." }
        }
    }
    if (grouping == null) Text("Wczytywanie sesji…")
    if (grouping?.isFailure == true) TextButton(retryGrouping) { Text("Ponów odczyt sesji") }
    val groups = grouping?.getOrNull()?.groups.orEmpty()
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)) {
      items(groups.size, key = { groups[groups.lastIndex - it].playbackIds.first() }) { reverseIndex ->
        val index = groups.lastIndex - reverseIndex
        val group = groups[index]
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                TextButton({ expanded = if (expanded == group.playbackIds.first()) null else group.playbackIds.first() }) {
                    Text("${historyDate(group.startedAt, ZoneId.systemDefault())} · ${group.playbackIds.size} odtw.")
                }
                Text("Odtwarzanie: ${dailyPracticeDuration(group.playbackMs)} · rozpiętość: ${dailyPracticeDuration(group.spanMs)}")
                if (expanded == group.playbackIds.first()) {
                    group.playbackIds.forEachIndexed { i, id ->
                        sessions.firstOrNull { it.id == id }?.let { session ->
                            TextButton({ selectedId = session.id }) {
                                Text("${historyDate(session.startedAt, ZoneId.of(session.zoneId))} · ${dailyPracticeDuration(session.durationMs)}")
                            }
                            if (i > 0) TextButton({ change(PracticeGroupingChange.SplitBefore(id)) }) { Text("Rozdziel przed odtworzeniem") }
                        }
                    }
                    Row {
                        if (index > 0) TextButton({ change(PracticeGroupingChange.Join(groups[index - 1].playbackIds.last(), group.playbackIds.first())) }) { Text("Połącz z poprzednią") }
                        TextButton({ change(PracticeGroupingChange.ResetGroup(group.playbackIds.first())) }) { Text("Resetuj") }
                    }
                }
            }
        }
      }
    }
    if (groups.isEmpty() && grouping?.isSuccess == true) Text("Brak odtworzeń.")
    sessions.firstOrNull { it.id == selectedId }?.let { session ->
        val details by produceState<Result<PracticeHistoryDetails?>?>(null, session) {
            value = try { Result.success(data.practiceDetails(session)) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { Result.failure(error) }
        }
        val stored = details?.getOrNull()
        val config = remember(stored?.config) { stored?.config?.let { runCatching { ConfigCodec.decode(it) }.getOrNull() } }
        val timeline = remember(stored?.timeline, session.durationMs) {
            stored?.timeline?.let { runCatching { SessionTimelineCodec.decode(it, session.durationMs) } }
        }
        AlertDialog(onDismissRequest = { selectedId = null }, title = { Text("Szczegóły odtworzenia") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(dailyPracticeDuration(session.durationMs))
                Text("Strefa: ${session.zoneId}")
                config?.let { Text("${it.effectiveBpmLabel} BPM · ${it.timeSignature.numerator}/${it.timeSignature.denominator}") }
                Text(when { details == null -> "Wczytywanie przebiegu…"; details?.isFailure == true || timeline?.isFailure == true -> "Nie udało się odczytać przebiegu."
                    timeline?.getOrNull()?.complete == true -> "Pełny zapis zmian konfiguracji"; else -> "Brak pełnego przebiegu konfiguracji." })
                timeline?.getOrNull()?.changes?.take(50)?.forEach { change ->
                    val item = ConfigCodec.decode(change.config)
                    Text("${dailyPracticeDuration(change.offsetMs)} · ${item.effectiveBpmLabel} BPM")
                }
            }
        }, confirmButton = { TextButton({ selectedId = null }) { Text("Zamknij") } })
    }
    preview?.let { value -> GroupingPreviewDialog(value, { preview = null }, {
        data.applyPracticeGrouping(value)
        preview = null
    }) }
}


@Composable
private fun FitActivityEditDialog(activity: MusicActivity, data: AppData, close: () -> Unit) {
    val editor: MusicActivitySaveViewModel = viewModel()
    val state by editor.state.collectAsStateWithLifecycle()
    FitDescriptionDialog(activity, state, { editor.reset(); close() }) { editor.save(data, it, activity.id) }
}

@Composable
private fun FitIntervalDialog(
    activity: MusicActivity,
    data: AppData,
    editor: FitIntervalSaveViewModel,
    close: () -> Unit,
) {
    val state by editor.state.collectAsStateWithLifecycle()
    val origin by produceState<FitActivityOrigin?>(null, activity.id) {
        value = runCatching { data.fitOrigin(activity.id) }.getOrNull()
    }
    FitIntervalsDialog(activity, state, origin?.reportedElapsedMs, origin?.let { fitReason(it.summaryReasonCode) },
        close) { editor.save(data, activity, it) }
}

private fun fitReason(code: Int?) = when (code) {
    1 -> "Brak granic timera"
    2 -> "Niejednoznaczny timer"
    3 -> "Nakładające się sesje"
    4 -> "Rozbieżny koniec podsumowania"
    5 -> "Rozbieżna suma czasu"
    6 -> "Zbyt wiele przedziałów"
    else -> "Nieznana"
}


internal class FitIntervalSaveViewModel : ViewModel() {
    val state = MutableStateFlow(ActivitySaveState.IDLE)

    // Room cannot emit the history while the interval save holds its transaction.
    var activity: MusicActivity? = null
        private set

    fun open(activity: MusicActivity) {
        this.activity = activity
    }

    fun save(data: AppData, activity: MusicActivity, intervals: List<MusicActivityInterval>) {
        if (state.value == ActivitySaveState.SAVING) return
        open(activity)
        state.value = ActivitySaveState.SAVING
        viewModelScope.launch {
            try {
                data.completeFitSummary(activity.id, intervals, 1000)
                state.value = ActivitySaveState.SAVED
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                state.value = ActivitySaveState.FAILED
            }
        }
    }

    fun reset() {
        activity = null
        state.value = ActivitySaveState.IDLE
    }
}
