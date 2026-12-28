@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import org.openmetronome.domain.model.MetronomeConfig
import platform.Foundation.*

/** Called on the history queue while the UI coordinator holds the storage lock. */
internal fun AppleStorage.exportBackup(expected: MetronomeConfig, rows: List<PlaybackSummary>): AppleExportFile {
    val configuration = loadConfiguration()
    check(configuration == expected)
    val sessions = AppleSessionFiles(this).backupSessions(rows)
    val days = appleBackupDays(sessions)
    val grouping = AppleGroupingFile(this).read()
    val settings = loadJournalPreferences()
    val preferences = BackupPreferences(display = backupDisplay(), statistics = settings.practice, groupingGap = grouping.gap,
        musicStatistics = BackupMusicPreferences(settings.musicZone ?: journalZoneId(), settings.musicDayMinutes,
            settings.weeklyGoalDays))

    // Include deleted records and their import identities, which are hidden from the journal UI.
    val manual = AppleJournalFile(path("manual-activities.json")).read()
    val fit = AppleFitFile(path("fit-activities.json")).read()
    val (samples, wavs) = samples().backupSamples()
    val metadata = BackupMetadata(BackupMetadataCodec.VERSION, ConfigCodec.encode(configuration),
        presets().read(), sessions, days, samples, BackupPreferencesCodec.encode(preferences),
        manual + fit.map { it.activity }, grouping.corrections, fit.map { it.backupOrigin() })
    val bytes = BackupZip.write(PortableBackup(metadata, wavs))
    return stageAppleExport("OpenMetronome", "ombak", sessions.size) { destination ->
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        check(data.writeToFile(destination, atomically = true))
    }
}

internal fun appleBackupDays(sessions: List<BackupSession>): List<BackupDay> {
    val zones = mutableMapOf<String, AppleJournalZone>()
    return backupDays(sessions) { name, at -> zones.getOrPut(name) { AppleJournalZone(name) }.sliceAt(at) }
}
