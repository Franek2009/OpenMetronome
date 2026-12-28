@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package org.openmetronome.data

import kotlinx.cinterop.readBytes
import kotlin.test.*
import kotlin.uuid.Uuid
import org.openmetronome.domain.model.*
import platform.Foundation.*

class AppleCsvExportTest {
    private val storage = AppleStorage(Uuid.random().toString())
    private val files = AppleSessionFiles(storage)

    @Test fun emptyFileAndFullHistoryAreWrittenInOrderAndCleanedUp() {
        fun export(): String {
            val result = files.exportCsv(files.read())
            val path = checkNotNull(result.url.path)
            return try {
                assertEquals(files.read().size, result.count)
                val data = checkNotNull(readAppleFile(path))
                checkNotNull(data.bytes).readBytes(data.length.toInt()).decodeToString()
            } finally {
                result.discard()
                assertFalse(NSFileManager.defaultManager.fileExistsAtPath(path))
            }
        }
        try {
            assertEquals(SessionCsvFormat.header, export())
            val config = ConfigCodec.encode(MetronomeConfig(tempo = Tempo(99)))
            val first = PlaybackSummary(Uuid.random().toString(), 0, 1234, "UTC", true, true)
            val second = first.copy(id = Uuid.random().toString(), startedAt = 2000, interrupted = false)
            files.write(RecordedPlayback(second, SessionTimeline(false, listOf(SessionConfiguration(250, config)))))
            files.write(RecordedPlayback(first, SessionTimeline(true, listOf(SessionConfiguration(0, config)))))
            val csv = export().split("\r\n")
            assertEquals(4, csv.size)
            assertTrue(csv[1].startsWith("\"" + first.id + "\""))
            assertTrue(csv[1].contains("\"1970-01-01T00:00:01.234Z\";\"UTC\";\"1234\";\"interrupted\";\"99\""))
            assertTrue(csv[2].endsWith("\"finished\";\"\";\"\";\"\";\"\";\"incomplete\""))
            assertEquals(listOf(second, first), files.read())
            files.write(RecordedPlayback(second, SessionTimeline(true, listOf(SessionConfiguration(0, "broken")))))
            assertTrue(export().split("\r\n")[2].endsWith("\"invalid\""))
            val stale = files.read()
            files.write(RecordedPlayback(first.copy(durationMs = 1500), SessionTimeline(false, emptyList())))
            assertFails { files.exportCsv(stale) }
            assertEquals(2, files.read().size)
        } finally {
            NSFileManager.defaultManager.removeItemAtPath(storage.path("sessions"), error = null)
        }
    }
}
