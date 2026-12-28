package org.openmetronome.data

import java.io.Writer

/** The caller owns the writer and supplies the ordered Room snapshot. */
object SessionCsv {
    fun write(sessions: List<PracticeSession>, writer: Writer) = write(sessions.asSequence(), writer)
    fun write(sessions: Sequence<PracticeSession>, writer: Writer) {
        writer.write(SessionCsvFormat.header)
        sessions.forEach { session ->
            writer.write(SessionCsvFormat.row(session.id, session.startedAt, session.checkpointAt, session.zoneId,
                session.durationMs, session.finished, session.interrupted, session.config) {
                session.timeline?.let { SessionTimelineCodec.decode(it, session.durationMs) }
            })
        }
    }
}
