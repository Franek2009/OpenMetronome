package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlin.time.Clock
import org.openmetronome.data.*
import org.openmetronome.domain.model.*

fun MusicActivityKind.label() = when (this) {
    MusicActivityKind.LESSON -> "Lekcja"
    MusicActivityKind.INDIVIDUAL_PRACTICE -> "Ćwiczenie indywidualne"
    MusicActivityKind.ENSEMBLE_REHEARSAL -> "Próba zespołowa"
    MusicActivityKind.CONCERT -> "Koncert"
    MusicActivityKind.OTHER -> "Inne"
}

enum class ActivitySaveState { IDLE, SAVING, SAVED, FAILED }

@Composable
fun ManualActivityDialog(
    activity: MusicActivity?,
    initialMinutes: Int,
    initialKind: MusicActivityKind = MusicActivityKind.INDIVIDUAL_PRACTICE,
    initialInstrument: String = "",
    saveState: ActivitySaveState,
    save: (MusicActivityDetails) -> Unit,
    close: () -> Unit,
    pickers: @Composable (JournalTime, JournalTime, (String) -> Unit, (String) -> Unit) -> Unit,
) {
    val initial = activity?.details
    val zone = remember(activity?.id) { initial?.zoneId ?: journalZoneId() }
    fun now() = Clock.System.now().toEpochMilliseconds()
    fun suggestedStart(durationMinutes: Int): JournalTime {
        val from = journalTime(now() - durationMinutes * 60_000L, zone)
        return from.copy(time = from.time.take(5))
    }
    val start = remember(activity?.id) {
        initial?.let { journalTime(it.startAt, zone) } ?: suggestedStart(initialMinutes)
    }
    var kind by rememberSaveable(activity?.id) { mutableStateOf((initial?.kind ?: initialKind).name) }
    var date by rememberSaveable(activity?.id) { mutableStateOf(start.date) }
    var time by rememberSaveable(activity?.id) { mutableStateOf(start.time) }
    var autoStart by rememberSaveable(activity?.id) { mutableStateOf(initial == null) }
    var hours by rememberSaveable(activity?.id) { mutableStateOf(((initial?.timerDurationMs ?: initialMinutes * 60_000L) / 3_600_000).toString()) }
    var minutes by rememberSaveable(activity?.id) { mutableStateOf((((initial?.timerDurationMs ?: initialMinutes * 60_000L) / 60_000) % 60).toString()) }
    fun updateStart() {
        if (!autoStart) return
        val h = hours.toIntOrNull()?.takeIf { it in 0..168 } ?: return
        val m = minutes.toIntOrNull()?.takeIf { it in 0..59 } ?: return
        val from = suggestedStart(h * 60 + m)
        date = from.date
        time = from.time
    }
    val remainder = (initial?.timerDurationMs ?: 0L) % 60_000L
    var instrument by rememberSaveable(activity?.id) { mutableStateOf(initial?.instrument ?: initialInstrument) }
    var note by rememberSaveable(activity?.id) { mutableStateOf(initial?.note.orEmpty()) }
    val details = remember(kind, date, time, zone, hours, minutes, remainder, instrument, note) {
        runCatching { manualActivity(MusicActivityKind.valueOf(kind), date, time, zone, hours, minutes,
            remainder, instrument, note) }.getOrNull()
    }
    val endsInFuture = details?.endAt?.let { it > now() } == true
    val saving = saveState == ActivitySaveState.SAVING
    LaunchedEffect(saveState) {
        if (saveState == ActivitySaveState.SAVED) { close() }
    }
    fun dismiss() { if (!saving) { close() } }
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
            pickers(JournalTime(date, time), start, { autoStart = false; date = it }, { autoStart = false; time = it })
            OutlinedTextField(instrument, { instrument = it }, label = { Text("Instrument (opcjonalnie)") })
            OutlinedTextField(note, { note = it }, label = { Text("Notatka (opcjonalnie)") })
            if (details == null) Text("Sprawdź datę, godzinę i czas. Godzina musi istnieć jednoznacznie w strefie $zone.", color = MaterialTheme.colorScheme.error)
            if (saveState == ActivitySaveState.FAILED) Text("Nie udało się zapisać aktywności. Spróbuj ponownie.", color = MaterialTheme.colorScheme.error)
        }
    }, confirmButton = {
        Column {
        if (endsInFuture) Text("Aktywność nie może kończyć się w przyszłości.", color = MaterialTheme.colorScheme.error)
        else details?.let { Text("$time – ${journalTime(it.endAt, zone).time}") }
        TextButton({ details?.takeIf { it.endAt <= now() }?.let { save(it) } },
        enabled = details != null && !endsInFuture && !saving && saveState != ActivitySaveState.SAVED) { Text(if (saving) "Zapisywanie…" else "Zapisz") } } },
        dismissButton = { TextButton(::dismiss, enabled = !saving) { Text("Anuluj") } })
}
