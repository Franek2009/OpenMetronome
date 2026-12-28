package org.openmetronome.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.openmetronome.data.AppData
import org.openmetronome.domain.model.ClickSound
import org.openmetronome.platform.audio.AndroidSampleDecoder

@Composable
fun SampleLibraryControls(model: MetronomeViewModel, data: AppData) {
    val context = LocalContext.current.applicationContext
    val samples by data.samples.items.collectAsStateWithLifecycle()
    val working by data.sampleWorking.collectAsStateWithLifecycle()
    val notice by data.sampleNotice.collectAsStateWithLifecycle()
    val state by model.state.collectAsStateWithLifecycle()
    val stopped = !state.keepsScreenOn && state.audio.status != org.openmetronome.audio.PlaybackStatus.STOPPING
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val decoder = AndroidSampleDecoder(context)
            data.importSample({ decoder.name(uri) }, { decoder.decode(uri) }) { id ->
                val current = model.state.value.config
                model.setConfig(current.copy(sound = current.sound.copy(clickSound = ClickSound.IMPULSE_FULL, customSampleId = id)))
            }
        }
    }
    SampleLibrary(samples, working, stopped, notice,
        onImport = { importer.launch(arrayOf("audio/*", "application/ogg")) },
        onRename = { id, name -> data.renameSample(id, name) },
        onDelete = { id ->
            data.deleteSample(id) {
                val current = model.state.value.config
                if (current.sound.customSampleId == id) model.setConfig(current.copy(sound = current.sound.copy(customSampleId = null, clickSound = ClickSound.IMPULSE_FULL)))
            }
        })
}
