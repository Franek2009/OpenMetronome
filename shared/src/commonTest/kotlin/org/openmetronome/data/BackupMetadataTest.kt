package org.openmetronome.data

import kotlin.io.encoding.Base64
import kotlin.test.*

class BackupMetadataTest {
    // openmetronome.dat from the synthetic Android BackupMetadataCompatibilityTest at 7c53e75.
    private val archives = listOf(
        "AAAAAQAAABB2ZXJzaW9uPTEKYnBtPTk5AAAAAQAAAAFwAAAABlByw7NiYQAAABB2ZXJzaW9uPTEKYnBtPTk5AAAAAAAAAAEAAAAA" +
            "AAAAAgAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAx//////////8AAAAAAAAD5wAAAAAAAAPoAQEA" +
            "AAADVVRDAAAAEHZlcnNpb249MQpicG09OTkAAAACAAAAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMQAAAAox" +
            "OTY5LTEyLTMxAAAAAAAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxAAAACjE5NzAtMDEtMDEAAAAA" +
            "AAAD5wAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxAAAABEtsaWsAAAAAAAAAEQ==",
        "AAAAAgAAABB2ZXJzaW9uPTEKYnBtPTk5AAAAAQAAAAFwAAAABlByw7NiYQAAABB2ZXJzaW9uPTEKYnBtPTk5AAAAAAAAAAEAAAAA" +
            "AAAAAgAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAx//////////8AAAAAAAAD5wAAAAAAAAPoAQEA" +
            "AAADVVRDAAAAEHZlcnNpb249MQpicG09OTkBAAAAWEFBQUFBUUVBQUFBQ0FBQUFBQUFBQUFBQUFBQVFkbVZ5YzJsdmJqMHhDbUp3" +
            "YlQwNU9RQUFBQUFBQUFPRUFBQUFFWFpsY25OcGIyNDlNUXBpY0cwOU1UQXcAAAACAAAAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAw" +
            "LTAwMDAwMDAwMDAwMQAAAAoxOTY5LTEyLTMxAAAAAAAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAx" +
            "AAAACjE5NzAtMDEtMDEAAAAAAAAD5wAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxAAAABEtsaWsA" +
            "AAAAAAAAEQEAAABTdmVyc2lvbj0xCmF3YWtlPXRydWUKcmVkdWNlTW90aW9uPWZhbHNlCm1pbmltdW1TZXNzaW9uU2Vjb25kcz0y" +
            "MAphY3RpdmVEYXlNaW51dGVzPTU=",
        "AAAAAwAAABB2ZXJzaW9uPTEKYnBtPTk5AAAAAQAAAAFwAAAABlByw7NiYQAAABB2ZXJzaW9uPTEKYnBtPTk5AAAAAAAAAAEAAAAA" +
            "AAAAAgAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAx//////////8AAAAAAAAD5wAAAAAAAAPoAQEA" +
            "AAADVVRDAAAAEHZlcnNpb249MQpicG09OTkBAAAAWEFBQUFBUUVBQUFBQ0FBQUFBQUFBQUFBQUFBQVFkbVZ5YzJsdmJqMHhDbUp3" +
            "YlQwNU9RQUFBQUFBQUFPRUFBQUFFWFpsY25OcGIyNDlNUXBpY0cwOU1UQXcAAAACAAAAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAw" +
            "LTAwMDAwMDAwMDAwMQAAAAoxOTY5LTEyLTMxAAAAAAAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAx" +
            "AAAACjE5NzAtMDEtMDEAAAAAAAAD5wAAAAEAAAAkMDAwMDAwMDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxAAAABEtsaWsA" +
            "AAAAAAAAEQEAAABBdmVyc2lvbj0xCmF3YWtlPXRydWUKbXVzaWNab25lPVVUQwpwcmFjdGljZUdyb3VwaW5nR2FwPU1JTlVURVNf" +
            "MTUAAAABAAAAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAwMDAwMQAAAAZMRVNTT04AAAADRklUAAAAAAAAAAEAAAAA" +
            "AAAH0QAAAANVVEMAAAAAAAAF3AAAAAAAAAAAAQAAAAtXaW9sb25jemVsYQAAAAAAAAADAAAAAAAAAAUBAAAAAAAAAAUAAAAAAAAA" +
            "AQAAACQwMDAwMDAwMC0wMDAwLTAwMDAtMDAwMC0wMDAwMDAwMDAwMDEAAAAMxYHDs2TFuiDwn461R1JQMQAAAAEAAAAkMDAwMDAw" +
            "MDAtMDAwMC0wMDAwLTAwMDAtMDAwMDAwMDAwMDAxAAAAAAAAAAEAAAAMRklOSVNIX0FGVEVSAAAAJDAwMDAwMDAwLTAwMDAtMDAw" +
            "MC0wMDAwLTAwMDAwMDAwMDAwMQABAAAAAAAAAHtGSVQx/////wAAAAEAJDAwMDAwMDAwLTAwMDAtMDAwMC0wMDAwLTAwMDAwMDAw" +
            "MDAwMQBQZml0LXNoYTI1Njp2MTphYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFhYWFh" +
            "YWFhYWFhYWFhOjEAAAABAEBiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJiYmJi" +
            "YmJiYmJiAAAAAAAAAAEAAAAAAAAH0f//////////AAAAAAAAB9AAAAAAAAAF3P//////////AAAAAv////8AAAAD"
    ).map { Base64.decode(it) }

    private fun encode(value: BackupMetadata): ByteArray {
        var result = byteArrayOf()
        BackupMetadataCodec.write(value) { buffer, count -> result += buffer.copyOf(count) }
        return result
    }

    @Test fun androidFixturesRoundTripByteForByte() {
        archives.forEachIndexed { index, bytes ->
            val snapshot = BackupMetadataCodec.read(bytes)
            assertEquals(index + 1, snapshot.version)
            assertEquals("Próba", snapshot.presets.single().name)
            assertEquals(listOf(1L, 999L), snapshot.days.map { it.durationMs })
            assertEquals("Klik", snapshot.samples.single().name)
            val session = snapshot.sessions.single()
            assertTrue(session.interrupted)
            assertEquals(-1L, session.startedAt)
            if (index == 0) {
                assertNull(session.timeline)
                assertNull(snapshot.preferences)
            } else {
                val timeline = SessionTimelineCodec.decode(checkNotNull(session.timeline), session.durationMs)
                assertEquals(listOf(0L, 900L), timeline.changes.map { it.offsetMs })
                assertEquals(session.timeline, SessionTimelineCodec.encode(timeline))
                assertTrue(BackupPreferencesCodec.decode(checkNotNull(snapshot.preferences)).display.keepFullscreenAwake)
            }
            if (index == 2) {
                assertEquals("Łódź 🎵", snapshot.musicActivities.single().details.note)
                assertEquals(123L, snapshot.groupingCorrections.single().deletedAt)
                assertEquals(3, snapshot.fitOrigins.single().summaryReasonCode)
            }
            assertContentEquals(bytes, encode(snapshot))
        }
    }

    @Test fun truncatedLengthTrailingBytesAndBrokenReferencesAreRejected() {
        for (bytes in archives) {
            assertFails { BackupMetadataCodec.read(bytes.copyOf(bytes.size - 1)) }
            assertFails { BackupMetadataCodec.read(bytes + 0.toByte()) }
            assertFails { BackupMetadataCodec.read(bytes.copyOf().apply { this[4] = 127 }) }
        }
        val value = BackupMetadataCodec.read(archives.last())
        val day = value.days.first()
        for (invalid in listOf(
            value.copy(days = listOf(day.copy(date = "2025-02-29"))),
            value.copy(days = listOf(day.copy(sessionId = "unknown"))),
            value.copy(presets = value.presets + value.presets),
            value.copy(sessions = listOf(value.sessions.single().copy(timeline = "AAAA"))),
            value.copy(fitOrigins = listOf(value.fitOrigins.single().copy(originalStartAt = 0, originalEndAt = 2000))),
        )) assertFails { BackupMetadataCodec.read(encode(invalid)) }
    }

    @Test fun chunksKeepUtf8AndLargeTimelinesIntact() {
        val value = BackupMetadataCodec.read(archives.last())
        val timeline = SessionTimeline(true, List(300) { SessionConfiguration(it.toLong(), value.settings) })
        val encoded = SessionTimelineCodec.encode(timeline)
        assertEquals(timeline, SessionTimelineCodec.decode(encoded, 1000))
        val many = value.copy(presets = List(400) { value.presets.single().copy(id = it.toString()) },
            sessions = listOf(value.sessions.single().copy(timeline = encoded)))
        assertEquals(many, BackupMetadataCodec.read(encode(many)))
        assertFails { BackupMetadataCodec.write(many) { _, _ -> error("write failed") } }
    }
}
