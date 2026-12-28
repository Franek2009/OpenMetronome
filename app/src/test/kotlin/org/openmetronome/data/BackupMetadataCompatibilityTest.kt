package org.openmetronome.data

import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.junit.Test
import org.junit.Assert.*
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.*

class BackupMetadataCompatibilityTest {
    private val id = "00000000-0000-0000-0000-000000000001"
    private val config = "version=1\nbpm=99"
    private fun archive(version: Int): ByteArray {
        val wav = SamplePcm.encodeCanonical(ShortArray(48).apply { this[1] = -500; this[2] = 500 })
        val activity = MusicActivity(id, MusicActivityDetails(MusicActivityKind.LESSON, MusicActivitySource.FIT,
            1, 2001, "UTC", 1500, null, emptyList(), "Wiolonczela", "Łódź 🎵"), 3, 5, 5)
        val timeline = SessionTimelineCodec.encode(SessionTimeline(true,
            listOf(SessionConfiguration(0, config), SessionConfiguration(900, "version=1\nbpm=100"))))
        val snapshot = BackupSnapshot(config, listOf(Preset("p", "Próba", config, 1, 2)),
            listOf(PracticeSession(id, -1, 999, 1000, true, true, "UTC", config, timeline)),
            listOf(PracticeDay(id, "1969-12-31", 1), PracticeDay(id, "1970-01-01", 999)),
            listOf(CustomSampleRecord(id, "Klik", 17)), mapOf(id to wav),
            preferences = "version=1\nawake=true\nmusicZone=UTC\npracticeGroupingGap=MINUTES_15",
            musicActivities = listOf(activity),
            groupingCorrections = listOf(GroupingCorrection(id, 1, GroupingCorrectionKind.FINISH_AFTER, id, deletedAt = 123)),
            fitOrigins = listOf(FitActivityOrigin(id, "fit-sha256:v1:" + "a".repeat(64) + ":1", 1,
                "b".repeat(64), 1, 2001, null, 2000, 1500, null, 2, null, 3)))
        val out = ByteArrayOutputStream()
        when (version) {
            1 -> BackupArchive.writeLegacy(snapshot, out)
            2 -> BackupArchive.writeV2(snapshot, out)
            else -> BackupArchive.write(snapshot, out)
        }
        return out.toByteArray()
    }

    private fun metadata(bytes: ByteArray) = ZipInputStream(bytes.inputStream()).use {
        assertEquals("openmetronome.dat", it.nextEntry.name)
        it.readBytes()
    }

    @Test fun completeArchivesTravelFromAndroidThroughSharedCodeAndBack() {
        for (version in 1..3) {
            val original = archive(version)
            val portable = BackupZip.read(original)
            assertEquals(version, portable.metadata.version)
            val stored = BackupZip.write(portable)
            assertArrayEquals(metadata(original), metadata(stored))
            val before = BackupArchive.read(original.inputStream())
            val after = BackupArchive.read(stored.inputStream())
            assertEquals(before.copy(sampleFiles = emptyMap()), after.copy(sampleFiles = emptyMap()))
            assertEquals(before.sampleFiles.keys, after.sampleFiles.keys)
            assertArrayEquals(before.sampleFiles.getValue(id), after.sampleFiles.getValue(id))
        }
    }

    @Test fun androidMetadataMatchesOriginalLayout() {
        // Uncompressed metadata produced by the pre-migration Android writer at 7c53e75.
        val expected = listOf(
            "c259ad05914bfbe5032961b09092695eedbee20a6d7bead9d80675dc4a7fede9",
            "fbe56b5e13691683cb2ef0696b4c8a0cf5b51993b0b6a909355da93246df6c72",
            "1875c791950b8639429fc95d94826410fd9b96da42c4d744c3cd151b11a9cc26"
        )
        for (version in 1..3) {
            val bytes = metadata(archive(version))
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
            assertEquals(expected[version - 1], digest)
        }
    }
}
