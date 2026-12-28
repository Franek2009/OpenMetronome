package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.*
import org.openmetronome.data.*
import org.openmetronome.domain.model.*

/** The coordinator outlives tab changes. A successful disk write precedes every list update. */
internal class AppleJournal(private val scope: CoroutineScope, private val storage: AppleStorage) {
    var rows by mutableStateOf<List<MusicActivity>?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var saveState by mutableStateOf(ActivitySaveState.IDLE)
        private set
    var editing by mutableStateOf<MusicActivity?>(null)
        private set
    var initialMinutes by mutableIntStateOf(0)
        private set

    fun edit(item: MusicActivity?, minutes: Int = 30) {
        if (busy) return
        editing = item
        initialMinutes = minutes
        saveState = ActivitySaveState.IDLE
    }

    fun closeEditor() {
        initialMinutes = 0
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
                rows = withContext(Dispatchers.Default) { storage.journal().action() }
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
internal fun AppleJournalScreen(model: AppleJournal, active: Boolean) {
    val rows = model.rows
    var history by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<MusicActivity?>(null) }
    var totals by remember(rows) { mutableStateOf<MusicTotals?>(null) }
    var calculationFailed by remember(rows) { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(model) { if (model.rows == null) model.load() }
    LaunchedEffect(rows, active, retry) {
        if (rows == null || !active) return@LaunchedEffect
        while (true) {
            calculationFailed = false
            val until = try {
                val now = Clock.System.now().toEpochMilliseconds()
                val id = journalZoneId()
                val zone = AppleJournalZone(id)
                totals = withContext(Dispatchers.Default) { manualJournalTotals(rows, now, id, zone::sliceAt) }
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
                Button({ model.edit(null) }, enabled = rows != null && !model.busy) { Text("+ Dodaj") }
            }
        }
        model.error?.let { message ->
            item {
                Text(message, color = MaterialTheme.colorScheme.error)
                if (rows == null) TextButton(model::load, enabled = !model.busy) { Text("Ponów odczyt aktywności") }
                else TextButton({ model.error = null }) { Text("Zamknij komunikat") }
            }
        }
        if (rows == null) {
            if (model.busy) item { Text("Wczytywanie aktywności…") }
            return@LazyColumn
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!history, { history = false }, label = { Text("Podsumowanie") })
                FilterChip(history, { history = true }, label = { Text("Historia") })
            }
            Text("Aktywności wpisane ręcznie", style = MaterialTheme.typography.labelLarge)
        }
        if (history) {
            if (rows.isEmpty()) item { Text("Brak aktywności muzycznych.") }
            items(rows, key = { it.id }) { row ->
                val date = remember(row) {
                    val local = journalTime(row.details.startAt, row.details.zoneId)
                    local.date.split('-').reversed().joinToString(".") + " " + local.time.take(5)
                }
                JournalActivityCard(row, date, edit = { model.edit(row) }, delete = { if (!model.busy) deleting = row })
            }
        } else {
            item { QuickActivities { model.edit(null, it) } }
            if (calculationFailed) item {
                Text("Nie udało się przeliczyć statystyk.", color = MaterialTheme.colorScheme.error)
                TextButton({ retry++ }) { Text("Spróbuj ponownie") }
            } else totals?.let { value ->
                item { DurationSummaryCard("Dzisiaj", value.todayMs, Modifier.fillMaxWidth()) }
                item { DurationSummaryCard("Ten tydzień", value.weekMs, Modifier.fillMaxWidth()) }
                item { DurationSummaryCard("Ten miesiąc", value.monthMs, Modifier.fillMaxWidth()) }
                item { DurationSummaryCard("Łącznie", value.totalMs, Modifier.fillMaxWidth()) }
            }
        }
    }
    if (model.initialMinutes > 0) ManualActivityDialog(model.editing, model.initialMinutes,
        saveState = model.saveState, save = model::save, close = model::closeEditor,
        pickers = { current, start, setDate, setTime -> AppleActivityPickers(current, start, setDate, setTime) })
    deleting?.let { row ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Usunąć aktywność?") },
            confirmButton = { TextButton({ model.delete(row); deleting = null }) { Text("Usuń") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Anuluj") } })
    }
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
