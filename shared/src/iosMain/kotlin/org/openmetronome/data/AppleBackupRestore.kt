@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.autoreleasepool
import platform.Foundation.*

/** Only the checked snapshot is available to the confirmation dialog. Never reopen the provider URL. */
class AppleRestorePlan private constructor(internal val data: JournalRestore) {
    private val source get() = data.backup.metadata
    val version get() = source.version
    val sessions get() = source.sessions.size
    val presets get() = source.presets.size
    val activities get() = source.musicActivities.size
    val samples get() = source.samples.size

    companion object {
        fun read(url: NSURL) = parse(readAppleDocument(url, BackupZip.MAX_FILE_BYTES))
        internal fun parse(bytes: ByteArray): AppleRestorePlan {
            val journal = JournalRestore(BackupZip.read(bytes))
            // The journal derives days locally. Check the same bounds as export before accepting the archive.
            appleBackupDays(journal.sessions)
            return AppleRestorePlan(journal)
        }
    }
}

// iOS uses system display settings. Carry the Android flags through the next export.
internal fun AppleStorage.backupDisplay(): PracticeDisplayPreferences {
    val data = readAppleFile(path("backup-display.json")) ?: return PracticeDisplayPreferences()
    val doc = NSJSONSerialization.JSONObjectWithData(data, options = 0u, error = null) as Map<*, *>
    return PracticeDisplayPreferences((doc["awake"] as String).toBooleanStrict(),
        (doc["reduceMotion"] as String).toBooleanStrict())
}

internal fun AppleStorage.restoreBackup(plan: AppleRestorePlan): AppleStorage {
    val data = plan.data
    val source = data.backup.metadata
    val preferences = data.settings(loadJournalPreferences())
    val grouping = data.grouping(AppleGroupingFile(this).read())
    val display = data.preferences?.display ?: backupDisplay()
    val config = ConfigCodec.decode(source.settings)
    return replaceStore { next ->
        val library = next.samples()
        library.restore(data.backup)
        val (samples, wavs) = library.backupSamples()
        check(samples == source.samples)
        for ((id, bytes) in data.backup.sampleFiles) check(wavs.getValue(id).contentEquals(bytes))
        next.saveConfiguration(config)
        check(next.loadConfiguration() == config)
        ApplePresetFile(next.path("presets.json")).replace(source.presets)
        check(next.presets().read() == source.presets.sortedByDescending { it.updatedAt })

        val history = AppleSessionFiles(next)
        for (row in data.sessions) autoreleasepool { history.restore(row) }
        val restored = history.backupSessions(history.read())
        check(restored.associateBy { it.id } == data.sessions.associateBy { it.id })

        val manual = AppleJournalFile(next.path("manual-activities.json"))
        manual.replace(data.manual)
        check(manual.read() == data.manual)
        val fit = AppleFitFile(next.path("fit-activities.json"))
        fit.replace(data.fit)
        check(fit.read() == data.fit)

        next.saveJournalPreferences(JournalPreferences(), preferences)
        check(next.loadJournalPreferences() == preferences)
        val rules = AppleGroupingFile(next)
        rules.replace(JournalGrouping(), grouping)
        check(rules.read() == grouping)
        val doc = mapOf("awake" to display.keepFullscreenAwake.toString(), "reduceMotion" to display.reduceMotion.toString())
        val flags = checkNotNull(NSJSONSerialization.dataWithJSONObject(doc, options = 0u, error = null))
        check(flags.writeToFile(next.path("backup-display.json"), atomically = true))
        check(next.backupDisplay() == display)
    }
}
