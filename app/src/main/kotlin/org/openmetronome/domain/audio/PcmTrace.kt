package org.openmetronome.domain.audio

import org.openmetronome.domain.model.MetronomeConfig
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicLong

data class PcmTraceHealth(
    val attempted: Long, val accepted: Long, val dropped: Long,
    val faulted: Boolean, val closed: Boolean,
    val droppedByKind: Map<PcmTraceKind, Long>,
)

/** Primitive return avoids boxing a Long on every audio-worker observation. */
fun interface PcmTraceClock { fun nanoTime(): Long }

/**
 * One audio-worker producer for the lifetime of one session. Implementations must
 * never wait or perform IO. Failures disable recording, not playback. A consumer
 * can inspect health off the audio thread; null means a concurrent observation.
 */
abstract class PcmTrace(private val clock: PcmTraceClock = PcmTraceClock(System::nanoTime)) : PcmTraceSink {
    @Volatile private var revision = 0L
    // One producer: release stores publish counters without an unnecessary full store/load fence.
    // Reader uses acquire loads and the unchanged volatile revision guards the whole snapshot.
    private val attempted = AtomicLong()
    private val accepted = AtomicLong()
    private val dropped = AtomicLong()
    @Volatile private var faulted = false
    @Volatile private var closed = false
    /** Cheap publication check for the IO consumer; full health allocates a snapshot. */
    val isClosed: Boolean get() = closed
    private val losses = AtomicLongArray(PcmTraceKind.entries.size)

    private fun lost(kind: PcmTraceKind) {
        losses.incrementAndGet(kind.ordinal)
        dropped.lazySet(dropped.get() + 1)
    }

    final override fun record(
        kind: PcmTraceKind, frame: Long, a: Long, b: Long, c: Long, d: Long,
        config: MetronomeConfig?,
    ) {
        revision++
        val sequence = attempted.get()
        attempted.lazySet(sequence + 1)
        try {
            if (!closed && !faulted && append(sequence, clock.nanoTime(), kind, frame, a, b, c, d, config)) accepted.lazySet(accepted.get() + 1)
            else lost(kind)
        } catch (_: Exception) {
            faulted = true
            lost(kind)
        } finally { revision++ }
    }

    protected abstract fun append(
        sequence: Long, nanos: Long, kind: PcmTraceKind, frame: Long,
        a: Long, b: Long, c: Long, d: Long, config: MetronomeConfig?,
    ): Boolean

    /** Called by the same producer, after its last event; never flushes storage. */
    fun close() {
        revision++
        closed = true
        revision++
    }

    fun health(): PcmTraceHealth? {
        val before = revision
        if (before and 1L != 0L) return null
        val snapshot = PcmTraceHealth(attempted.get(), accepted.get(), dropped.get(), faulted, closed,
            PcmTraceKind.entries.associateWith { losses.get(it.ordinal) })
        return snapshot.takeIf { before == revision }
    }
}
