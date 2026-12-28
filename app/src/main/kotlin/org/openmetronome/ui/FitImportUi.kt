package org.openmetronome.ui

import android.provider.OpenableColumns
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.openmetronome.data.AppData
import org.openmetronome.domain.fit.FitReadLimits

@Composable
internal fun FitImportEntry(data: AppData) {
    val model: FitImportViewModel = viewModel()
    val screen by model.screen.collectAsStateWithLifecycle()
    val resolver = LocalContext.current.applicationContext.contentResolver
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        model.load(data, uris.take(FitReadLimits().files + 1).mapIndexed { index, uri ->
            val signal = CancellationSignal()
            FitInput("Plik ${index + 1}", displayName = {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null, signal)
                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
            }, cancel = signal::cancel) {
                resolver.openAssetFileDescriptor(uri, "r", signal)?.createInputStream()
            }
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
        is FitImportScreen.Preview -> FitImportDialog({ ids ->
            data.fitMatchDetails(ids).map { FitMatchInfo(it.kind, it.startAt, it.zoneId, it.timerDurationMs, it.deletedAt) }
        }, state, model::close, { model.commit(data, state.revision) },
            { kind, instrument -> model.applyDescription(state.revision, kind, instrument) },
            { index, change -> model.update(state.revision, index, change) })
    }
}
