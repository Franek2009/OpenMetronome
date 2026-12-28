@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.ui

import androidx.compose.runtime.*
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.coroutines.*
import org.openmetronome.data.*
import org.openmetronome.ui.theme.*
import platform.Foundation.*
import platform.UIKit.*
import platform.darwin.NSObject

private class ThemePickerDelegate(val picked: (NSURL) -> Unit) : NSObject(), UIDocumentPickerDelegateProtocol {
    var outgoing: NSURL? = null
    fun finished() {
        outgoing?.let { NSFileManager.defaultManager.removeItemAtURL(it, error = null) }
        outgoing = null
    }

    override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
        if (outgoing != null) finished() else (didPickDocumentsAtURLs.singleOrNull() as? NSURL)?.let(picked)
    }

    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) = finished()
}

@Composable
internal fun AppleThemeFiles(imported: (Palette) -> Unit, fail: (String) -> Unit): ThemeFiles {
    val host = LocalUIViewController.current
    val scope = rememberCoroutineScope()
    val onImport by rememberUpdatedState(imported)
    val delegate = remember {
        ThemePickerDelegate { url ->
            scope.launch {
                try { onImport(withContext(Dispatchers.Default) { importAppleTheme(url) }) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { fail("Wybierz motyw JSON w wersji 1 z czterema kolorami, do 16 KB.") }
            }
        }
    }
    fun send(value: Palette, share: Boolean) {
        scope.launch {
            try {
                val url = withContext(Dispatchers.Default) { exportAppleTheme(value) }
                if (share) {
                    val sheet = UIActivityViewController(activityItems = listOf(url), applicationActivities = null)
                    sheet.popoverPresentationController?.apply {
                        sourceView = host.view
                        sourceRect = host.view.bounds
                    }
                    sheet.completionWithItemsHandler = { _, _, _, _ ->
                        NSFileManager.defaultManager.removeItemAtURL(url, error = null)
                    }
                    host.presentViewController(sheet, animated = true, completion = null)
                } else {
                    val picker = UIDocumentPickerViewController(forExportingURLs = listOf(url), asCopy = true)
                    delegate.outgoing = url
                    picker.delegate = delegate
                    host.presentViewController(picker, animated = true, completion = null)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { fail("Nie udało się przygotować pliku motywu.") }
        }
    }
    return ThemeFiles(open = {
        val picker = UIDocumentPickerViewController(documentTypes = listOf("public.data"),
            inMode = UIDocumentPickerMode.UIDocumentPickerModeOpen)
        picker.delegate = delegate
        host.presentViewController(picker, animated = true, completion = null)
    }, export = { send(it, false) }, share = { send(it, true) })
}
