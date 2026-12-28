package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.fit.FitSessionProblem
import org.openmetronome.domain.model.MusicActivityKind
import org.openmetronome.data.*
import org.openmetronome.domain.fit.FitFailureKind

data class FitMatchInfo(val kind: String, val startAt: Long, val zoneId: String,
    val timerDurationMs: Long, val deletedAt: Long?)

data class FitFileIssue(val name: String, val message: String)

data class FitImportRow(
    val fileName: String,
    val session: FitSession,
    val match: FitImportPreview,
    val description: FitDescription,
    val selected: Boolean = match.selectedByDefault,
    val confirmPossible: Boolean = false,
    val confirmSummary: Boolean = false,
) {
    val restorable get() = match.exact?.deletedAt != null
    val selectable get() = match.key != null && !match.exactInBatch && (match.exact == null || restorable)
    val possibleDuplicate get() = match.possible.isNotEmpty() || match.possibleInBatch.isNotEmpty()
    val confirmed get() = !selected || restorable ||
        ((!possibleDuplicate || confirmPossible) && (!match.summaryOnly || confirmSummary))
}

sealed interface FitImportScreen {
    data object Closed : FitImportScreen
    data object Loading : FitImportScreen
    data class Failed(val message: String) : FitImportScreen
    data class Saved(val imported: Int, val restored: Int) : FitImportScreen
    data class Preview(
        val revision: Long,
        val rows: List<FitImportRow>,
        val issues: List<FitFileIssue>,
        val saving: Boolean = false,
        val message: String? = null,
    ) : FitImportScreen {
        fun selections() = rows.mapIndexedNotNull { index, row ->
            if (row.selected && row.selectable) FitImportSelection(index, row.match,
                row.description.copy(instrument = row.description.instrument?.trim()?.ifEmpty { null }),
                row.confirmPossible, row.confirmSummary, row.restorable) else null
        }
        val canSave get() = !saving && rows.any { it.selected } && rows.all { it.confirmed }
    }
}

fun FitFailureKind.label() = when (this) {
    FitFailureKind.CORRUPT -> "Plik FIT jest uszkodzony."
    FitFailureKind.UNSUPPORTED -> "Nieobsługiwany format aktywności FIT."
    FitFailureKind.INCONSISTENT -> "Dane w pliku FIT są niespójne."
    FitFailureKind.LIMIT -> "Przekroczono limit importu FIT."
}

private fun fitDate(timestamp: Long, zone: String): String {
    val local = journalTime(timestamp, zone)
    return local.date.split('-').reversed().joinToString(".") + " " + local.time.take(5)
}

@Composable
fun FitNotice(title: String, body: String, action: String, close: () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = { Text(body) },
        confirmButton = { TextButton(close) { Text(action) } })
}

@Composable
fun FitImportDialog(
    matchData: suspend (List<String>) -> List<FitMatchInfo>,
    state: FitImportScreen.Preview,
    close: () -> Unit,
    save: () -> Unit,
    apply: (MusicActivityKind, String) -> Unit,
    update: (Int, (FitImportRow) -> FitImportRow) -> Unit,
) {
    var batchKind by rememberSaveable { mutableStateOf(MusicActivityKind.OTHER.name) }
    var batchInstrument by rememberSaveable { mutableStateOf("") }
    var editing by rememberSaveable(state.revision) { mutableIntStateOf(-1) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(16.dp)) {
                Text("Podgląd importu FIT", style = MaterialTheme.typography.headlineSmall)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
                    FitCandidateCard(data = matchData, row, enabled, editing == index,
                        edit = { editing = if (editing == index) -1 else index },
                        change = { update(index, it) })
                }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(close, enabled = !state.saving) { Text("Anuluj") }
                    TextButton(save, enabled = state.canSave) {
                        Text(if (state.saving) "Zapisywanie…" else "Zapisz (${state.rows.count { it.selected }})")
                    }
                }
            }
        }
    }
}

@Composable
private fun FitCandidateCard(
    data: suspend (List<String>) -> List<FitMatchInfo>,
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
                Text(fitDate(summary.startAt, row.description.zoneId))
                Text("Strefa: ${row.description.zoneId}")
                Text("Czas całkowity z pliku: ${dailyPracticeDuration(summary.reportedElapsedMs)}")
                Text("Czas aktywny z pliku: ${dailyPracticeDuration(summary.reportedTimerMs)}")
                val complete = row.session as? FitSession.Complete
                if (complete != null) {
                    val duration = complete.intervals.sumOf { it.endAt - it.startAt }
                    Text("Czas odtworzonych przedziałów: ${dailyPracticeDuration(duration)}")
                    Text("Przedziały: ${complete.intervals.size} · przerwy: ${(complete.intervals.size - 1).coerceAtLeast(0)}")
                }
            }
            row.match.problem?.let { Text(it.label()) }
            if (row.match.summaryOnly) Text("Bez przedziałów aktywności. Wpis nie zwiększy łącznego czasu ćwiczeń.")
            if (!row.selectable && row.match.key != null) Text("Dokładny duplikat · pominięty")
            if (row.possibleDuplicate && row.match.exact == null) {
                Text("Możliwy duplikat · zgodne czasy lub dane FIT")
                if (row.match.possible.isNotEmpty()) {
                    var showMatches by remember { mutableStateOf(false) }
                    TextButton({ showMatches = !showMatches }) { Text(if (showMatches) "Ukryj dopasowania" else "Pokaż dopasowania") }
                    if (showMatches) {
                        val matches by produceState(emptyList<FitMatchInfo>(), row.match.possible) {
                            value = runCatching { data(row.match.possible.map { it.activityId }) }.getOrDefault(emptyList())
                        }
                        matches.forEach { match ->
                            val category = MusicActivityKind.valueOf(match.kind).label()
                            val date = fitDate(match.startAt, match.zoneId)
                            val duration = dailyPracticeDuration(match.timerDurationMs)
                            val deleted = if (match.deletedAt != null) " · usunięta" else ""
                            Text("$category · $date · $duration$deleted")
                        }
                    }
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
                if (editing) OutlinedTextField(row.description.note.orEmpty(),
                    { note -> change { it.copy(description = it.description.copy(note = note.take(2000).ifBlank { null })) } },
                    Modifier.fillMaxWidth(), enabled = enabled, label = { Text("Notatka (opcjonalnie)") })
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

fun FitSessionProblem.label() = when (this) {
    FitSessionProblem.MISSING_SUMMARY -> "Brak podsumowania aktywności."
    FitSessionProblem.INVALID_SUMMARY -> "Nieprawidłowe czasy aktywności."
    FitSessionProblem.MISSING_TIMER_BOUNDARY -> "Brak granic przedziałów timera."
    FitSessionProblem.AMBIGUOUS_TIMER -> "Niejednoznaczne dane timera."
    FitSessionProblem.OVERLAPPING_SESSIONS -> "Sesje FIT nakładają się."
    FitSessionProblem.SUMMARY_END_MISMATCH -> "Rozbieżny koniec podsumowania."
    FitSessionProblem.TIMER_TOTAL_MISMATCH -> "Rozbieżna suma czasu timera."
    FitSessionProblem.TOO_MANY_INTERVALS -> "Zbyt wiele przedziałów timera."
}
