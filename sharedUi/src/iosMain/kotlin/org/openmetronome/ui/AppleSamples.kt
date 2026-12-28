@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.uikit.LocalUIViewController
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.openmetronome.data.*
import org.openmetronome.domain.model.*
import platform.Foundation.NSURL
import platform.UIKit.*
import platform.darwin.NSObject

internal class AppleSamples(
    private val scope: CoroutineScope,
    private val storage: AppleStorage,
    private val lock: Mutex,
    private val stopped: () -> Boolean,
    private val config: () -> MetronomeConfig,
    private val change: (MetronomeConfig) -> Unit,
) {
    var library by mutableStateOf<SampleLibrarySnapshot?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
        private set

    val bank get() = library?.bank.orEmpty()
    fun missing(value: MetronomeConfig) = value.sound.customSampleId?.let { it !in bank } == true

    private fun select(id: String?) {
        val current = config()
        change(current.copy(sound = current.sound.copy(clickSound = ClickSound.IMPULSE_FULL, customSampleId = id)))
    }

    private fun <T> run(
        failure: String,
        operation: AppleSamplesFile.() -> T,
        success: (T) -> Unit,
    ) {
        if (busy || !stopped()) return
        busy = true
        notice = null
        scope.launch {
            try {
                lock.withLock {
                    success(withContext(Dispatchers.Default) { storage.samples().operation() })
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: SampleInPreset) {
                notice = "Ten sample jest używany w presecie. Zmień brzmienie w presecie przed usunięciem."
            } catch (_: Exception) {
                notice = failure
            } finally { busy = false }
        }
    }

    fun load() = run("Nie udało się odczytać biblioteki.", { read() }) { library = it }

    private fun importFile(url: NSURL) = run(
        "Import nie powiódł się. Sprawdź format, rozmiar i długość nagrania lub użyj WAV.",
        { importSample(url) },
    ) {
        library = it.library
        select(it.id)
        notice = if (it.trimmed) "Zaimportowano i przycięto sample." else "Zaimportowano sample."
    }

    fun renameSample(id: String, name: String) =
        run("Nie udało się zmienić nazwy.", { rename(id, name) }) { library = it }

    fun deleteSample(id: String) = run("Nie udało się usunąć sampla.", { delete(id) }) {
        library = it
        if (config().sound.customSampleId == id) select(null)
    }

    // UIKit holds its delegate weakly. Keep it alive across modal recompositions.
    val picker: UIDocumentPickerDelegateProtocol = object : NSObject(), UIDocumentPickerDelegateProtocol {
        override fun documentPicker(controller: UIDocumentPickerViewController, didPickDocumentsAtURLs: List<*>) {
            (didPickDocumentsAtURLs.singleOrNull() as? NSURL)?.let(::importFile)
        }
    }
}

@Composable
internal fun AppleSoundControls(samples: AppleSamples, config: MetronomeConfig, stopped: Boolean,
    change: (MetronomeConfig) -> Unit) {
    val host = LocalUIViewController.current
    val items = samples.library?.items.orEmpty()
    if (!samples.busy) {
        SoundPicker(config, change, items, label = {
            when (it) {
                ClickSound.IMPULSE_FULL -> "Pełny"
                ClickSound.FULL_LOW_750 -> "Niski"
                ClickSound.FULL_HIGH_1200 -> "Jasny"
                ClickSound.FULL_HIGH_1650 -> "Wysoki"
                ClickSound.FULL_SHORT -> "Krótki"
                ClickSound.FULL_HELD -> "Długi"
                ClickSound.SAMPLE_NATURAL -> "Naturalny"
                ClickSound.SAMPLE_SHORT -> "Suchy"
                ClickSound.SAMPLE_LOW -> "Naturalny niski"
                else -> it.name
            }
        })
    }
    when {
        samples.library != null -> SampleLibrary(items, samples.busy, stopped, samples.notice,
            onImport = {
                val picker = UIDocumentPickerViewController(documentTypes = listOf("public.data"),
                    inMode = UIDocumentPickerMode.UIDocumentPickerModeOpen)
                picker.delegate = samples.picker
                host.presentViewController(picker, animated = true, completion = null)
            }, onRename = samples::renameSample, onDelete = samples::deleteSample,
            formats = "WAV, MP3 i OGG zależnie od dekodera iOS")
        samples.busy -> Text("Wczytywanie biblioteki…")
        else -> {
            samples.notice?.let { Text(it) }
            TextButton(samples::load, enabled = stopped) { Text("Ponów odczyt biblioteki") }
        }
    }
}
