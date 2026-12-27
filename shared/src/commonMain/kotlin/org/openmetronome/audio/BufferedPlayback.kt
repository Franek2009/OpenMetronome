package org.openmetronome.audio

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

/** Dispatch always enqueues, even from a node completion or an interruption notification. */
internal class BufferedPlayback(
    private val dispatch: (() -> Unit) -> Unit,
    private val createOutput: () -> BufferedOutput,
    private val publish: (AudioEngineState) -> Unit,
) {
    private class Session(val output: BufferedOutput, var requested: MetronomeConfig) {
        lateinit var samples: ShortArray
        lateinit var renderer: PcmRenderer
        val upcoming = ArrayDeque<PlaybackPulse>()
        var playing = false
        var position = 0L
        var shown: PlaybackPulse? = null
    }

    private var current: Session? = null

    fun start(config: MetronomeConfig) = dispatch {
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
            val blockFrames = rate / 50
            session.samples = ShortArray(blockFrames)
            session.renderer = PcmRenderer(rate, config) { beat, silent ->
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
            val written = session.renderer.renderedFrames
            // A consumed block may still be ahead of the player's timeline.
            val head = session.output.playerFrame() ?: session.position
            session.position = head.coerceIn(session.position, written)
            check(written - session.position <= session.samples.size.toLong() * SLOTS * 4) {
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

    private fun end(session: Session, failure: AudioFailure?) {
        if (current !== session) return
        // Stopping a player can itself deliver callbacks for cancelled buffers.
        current = null
        val reason = try {
            session.output.close()
            failure
        } catch (_: Exception) {
            failure ?: AudioFailure.DEVICE_LOST
        }
        publish(if (reason == null) AudioEngineState() else AudioEngineState(PlaybackStatus.ERROR, failure = reason))
    }

    private companion object {
        const val SLOTS = 5 // Five 20 ms blocks, refilled on consumption.
    }
}
