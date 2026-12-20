package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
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

internal fun MusicActivityKind.label() = when (this) {
    MusicActivityKind.LESSON -> "Lekcja"
    MusicActivityKind.INDIVIDUAL_PRACTICE -> "Ćwiczenie indywidualne"
    MusicActivityKind.ENSEMBLE_REHEARSAL -> "Próba zespołowa"
    MusicActivityKind.CONCERT -> "Koncert"
    MusicActivityKind.OTHER -> "Inne"
}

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
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp)) {
                Text(activity.details.kind.label(), style = MaterialTheme.typography.titleMedium)
                Text(historyDate(activity.details.startAt, ZoneId.of(activity.details.zoneId)))
                Text(dailyPracticeDuration(activity.details.timerDurationMs))
                if (activity.details.source == MusicActivitySource.FIT && activity.details.intervals.isEmpty()) {
                    Text("Podsumowanie FIT • poza łącznym czasem ćwiczeń")
                }
                activity.details.instrument?.let { Text(it) }
                activity.details.note?.let { Text(it) }
                Row {
                    if (activity.details.source == MusicActivitySource.FIT) {
                        TextButton({ editingId = activity.id }) { Text("Edytuj") }
                        if (activity.details.intervals.isEmpty()) {
                            TextButton({
                                intervalEditor.open(activity)
                                completingId = activity.id
                            }) { Text("Uzupełnij przedziały") }
                        }
                    }
                    if (activity.details.source == MusicActivitySource.MANUAL && activity.details.intervals.size == 1 && activity.details.timerDurationMs % 1000L == 0L && activity.details.startAt % 1000L == 0L) TextButton({ editingId = activity.id }) { Text("Edytuj") }
                    TextButton({ deletingId = activity.id }) { Text("Usuń") }
                }
            }
        }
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

internal enum class ActivitySaveState { IDLE, SAVING, SAVED, FAILED }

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
    val initial = activity?.details
    val zone = initial?.zoneId?.let(ZoneId::of) ?: ZoneId.systemDefault()
    val initialMinutes = template?.durationMinutes ?: 30
    val start = initial?.startAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
        ?: Instant.now().minusSeconds(initialMinutes * 60L).atZone(zone).toLocalDateTime().withSecond(0).withNano(0)
    var kind by rememberSaveable(activity?.id) { mutableStateOf((initial?.kind ?: template?.category ?: MusicActivityKind.INDIVIDUAL_PRACTICE).name) }
    var date by rememberSaveable(activity?.id) { mutableStateOf(start.toLocalDate().toString()) }
    var time by rememberSaveable(activity?.id) { mutableStateOf(start.toLocalTime().withNano(0).toString()) }
    var autoStart by rememberSaveable(activity?.id) { mutableStateOf(initial == null) }
    var hours by rememberSaveable(activity?.id) { mutableStateOf(((initial?.timerDurationMs ?: initialMinutes * 60_000L) / 3_600_000).toString()) }
    var minutes by rememberSaveable(activity?.id) { mutableStateOf((((initial?.timerDurationMs ?: initialMinutes * 60_000L) / 60_000) % 60).toString()) }
    fun updateStart() {
        if (!autoStart) return
        val h = hours.toIntOrNull()?.takeIf { it in 0..168 } ?: return
        val m = minutes.toIntOrNull()?.takeIf { it in 0..59 } ?: return
        val from = Instant.now().minusSeconds(3600L * h + 60L * m).atZone(zone).withSecond(0).withNano(0)
        date = from.toLocalDate().toString()
        time = from.toLocalTime().toString()
    }
    val remainder = (initial?.timerDurationMs ?: 0L) % 60_000L
    var instrument by rememberSaveable(activity?.id) { mutableStateOf(initial?.instrument ?: template?.instrument.orEmpty()) }
    var note by rememberSaveable(activity?.id) { mutableStateOf(initial?.note.orEmpty()) }
    val details = runCatching {
        val local = LocalDateTime.of(LocalDate.parse(date), LocalTime.parse(time))
        val offsets = zone.rules.getValidOffsets(local)
        require(offsets.size == 1)
        val from = local.toInstant(offsets.single()).toEpochMilli()
        val hourValue = hours.toLong().also { require(it in 0..168) }
        val minuteValue = minutes.toLong().also { require(it in 0..59) }
        val duration = (hourValue * 60 + minuteValue) * 60_000 + remainder
        require(duration in 1..604_800_000)
        MusicActivityDetails.manual(MusicActivityKind.valueOf(kind), from, Math.addExact(from, duration), zone.id, instrument, note)
    }.getOrNull()
    val endsInFuture = details?.endAt?.let { it > System.currentTimeMillis() } == true
    val context = LocalContext.current
    val editor: MusicActivitySaveViewModel = viewModel()
    val saveState by editor.state.collectAsStateWithLifecycle()
    val saving = saveState == ActivitySaveState.SAVING
    LaunchedEffect(saveState) {
        if (saveState == ActivitySaveState.SAVED) { editor.reset(); close() }
    }
    fun dismiss() { if (!saving) { editor.reset(); close() } }
    AlertDialog(onDismissRequest = ::dismiss, title = { Text(if (activity == null) "Dodaj aktywność" else "Edytuj aktywność") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MusicActivityKind.entries.forEach { item -> FilterChip(kind == item.name, { kind = item.name }, label = { Text(item.label()) }) }
            }
            OutlinedTextField(date, { autoStart = false; date = it }, label = { Text("Data RRRR-MM-DD") }, singleLine = true)
            OutlinedTextField(time, { autoStart = false; time = it }, label = { Text("Godzina GG:MM") }, singleLine = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(hours, { hours = it; updateStart() }, Modifier.weight(1f), label = { Text("Godziny") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                OutlinedTextField(minutes, { minutes = it; updateStart() }, Modifier.weight(1f), label = { Text("Minuty") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(15, 30, 45, 60).forEach { amount -> TextButton({ hours = (amount / 60).toString(); minutes = (amount % 60).toString(); updateStart() }) { Text("$amount min") } }
            }
            Row {
                TextButton({ android.app.DatePickerDialog(context, { _, y, m, d -> autoStart = false; date = LocalDate.of(y, m + 1, d).toString() },
                    runCatching { LocalDate.parse(date).year }.getOrDefault(start.year), runCatching { LocalDate.parse(date).monthValue - 1 }.getOrDefault(start.monthValue - 1),
                    runCatching { LocalDate.parse(date).dayOfMonth }.getOrDefault(start.dayOfMonth)).show() }) { Text("Wybierz datę") }
                TextButton({ val selected = runCatching { LocalTime.parse(time) }.getOrDefault(start.toLocalTime())
                    android.app.TimePickerDialog(context, { _, h, m -> autoStart = false; time = LocalTime.of(h, m).toString() }, selected.hour, selected.minute, true).show() }) { Text("Wybierz godzinę") }
            }
            OutlinedTextField(instrument, { instrument = it }, label = { Text("Instrument (opcjonalnie)") })
            OutlinedTextField(note, { note = it }, label = { Text("Notatka (opcjonalnie)") })
            if (details == null) Text("Sprawdź datę, godzinę i czas. Godzina musi istnieć jednoznacznie w strefie $zone.", color = MaterialTheme.colorScheme.error)
            if (saveState == ActivitySaveState.FAILED) Text("Nie udało się zapisać aktywności. Spróbuj ponownie.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        Column {
        if (endsInFuture) Text("Aktywność nie może kończyć się w przyszłości.", color = MaterialTheme.colorScheme.error)
        else details?.let { Text("$time – ${Instant.ofEpochMilli(it.endAt).atZone(zone).toLocalTime().withNano(0)}") }
        TextButton({ details?.takeIf { it.endAt <= System.currentTimeMillis() }?.let { editor.save(data, it, activity?.id) } },
        enabled = details != null && !endsInFuture && !saving && saveState != ActivitySaveState.SAVED) { Text(if (saving) "Zapisywanie…" else "Zapisz") } } },
        dismissButton = { TextButton(::dismiss, enabled = !saving) { Text("Anuluj") } })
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
    var zone by rememberSaveable { mutableStateOf(value.zone.id) }
    var day by rememberSaveable { mutableStateOf(value.activeDayMinutes.toString()) }
    var goal by rememberSaveable { mutableStateOf((value.weeklyGoalDays ?: 5).toString()) }
    var enabled by rememberSaveable { mutableStateOf(value.weeklyGoalDays != null) }
    val result = runCatching { MusicStatisticsPreferences(ZoneId.of(zone), day.toInt(), if (enabled) goal.toInt() else null) }.getOrNull()
    AlertDialog(onDismissRequest = close, title = { Text("Statystyki muzyczne") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            OutlinedTextField(day, { day = it }, label = { Text("Aktywny dzień, minuty") })
            OutlinedTextField(zone, { zone = it }, label = { Text("Strefa czasowa, np. Europe/Warsaw") })
            Row { Text("Cel tygodniowy"); Switch(enabled, { enabled = it }) }
            if (enabled) OutlinedTextField(goal, { goal = it }, label = { Text("Aktywne dni (1–7)") })
            if (result == null) Text("Sprawdź ustawienia.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = { TextButton({ result?.let(save) }, enabled = result != null) { Text("Zapisz") } },
        dismissButton = { TextButton(close) { Text("Anuluj") } })
}

@Composable
internal fun GroupingPreviewDialog(preview: PracticeGroupingPreview, close: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text("Potwierdź zmianę grupowania") }, text = {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Przed")
            preview.before.forEach { Text("${it.playbackIds.size} odtw. · ${dailyPracticeDuration(it.playbackMs)} · ${Instant.ofEpochMilli(it.startedAt)}") }
            Text("Po")
            preview.after.forEach { Text("${it.playbackIds.size} odtw. · ${dailyPracticeDuration(it.playbackMs)} · ${Instant.ofEpochMilli(it.startedAt)}") }
            if (preview.resetCount > 0) Text("Resetowane korekty: ${preview.resetCount}")
        }
    }, confirmButton = { TextButton(confirm) { Text("Zastosuj") } }, dismissButton = { TextButton(close) { Text("Anuluj") } })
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
    var kind by rememberSaveable(activity.id) { mutableStateOf(activity.details.kind.name) }
    var instrument by rememberSaveable(activity.id) { mutableStateOf(activity.details.instrument.orEmpty()) }
    var note by rememberSaveable(activity.id) { mutableStateOf(activity.details.note.orEmpty()) }
    val editor: MusicActivitySaveViewModel = viewModel()
    val state by editor.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) { if (state == ActivitySaveState.SAVED) { editor.reset(); close() } }
    val saving = state == ActivitySaveState.SAVING
    AlertDialog(onDismissRequest = { if (!saving) { editor.reset(); close() } }, title = { Text("Edytuj aktywność FIT") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MusicActivityKind.entries.forEach { item ->
                        FilterChip(kind == item.name, { kind = item.name }, label = { Text(item.label()) }, enabled = !saving)
                    }
                }
                OutlinedTextField(instrument, { instrument = it.take(120) }, label = { Text("Instrument") }, enabled = !saving)
                OutlinedTextField(note, { note = it.take(2000) }, label = { Text("Notatka") }, enabled = !saving)
                if (state == ActivitySaveState.FAILED) Text("Nie udało się zapisać zmian.")
            }
        },
        confirmButton = { TextButton({
            editor.save(data, activity.details.copy(kind = MusicActivityKind.valueOf(kind),
                instrument = instrument.trim().ifEmpty { null }, note = note.trim().ifEmpty { null }), activity.id)
        }, enabled = !saving) { Text("Zapisz") } },
        dismissButton = { TextButton({ editor.reset(); close() }, enabled = !saving) { Text("Anuluj") } })
}

@Composable
private fun FitIntervalDialog(
    activity: MusicActivity,
    data: AppData,
    editor: FitIntervalSaveViewModel,
    close: () -> Unit,
) {
    var text by rememberSaveable(activity.id) { mutableStateOf("") }
    var message by rememberSaveable(activity.id) { mutableStateOf<String?>(null) }
    val state by editor.state.collectAsStateWithLifecycle()
    val saving = state == ActivitySaveState.SAVING
    LaunchedEffect(state) { if (state == ActivitySaveState.SAVED) close() }
    val origin by produceState<FitActivityOrigin?>(null, activity.id) {
        value = runCatching { data.fitOrigin(activity.id) }.getOrNull()
    }
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text("Uzupełnij przedziały") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Podaj każdy przedział w osobnym wierszu jako początek i koniec w sekundach od początku aktywności, np. 0-60.")
                Text("Raportowany czas aktywny: ${dailyPracticeDuration(activity.details.timerDurationMs)}")
                origin?.let {
                    Text("Raportowany czas całkowity: ${dailyPracticeDuration(it.reportedElapsedMs)}")
                    Text("Przyczyna: ${fitReason(it.summaryReasonCode)}")
                }
                OutlinedTextField(text, { text = it }, label = { Text("Przedziały w sekundach") }, enabled = !saving)
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (state == ActivitySaveState.FAILED) Text("Przedziały muszą mieścić się w czasie aktywności i odpowiadać raportowanemu czasowi.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton({
            val intervals = runCatching {
                text.lineSequence().filter { it.isNotBlank() }.map { line ->
                    val values = line.split("-")
                    require(values.size == 2)
                    val start = Math.addExact(activity.details.startAt, Math.multiplyExact(values[0].trim().toLong(), 1000))
                    val end = Math.addExact(activity.details.startAt, Math.multiplyExact(values[1].trim().toLong(), 1000))
                    MusicActivityInterval(start, end)
                }.toList().also { require(it.isNotEmpty()) }
            }.getOrNull()
            if (intervals == null) message = "Sprawdź zapis przedziałów."
            else {
                editor.save(data, activity, intervals)
            }
        }, enabled = !saving) { Text("Zapisz") } },
        dismissButton = { TextButton(close, enabled = !saving) { Text("Anuluj") } })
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
