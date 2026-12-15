package org.openmetronome.sync.experiment

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.view.Choreographer
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.openmetronome.MainActivity
import org.openmetronome.R
import org.openmetronome.TestApplication
import org.openmetronome.audio.*
import org.openmetronome.data.*
import org.openmetronome.diagnostics.ControlObservation
import org.openmetronome.diagnostics.TraceControlKind
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.ui.MetronomeViewModel
import org.openmetronome.widget.MiniWidget
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

/** Opt-in fixture, real production service/recorder/Room and real AppWidgetHost. No hardware ports. */
class SyncContentionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val arguments = InstrumentationRegistry.getArguments()
    internal data class Gap(val at: Long, val ms: Long)
    private data class Mark(val time: Long, val kind: TraceControlKind, val session: Long, val finished: Boolean)
    private fun time() = SystemClock.elapsedRealtimeNanos() / 1_000_000

    @Test fun measure(): Unit = runBlocking {
        require(context.packageName == "org.openmetronome.dev.sync.debug")
        require(Build.HARDWARE in setOf("ranchu", "goldfish"))
        require(arguments.getString("allowAudio") == "false" && arguments.getString("allowHaptics") == "false")
        val count = requireNotNull(arguments.getString("presets")).toInt()
        val enabled = arguments.getString("sync") == "true"
        val output = JSONObject().put("api", Build.VERSION.SDK_INT).put("presets", count).put("sync", enabled)
        val root = File(context.cacheDir, "sync-app-${UUID.randomUUID()}").apply { check(mkdir()) }
        val app = context.applicationContext as TestApplication
        val data = AppData(context, root)
        val marks = ConcurrentLinkedQueue<Mark>()
        val pcmGaps = ConcurrentLinkedQueue<Gap>()
        val engine = PcmAudioEngine(
            sinks = PcmSinkFactory { TimedMemorySink(pcmGaps) },
            focus = AudioFocusGate { AutoCloseable {} },
            configureThread = { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO) },
            sampleBanks = data.samples,
            controls = object : ControlObservation() {
                override fun append(sessionId: Long, kind: TraceControlKind, a: Long, b: Long, c: Long, d: Long,
                                    config: MetronomeConfig?) {
                    marks.add(Mark(time(), kind, sessionId, c == 1L))
                }
            },
        )
        app.backupBaselineData = data
        app.simulatedEngine = engine
        val widgets = AppWidgetManager.getInstance(context)
        val host = AppWidgetHost(context, 18091)
        val widgetId = host.allocateAppWidgetId()
        val applyReady = CompletableDeferred<Unit>()
        val releaseApply = CountDownLatch(1)
        val restartPlaying = CountDownLatch(1)
        try {
            data.ready.await()
            data.awaitWrites()
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now()
            val fixture = (1..500).map { index ->
                val t = today.minusDays(index.toLong()).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
                PracticeSession(UUID(3, index.toLong()).toString(), t, t + 60_000, 60_000, true, false,
                    zone.id, ConfigCodec.encode(MetronomeConfig()))
            }
            val fixtureIds = fixture.map(PracticeSession::id).toSet()
            data.dao.insertSessions(fixture)
            data.dao.insertPracticeDays(fixture.map { PracticeTimeline.days(it.id, it.startedAt, it.durationMs, zone).single() })
            assertTrue(widgets.bindAppWidgetIdIfAllowed(widgetId, ComponentName(context, MiniWidget::class.java)))
            lateinit var view: android.appwidget.AppWidgetHostView
            lateinit var model: MetronomeViewModel
            val frames = ConcurrentLinkedQueue<Gap>()
            val probe = object : Choreographer.FrameCallback {
                private var previous = 0L
                override fun doFrame(frameTimeNanos: Long) {
                    if (previous != 0L) frames.add(Gap(time(), (frameTimeNanos - previous) / 1_000_000))
                    previous = frameTimeNanos
                    Choreographer.getInstance().postFrameCallback(this)
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use { activity ->
                activity.onActivity {
                    model = ViewModelProvider(it)[MetronomeViewModel::class.java]
                    it.window.decorView.keepScreenOn = true
                    view = host.createView(context, widgetId, widgets.getAppWidgetInfo(widgetId))
                    host.startListening()
                }
                awaitWidget(view, "Start")
                val heapBaseline = usedHeap()
                val pssBaseline = Debug.getPss()
                val memory = ConcurrentLinkedQueue<Pair<Long, Long>>()
                instrumentation.runOnMainSync { Choreographer.getInstance().postFrameCallback(probe) }
                val storage = ConcurrentLinkedQueue<JSONObject>()
                val cycles = JSONArray()
                val phases = JSONObject()
                try {
                    coroutineScope {
                        val memorySampler = launch(Dispatchers.IO) {
                            while (isActive) {
                                memory.add(usedHeap() to Debug.getPss())
                                delay(250)
                            }
                        }
                        val phaseTimes = ConcurrentLinkedQueue<Pair<String, Long>>()
                        val transfer = async {
                            if (!enabled) {
                                applyReady.complete(Unit)
                                null
                            } else SyntheticPresetTransfer(context).run(count) { phase ->
                                if (phase == "apply") {
                                    applyReady.complete(Unit)
                                    check(releaseApply.await(20, TimeUnit.SECONDS))
                                }
                                if (phase == "commitAck") check(restartPlaying.await(20, TimeUnit.SECONDS))
                                phaseTimes.add(phase to time())
                            }
                        }
                        // Different database connections, real AppData serialization and reader.
                        val contention = launch(Dispatchers.IO) {
                            repeat(8) { i ->
                                val presetStart = time()
                                data.savePreset("Zwykły preset $i", MetronomeConfig())
                                data.awaitWrites()
                                val statStart = time()
                                val summary = data.practiceSummary(StatisticsPreferences(0), today)
                                assertTrue(summary.total.sessions >= 500)
                                storage.add(JSONObject().put("at", presetStart).put("presetMs", statStart - presetStart)
                                    .put("statsMs", time() - statStart))
                                delay(250)
                            }
                        }
                        suspend fun cycle(index: Int) {
                            val start = time()
                            activity.onActivity { model.start() }
                            waitFor { engine.state.value.status == PlaybackStatus.PLAYING }
                            val playing = time()
                            if (index == 3) restartPlaying.countDown()
                            val widgetStart = awaitWidget(view, "Stop")
                            val session = engine.diagnosticSessionId
                            waitFor { (engine.state.value.diagnostics?.framesPlayed ?: 0) >= 48_000 * 4L }
                            if (index == 2) {
                                releaseApply.countDown()
                                val write = async(Dispatchers.IO) {
                                    val before = time()
                                    data.savePreset("Preset podczas apply", MetronomeConfig())
                                    data.awaitWrites()
                                    val saved = time()
                                    assertTrue(data.practiceSummary(StatisticsPreferences(0), today).total.sessions >= 501)
                                    val summarized = time()
                                    assertTrue(data.practiceSummary(StatisticsPreferences(0), today).total.sessions >= 501)
                                    val warm = time()
                                    withTimeout(12_000) {
                                        data.observePracticeAnalysis(StatisticsPreferences(0)).filterNotNull().first().getOrThrow()
                                    }
                                    storage.add(JSONObject().put("at", before).put("presetMs", saved - before)
                                        .put("statsMs", summarized - saved).put("warmStatsMs", warm - summarized).put("analysisMs", time() - warm))
                                }
                                write.await()
                            }
                            waitFor {
                                marks.count { it.session == session && it.kind == TraceControlKind.CHECKPOINT_RETURNED && !it.finished } >= 2
                            }
                            val stop = time()
                            activity.onActivity { model.stop() }
                            waitFor { engine.state.value.status == PlaybackStatus.STOPPED }
                            val stopped = time()
                            waitFor { !data.playbackBusy.value }
                            val ready = time()
                            val widgetStop = awaitWidget(view, "Start")
                            val requests = marks.filter { it.session == session && it.kind == TraceControlKind.CHECKPOINT_REQUESTED }
                            val replies = marks.filter { it.session == session && it.kind == TraceControlKind.CHECKPOINT_RETURNED }
                            assertEquals(requests.size, replies.size)
                            assertTrue(replies.last().finished)
                            assertFalse(data.sessionWriteFailed.value)
                            val persisted = data.dao.sessionsForExport().filterNot { it.id in fixtureIds }
                            assertEquals(index, persisted.size)
                            assertTrue(persisted.all { it.finished && it.durationMs >= 5_000 })
                            val checkpoints = JSONArray()
                            requests.zip(replies).forEach { (began, ended) ->
                                checkpoints.put(JSONObject().put("at", began.time).put("ms", ended.time - began.time)
                                    .put("final", ended.finished))
                            }
                            cycles.put(JSONObject().put("startAt", start).put("playingAt", playing).put("startMs", playing - start)
                                .put("stopAt", stop).put("stopMs", stopped - stop).put("readyMs", ready - stop)
                                .put("widgetStartMs", widgetStart - start).put("widgetStopMs", widgetStop - stop)
                                .put("checkpoints", checkpoints))
                        }
                        try {
                            cycle(1)
                            withTimeout(60_000) { applyReady.await() }
                            cycle(2)
                            cycle(3)
                            contention.join()
                            transfer.await()?.let {
                                output.put("transfer", JSONObject(it.phases)).put("pages", it.pages)
                                    .put("receiverBytes", it.receiverBytes)
                                phaseTimes.forEach { (name, at) -> phases.put(name, at) }
                                val restartAt = cycles.getJSONObject(2).getLong("playingAt")
                                assertTrue(restartAt in phases.getLong("apply")..phases.getLong("commitAck"))
                                val interval = phases.getLong("apply")..phases.getLong("verify")
                                output.put("applyFrameGapsMs", distribution(frames.filter { it.at in interval }.map { it.ms }, 50))
                                    .put("applyPcmBlockGapsMs", distribution(pcmGaps.filter { it.at in interval }.map { it.ms }, 20))
                            }
                        } finally {
                            releaseApply.countDown()
                            restartPlaying.countDown()
                            memorySampler.cancelAndJoin()
                        }
                    }
                    val summary = data.practiceSummary(StatisticsPreferences(0), today)
                    val persisted = data.dao.sessionsForExport().filterNot { it.id in fixtureIds }
                    assertEquals(503L, summary.total.sessions)
                    assertEquals(persisted.sumOf(PracticeSession::durationMs), summary.todayMs)
                    assertEquals(9, data.presets.first().size)
                    assertEquals(MetronomeConfig(), data.settings.load())
                    assertEquals(0, marks.count { it.kind == TraceControlKind.CHECKPOINT_FAILED || it.kind == TraceControlKind.STORAGE_ERROR })
                    assertTrue(frames.isNotEmpty())
                    assertTrue(pcmGaps.isNotEmpty())
                    output.put("cycles", cycles).put("presetStatistics", JSONArray(storage)).put("phaseAt", phases)
                        .put("mainFrameGapsMs", distribution(frames.map { it.ms }, 50))
                        .put("pcmBlockGapsMs", distribution(pcmGaps.map { it.ms }, 20))
                        .put("heapBaselineBytes", heapBaseline).put("heapSamplePeakBytes", memory.maxOf { it.first })
                        .put("pssBaselineKiB", pssBaseline).put("pssSamplePeakKiB", memory.maxOf { it.second })
                        .put("samples", memory.size).put("finishedRows", persisted.size)
                        .put("status", "PASS")
                } finally {
                    instrumentation.runOnMainSync { Choreographer.getInstance().removeFrameCallback(probe) }
                    activity.onActivity { model.stop() }
                }
            }
        } finally {
            File(context.cacheDir, "sync-contention.json").writeText(output.toString(2))
            instrumentation.runOnMainSync { host.stopListening() }
            host.deleteAppWidgetId(widgetId)
            app.simulatedEngine = null
            app.backupBaselineData = null
            data.closeTestStorage()
            root.deleteRecursively()
        }
    }

    private suspend fun awaitWidget(view: android.appwidget.AppWidgetHostView, action: String): Long {
        val deadline = time() + 10_000
        while (time() < deadline) {
            var text: String? = null
            instrumentation.runOnMainSync { text = view.findViewById<TextView>(R.id.widget_play)?.text?.toString() }
            if (text?.endsWith(action) == true) return time()
            delay(15)
        }
        error("System AppWidgetHost did not receive $action")
    }

    private suspend fun waitFor(condition: () -> Boolean) = withTimeout(12_000) {
        while (!condition()) delay(5)
    }

    private fun usedHeap() = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
    private fun distribution(values: Collection<Long>, slowMs: Int): JSONObject {
        val sorted = values.sorted()
        val result = JSONObject().put("n", sorted.size).put("over${slowMs}ms", sorted.count { it > slowMs })
        if (sorted.isNotEmpty()) result.put("p95", sorted[(sorted.size - 1) * 95 / 100]).put("max", sorted.last())
        return result
    }

    internal class TimedMemorySink(private val gaps: ConcurrentLinkedQueue<Gap>) : PcmSink {
        override val sampleRate = 48_000
        override val blockFrames = 480
        override val bufferFrames = 960
        override val underruns = 0
        override var playedFrames = 0L
            private set
        private var started = false
        private var written = 0L
        private var origin = 0L
        private var last = 0L

        override fun write(samples: ShortArray, offset: Int, count: Int): Int {
            written += count
            if (started) {
                val deadline = origin + (written - bufferFrames) * 1_000_000_000 / sampleRate
                while (true) {
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0) break
                    LockSupport.parkNanos(remaining)
                }
                val now = System.nanoTime()
                if (last != 0L) gaps.add(Gap(SystemClock.elapsedRealtime(), (now - last) / 1_000_000))
                playedFrames = ((now - origin) / 1000 * sampleRate / 1_000_000).coerceIn(0, written)
                last = now
            }
            return count
        }

        override fun play() { origin = System.nanoTime(); started = true }
        override fun pause() = Unit
        override fun flush() = Unit
        override fun close() = Unit
    }
}
