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

class AppleStorage private constructor(private val testPrefix: String?, fixed: String?) {
    constructor(testId: String? = null) : this(testId?.let { "uitest-" + Uuid.parse(it) + "-" }, null)

    // Each coordinator stays pinned to its own files, including callbacks arriving after a restore.
    private val generation by lazy { fixed ?: activeGeneration() }

    private fun activeGeneration(): String? {
        val data = readAppleFile(basePath("active-store.json")) ?: return null
        val doc = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        val id = Uuid.parse(doc["store"] as String).toString()
        check(NSFileManager.defaultManager.fileExistsAtPath(basePath("store-$id/configuration.json")))
        return id
    }

    internal fun replaceStore(populate: (AppleStorage) -> Unit): AppleStorage {
        val previous = generation
        val id = Uuid.random().toString()
        val path = basePath("store-$id")
        val manager = NSFileManager.defaultManager
        check(manager.createDirectoryAtPath(path, withIntermediateDirectories = false, attributes = null, error = null))
        val next = AppleStorage(testPrefix, id)
        try {
            populate(next)
            check(readAppleFile(next.path("configuration.json")) != null)
            val marker = checkNotNull(NSJSONSerialization.dataWithJSONObject(mapOf("store" to id), options = 0u, error = null))
            check(activeGeneration() == previous)
            check(marker.writeToFile(basePath("active-store.json"), atomically = true))
        } catch (failure: Exception) {
            manager.removeItemAtPath(path, error = null)
            throw failure
        }
        return next
    }

    internal fun path(name: String): String {
        if (name == "appearance.json") return basePath(name)
        return basePath(generation?.let { "store-$it/$name" } ?: name)
    }

    private fun basePath(name: String): String {
        if (testPrefix != null) return NSTemporaryDirectory() + "/" + testPrefix + name
        val directory = checkNotNull(NSFileManager.defaultManager.URLForDirectory(NSApplicationSupportDirectory,
            NSUserDomainMask, appropriateForURL = null, create = true, error = null))
        return checkNotNull(directory.path) + "/" + name
    }

    fun analyze(rows: List<PlaybackSummary>, preferences: StatisticsPreferences = StatisticsPreferences()) =
        AppleSessionFiles(this).analyze(rows, preferences)
    fun presets() = PresetStore(ApplePresetFile(path("presets.json"))) { samples().available(it) }
    fun samples() = AppleSamplesFile(this)
    fun journal() = ManualJournal(AppleJournalFile(path("manual-activities.json")))
    fun fit() = FitJournal(AppleFitFile(path("fit-activities.json")))

    fun loadConfiguration(): MetronomeConfig {
        val data = readAppleFile(path("configuration.json")) ?: return MetronomeConfig()
        val document = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
        require(document.keys == setOf("configuration_v1"))
        return ConfigCodec.decode(document["configuration_v1"] as String)
    }

    fun saveConfiguration(value: MetronomeConfig) {
        value.sound.customSampleId?.let { require(samples().available(it)) }
        val document = mapOf("configuration_v1" to ConfigCodec.encode(value))
        val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(document, options = 0u, error = null))
        check(data.writeToFile(path("configuration.json"), atomically = true))
    }
}

fun AppleStorage.loadJournalPreferences(): JournalPreferences {
    val data = readAppleFile(path("statistics.json")) ?: return JournalPreferences()
    val doc = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
    fun field(key: String) = doc[key] as String
    require(doc.size == 6 && field("version") == "1")
    return JournalPreferences(StatisticsPreferences(field("minimum").toInt(), field("practiceDay").toInt()),
        field("zone").ifEmpty { null }, field("musicDay").toInt(), field("goal").ifEmpty { null }?.toInt())
}

fun AppleStorage.saveJournalPreferences(previous: JournalPreferences, value: JournalPreferences) {
    check(loadJournalPreferences() == previous)
    val doc = mapOf("version" to "1", "minimum" to value.practice.minimumSessionSeconds.toString(),
        "practiceDay" to value.practice.activeDayMinutes.toString(), "zone" to value.musicZone.orEmpty(),
        "musicDay" to value.musicDayMinutes.toString(), "goal" to value.weeklyGoalDays?.toString().orEmpty())
    val data = checkNotNull(NSJSONSerialization.dataWithJSONObject(doc, options = 0u, error = null))
    check(data.writeToFile(path("statistics.json"), atomically = true))
}
