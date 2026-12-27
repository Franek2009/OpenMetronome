package org.openmetronome.data

data class SessionConfiguration(val offsetMs: Long, val config: String)
data class SessionTimeline(val complete: Boolean, val changes: List<SessionConfiguration>) {
    fun validateOffsets(durationMs: Long) {
        require(durationMs >= 0)
        require(!complete || durationMs == 0L || changes.firstOrNull()?.offsetMs == 0L)
        var previous = -1L
        for (change in changes) {
            require(change.offsetMs > previous && change.offsetMs <= durationMs)
            previous = change.offsetMs
        }
    }
}

data class PracticeAnalysis(
    val hasHistory: Boolean,
    val tempoMs: Map<String, Long>, val meterMs: Map<String, Long>,
    val trainingMs: Long, val rampMs: Long, val knownMs: Long, val unknownMs: Long,
)

class PracticeAnalysisAccumulator {
    private val tempoLabels = listOf("5–59.99 BPM", "60–89.99 BPM", "90–119.99 BPM", "120–179.99 BPM", "180–300 BPM")
    private val tempos = LongArray(tempoLabels.size)
    private val meters = mutableMapOf<String, Long>()
    private var known = 0L
    private var training = 0L
    private var ramps = 0L

    /** Reject malformed sessions before changing totals. Missing and partial history stays unknown. */
    fun add(durationMs: Long, timeline: SessionTimeline?) {
        require(durationMs >= 0)
        if (timeline?.complete != true) return
        timeline.validateOffsets(durationMs)
        val configs = timeline.changes.map { ConfigCodec.decode(it.config) }
        known = addExact(known, durationMs)
        timeline.changes.forEachIndexed { index, change ->
            val duration = (timeline.changes.getOrNull(index + 1)?.offsetMs ?: durationMs) - change.offsetMs
            val config = configs[index]
            val n = config.tempo.bpm * config.tempoPercent.numerator
            val d = config.tempoPercent.denominator
            val bucket = when {
                n < 60 * d -> 0
                n < 90 * d -> 1
                n < 120 * d -> 2
                n < 180 * d -> 3
                else -> 4
            }
            tempos[bucket] = addExact(tempos[bucket], duration)
            val meter = "${config.timeSignature.numerator}/${config.timeSignature.denominator}"
            meters[meter] = addExact(meters[meter] ?: 0, duration)
            if (config.silence.probability > 0 || config.silence.cycleEnabled || config.progression.enabled) training += duration
            if (config.ramp.enabled) ramps += duration
        }
    }

    fun result(totalMs: Long, hasHistory: Boolean) = PracticeAnalysis(
        hasHistory, tempoLabels.zip(tempos.asIterable()).toMap(),
        meters.keys.sorted().associateWith { meters.getValue(it) },
        training, ramps, known, totalMs - known,
    )
}
