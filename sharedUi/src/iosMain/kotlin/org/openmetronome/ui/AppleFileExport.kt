@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.ui

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.uikit.LocalUIViewController
import org.openmetronome.data.AppleExportFile
import platform.UIKit.*
import platform.darwin.NSObject

/** Retain the picker's weak delegate until the user finishes or cancels the copy. */
internal class AppleFileExport(
    val backup: Boolean,
    private val prepare: ((AppleExportFile?) -> Unit) -> Unit,
) {
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    private var outgoing: AppleExportFile? = null

    private fun finish(message: String?) {
        outgoing?.discard()
        outgoing = null
        busy = false
        notice = message
    }

    private val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            val file = outgoing ?: return
            finish(when {
                didPickDocumentsAtURLs.isEmpty() -> "Nie zapisano pliku."
                backup -> "Zapisano kopię zapasową."
                else -> "Zapisano CSV. Liczba sesji: ${file.count}."
            })
        }

        override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = finish(null)
    }

    fun start(host: UIViewController, visible: () -> Boolean) {
        if (busy) return
        busy = true
        notice = null
        prepare { result ->
            outgoing = result
            when {
                !visible() -> finish(null)
                result == null -> finish(if (backup)
                    "Nie utworzono kopii. Sprawdź zapis danych, dostępność sampli i wolne miejsce."
                    else "Nie udało się przygotować CSV. Sprawdź zapis sesji i spróbuj ponownie.")
                host.presentedViewController != null || host.view.window == null -> finish("Ponów eksport pliku.")
                else -> {
                    val picker = UIDocumentPickerViewController(forExportingURLs = listOf(result.url), asCopy = true)
                    picker.delegate = delegate
                    host.presentViewController(picker, animated = true, completion = null)
                }
            }
        }
    }
}

@Composable
internal fun rememberExportAction(export: AppleFileExport, enabled: Boolean): () -> Unit {
    val host = LocalUIViewController.current
    val ready by rememberUpdatedState(enabled)
    var visible by remember(host) { mutableStateOf(true) }
    DisposableEffect(host) {
        visible = true
        onDispose { visible = false }
    }
    return { if (visible && ready) export.start(host) { visible && ready } }
}

@Composable
internal fun AppleExportButton(export: AppleFileExport, enabled: Boolean, start: () -> Unit) {
    OutlinedButton(start, Modifier.testTag(if (export.backup) "journal-backup" else "journal-csv"),
        enabled = enabled && !export.busy) {
        Text(when {
            export.busy -> "Zapisywanie…"
            export.backup -> "Kopia zapasowa"
            else -> "Eksportuj CSV"
        })
    }
    export.notice?.let { Text(it) }
}
