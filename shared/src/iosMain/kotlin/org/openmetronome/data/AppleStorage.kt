@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.model.MetronomeConfig
import platform.Foundation.*

/** Only a missing file is a first launch. Denied access and unreadable data must surface. */
internal fun readAppleFile(path: String): NSData? = memScoped {
    val error = alloc<ObjCObjectVar<NSError?>>()
    val data = NSData.dataWithContentsOfFile(path, options = 0u, error = error.ptr)
    if (data == null) {
        val cause = checkNotNull(error.value)
        check(cause.domain == NSCocoaErrorDomain && cause.code == NSFileReadNoSuchFileError)
    }
    data
}

class AppleStorage(testId: String? = null) {
    private val testPrefix = testId?.let { "uitest-" + Uuid.parse(it) + "-" }

    internal fun path(name: String): String {
        if (testPrefix != null) return NSTemporaryDirectory() + "/" + testPrefix + name
        val directory = checkNotNull(NSFileManager.defaultManager.URLForDirectory(NSApplicationSupportDirectory,
            NSUserDomainMask, appropriateForURL = null, create = true, error = null))
        return checkNotNull(directory.path) + "/" + name
    }

    fun analyze(rows: List<PlaybackSummary>) = AppleSessionFiles(this).analyze(rows)
    fun presets() = PresetStore(ApplePresetFile(path("presets.json")))
    fun journal() = ManualJournal(AppleJournalFile(path("manual-activities.json")))

    fun loadConfiguration(): MetronomeConfig {
        val data = readAppleFile(path("configuration.json")) ?: return MetronomeConfig()
        val document = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(document.keys == setOf("configuration_v1"))
        return ConfigCodec.decode(document["configuration_v1"] as String).also {
            require(it.sound.customSampleId == null)
        }
    }

    fun saveConfiguration(value: MetronomeConfig) {
        require(value.sound.customSampleId == null)
        val document = mapOf("configuration_v1" to ConfigCodec.encode(value))
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(document, options = 0u, error = null))
        check(data.writeToFile(path("configuration.json"), atomically = true))
    }
}
