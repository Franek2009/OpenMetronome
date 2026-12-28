package org.openmetronome.audio

import kotlin.test.*
import org.openmetronome.data.*
import org.openmetronome.domain.audio.PcmRenderer
import org.openmetronome.domain.model.*

class BufferedPlaybackTest {
    private class FakeNode(val rate: Int) : BufferedOutput {
        lateinit var lost: () -> Unit
        var position = 0L
        var starts = 0
        var closes = 0
        var clockLost = false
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

        override fun playerFrame() = position.also { check(!clockLost) }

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
        val writes = mutableListOf<RecordedPlayback>()
        var failSave = false
        val history = PlaybackHistory {
            check(!failSave)
            writes.add(it)
        }
        val engine = BufferedPlayback(work::addLast, { node }, { states.add(it) }, { history.accept(it) },
            now = { 100_000L + node.position * 1000 / node.rate })
        fun drain() {
            while (work.isNotEmpty()) work.removeFirst().invoke()
        }
        fun advance(blocks: Int) = repeat(blocks) { node.consume(); drain() }
    }

    @Test
    fun customBankFeedsBothPreviewAndQueuedBlocksAcrossSoundChange() = with(Fixture()) {
        val id = "16e6ff0f-f1c8-464d-bc50-806ebfedff90"
        val bank = mapOf(id to ShortArray(96).apply { this[1] = 5000; this[2] = -5000 })
        val config = MetronomeConfig(tempo = Tempo(300), sound = SoundConfig(customSampleId = id))
        val next = config.copy(sound = SoundConfig())
        val preview = SilentPractice(config, bank)
        assertEquals(PlaybackStatus.PLAYING, preview.advance(20_000_000L, config).status)
        engine.start(config, bank)
        drain()
        val firstBlocks = node.rendered.size
        assertTrue(firstBlocks > 0)
        engine.update(next)
        advance(60)
        val renderer = PcmRenderer(node.rate, config, customSamples = bank)
        node.rendered.forEachIndexed { index, pcm ->
            val expected = ShortArray(pcm.size)
            renderer.render(expected, requested = if (index < firstBlocks) config else next)
            assertContentEquals(expected, pcm)
        }
        assertEquals(next.sound, renderer.activeConfig.sound)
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
        assertTrue(writes.isEmpty())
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

    @Test
    fun checkpointsUsePlayerClockAndOnlyOneFinalWriteAfterRepeatedStops() = with(Fixture()) {
        engine.start(MetronomeConfig(countInBars = 1, tempo = Tempo(120)))
        drain()
        advance(100)
        assertTrue(writes.isEmpty())
        advance(251)
        assertEquals(listOf(20L, 5020L), writes.map { it.summary.durationMs })
        node.position += node.rate / 100
        engine.stop()
        engine.stop()
        drain()
        assertEquals(1, writes.map { it.summary.id }.distinct().size)
        val final = writes.single { it.summary.finished }
        assertEquals(102_000L, final.summary.startedAt)
        assertEquals(5030L, final.summary.durationMs)
        assertFalse(final.summary.interrupted)
        assertTrue(final.timeline.complete)
        assertEquals(0L, final.timeline.changes.first().offsetMs)
    }

    @Test
    fun stopBeforeFirstRefillUsesPlayedFramesAndDiscardsCountInOnly() = with(Fixture()) {
        engine.start(MetronomeConfig(countInBars = 1))
        drain()
        advance(5)
        engine.stop()
        drain()
        assertTrue(writes.isEmpty())
        node = FakeNode(44100)
        engine.start(MetronomeConfig())
        drain()
        node.position = 441
        engine.stop()
        drain()
        assertEquals(10L, writes.single().summary.durationMs)
    }

    @Test
    fun interruptionUsesLastConfirmedPositionAndExcludesQueuedChanges() {
        for (blocks in listOf(24, 26)) with(Fixture()) {
            val config = MetronomeConfig(tempo = Tempo(120), tempoChange = TempoChange.NEXT_BEAT)
            engine.start(config)
            drain()
            engine.update(config.copy(tempo = Tempo(160)))
            advance(blocks)
            node.clockLost = true
            node.lost()
            node.lost()
            engine.stop()
            drain()
            val final = writes.single { it.summary.finished }
            assertTrue(final.summary.interrupted)
            assertEquals(blocks * 20L, final.summary.durationMs)
            val changes = final.timeline.changes.map { it.offsetMs to ConfigCodec.decode(it.config).tempo.bpm }
            assertEquals(if (blocks == 24) listOf(0L to 120) else listOf(0L to 120, 500L to 160), changes)
        }
    }

    @Test
    fun failedCheckpointsCoalesceWithoutLosingFinalWritesAcrossRestart() = with(Fixture()) {
        failSave = true
        repeat(2) {
            node = FakeNode(48000)
            engine.start(MetronomeConfig())
            drain()
            advance(2)
            engine.stop()
            drain()
        }
        assertTrue(history.failed)
        assertTrue(writes.isEmpty())
        failSave = false
        assertEquals(2, history.retry().size)
        assertTrue(history.retry().isEmpty())
        assertFalse(history.failed)
        assertEquals(2, writes.map { it.summary.id }.distinct().size)
        assertTrue(writes.all { it.summary.finished && it.summary.durationMs == 40L })
    }
}
