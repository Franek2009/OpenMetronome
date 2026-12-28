package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.openmetronome.data.CustomSampleItem

@Composable
fun SampleLibrary(
    samples: List<CustomSampleItem>,
    working: Boolean,
    stopped: Boolean,
    notice: String?,
    onImport: () -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    formats: String = "WAV/MP3/OGG",
) {
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var renameText by rememberSaveable { mutableStateOf("") }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Moje sample (${samples.size}/32)", style = MaterialTheme.typography.titleMedium)
        OutlinedButton(onImport, Modifier.testTag("sample-import"), enabled = stopped && !working && samples.size < 32) {
            Text(if (working) "Przygotowywanie sampla…" else "Importuj sample")
        }
        Text("$formats · do 10 MiB i 10 s · klik do 40 ms", style = MaterialTheme.typography.bodySmall)
        if (!stopped) Text("Zatrzymaj metronom, aby importować lub edytować bibliotekę.")
        notice?.let { Text(it) }
        samples.forEach { sample ->
            Row(Modifier.fillMaxWidth()) {
                Text(if (sample.available) sample.name else "Brak pliku: ${sample.name}", Modifier.weight(1f))
                TextButton({ renameId = sample.id; renameText = sample.name }, enabled = stopped && !working,
                    modifier = Modifier.semantics { contentDescription = "Zmień nazwę sampla ${sample.name}" }) { Text("Nazwa") }
                TextButton({ deleteId = sample.id }, enabled = stopped && !working,
                    modifier = Modifier.semantics { contentDescription = "Usuń sample ${sample.name}" }) { Text("Usuń") }
            }
        }
    }
    renameId?.let { id ->
        AlertDialog(onDismissRequest = { renameId = null }, title = { Text("Nazwa sampla") },
            text = { OutlinedTextField(renameText, { renameText = it.take(80) }, label = { Text("Nazwa") }, singleLine = true) },
            confirmButton = { TextButton({ onRename(id, renameText); renameId = null }, enabled = stopped && renameText.isNotBlank() && !working) { Text("Zapisz") } },
            dismissButton = { TextButton({ renameId = null }) { Text("Anuluj") } })
    }
    deleteId?.let { id ->
        AlertDialog(onDismissRequest = { deleteId = null }, title = { Text("Usunąć sample?") },
            text = { Text("Usunięta zostanie tylko kopia w aplikacji. Sample używany w presecie nie może zostać usunięty. Bieżący wybór wróci do brzmienia Pełny.") },
            confirmButton = { TextButton({
                onDelete(id)
                deleteId = null
            }, enabled = stopped && !working) { Text("Usuń") } },
            dismissButton = { TextButton({ deleteId = null }) { Text("Anuluj") } })
    }
}
