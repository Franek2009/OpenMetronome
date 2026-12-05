package org.openmetronome.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.InputStream
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.openmetronome.data.AppData
import org.openmetronome.data.FitDescription
import org.openmetronome.data.FitImportCandidate
import org.openmetronome.data.FitImportConflict
import org.openmetronome.data.FitImportPreview
import org.openmetronome.data.FitImportSelection
import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.MusicActivityKind

internal data class FitInput(val name: String, val displayName: () -> String? = { null },
    val cancel: () -> Unit = {}, val open: () -> InputStream?)
internal data class FitFileIssue(val name: String, val message: String)

internal data class FitImportRow(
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

internal sealed interface FitImportScreen {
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
        val canSave get() = !saving && rows.any { it.selected } && rows.all { it.confirmed }
    }
}

internal class FitImportViewModel : ViewModel() {
    private data class Parsed(val candidates: List<FitImportCandidate>, val names: List<String>, val issues: List<FitFileIssue>)

    private val mutableScreen = MutableStateFlow<FitImportScreen>(FitImportScreen.Closed)
    val screen = mutableScreen.asStateFlow()
    private var batch: Parsed? = null
    private var revision = 0L
    private var work: kotlinx.coroutines.Job? = null
    private class InputRead(val cancellations: List<() -> Unit>) {
        val stream = AtomicReference<InputStream?>(null)
    }

    private var inputRead: InputRead? = null

    private fun cancelInputs() {
        val read = inputRead ?: return
        inputRead = null
        val stream = read.stream.getAndSet(null)
        // A provider callback can stall. Closing the detached stream must not wait for it.
        val cleanup = CoroutineScope(Dispatchers.IO)
        if (stream != null) cleanup.launch {
            runCatching { stream.close() }
        }
        cleanup.launch {
            read.cancellations.forEach { cancel -> runCatching { cancel() } }
        }
    }

    fun load(data: AppData, inputs: List<FitInput>) {
        if (inputs.isEmpty() || (screen.value as? FitImportScreen.Preview)?.saving == true) return
        work?.cancel()
        cancelInputs()
        batch = null
        mutableScreen.value = FitImportScreen.Loading
        val request = ++revision
        val limits = FitReadLimits()
        if (inputs.size > limits.files) {
            mutableScreen.value = FitImportScreen.Failed("Wybierz maksymalnie ${limits.files} plików FIT.")
            return
        }
        val read = InputRead(inputs.map { it.cancel })
        inputRead = read
        val zone = ZoneId.systemDefault().id
        work = viewModelScope.launch {
            try {
                val parsed = withContext(Dispatchers.IO) {
                    val budget = FitReadBudget(limits)
                    val candidates = mutableListOf<FitImportCandidate>()
                    val names = mutableListOf<String>()
                    val issues = mutableListOf<FitFileIssue>()
                    var intervals = 0
                    for (input in inputs) {
                        ensureActive()
                        val name = runCatching { input.displayName() }.getOrNull()
                            ?.filterNot(Char::isISOControl)?.take(120)?.takeIf { it.isNotBlank() } ?: input.name
                        // Bound retained interval data independently of input bytes.
                        try {
                            val stream = requireNotNull(input.open())
                            read.stream.set(stream)
                            val file = try {
                                ensureActive()
                                FitActivityReader.read(stream, budget) { ensureActive() }
                            } finally {
                                // Cancellation can take ownership of closing this stream while read() is blocked.
                                if (read.stream.compareAndSet(stream, null)) stream.close()
                            }
                            val addedIntervals = file.sessions.sumOf { (it as? FitSession.Complete)?.intervals?.size ?: 0 }
                            if (addedIntervals > limits.timerEventsPerFile - intervals) {
                                issues += FitFileIssue(name, "Przekroczono łączny limit przedziałów FIT.")
                                continue
                            }
                            intervals += addedIntervals
                            if (file.sessions.isEmpty()) issues += FitFileIssue(name, "Brak sesji FIT.")
                            for (session in file.sessions) {
                                candidates += FitImportCandidate(file.sha256, session)
                                names += name
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: FitReadException) {
                            issues += FitFileIssue(name, error.kind.label())
                        } catch (_: Exception) {
                            issues += FitFileIssue(name, "Nie udało się odczytać pliku.")
                        }
                    }
                    Parsed(candidates.toList(), names.toList(), issues.toList())
                }
                if (inputRead === read) inputRead = null
                val matches = data.previewFitImport(parsed.candidates)
                if (request != revision) return@launch
                batch = parsed
                mutableScreen.value = FitImportScreen.Preview(request, matches.mapIndexed { index, match ->
                    FitImportRow(parsed.names[index], parsed.candidates[index].session, match,
                        FitDescription(MusicActivityKind.OTHER, zone))
                }, parsed.issues)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (request == revision) mutableScreen.value = FitImportScreen.Failed("Nie udało się przygotować podglądu importu.")
            }
        }
    }

    fun update(revision: Long, index: Int, change: (FitImportRow) -> FitImportRow) {
        edit(revision) { rows ->
            rows.mapIndexed { position, row ->
                if (position != index || !row.selectable) row else {
                    val edited = change(row)
                    row.copy(selected = edited.selected, description = edited.description,
                        confirmPossible = edited.confirmPossible, confirmSummary = edited.confirmSummary)
                }
            }
        }
    }

    fun applyDescription(revision: Long, kind: MusicActivityKind, instrument: String) {
        edit(revision) { rows ->
            rows.map { row ->
                if (row.selected && !row.restorable) row.copy(description = row.description.copy(
                    kind = kind, instrument = instrument.take(120).trim().ifEmpty { null }))
                else row
            }
        }
    }

    private fun edit(revision: Long, change: (List<FitImportRow>) -> List<FitImportRow>) {
        val preview = screen.value as? FitImportScreen.Preview ?: return
        if (preview.revision != revision || preview.saving) return
        mutableScreen.value = preview.copy(rows = change(preview.rows))
    }

    fun commit(data: AppData, revision: Long) {
        val preview = screen.value as? FitImportScreen.Preview ?: return
        val parsed = batch ?: return
        if (preview.revision != revision || !preview.canSave) return
        val selections = preview.rows.mapIndexedNotNull { index, row ->
            if (row.selected && row.selectable) FitImportSelection(index, row.match,
                row.description.copy(instrument = row.description.instrument?.trim()?.ifEmpty { null }),
                row.confirmPossible, row.confirmSummary, row.restorable) else null
        }
        if (selections.isEmpty()) return
        mutableScreen.value = preview.copy(saving = true, message = null)
        work = viewModelScope.launch {
            try {
                data.commitFitImport(parsed.candidates, selections)
                val restored = selections.count { it.restoreDeleted }
                batch = null
                mutableScreen.value = FitImportScreen.Saved(selections.size - restored, restored)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: FitImportConflict) {
                val matches = try {
                    data.previewFitImport(parsed.candidates)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    batch = null
                    mutableScreen.value = FitImportScreen.Failed("Nie udało się odświeżyć podglądu. Wybierz pliki ponownie.")
                    return@launch
                }
                mutableScreen.value = preview.copy(revision = ++this@FitImportViewModel.revision,
                    rows = preview.rows.zip(matches) { row, match -> row.copy(match = match,
                        selected = row.selected && match.selectedByDefault, confirmPossible = false, confirmSummary = false) },
                    message = "Historia zmieniła się od podglądu. Sprawdź ponownie dopasowania i wybór.")
            } catch (_: Exception) {
                mutableScreen.value = preview.copy(message = "Nie udało się zapisać partii. Zatrzymaj metronom i sprawdź dostępne miejsce oraz limit kopii zapasowej.")
            }
        }
    }

    fun close() {
        if ((screen.value as? FitImportScreen.Preview)?.saving == true) return
        revision++
        work?.cancel()
        cancelInputs()
        batch = null
        mutableScreen.value = FitImportScreen.Closed
    }
    override fun onCleared() {
        cancelInputs()
        super.onCleared()
    }

}

private fun FitFailureKind.label() = when (this) {
    FitFailureKind.CORRUPT -> "Plik FIT jest uszkodzony."
    FitFailureKind.UNSUPPORTED -> "Nieobsługiwany format aktywności FIT."
    FitFailureKind.INCONSISTENT -> "Dane w pliku FIT są niespójne."
    FitFailureKind.LIMIT -> "Przekroczono limit importu FIT."
}
