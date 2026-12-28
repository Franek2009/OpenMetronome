@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.coroutines.*
import platform.Foundation.NSURL
import platform.UIKit.*
import platform.darwin.NSObject
import org.openmetronome.data.AppleRestorePlan

private class BackupPicker(private val selected: (NSURL?) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) =
        selected(didPickDocumentsAtURLs.singleOrNull() as? NSURL)

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = selected(null)
}

@Composable
internal fun AppleBackupDialog(model: AppleJournal, enabled: Boolean, export: () -> Unit, close: () -> Unit) {
    val host = LocalUIViewController.current
    val scope = rememberCoroutineScope()
    var reading by remember { mutableStateOf(false) }
    var plan by remember { mutableStateOf<AppleRestorePlan?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    val delegate = remember {
        BackupPicker { url ->
            if (url != null && !reading && plan == null) {
                reading = true
                scope.launch {
                    try {
                        plan = withContext(Dispatchers.Default) { AppleRestorePlan.read(url) }
                    } catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) {
                        failure = "Nie można odczytać całej kopii. Sprawdź dostęp do pliku i zgodność danych z iOS."
                    } finally { reading = false }
                }
            }
        }
    }
    val value = plan
    val busy = reading || model.restoring
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(if (value == null) "Kopia zapasowa" else "Zastąpić bieżące dane?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                when {
                    reading -> Text("Sprawdzanie kopii…")
                    model.restoring -> Text("Przywracanie danych…")
                    value == null -> {
                        Text("Kopia .ombak zawiera prywatne dane. Zapisz ją w bezpiecznym miejscu.")
                        TextButton({ close(); export() }, Modifier.testTag("journal-create-backup"), enabled) {
                            Text("Zapisz kopię")
                        }
                        TextButton({
                            failure = null
                            if (host.presentedViewController != null || host.view.window == null) {
                                failure = "Nie można otworzyć Plików. Spróbuj ponownie."
                            } else {
                                val picker = UIDocumentPickerViewController(documentTypes = listOf("public.data"),
                                    inMode = UIDocumentPickerMode.UIDocumentPickerModeOpen)
                                picker.delegate = delegate
                                host.presentViewController(picker, animated = true, completion = null)
                            }
                        }, Modifier.testTag("journal-restore"), enabled) { Text("Przywróć kopię") }
                    }
                    else -> {
                        Text("Kopia v${value.version} · sesje ${value.sessions} · presety ${value.presets} · " +
                            "aktywności ${value.activities} · sample ${value.samples}")
                        Text("Kopia zastąpi ustawienia metronomu, presety, cały dziennik, korekty grup i sample. " +
                            "Dane spoza kopii znikną z aplikacji. Motywy pozostaną bez zmian.")
                        if (value.version < 3) Text("Ta wersja kopii nie zawiera wpisów ręcznych, FIT ani korekt grup.")
                    }
                }
                failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            if (value != null && !busy) TextButton({
                failure = null
                model.restore(value) { failure = "Nie przywrócono kopii. Bieżące dane pozostały bez zmian." }
            }, Modifier.testTag("journal-confirm-restore"), enabled) { Text("Zastąp dane") }
        },
        dismissButton = {
            if (!busy) TextButton(close, Modifier.testTag("journal-cancel-backup")) { Text("Anuluj") }
        },
    )
}
