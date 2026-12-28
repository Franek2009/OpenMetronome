@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openmetronome.data.*
import org.openmetronome.domain.fit.*
import org.openmetronome.domain.model.*
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.NSObject

private class FitPicker(val picked: (List<NSURL>) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        picked(didPickDocumentsAtURLs.filterIsInstance<NSURL>().take(FitReadLimits().files + 1))
    }
}

private fun readFit(url: NSURL, budget: FitReadBudget, checkCancelled: () -> Unit): FitActivityFile {
    val access = url.startAccessingSecurityScopedResource()
    try {
        val stream = checkNotNull(NSInputStream.inputStreamWithURL(url))
        stream.open()
        try {
            return FitStreamReader.read(FitSource { buffer, length ->
                val count = buffer.usePinned { stream.read(it.addressOf(0).reinterpret(), length.toULong()) }
                check(count >= 0)
                if (count == 0L) -1 else count.toInt()
            }, budget, checkCancelled)
        } finally { stream.close() }
    } finally { if (access) url.stopAccessingSecurityScopedResource() }
}

internal class AppleFit(private val scope: CoroutineScope, private val storage: AppleStorage, private val storageLock: Mutex) {
    var rows by mutableStateOf<List<MusicActivity>?>(null)
        private set
    var error by mutableStateOf<String?>(null)
    var busy by mutableStateOf(false)
        private set
    var screen by mutableStateOf<FitImportScreen>(FitImportScreen.Closed)
        private set
    private var work: Job? = null
    private var revision = 0L
    private var candidates = emptyList<FitImportCandidate>()
    val picker: UIDocumentPickerDelegateProtocol = FitPicker(::loadFiles)

    fun load() = write { read() }
    fun delete(item: MusicActivity) = write { update(item, null) }

    var editing by mutableStateOf<MusicActivity?>(null)
    var completing by mutableStateOf<MusicActivity?>(null)
    var saveState by mutableStateOf(ActivitySaveState.IDLE)
    fun save(item: MusicActivity, details: MusicActivityDetails) = write(edit = true) { update(item, details) }

    private fun write(edit: Boolean = false, action: FitJournal.() -> List<MusicActivity>) {
        if (busy) return
        busy = true
        if (edit) saveState = ActivitySaveState.SAVING
        scope.launch {
            try {
                rows = storageLock.withLock { withContext(Dispatchers.Default) { storage.fit().action() } }
                error = null
                if (edit) saveState = ActivitySaveState.SAVED
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (edit) saveState = ActivitySaveState.FAILED
                else error = if (rows == null) "Nie udało się odczytać aktywności FIT." else "Nie udało się usunąć wpisu FIT."
            } finally { busy = false }
        }
    }

    private fun loadFiles(urls: List<NSURL>) {
        if (urls.isEmpty() || busy || screen != FitImportScreen.Closed) return
        val limits = FitReadLimits()
        if (urls.size > limits.files) {
            screen = FitImportScreen.Failed("Wybierz maksymalnie ${limits.files} plików.")
            return
        }
        screen = FitImportScreen.Loading
        val request = ++revision
        work = scope.launch {
            try {
                val batch = mutableListOf<FitImportCandidate>()
                val names = mutableListOf<String>()
                val issues = mutableListOf<FitFileIssue>()
                val matches = withContext(Dispatchers.Default) {
                    val budget = FitReadBudget(limits)
                    var intervals = 0
                    for ((index, url) in urls.withIndex()) {
                        ensureActive()
                        val name = url.lastPathComponent?.filterNot(Char::isISOControl)?.take(120)
                            ?.takeIf { it.isNotBlank() } ?: "Plik ${index + 1}"
                        try {
                            val file = readFit(url, budget) { ensureActive() }
                            val added = file.sessions.sumOf { (it as? FitSession.Complete)?.intervals?.size ?: 0 }
                            if (added > limits.timerEventsPerFile - intervals) {
                                issues += FitFileIssue(name, "Przekroczono łączny limit przedziałów FIT.")
                                continue
                            }
                            intervals += added
                            if (file.sessions.isEmpty()) issues += FitFileIssue(name, "Brak sesji FIT.")
                            for (session in file.sessions) {
                                batch += FitImportCandidate(file.sha256, session)
                                names += name
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: FitReadException) {
                            issues += FitFileIssue(name, failure.kind.label())
                        } catch (_: Exception) {
                            issues += FitFileIssue(name, "Nie udało się odczytać pliku.")
                        }
                    }
                    ensureActive()
                    storage.fit().preview(batch)
                }
                if (revision != request) return@launch
                candidates = batch
                val description = FitDescription(MusicActivityKind.OTHER, journalZoneId())
                screen = FitImportScreen.Preview(request, matches.mapIndexed { i, match ->
                    FitImportRow(names[i], batch[i].session, match, description)
                }, issues)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                screen = FitImportScreen.Failed("Nie udało się przygotować podglądu importu.")
            }
        }
    }

    fun close() {
        if ((screen as? FitImportScreen.Preview)?.saving == true) return
        revision++
        work?.cancel()
        work = null
        candidates = emptyList()
        screen = FitImportScreen.Closed
    }

    fun edit(request: Long, change: (Int, FitImportRow) -> FitImportRow) {
        val current = screen as? FitImportScreen.Preview ?: return
        if (current.revision != request || current.saving) return
        screen = current.copy(rows = current.rows.mapIndexed { index, row ->
            if (row.selectable) change(index, row) else row
        })
    }

    suspend fun matches(ids: List<String>) = withContext(Dispatchers.Default) {
        storage.fit().matches(ids).map { row -> with(row.details) {
            FitMatchInfo(kind.name, startAt, zoneId, timerDurationMs, row.deletedAt)
        } }
    }

    fun commit(preview: FitImportScreen.Preview) {
        if (busy || !preview.canSave || screen != preview) return
        val selections = preview.selections()
        if (selections.isEmpty()) return
        busy = true
        screen = preview.copy(saving = true, message = null)
        scope.launch {
            try {
                rows = storageLock.withLock { withContext(Dispatchers.Default) { storage.fit().commit(candidates, selections) } }
                val restored = selections.count { it.restoreDeleted }
                screen = FitImportScreen.Saved(selections.size - restored, restored)
                candidates = emptyList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: FitImportConflict) {
                screen = FitImportScreen.Failed("Historia uległa zmianie. Wybierz pliki ponownie.")
                candidates = emptyList()
                rows = null
            } catch (_: Exception) {
                screen = preview.copy(message = "Nie udało się zapisać partii. Spróbuj ponownie.")
            } finally { busy = false }
        }
    }
}

@Composable
internal fun AppleFitButton(model: AppleFit) {
    val host = LocalUIViewController.current
    OutlinedButton({
        val picker = UIDocumentPickerViewController(documentTypes = listOf("public.data"),
            inMode = UIDocumentPickerMode.UIDocumentPickerModeOpen)
        picker.allowsMultipleSelection = true
        picker.delegate = model.picker
        host.presentViewController(picker, animated = true, completion = null)
    }, modifier = Modifier.testTag("journal-fit"), enabled = model.rows != null && !model.busy) { Text("Importuj FIT") }
}

@Composable
internal fun AppleFitDialog(model: AppleFit) {
    when (val state = model.screen) {
        FitImportScreen.Closed -> Unit
        FitImportScreen.Loading -> FitNotice("Odczyt plików FIT", "Przygotowywanie podglądu…", "Anuluj", model::close)
        is FitImportScreen.Failed -> FitNotice("Import FIT", state.message, "Zamknij", model::close)
        is FitImportScreen.Saved -> FitNotice("Import zakończony",
            "Zaimportowano ${state.imported}. Przywrócono ${state.restored}.", "Gotowe", model::close)
        is FitImportScreen.Preview -> FitImportDialog(model::matches, state, model::close, { model.commit(state) },
            { kind, instrument -> model.edit(state.revision) { _, row ->
                if (row.selected && !row.restorable) row.copy(description = row.description.copy(
                    kind = kind, instrument = instrument.take(120).trim().ifEmpty { null })) else row
            } },
            { index, change -> model.edit(state.revision) { i, row -> if (i == index) change(row) else row } })
    }
}

@Composable
internal fun AppleFitEditors(model: AppleFit, storage: AppleStorage) {
    fun close() {
        model.editing = null
        model.completing = null
        model.saveState = ActivitySaveState.IDLE
    }
    model.editing?.let { item ->
        FitDescriptionDialog(item, model.saveState, ::close) { model.save(item, it) }
    }
    model.completing?.let { item ->
        val origin by produceState<Pair<Long, FitSessionProblem?>?>(null, item.id) {
            value = withContext(Dispatchers.Default) { runCatching { storage.fit().origin(item.id) }.getOrNull() }
        }
        FitIntervalsDialog(item, model.saveState, origin?.first, origin?.second?.label(), ::close) { intervals ->
            val details = runCatching { item.details.copy(intervals = intervals, intervalResolutionMs = 1000) }.getOrNull()
            if (details != null) model.save(item, details) else model.saveState = ActivitySaveState.FAILED
        }
    }
}
