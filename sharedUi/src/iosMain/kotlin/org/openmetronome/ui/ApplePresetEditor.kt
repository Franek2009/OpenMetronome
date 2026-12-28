package org.openmetronome.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openmetronome.data.*
import org.openmetronome.domain.model.MetronomeConfig

/** Keep pending writes alive when the user switches tabs. */
internal class ApplePresets(private val scope: CoroutineScope, private val storage: AppleStorage, private val lock: Mutex) {
    var rows by mutableStateOf<List<StoredPreset>?>(null)
        private set
    var error by mutableStateOf<String?>(null)

    fun runOperation(operation: PresetStore.() -> List<StoredPreset>) = scope.async(start = CoroutineStart.UNDISPATCHED) {
        lock.withLock {
            try {
                rows = withContext(Dispatchers.Default) { storage.presets().operation() }
                error = null
                true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = if (rows == null) "Nie udało się odczytać presetów." else "Nie udało się zapisać zmian."
                false
            }
        }
    }
}

@Composable
internal fun ApplePresetEditor(model: ApplePresets, config: MetronomeConfig, samples: AppleSamples, load: (MetronomeConfig) -> Unit) {
    LaunchedEffect(model) {
        if (model.rows == null) model.runOperation { read() }.await()
    }
    Column(Modifier.fillMaxSize()) {
        model.error?.let {
            Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(12.dp))
            if (model.rows == null) {
                TextButton({ model.runOperation { read() } }) { Text("Spróbuj ponownie") }
            } else {
                TextButton({ model.error = null }) { Text("Zamknij komunikat") }
            }
        }
        val rows = model.rows
        if (rows != null) {
            PresetEditor(
                presets = rows,
                save = { name, existing -> model.runOperation { save(name, config, existing) } },
                rename = { preset, name -> model.runOperation { rename(preset, name) } },
                delete = { preset -> model.runOperation { delete(preset) } },
                load = { _, value ->
                    when {
                        value == null -> model.error = "Nie można odczytać tego presetu. Nie został zmieniony."
                        samples.busy -> model.error = "Poczekaj na zakończenie zmian w bibliotece."
                        samples.missing(value) -> model.error = "Brak wybranego sampla."
                        else -> {
                            model.error = null
                            load(value)
                        }
                    }
                },
            )
        } else if (model.error == null) {
            Text("Wczytywanie presetów…", modifier = Modifier.padding(16.dp))
        }
    }
}
