package org.openmetronome.domain.fit

import kotlin.test.*
import org.openmetronome.data.FitImportIdentity
import org.openmetronome.domain.model.MusicActivityInterval

class FitStreamReaderTest {
    // Synthetic Android fixture paused-big-endian.fit. Run the same bytes on Kotlin/Native.
    private val bytes = "0c1034086d0000002e4649544000000000010001000004420001001206fd048602048607048608048605010006010002448b9c45448b9b800002ffd5000208f00000410000150003fd048600010001010001809b8b44000001bd9b8b44000101fd9b8b44000001459c8b440004430000220001010284030100b59d".hexToByteArray()

    private fun read(raw: ByteArray, budget: FitReadBudget = FitReadBudget()): FitActivityFile {
        var offset = 0
        return FitStreamReader.read(FitSource { buffer, length ->
            val count = minOf(length, 7, raw.size - offset)
            if (count == 0) -1 else {
                raw.copyInto(buffer, 0, offset, offset + count)
                offset += count
                count
            }
        }, budget)
    }

    @Test
    fun shortReadsPreserveTimerBreaksAndWholeFileDigest() {
        val file = read(bytes)
        assertEquals("697f4b15ebac93642855c471c0c7da93cc0805ed3684b26c774507d09c41a06a", file.sha256)
        val session = assertIs<FitSession.Complete>(file.sessions.single())
        assertEquals(133_360L, session.summary.reportedTimerMs)
        assertEquals(listOf(61_000L, 72_000L), session.intervals.map { it.endAt - it.startAt })
        assertEquals(64_000L, session.intervals.last().startAt - session.intervals.first().endAt)
    }

    @Test
    fun corruptAndOversizedInputNeverReturnPartialActivities() {
        val corrupt = bytes.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        assertEquals(FitFailureKind.CORRUPT, assertFailsWith<FitReadException> { read(corrupt) }.kind)
        val budget = FitReadBudget(FitReadLimits(batchBytes = bytes.size))
        read(bytes, budget)
        assertEquals(FitFailureKind.LIMIT, assertFailsWith<FitReadException> { read(bytes, budget) }.kind)
    }

    @Test
    fun fingerprintMatchesAndroidV1() {
        val summary = FitSessionSummary(10_000, 14_000, 4_000, 3_001, 14_000, 0, 0)
        val session = FitSession.Complete(3, summary, listOf(MusicActivityInterval(10_000, 13_000)))
        val identity = FitImportIdentity.from("a".repeat(64), session)
        assertEquals("8645c7c65f95903ff2c9780fe347747fb56560e65e93d765e9ce8c20456e6d41", identity.fingerprint)
    }
}
