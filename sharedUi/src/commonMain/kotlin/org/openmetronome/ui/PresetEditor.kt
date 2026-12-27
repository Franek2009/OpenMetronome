package org.openmetronome.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import org.openmetronome.data.*
import org.openmetronome.domain.model.MetronomeConfig

@Composable
fun PresetEditor(
    presets: List<StoredPreset>,
    save: (String, StoredPreset?) -> Deferred<Boolean>,
    rename: (StoredPreset, String) -> Deferred<Boolean>,
    delete: (StoredPreset) -> Unit,
    load: (String, MetronomeConfig?) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val selected = presets.firstOrNull { it.id == selectedId }
    var deleting by remember { mutableStateOf<StoredPreset?>(null) }
    val editorFocus = remember { FocusRequester() }
    val writer = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    fun write(action: () -> Deferred<Boolean>) {
        if (saving || name.isBlank()) return
        saving = true
        val pending = action()
        writer.launch {
            try {
                if (pending.await()) {
                    name = ""
                    selectedId = null
                }
            } finally { saving = false }
        }
    }
    // Keep Done within Compose: Oreo can restore cleared window focus to its sole editor.
    Column(Modifier.fillMaxSize().focusRequester(editorFocus).focusable().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Presety", style = MaterialTheme.typography.headlineMedium)
        OutlinedTextField(name, { name = it.take(PresetRules.MAX_NAME_LENGTH) }, enabled = !saving, label = { Text("Nazwa presetu") }, singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { editorFocus.requestFocus() }))
        Button({ write { save(name, null) } }, enabled = !saving && name.isNotBlank()) { Text("Zapisz jako nowy") }
        selected?.let { preset ->
            Text("Edytujesz: ${preset.name}")
            TextButton({ write { rename(preset, name) } }, enabled = !saving && name.isNotBlank()) { Text("Zmień nazwę") }
            TextButton({ write { save(name, preset) } }, enabled = !saving && name.isNotBlank()) { Text("Zastąp bieżącymi ustawieniami") }
        }
        if (presets.isEmpty()) Text("Nie zapisano jeszcze presetów.")
        presets.forEach { preset ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    val value = remember(preset.config) { runCatching { ConfigCodec.decode(preset.config) }.getOrNull() }
                    Column(Modifier.fillMaxWidth().clickable(enabled = value != null) {
                        load(preset.name, value)
                    }.heightIn(min = 48.dp)) {
                        Text(preset.name, style = MaterialTheme.typography.titleMedium)
                        value?.let { Text("${it.effectiveBpmLabel} BPM · ${it.timeSignature.numerator}/${it.timeSignature.denominator}") }
                    }
                    Row {
                        TextButton({ load(preset.name, value) }) { Text("Wczytaj") }
                        TextButton({ selectedId = preset.id; name = preset.name }, enabled = !saving) { Text("Edytuj") }
                        TextButton({ deleting = preset }, enabled = !saving) { Text("Usuń") }
                    }
                }
            }
        }
    }
    deleting?.let { preset ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Usunąć preset?") },
            text = { Text("${preset.name}\nHistoria ćwiczeń pozostanie zachowana.") },
            confirmButton = { TextButton({ delete(preset); deleting = null; if (selectedId == preset.id) selectedId = null }) { Text("Usuń") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Anuluj") } })
    }
}
