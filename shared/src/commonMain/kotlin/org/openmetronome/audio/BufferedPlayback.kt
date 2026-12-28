package org.openmetronome.audio

import kotlin.time.Clock
import org.openmetronome.domain.audio.PcmRenderer
import org.openmetronome.domain.model.MetronomeConfig

/** A node owns its buffers until it reports consumption. All calls run on a serial producer. */
internal interface BufferedOutput {
    fun open(onLost: () -> Unit): Int
    fun prepare(slots: Int, blockFrames: Int)
    fun schedule(slot: Int, pcm: ShortArray, consumed: () -> Unit)
    fun play()
    fun playerFrame(): Long?
    fun close()
}

/** Immutable delta for the serial history writer. Positions use the player's source sample rate. */
internal data class PlaybackCheckpoint(
    val startedAt: Long, val durationMs: Long, val finished: Boolean, val interrupted: Boolean,
    val changes: List<ConfigurationChange>, val complete: Boolean,
    val countInFrames: Long, val sampleRate: Int,
)

/** Dispatch always enqueues, even from a node completion or an interruption notification. */
internal class BufferedPlayback(
    private val dispatch: (() -> Unit) -> Unit,
    private val createOutput: () -> BufferedOutput,
    private val publish: (AudioEngineState) -> Unit,
    private val checkpoint: (PlaybackCheckpoint) -> Unit,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private class Session(val output: BufferedOutput, var requested: MetronomeConfig) {
        lateinit var samples: ShortArray
        lateinit var renderer: PcmRenderer
        val upcoming = ArrayDeque<PlaybackPulse>()
        val timeline = ConfigurationTimeline()
        var rate = 0
        var startedAt: Long? = null
        var lastSavedMs = 0L
        var playing = false
        var position = 0L
        var shown: PlaybackPulse? = null
    }

    private var current: Session? = null

    fun start(config: MetronomeConfig, customSamples: Map<String, ShortArray> = emptyMap()) = dispatch {
        if (current != null) return@dispatch
        publish(AudioEngineState(PlaybackStatus.STARTING))
        val session = try {
            Session(createOutput(), config)
        } catch (_: Exception) {
            publish(AudioEngineState(PlaybackStatus.ERROR, failure = AudioFailure.INITIALIZATION))
            return@dispatch
        }
        current = session
        try {
            val rate = session.output.open { dispatch { end(session, AudioFailure.DEVICE_LOST) } }
            require(rate in 8_000..192_000)
            session.rate = rate
            val blockFrames = rate / 50
            session.samples = ShortArray(blockFrames)
            session.renderer = PcmRenderer(rate, config, customSamples = customSamples, onConfiguration = session.timeline::record) { beat, silent ->
                session.upcoming.addLast(PlaybackPulse(beat.frame, beat.barIndex, beat.beatInBar, silent,
                    session.renderer.activeConfig, session.renderer.appliedConfig))
            }
            session.output.prepare(SLOTS, blockFrames)
            repeat(SLOTS) { queue(session, it) }
            // Let Stop or an interruption received during preparation cancel the first play.
            dispatch { begin(session) }
        } catch (_: Exception) {
            end(session, AudioFailure.INITIALIZATION)
        }
    }

    fun update(config: MetronomeConfig) = dispatch { current?.requested = config }

    fun stop() = dispatch { current?.let { end(it, null) } }

    private fun begin(session: Session) {
        if (current !== session) return
        try {
            session.output.play()
            session.playing = true
            val first = session.upcoming.first()
            publish(AudioEngineState(PlaybackStatus.PLAYING, first.configuration,
                appliedConfig = first.appliedConfiguration))
        } catch (_: Exception) {
            end(session, AudioFailure.INITIALIZATION)
        }
    }

    private fun queue(session: Session, slot: Int) {
        session.renderer.render(session.samples, requested = session.requested)
        session.output.schedule(slot, session.samples) { dispatch { refill(session, slot) } }
    }

    private fun refill(session: Session, slot: Int) {
        if (current !== session || !session.playing) return
        try {
            updatePosition(session)
            record(session, finished = false, interrupted = false)
            check(session.renderer.renderedFrames - session.position <= session.samples.size.toLong() * SLOTS * 4) {
                "Player timeline stopped advancing"
            }
            queue(session, slot)
            val old = session.shown
            while (session.position > 0 && session.upcoming.isNotEmpty() &&
                session.upcoming.first().frame <= session.position) {
                session.shown = session.upcoming.removeFirst()
            }
            val pulse = session.shown
            if (pulse != null && pulse !== old) {
                publish(AudioEngineState(PlaybackStatus.PLAYING, pulse.configuration, pulse = pulse,
                    appliedConfig = pulse.appliedConfiguration))
            }
        } catch (_: Exception) {
            end(session, AudioFailure.WRITE_FAILED)
        }
    }

    private fun updatePosition(session: Session) {
        // A consumed block may still be ahead of the player's timeline.
        val head = session.output.playerFrame() ?: return
        session.position = head.coerceIn(session.position, session.renderer.renderedFrames)
    }

    private fun record(session: Session, finished: Boolean, interrupted: Boolean) {
        val prefix = session.renderer.countInFrames
        val duration = (session.position - prefix).coerceAtLeast(0) * 1000 / session.rate
        if (duration == 0L) return
        if (session.startedAt == null) session.startedAt = now() - duration
        else if (!finished && duration - session.lastSavedMs < 5_000) return
        session.lastSavedMs = duration
        checkpoint(PlaybackCheckpoint(checkNotNull(session.startedAt), duration, finished, interrupted,
            session.timeline.drainThrough(session.position), session.timeline.dropped == 0L, prefix, session.rate))
    }

    private fun end(session: Session, failure: AudioFailure?) {
        if (current !== session) return
        // Stopping a player can itself deliver callbacks for cancelled buffers.
        current = null
        // An interrupted device may have already lost its clock. Keep the last confirmed frame.
        var problem = failure
        if (session.playing) try {
            updatePosition(session)
        } catch (_: Exception) {
            problem = failure ?: AudioFailure.DEVICE_LOST
        }
        val reason = try {
            session.output.close()
            problem
        } catch (_: Exception) {
            problem ?: AudioFailure.DEVICE_LOST
        }
        if (session.playing) record(session, finished = true, interrupted = reason != null)
        publish(if (reason == null) AudioEngineState() else AudioEngineState(PlaybackStatus.ERROR, failure = reason))
    }

    private companion object {
        const val SLOTS = 5 // Five 20 ms blocks, refilled on consumption.
    }
}
