package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.openmetronome.data.*
import org.openmetronome.domain.model.*

@Composable
fun FitDescriptionDialog(activity: MusicActivity, state: ActivitySaveState, close: () -> Unit,
    save: (MusicActivityDetails) -> Unit) {
    var kind by rememberSaveable(activity.id) { mutableStateOf(activity.details.kind.name) }
    var instrument by rememberSaveable(activity.id) { mutableStateOf(activity.details.instrument.orEmpty()) }
    var note by rememberSaveable(activity.id) { mutableStateOf(activity.details.note.orEmpty()) }
    LaunchedEffect(state) { if (state == ActivitySaveState.SAVED) { close() } }
    val saving = state == ActivitySaveState.SAVING
    AlertDialog(onDismissRequest = { if (!saving) { close() } }, title = { Text("Edytuj aktywność FIT") },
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
            save(activity.details.copy(kind = MusicActivityKind.valueOf(kind),
                instrument = instrument.trim().ifEmpty { null }, note = note.trim().ifEmpty { null }))
        }, enabled = !saving) { Text("Zapisz") } },
        dismissButton = { TextButton({ close() }, enabled = !saving) { Text("Anuluj") } })
}

@Composable
fun FitIntervalsDialog(activity: MusicActivity, state: ActivitySaveState, elapsedMs: Long?, reason: String?,
    close: () -> Unit, save: (List<MusicActivityInterval>) -> Unit) {
    var text by rememberSaveable(activity.id) { mutableStateOf("") }
    var message by rememberSaveable(activity.id) { mutableStateOf<String?>(null) }
    val saving = state == ActivitySaveState.SAVING
    LaunchedEffect(state) { if (state == ActivitySaveState.SAVED) close() }
    AlertDialog(onDismissRequest = { if (!saving) close() }, title = { Text("Uzupełnij przedziały") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Podaj każdy przedział w osobnym wierszu jako początek i koniec w sekundach od początku aktywności, np. 0-60.")
                Text("Raportowany czas aktywny: ${dailyPracticeDuration(activity.details.timerDurationMs)}")
                elapsedMs?.let { Text("Raportowany czas całkowity: ${dailyPracticeDuration(it)}") }
                reason?.let { Text("Przyczyna: $it") }
                OutlinedTextField(text, { text = it }, label = { Text("Przedziały w sekundach") }, enabled = !saving)
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (state == ActivitySaveState.FAILED) Text("Przedziały muszą mieścić się w czasie aktywności i odpowiadać raportowanemu czasowi.", color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = { TextButton({
            val intervals = runCatching { fitIntervals(activity.details.startAt, text) }.getOrNull()
            if (intervals == null) message = "Sprawdź zapis przedziałów."
            else {
                save(intervals)
            }
        }, enabled = !saving) { Text("Zapisz") } },
        dismissButton = { TextButton(close, enabled = !saving) { Text("Anuluj") } })
}
