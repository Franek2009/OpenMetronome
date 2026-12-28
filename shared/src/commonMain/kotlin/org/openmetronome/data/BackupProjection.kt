package org.openmetronome.data

internal fun PlaybackSummary.forBackup(timeline: SessionTimeline): BackupSession {
    require(finished)
    timeline.validateOffsets(durationMs)
    val first = requireNotNull(timeline.changes.firstOrNull { it.offsetMs == 0L })
    return BackupSession(id, startedAt, addExact(startedAt, durationMs), durationMs, finished, interrupted,
        zoneId, first.config, SessionTimelineCodec.encode(timeline))
}

/** A zone transition can split a local day into several slices. Emit only one row per session/date. */
internal fun backupDays(sessions: List<BackupSession>, sliceAt: (String, Long) -> MusicDaySlice): List<BackupDay> {
    val result = mutableListOf<BackupDay>()
    for (row in sessions) {
        val byDay = linkedMapOf<Long, Long>()
        val end = addExact(row.startedAt, row.durationMs)
        var at = row.startedAt
        while (at < end) {
            val slice = sliceAt(row.zoneId, at)
            val until = minOf(end, slice.untilMs)
            require(until > at)
            byDay[slice.epochDay] = addExact(byDay[slice.epochDay] ?: 0L, until - at)
            require(result.size + byDay.size <= BackupMetadataCodec.MAX_ITEMS)
            at = until
        }
        byDay.forEach { (day, duration) -> result.add(BackupDay(row.id, JournalMonth.date(day), duration)) }
    }
    return result
}

internal fun FitRecord.backupOrigin(): BackupFitOrigin = with(origin.summary) {
    BackupFitOrigin(activity.id, origin.key, 1, origin.fingerprint, startAt, endAt, reportedEndAt,
        reportedElapsedMs, reportedTimerMs, origin.intervalResolutionMs, sport, subSport, reason?.fitSummaryCode())
}
