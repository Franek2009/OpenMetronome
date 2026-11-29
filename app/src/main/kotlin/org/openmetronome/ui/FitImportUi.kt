package org.openmetronome.ui

import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.ZoneId
import org.openmetronome.data.AppData
import org.openmetronome.data.dailyPracticeDuration
import org.openmetronome.domain.fit.FitReadLimits
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionProblem
import org.openmetronome.domain.model.MusicActivityKind

@Composable
internal fun FitImportEntry(data: AppData) {
    val model: FitImportViewModel = viewModel()
    val screen by model.screen.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.applicationContext.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.load(data, uris.take(FitReadLimits().files + 1).mapIndexed { index, uri ->
            FitInput("Plik ${index + 1}", displayName = {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }) { resolver.openInputStream(uri) }
        })
    }
    // SAF providers often expose FIT as application/octet-stream or an arbitrary MIME type.
    OutlinedButton({ picker.launch(arrayOf("*/*")) }) { Text("Importuj FIT") }
    when (val state = screen) {
        FitImportScreen.Closed -> Unit
        FitImportScreen.Loading -> FitNotice("Odczyt plików FIT", "Przygotowywanie podglądu…", "Anuluj", model::close)
        is FitImportScreen.Failed -> FitNotice("Import FIT", state.message, "Zamknij", model::close)
        is FitImportScreen.Saved -> FitNotice("Import zakończony",
            "Zaimportowano: ${state.imported}. Przywrócono: ${state.restored}.", "Gotowe", model::close)
        is FitImportScreen.Preview -> FitImportDialog(state, model::close, { model.commit(data, state.revision) },
            { kind, instrument -> model.applyDescription(state.revision, kind, instrument) },
            { index, change -> model.update(state.revision, index, change) })
    }
}

@Composable
internal fun FitNotice(title: String, body: String, action: String, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(body) },
        confirmButton = { TextButton(close) { Text(action) } })
}

@Composable
internal fun FitImportDialog(
    state: FitImportScreen.Preview,
    close: () -> Unit,
    save: () -> Unit,
    apply: (MusicActivityKind, String) -> Unit,
    update: (Int, (FitImportRow) -> FitImportRow) -> Unit,
) {
    var batchKind by rememberSaveable { mutableStateOf(MusicActivityKind.OTHER.name) }
    var batchInstrument by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable(state.revision) { mutableIntStateOf(-1) }
    AlertDialog(onDismissRequest = close,
        title = { Text("Podgląd importu FIT") },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                state.message?.let { message -> item { Text(message, color = MaterialTheme.colorScheme.error) } }
                items(state.issues.size) { index ->
                    val issue = state.issues[index]
                    Text("${issue.name}: ${issue.message}", color = MaterialTheme.colorScheme.error)
                }
                if (state.rows.any { it.selectable && !it.restorable }) item {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Opis zaznaczonych", style = MaterialTheme.typography.titleSmall)
                        FitDescriptionFields(MusicActivityKind.valueOf(batchKind), batchInstrument, !state.saving,
                            { batchKind = it.name }, { batchInstrument = it })
                        TextButton({ apply(MusicActivityKind.valueOf(batchKind), batchInstrument) },
                            enabled = !state.saving && state.rows.any { it.selected && !it.restorable }) {
                            Text("Zastosuj do zaznaczonych")
                        }
                    }
                }
                itemsIndexed(state.rows) { index, row ->
                    val enabled = !state.saving
                    FitCandidateCard(row, enabled, editing == index,
                        edit = { editing = if (editing == index) -1 else index },
                        change = { update(index, it) })
                }
            }
        },
        confirmButton = { TextButton(save, enabled = state.canSave) {
            Text(if (state.saving) "Zapisywanie…" else "Zapisz (${state.rows.count { it.selected }})")
        } },
        dismissButton = { TextButton(close, enabled = !state.saving) { Text("Anuluj") } })
}

@Composable
private fun FitCandidateCard(
    row: FitImportRow, enabled: Boolean, editing: Boolean, edit: () -> Unit,
    change: ((FitImportRow) -> FitImportRow) -> Unit,
) {
    val summary = when (val session = row.session) {
        is FitSession.Complete -> session.summary
        is FitSession.SummaryOnly -> session.summary
        is FitSession.Invalid -> null
    }
    Card {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("${row.fileName} · sesja ${row.session.ordinal + 1}", style = MaterialTheme.typography.titleSmall)
            if (summary != null) {
                Text(historyDate(summary.startAt, ZoneId.of(row.description.zoneId)))
                Text("Czas aktywny: ${dailyPracticeDuration(summary.reportedTimerMs)}")
            }
            row.match.problem?.let { Text(it.label()) }
            if (row.match.summaryOnly) Text("Bez przedziałów aktywności. Wpis nie zwiększy łącznego czasu ćwiczeń.")
            if (!row.selectable && row.match.key != null) Text("Dokładny duplikat · pominięty")
            if (row.possibleDuplicate && row.match.exact == null) {
                Text("Możliwy duplikat · zgodne czasy lub dane FIT")
                if (row.match.possible.isNotEmpty()) {
                    val deleted = row.match.possible.count { it.deletedAt != null }
                    Text("W historii: ${row.match.possible.size} · usunięte: $deleted")
                }
                if (row.match.possibleInBatch.isNotEmpty()) {
                    Text("W bieżącym imporcie: ${row.match.possibleInBatch.size}")
                }
            }
            if (row.selectable) FitCheckbox(if (row.restorable) "Przywróć usunięty wpis" else "Zaznacz aktywność",
                row.selected, enabled) { value -> change { it.copy(selected = value) } }
            if (row.selected && !row.restorable) {
                if (row.possibleDuplicate) FitCheckbox("Akceptuję możliwy duplikat", row.confirmPossible, enabled) { value ->
                    change { it.copy(confirmPossible = value) }
                }
                if (row.match.summaryOnly) FitCheckbox("Zapisz tylko podsumowanie", row.confirmSummary, enabled) { value ->
                    change { it.copy(confirmSummary = value) }
                }
                Text(listOfNotNull(row.description.kind.label(), row.description.instrument).joinToString(" · "))
                TextButton(edit, enabled = enabled) { Text(if (editing) "Zwiń opis" else "Edytuj opis") }
                if (editing) FitDescriptionFields(row.description.kind, row.description.instrument.orEmpty(), enabled,
                    { kind -> change { it.copy(description = it.description.copy(kind = kind)) } },
                    { instrument -> change { it.copy(description = it.description.copy(instrument = instrument.ifBlank { null })) } })
            }
        }
    }
}

@Composable
private fun FitCheckbox(label: String, checked: Boolean, enabled: Boolean, toggle: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled,
        role = Role.Checkbox, onValueChange = toggle), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Spacer(Modifier.width(8.dp))
        Text(label)
    }
}

@Composable
private fun FitDescriptionFields(kind: MusicActivityKind, instrument: String, enabled: Boolean,
    setKind: (MusicActivityKind) -> Unit, setInstrument: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }, enabled = enabled) { Text("Kategoria: ${kind.label()}") }
        DropdownMenu(expanded, { expanded = false }) {
            MusicActivityKind.entries.forEach { item ->
                DropdownMenuItem({ Text(item.label()) }, { expanded = false; setKind(item) })
            }
        }
    }
    OutlinedTextField(instrument, { setInstrument(it.take(120)) }, Modifier.fillMaxWidth(),
        enabled = enabled, singleLine = true, label = { Text("Instrument") })
}

private fun FitSessionProblem.label() = when (this) {
    FitSessionProblem.MISSING_SUMMARY -> "Brak podsumowania aktywności."
    FitSessionProblem.INVALID_SUMMARY -> "Nieprawidłowe czasy aktywności."
    FitSessionProblem.MISSING_TIMER_BOUNDARY -> "Brak granic przedziałów timera."
    FitSessionProblem.AMBIGUOUS_TIMER -> "Niejednoznaczne dane timera."
    FitSessionProblem.OVERLAPPING_SESSIONS -> "Sesje FIT nakładają się."
    FitSessionProblem.SUMMARY_END_MISMATCH -> "Rozbieżny koniec podsumowania."
    FitSessionProblem.TIMER_TOTAL_MISMATCH -> "Rozbieżna suma czasu timera."
    FitSessionProblem.TOO_MANY_INTERVALS -> "Zbyt wiele przedziałów timera."
}
