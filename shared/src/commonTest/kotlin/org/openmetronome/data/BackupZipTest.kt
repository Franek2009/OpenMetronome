package org.openmetronome.data

import kotlin.io.encoding.Base64
import kotlin.test.*
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.*

// Java ZipOutputStream, synthetic v3 metadata from BackupMetadataCompatibilityTest and a 48-frame WAV.
internal fun androidBackupV3() = Base64.decode(
        "UEsDBBQACAgIAKq5blcAAAAAAAAAAAAAAAARAAAAb3Blbm1ldHJvbm9tZS5kYXRjYGBgZmBgEChLLSrOzM+zNeRKKsi1tbQEijGC" +
            "cAGQYAsoOrw5KRGHMgaoUhBggrJVDKBAFwsBBYb/oQCilfk5lH7BCDKBOTTEGZuFILkIRxAIdAWRzo6oIDAlN6wy2SinLCnLoMI5" +
            "16s8KcTA1D8QJu0P1uQaEZWTnOdXkGRkYukbWJCZ7G5g6RviWA71AVGuB6rjMrQ0s9Q1NNI1NkQKBxJ0mwMFDXUNDJFCgBQTWLxz" +
            "MrOhNguCNDoiQiuxPDE71bakqDSVK7e0ODM5Kj8v1RYYplwFRYnJJZnJqe5F+aUFmXnp7okFtr6efqEhrsHxhqYkuoDNxzU42N8P" +
            "5Hg3zxDUxMB+ERGNQMB6hwFJnjs8Mz8nPy+5KjUnESrMDKVZYYmJlYxA5TnaeHhzytFdCh/m9211DwowJFE/zD4eN08/z2CPeEe3" +
            "ENcgovXDXF4NDAxDaNJmJFJvQFpmiW5xRqKRqZlVmaFVIoXACuJzhyQKAXqcomZa9guwyEUSZ4LSzABQSwcIzFTT2YMBAABcBAAA" +
            "UEsDBBQACAgIAKq5blcAAAAAAAAAAAAAAAAwAAAAc2FtcGxlcy8wMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEu" +
            "d2F2C/J0c2thYGAIdwxzTcstURAAshmBsGE3kFHOyMDEIMCQkliSmMAAAjz/vjAy0AwAAFBLBwhDnELuMQAAAIwAAABQSwECFAAU" +
            "AAgICACquW5XzFTT2YMBAABcBAAAEQAAAAAAAAAAAAAAAAAAAAAAb3Blbm1ldHJvbm9tZS5kYXRQSwECFAAUAAgICACquW5XQ5xC" +
            "7jEAAACMAAAAMAAAAAAAAAAAAAAAAADCAQAAc2FtcGxlcy8wMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEud2F2" +
            "UEsFBgAAAAACAAIAnQAAAFECAAAAAA=="
    )

class BackupZipTest {
    private val deflated = androidBackupV3()
    private val id = "00000000-0000-0000-0000-000000000001"
    private val wav = SamplePcm.encodeCanonical(ShortArray(48).apply { this[1] = -500; this[2] = 500 })

    private fun ByteArray.intAt(at: Int) = (0..3).fold(0) { n, i ->
        n or ((this[at + i].toInt() and 255) shl (8 * i))
    }
    private fun ByteArray.putInt(at: Int, value: Int) {
        for (i in 0..3) this[at + i] = (value ushr (8 * i)).toByte()
    }
    private fun ByteArray.directory() = intAt(size - 6)

    @Test fun fileJournalAcceptsTheAndroidArchiveWithDeletedFitAndGroupingHistory() {
        val source = BackupZip.read(deflated)
        val restore = JournalRestore(source)
        assertEquals(source.metadata.sessions, restore.sessions)
        assertEquals(source.metadata.fitOrigins.single(), restore.fit.single().backupOrigin())
        assertEquals(source.metadata.musicActivities.single(), restore.fit.single().activity)
        assertEquals(source.metadata.groupingCorrections, restore.grouping(JournalGrouping()).corrections)
        assertTrue(checkNotNull(restore.preferences).display.keepFullscreenAwake)
    }

    @Test fun javaDeflateAndStoredArchivesPreserveMetadataAndWav() {
        val decoded = BackupZip.read(deflated)
        assertEquals(3, decoded.metadata.version)
        assertEquals("Łódź 🎵", decoded.metadata.musicActivities.single().details.note)
        assertEquals(3, decoded.metadata.fitOrigins.single().summaryReasonCode)
        assertEquals(123L, decoded.metadata.groupingCorrections.single().deletedAt)
        assertContentEquals(wav, decoded.sampleFiles.getValue(id))
        val stored = BackupZip.write(decoded)
        val restored = BackupZip.read(stored)
        assertEquals(decoded.metadata, restored.metadata)
        assertContentEquals(wav, restored.sampleFiles.getValue(id))
        assertContentEquals(stored, BackupZip.write(restored))
    }

    @Test fun acceptDescriptorWithoutSignatureButRejectCorruptOrSurplusCompressedData() {
        val directory = deflated.directory()
        val second = directory + 46 + BackupMetadataCodec.METADATA.length
        val descriptor = directory - 16
        assertEquals(0x08074b50, deflated.intAt(descriptor))
        val shortened = deflated.copyOfRange(0, descriptor) + deflated.copyOfRange(descriptor + 4, deflated.size)
        shortened.putInt(shortened.size - 6, directory - 4)
        assertContentEquals(wav, BackupZip.read(shortened).sampleFiles.getValue(id))
        assertFails { BackupZip.read(deflated.copyOf().apply { putInt(descriptor + 4, 0) }) }
        val surplus = deflated.copyOfRange(0, descriptor) + byteArrayOf(1) +
            deflated.copyOfRange(descriptor, deflated.size)
        surplus.putInt(surplus.size - 6, directory + 1)
        val longer = deflated.intAt(second + 20) + 1
        surplus.putInt(descriptor + 1 + 8, longer)
        surplus.putInt(second + 1 + 20, longer)
        assertFails { BackupZip.read(surplus) }
        val declared = deflated.intAt(second + 24)
        for (size in listOf(declared - 1, declared + 1)) {
            assertFails { BackupZip.read(deflated.copyOf().apply {
                putInt(descriptor + 12, size)
                putInt(second + 24, size)
            }) }
        }
    }

    @Test fun rejectBrokenRecordsNamesOverlapsAndExcessiveSizes() {
        val stored = BackupZip.write(BackupZip.read(deflated))
        val directory = stored.directory()
        val second = directory + 46 + BackupMetadataCodec.METADATA.length
        val sample = stored.intAt(second + 42)
        fun reject(change: ByteArray.() -> Unit) {
            assertFails { BackupZip.read(stored.copyOf().apply(change)) }
        }
        reject { putInt(directory + 24, BackupMetadataCodec.MAX_ARCHIVE_BYTES + 1) }
        reject { putInt(directory + 20, -1) }
        reject { putInt(second + 42, 0) }
        reject { putInt(second + 42, sample + 1) }
        reject { putInt(size - 6, Int.MAX_VALUE) }
        reject { this[30] = 0 }
        reject { this[sample + 30 + 48 + 48] = 1 }
        reject { this[6] = 1; this[directory + 8] = 1 }
        reject { this[8] = 12; this[directory + 10] = 12 }
        reject {
            "../".encodeToByteArray().copyInto(this, second + 46)
            "../".encodeToByteArray().copyInto(this, sample + 30)
        }
        assertFails { BackupZip.read(stored.copyOf(stored.size - 1)) }
        assertFails { BackupZip.read(stored + byteArrayOf(0)) }
        assertFails { BackupZip.read(ByteArray(BackupZip.MAX_FILE_BYTES + 1)) }
    }

    @Test fun requireExactSampleSetAndCanonicalClicks() {
        val original = BackupZip.read(deflated)
        assertFails { BackupZip.write(original.copy(sampleFiles = emptyMap())) }
        assertFails { BackupZip.write(original.copy(sampleFiles = mapOf(id to ByteArray(140)))) }
        assertFails { BackupZip.write(original.copy(sampleFiles = mapOf("unexpected" to wav))) }
        val config = ConfigCodec.encode(MetronomeConfig(sound = SoundConfig(customSampleId = id)))
        val empty = BackupMetadata(3, config, emptyList(), emptyList(), emptyList(), emptyList())
        assertFails { BackupZip.write(PortableBackup(empty, emptyMap())) }
        val valid = PortableBackup(empty.copy(settings = "version=1"), emptyMap())
        assertEquals(valid.metadata, BackupZip.read(BackupZip.write(valid)).metadata)
    }
}
