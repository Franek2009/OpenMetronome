package org.openmetronome.audio

import kotlin.test.*
import org.openmetronome.domain.audio.PcmRenderer
import org.openmetronome.domain.model.*

class BufferedPlaybackTest {
    private class FakeNode(val rate: Int) : BufferedOutput {
        lateinit var lost: () -> Unit
        var position = 0L
        var starts = 0
        var closes = 0
        var failStart = false
        var failWrite = false
        var duringPrepare: () -> Unit = {}
        var blockFrames = 0
        val queued = linkedMapOf<Int, () -> Unit>()
        val rendered = mutableListOf<ShortArray>()

        override fun open(onLost: () -> Unit): Int {
            lost = onLost
            return rate
        }

        override fun prepare(slots: Int, blockFrames: Int) {
            this.blockFrames = blockFrames
            duringPrepare()
        }

        override fun schedule(slot: Int, pcm: ShortArray, consumed: () -> Unit) {
            check(!failWrite)
            assertEquals(0, closes)
            assertEquals(blockFrames, pcm.size)
            assertNull(queued.put(slot, consumed), "Slot reused before consumption")
            rendered.add(pcm.copyOf())
        }

        override fun play() {
            check(!failStart)
            assertTrue(queued.isNotEmpty())
            starts++
        }

        fun consume() {
            position += blockFrames
            queued.remove(queued.keys.first())!!.invoke()
        }

        override fun playerFrame() = position

        override fun close() {
            closes++
            queued.values.forEach { it() }
            queued.clear()
        }
    }

    private class Fixture {
        val work = ArrayDeque<() -> Unit>()
        val states = mutableListOf<AudioEngineState>()
        var node = FakeNode(48000)
        val engine = BufferedPlayback(work::addLast, { node }, { states.add(it) })
        fun drain() {
            while (work.isNotEmpty()) work.removeFirst().invoke()
        }
        fun advance(blocks: Int) = repeat(blocks) { node.consume(); drain() }
    }

    @Test
    fun queuedBlocksMatchOneContinuousRenderAtBothRates() {
        for (rate in listOf(44100, 48000)) with(Fixture()) {
            node = FakeNode(rate)
            val config = MetronomeConfig(tempo = Tempo(137), rhythm = RhythmConfig(Subdivision.TRIPLETS))
            engine.start(config)
            engine.start(config)
            drain()
            assertEquals(1, node.starts)
            assertNull(states.last().pulse)
            advance(50)
            val expected = ShortArray(node.rendered.size * node.blockFrames)
            PcmRenderer(rate, config).render(expected, requested = config)
            node.rendered.forEachIndexed { index, pcm ->
                val start = index * pcm.size
                assertContentEquals(expected.copyOfRange(start, start + pcm.size), pcm)
            }
        }
    }

    @Test
    fun firstPulseAndPendingTempoUsePlayerTimeEvenWithPrefetch() = with(Fixture()) {
        val config = MetronomeConfig(tempo = Tempo(120), tempoChange = TempoChange.NEXT_BEAT)
        engine.start(config)
        drain()
        engine.update(config.copy(tempo = Tempo(160)))
        advance(24)
        assertEquals(0, states.last().pulse?.beat)
        assertEquals(120, states.last().activeConfig?.tempo?.bpm)
        advance(1)
        assertEquals(24000L, states.last().pulse?.frame)
        assertEquals(160, states.last().appliedConfig?.tempo?.bpm)
    }

    @Test
    fun stopWhilePreparingNeverStartsTheNode() = with(Fixture()) {
        node.duringPrepare = engine::stop
        engine.start(MetronomeConfig())
        drain()
        assertEquals(0, node.starts)
        assertEquals(1, node.closes)
        assertEquals(AudioEngineState(), states.last())
    }

    @Test
    fun interruptionAndLateCallbacksCannotReviveOrStopAnotherSession() = with(Fixture()) {
        engine.start(MetronomeConfig())
        drain()
        val previous = node
        val late = previous.queued.values.first()
        previous.lost()
        previous.lost()
        drain()
        assertEquals(1, previous.closes)
        assertEquals(AudioFailure.DEVICE_LOST, states.last().failure)
        node = FakeNode(44100)
        engine.start(MetronomeConfig())
        drain()
        late()
        previous.lost()
        drain()
        assertEquals(PlaybackStatus.PLAYING, states.last().status)
        assertEquals(0, node.closes)
        engine.stop()
        engine.stop()
        drain()
        assertEquals(1, node.closes)
        assertEquals(AudioEngineState(), states.last())
    }

    @Test
    fun immediateRestartIgnoresBuffersCancelledByStop() = with(Fixture()) {
        engine.start(MetronomeConfig())
        drain()
        val previous = node
        engine.stop()
        node = FakeNode(44100)
        engine.start(MetronomeConfig(tempo = Tempo(90)))
        drain()
        advance(1)
        assertEquals(1, previous.closes)
        assertEquals(1, node.starts)
        assertEquals(90, states.last().activeConfig?.tempo?.bpm)
        assertEquals(0, node.closes)
    }

    @Test
    fun stalledClockBoundsQueuedWorkAndStops() = with(Fixture()) {
        engine.start(MetronomeConfig())
        drain()
        repeat(30) {
            if (node.closes == 0) {
                node.position = 0
                advance(1)
            }
        }
        assertEquals(1, node.closes)
        assertEquals(AudioFailure.WRITE_FAILED, states.last().failure)
    }

    @Test
    fun initializationAndWriteErrorsCloseExactlyOnce() = with(Fixture()) {
        node.failStart = true
        engine.start(MetronomeConfig())
        drain()
        assertEquals(AudioFailure.INITIALIZATION, states.last().failure)
        assertEquals(1, node.closes)
        node = FakeNode(48000)
        engine.start(MetronomeConfig())
        drain()
        node.failWrite = true
        advance(1)
        assertEquals(AudioFailure.WRITE_FAILED, states.last().failure)
        assertEquals(1, node.closes)
    }
}
