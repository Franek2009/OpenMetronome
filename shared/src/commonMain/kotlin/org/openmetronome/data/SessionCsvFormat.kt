package org.openmetronome.data

/** One line at a time. The platform owns the snapshot, timeline decoder and destination. */
object SessionCsvFormat {
    val header = "\uFEFF" + line(listOf("session_id", "started_at", "checkpoint_at", "zone_id", "duration_ms",
        "status", "initial_bpm", "meter", "initial_multiplier_percent", "initial_effective_bpm", "configuration_history"))

    fun row(
        id: String, startedAt: Long, checkpointAt: Long, zoneId: String, durationMs: Long,
        finished: Boolean, interrupted: Boolean, initialConfig: String?, history: () -> SessionTimeline?,
    ): String {
        val config = initialConfig?.let { runCatching { ConfigCodec.decode(it) }.getOrNull() }
        val state = when {
            interrupted -> "interrupted"
            finished -> "finished"
            else -> "in_progress"
        }
        val timeline = try {
            when (history()?.complete) {
                true -> "complete"
                false -> "incomplete"
                null -> "unknown"
            }
        } catch (_: Exception) { "invalid" }
        return line(listOf(id, sessionTimestamp(startedAt, zoneId), sessionTimestamp(checkpointAt, zoneId),
            zoneId, durationMs.toString(), state, config?.tempo?.bpm?.toString().orEmpty(),
            config?.timeSignature?.let { it.numerator.toString() + "/" + it.denominator }.orEmpty(),
            config?.tempoPercent?.percent?.toString().orEmpty(), config?.effectiveBpmLabel.orEmpty(), timeline))
    }

    private fun line(cells: List<String>) = cells.joinToString(";", postfix = "\r\n") { cell ->
        // Quoting alone does not prevent spreadsheet formula evaluation.
        val safe = if (cell.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'$cell" else cell
        "\"" + safe.replace("\"", "\"\"") + "\""
    }
}

internal expect fun sessionTimestamp(ms: Long, zoneId: String): String
