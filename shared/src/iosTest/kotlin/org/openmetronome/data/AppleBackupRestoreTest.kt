@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import kotlin.test.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.model.*
import platform.Foundation.*

class AppleBackupRestoreTest {
    private val id = Uuid.random().toString()
    private val old = AppleStorage(id)
    private val config = MetronomeConfig(tempo = Tempo(93))
    private val manager = NSFileManager.defaultManager

    private fun isolated(test: () -> Unit) {
        try {
            old.saveConfiguration(config)
            test()
        } finally {
            // Only temporary paths with this test's random prefix.
            val root = NSTemporaryDirectory()
            val names = checkNotNull(manager.contentsOfDirectoryAtPath(root, error = null))
            names.filterIsInstance<String>().filter { it.startsWith("uitest-$id-") }.forEach {
                manager.removeItemAtPath("$root/$it", error = null)
            }
        }
    }

    private fun legacy(): AppleRestorePlan {
        val session = BackupSession(Uuid.random().toString(), 10, 55, 60, false, false, "UTC", "version=1")
        val source = BackupMetadata(1, "version=1", emptyList(), listOf(session), emptyList(), emptyList())
        return AppleRestorePlan.parse(BackupZip.write(PortableBackup(source, emptyMap())))
    }

    @Test fun previewIsReadOnlyAndActivationSurvivesRestart() = isolated {
        val appearance = old.loadAppearance().copy(automatic = false, manual = "ivory")
        old.saveAppearance(old.loadAppearance(), appearance)
        val prefs = JournalPreferences(musicZone = "UTC", weeklyGoalDays = 3)
        old.saveJournalPreferences(JournalPreferences(), prefs)
        old.presets().save("Przed", config, null)
        val plan = legacy()
        assertEquals(1, plan.sessions)
        assertEquals(config, AppleStorage(id).loadConfiguration())
        old.restoreBackup(plan)
        val opened = AppleStorage(id)
        assertEquals(appearance, opened.loadAppearance())
        assertEquals(prefs, opened.loadJournalPreferences())
        assertTrue(opened.presets().read().isEmpty())
        assertEquals("Przed", old.presets().read().single().name)
        val files = AppleSessionFiles(opened)
        val row = files.backupSessions(files.read()).single()
        assertTrue(row.interrupted && row.finished)
        assertNull(row.timeline)
        assertEquals("version=1", row.config)
        assertEquals(70L, row.checkpointAt)
        assertFails { old.restoreBackup(plan) }
        assertEquals(opened.path("sessions"), AppleStorage(id).path("sessions"))
    }

    @Test fun malformedFileAndFailureAfterWritingConfigurationKeepOldData() = isolated {
        assertFails { AppleRestorePlan.parse(byteArrayOf(1, 2)) }
        var staging = ""
        assertFails {
            old.replaceStore {
                staging = it.path("configuration.json")
                it.saveConfiguration(MetronomeConfig())
                error("simulated failure")
            }
        }
        assertTrue(staging.isNotBlank())
        assertFalse(manager.fileExistsAtPath(staging))
        assertEquals(config, AppleStorage(id).loadConfiguration())
        assertFalse(manager.fileExistsAtPath(old.path("active-store.json")))
    }

    @Test fun missingActiveStoreNeverSilentlyLoadsTheOriginalData() = isolated {
        val next = old.restoreBackup(legacy())
        assertTrue(manager.removeItemAtPath(next.path("configuration.json"), error = null))
        assertFails { AppleStorage(id).loadConfiguration() }
    }

    @Test fun androidArchiveSurvivesRestartAndReexport() = isolated {
        val plan = AppleRestorePlan.parse(androidBackupV3())
        val source = plan.data.backup
        old.restoreBackup(plan)
        val opened = AppleStorage(id)
        val config = ConfigCodec.decode(source.metadata.settings)
        assertEquals(config, opened.loadConfiguration())
        val export = opened.exportBackup(config, AppleSessionFiles(opened).read())
        try {
            val result = AppleRestorePlan.read(export.url).data
            val copy = result.backup
            // Configuration and preference defaults are explicit in the new archive.
            assertEquals(plan.data.preferences, result.preferences)
            assertEquals(source.metadata.copy(settings = ConfigCodec.encode(config),
                preferences = copy.metadata.preferences), copy.metadata)
            val key = source.metadata.samples.single().id
            assertContentEquals(source.sampleFiles.getValue(key), copy.sampleFiles.getValue(key))
        } finally { export.discard() }
    }

    @Test fun providerSnapshotSurvivesRemovalOfSourceFile() = isolated {
        val file = old.exportBackup(config, emptyList())
        val plan = try { AppleRestorePlan.read(file.url) } finally { file.discard() }
        old.saveConfiguration(MetronomeConfig())
        val next = old.restoreBackup(plan)
        assertEquals(config, next.loadConfiguration())
        assertEquals(config, AppleStorage(id).loadConfiguration())
    }
}
