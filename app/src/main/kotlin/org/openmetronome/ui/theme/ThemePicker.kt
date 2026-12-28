package org.openmetronome.ui.theme

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.*
import org.openmetronome.data.AppData

@Composable
internal fun ThemePicker(data: AppData, close: () -> Unit) {
    val saved by data.appearance.collectAsStateWithLifecycle()
    ThemeEditor(saved, data::saveAppearance, close) { cancel, imported, error ->
        AndroidThemeFiles(cancel, imported, error)
    }
}

@Composable
private fun AndroidThemeFiles(cancel: () -> Unit, onImport: (Palette) -> Unit, fail: (String) -> Unit): ThemeFiles {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var outgoing by rememberSaveable { mutableStateOf<String?>(null) }
    BackHandler { cancel() }
    val importFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    val bytes = ByteArray(16385)
                    var size = 0
                    checkNotNull(resolver.openInputStream(uri)).use { input ->
                        while (size < bytes.size) {
                            val count = input.read(bytes, size, bytes.size - size)
                            if (count < 0) break
                            require(count > 0)
                            size += count
                        }
                    }
                    require(size < bytes.size)
                    ThemeCodec.import(bytes.decodeToString(0, size, throwOnInvalidSequence = true))
                }
                onImport(imported)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail("Wybierz motyw JSON w wersji 1 z czterema kolorami, do 16 KB.") }
        }
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val text = outgoing
        outgoing = null
        if (uri != null && text != null) scope.launch {
            try {
                withContext(Dispatchers.IO) { checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(text.toByteArray()) } }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail("Nie udało się zapisać pliku motywu.") }
        }
    }
    return ThemeFiles(open = {
        try { importFile.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }
        catch (_: android.content.ActivityNotFoundException) { fail("Brak systemowego wyboru pliku.") }
    }, export = { item ->
        outgoing = ThemeCodec.export(item)
        try { exportFile.launch("OpenMetronome-${item.id}.json") }
        catch (_: android.content.ActivityNotFoundException) { fail("Brak systemowego wyboru pliku.") }
    }, share = { item ->
        scope.launch {
            try {
                val uri = withContext(Dispatchers.IO) {
                    val folder = java.io.File(context.cacheDir, "shared-themes").apply { mkdirs() }
                    val file = java.io.File.createTempFile("OpenMetronome-", ".json", folder)
                    file.writeText(ThemeCodec.export(item))
                    androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.themes", file)
                }
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(android.content.Intent.EXTRA_STREAM, uri)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(android.content.Intent.createChooser(send, "Udostępnij motyw"))
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail("Nie udało się udostępnić motywu. Spróbuj wyeksportować JSON.") }
        }
    })
}
