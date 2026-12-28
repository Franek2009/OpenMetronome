package org.openmetronome.data

import kotlin.test.*
import org.openmetronome.domain.model.*

class SessionCsvFormatTest {
    private val config = ConfigCodec.encode(MetronomeConfig(tempo = Tempo(87), tempoPercent = TempoPercent.HALF))

    @Test fun exactSchemaAndInitialTempo() {
        assertEquals("\uFEFF\"session_id\";\"started_at\";\"checkpoint_at\";\"zone_id\";\"duration_ms\";\"status\";" +
            "\"initial_bpm\";\"meter\";\"initial_multiplier_percent\";\"initial_effective_bpm\";\"configuration_history\"\r\n",
            SessionCsvFormat.header)
        val line = SessionCsvFormat.row("ż;\"\n", 0, 125100, "UTC", 125100, true, false, config) {
            SessionTimeline(true, listOf(SessionConfiguration(0, config)))
        }
        assertEquals("\"ż;\"\"\n\";\"1970-01-01T00:00:00Z\";\"1970-01-01T00:02:05.1Z\";\"UTC\";" +
            "\"125100\";\"finished\";\"87\";\"4/4\";\"50\";\"43.5\";\"complete\"\r\n", line)
    }

    @Test fun zoneOffsetsAreEvaluatedSeparatelyAtEachInstant() {
        val at = kotlin.time.Instant.parse("2024-10-27T01:00:00Z").toEpochMilliseconds()
        assertEquals("2024-10-27T02:59:59.999+02:00", sessionTimestamp(at - 1, "Europe/Warsaw"))
        assertEquals("2024-10-27T02:00:00+01:00", sessionTimestamp(at, "Europe/Warsaw"))
        assertEquals("1969-12-31T20:30:00.01-03:30", sessionTimestamp(10, "-03:30"))
        assertEquals("1970-01-01T00:00:00Z", sessionTimestamp(0, "Invalid/Zone"))
    }

    @Test fun damagedHistoryAndDangerousCells() {
        for (prefix in listOf("=", "+", "-", "@", "  =")) {
            val row = SessionCsvFormat.row(prefix, 0, 1, "UTC", 1, true, true, "broken") { error("fixture") }
            assertTrue(row.startsWith("\"'$prefix\";"))
            assertTrue(row.endsWith("\"interrupted\";\"\";\"\";\"\";\"\";\"invalid\"\r\n"))
        }
        assertTrue(SessionCsvFormat.row("s", 0, 1, "UTC", 1, false, false, null) { null }
            .endsWith("\"in_progress\";\"\";\"\";\"\";\"\";\"unknown\"\r\n"))
    }
}
