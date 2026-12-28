@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.MetronomeConfig
import platform.Foundation.*

/** Called on the history queue while the UI coordinator holds the storage lock. */
internal fun AppleStorage.exportBackup(expected: MetronomeConfig, rows: List<PlaybackSummary>): AppleExportFile {
    val configuration = loadConfiguration()
    check(configuration == expected)
    val sessions = AppleSessionFiles(this).backupSessions(rows)
    val zones = mutableMapOf<String, AppleJournalZone>()
    val days = backupDays(sessions) { name, at -> zones.getOrPut(name) { AppleJournalZone(name) }.sliceAt(at) }
    val grouping = AppleGroupingFile(this).read()
    val settings = loadJournalPreferences()
    val preferences = BackupPreferences(statistics = settings.practice, groupingGap = grouping.gap,
        musicStatistics = BackupMusicPreferences(settings.musicZone ?: journalZoneId(), settings.musicDayMinutes,
            settings.weeklyGoalDays))

    // Include deleted records and their import identities, which are hidden from the journal UI.
    val manual = AppleJournalFile(path("manual-activities.json")).read()
    val fit = AppleFitFile(path("fit-activities.json")).read()
    val library = samples().read()
    val wavs = library.bank.mapValues { SamplePcm.encodeCanonical(it.value) }
    val samples = library.items.map {
        check(it.available)
        // The original Apple library does not store a creation time.
        BackupSample(it.id, it.name, createdAt = 0L)
    }
    val metadata = BackupMetadata(BackupMetadataCodec.VERSION, ConfigCodec.encode(configuration),
        presets().read(), sessions, days, samples, BackupPreferencesCodec.encode(preferences),
        manual + fit.map { it.activity }, grouping.corrections, fit.map { it.backupOrigin() })
    val bytes = BackupZip.write(PortableBackup(metadata, wavs))
    return stageAppleExport("OpenMetronome", "ombak", sessions.size) { destination ->
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        check(data.writeToFile(destination, atomically = true))
    }
}
