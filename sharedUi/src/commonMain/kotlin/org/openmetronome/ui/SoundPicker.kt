package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import org.openmetronome.domain.model.ClickSound
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.data.CustomSampleItem

@Composable
fun SoundPicker(
    config: MetronomeConfig,
    onChange: (MetronomeConfig) -> Unit,
    customSamples: List<CustomSampleItem>,
    label: @Composable (ClickSound) -> String,
    modifier: Modifier = Modifier,
    title: String = "Dźwięk",
    volume: String = "Głośność aplikacji: ${config.sound.volumePercent}%",
    volumeDescription: String = "Ustaw głośność aplikacji",
    selected: @Composable (String) -> String = { "Brzmienie: $it" },
    close: String = "Zamknij",
) {
    var showPicker by rememberSaveable { mutableStateOf(false) }
    val selectedName = config.sound.customSampleId?.let { id ->
        customSamples.find { it.id == id }?.let { if (it.available) it.name else "Brak pliku: ${it.name}" } ?: "Brak wybranego sampla"
    } ?: if (config.sound.clickSound in ClickSound.visible) label(config.sound.clickSound)
        else "Archiwalne: ${label(config.sound.clickSound)}"
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { heading() })
        Text(volume)
        Slider(config.sound.volumePercent.toFloat(), { value ->
            onChange(config.copy(sound = config.sound.copy(volumePercent = value.roundToInt().coerceIn(0, 100))))
        }, modifier = Modifier.semantics { contentDescription = volumeDescription }, valueRange = 0f..100f, steps = 99)
        OutlinedButton(onClick = { showPicker = true }, modifier = Modifier.sizeIn(minHeight = 48.dp).semantics { contentDescription = "Wybierz brzmienie" }) {
            Text(selected(selectedName))
        }
    }
    if (showPicker) {
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text("Brzmienie") },
            text = {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).selectableGroup()) {
                        items(ClickSound.visible, key = { it.name }) { sound ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = config.sound.customSampleId == null && config.sound.clickSound == sound,
                                role = Role.RadioButton,
                                onClick = {
                                    onChange(config.copy(sound = config.sound.copy(clickSound = sound, customSampleId = null)))
                                    showPicker = false
                                },
                            ), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = config.sound.customSampleId == null && config.sound.clickSound == sound, onClick = null)
                                Text(label(sound), Modifier.padding(start = 8.dp))
                            }
                        }
                        item { Text("Moje sample", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp)) }
                        if (customSamples.isEmpty()) item { Text("Użyj przycisku Importuj sample.") }
                        items(customSamples, key = { it.id }) { sample ->
                            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(
                                selected = config.sound.customSampleId == sample.id, enabled = sample.available, role = Role.RadioButton,
                                onClick = {
                                    onChange(config.copy(sound = config.sound.copy(clickSound = ClickSound.IMPULSE_FULL, customSampleId = sample.id)))
                                    showPicker = false
                                }), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(config.sound.customSampleId == sample.id, null, enabled = sample.available)
                                Text(if (sample.available) sample.name else "Brak pliku: ${sample.name}", Modifier.padding(start = 8.dp))
                            }
                        }
                    }
            },
            confirmButton = { TextButton(onClick = { showPicker = false }) { Text(close) } },
        )
    }
}
