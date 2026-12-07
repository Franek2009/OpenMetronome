package org.openmetronome.data

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openmetronome.MainActivity
import org.openmetronome.TestApplication
import org.openmetronome.UnlockedScreenRule
import org.openmetronome.audio.*
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.Tempo

@RunWith(AndroidJUnit4::class)
class StatisticsWritePriorityTest {
    @get:Rule(order = 0) val screen = UnlockedScreenRule()
    @get:Rule(order = 1) val compose = createEmptyComposeRule()

    @Test @BackupBaselineQualification
    fun analysisYieldsToCheckpointsAndResumesOnlyWhileVisible(): Unit = runBlocking { probe(analysis = true) }

    @Test @BackupBaselineQualification
    fun summaryYieldsToFinalCheckpoint(): Unit = runBlocking { probe(analysis = false) }

    private class SilentEngine : AudioEngine {
        override val state = MutableStateFlow(AudioEngineState())
        var starts = 0
            private set
        override fun start(config: MetronomeConfig) {
            check(!config.vibration)
            starts++
            val timeline = ConfigurationTimeline().apply { record(0, config) }
            state.value = AudioEngineState(PlaybackStatus.PLAYING, config, diagnostics = AudioDiagnostics(
                48_000, 256, 1024, 0, 0, 0, starts.toLong(), timeline = timeline,
            ))
        }
        fun advance(durationMs: Long) {
            val current = state.value
            val frames = durationMs * 48
            state.value = current.copy(diagnostics = checkNotNull(current.diagnostics).copy(framesPlayed = frames, framesWritten = frames))
        }
        override fun updateConfig(config: MetronomeConfig) = Unit
        override fun stop() {
            if (state.value.status != PlaybackStatus.PLAYING) return
            val current = state.value
            val terminal = 60L * 48_000
            state.value = current.copy(status = PlaybackStatus.STOPPED,
                diagnostics = checkNotNull(current.diagnostics).copy(framesPlayed = terminal, framesWritten = terminal))
        }
        override fun close() = stop()
    }

    private data class Checkpoint(val snapshot: PracticeSession, val at: Long,
        val durable: CompletableDeferred<Long> = CompletableDeferred())

    private suspend fun probe(analysis: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        require(args.getString("statisticsWritePriority") == "true" && args.getString("allowAudio") == "false" &&
            args.getString("allowHaptics") == "false")
        require(Build.HARDWARE in setOf("ranchu", "goldfish"))
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as TestApplication
        val dir = File(context.cacheDir, "statistics-writes-${UUID.randomUUID()}").apply { check(mkdir()) }
        val reportPath = File(context.cacheDir, "statistics-priority-${if (analysis) "analysis" else "summary"}.json")
        val result = JSONObject().put("api", Build.VERSION.SDK_INT).put("seedCount", 100_000).put("status", "running")
        val writes = JSONArray().also { result.put("checkpoints", it) }
        fun save() { reportPath.writeText(result.toString(2)) }
        fun now() = SystemClock.elapsedRealtimeNanos()
        fun ms(start: Long, end: Long = now()) = (end - start) / 1e6
        fun readerRunning(method: String) = Thread.getAllStackTraces().values.any { frames ->
            frames.any { it.className.startsWith("org.openmetronome.data.PracticeStatisticsReader") &&
                it.className.contains(method) }
        }
        fun waitText(label: String) = compose.waitUntil(60_000) {
            compose.onAllNodesWithText(label, substring = true).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
        fun click(label: String) = compose.onNodeWithText(label).performSemanticsAction(SemanticsActions.OnClick)
        fun waitForReader(method: String) = compose.waitUntil(10_000) { readerRunning(method) }
        val data = AppData(context, dir)
        val engine = SilentEngine()
        val checkpoints = Channel<Checkpoint>(Channel.UNLIMITED)
        val holdThirdFinal = CompletableDeferred<Unit>()
        val zone = ZoneId.systemDefault()
        val config = MetronomeConfig(tempo = Tempo(120), vibration = false)
        val initialKnown = 25_000L * 300_000
        var reopened: AppData? = null
        try {
            seed(data, zone, config)
            assertEquals(100_000L, data.dao.total().first().sessions)
            app.backupBaselineData = data
            app.simulatedEngine = engine
            val writeToRoom = data.sessionCheckpoint
            data.sessionCheckpoint = { snapshot, days ->
                val event = Checkpoint(snapshot, now())
                checkpoints.send(event)
                if (analysis && engine.starts == 3 && snapshot.finished) holdThirdFinal.await()
                writeToRoom(snapshot, days)
                event.durable.complete(now())
            }
            suspend fun checkpoint(start: Long, finished: Boolean, durationMs: Long, beforeRoom: suspend () -> Unit = {}): PracticeSession {
                val event = withTimeout(5_000) { checkpoints.receive() }
                assertEquals(finished, event.snapshot.finished)
                assertEquals(durationMs, event.snapshot.durationMs)
                assertTrue(File(dir, "session-writes/${event.snapshot.id}.ombak").isFile || event.durable.isCompleted)
                beforeRoom()
                val durable = withTimeout(5_000) { event.durable.await() }
                if (finished) compose.waitUntil(5_000) { !data.playbackBusy.value }
                assertFalse(data.sessionWriteFailed.value)
                writes.put(JSONObject().put("finished", finished).put("durationMs", durationMs)
                    .put("toJournalMs", ms(start, event.at)).put("toRoomMs", ms(start, durable))
                    .put("toReadyMs", ms(start)).put("heldByTest", analysis && engine.starts == 3))
                save()
                return event.snapshot
            }
            val finalRows = ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { activity ->
                val finished = mutableListOf<PracticeSession>()
                fun startPlayback(number: Int) {
                    compose.waitUntil(5_000) { compose.onAllNodesWithText("Start").fetchSemanticsNodes().isNotEmpty() }
                    val start = now()
                    click("Start")
                    compose.waitUntil(5_000) { engine.starts == number && engine.state.value.status == PlaybackStatus.PLAYING }
                    if (number > 1) result.put("start${number}LatencyMs", ms(start))
                }
                startPlayback(1)
                compose.onNodeWithTag("navigation-Statystyki").performSemanticsAction(SemanticsActions.OnClick)
                if (analysis) {
                    click("Analiza")
                    waitForReader("analysis")
                    val advance = now()
                    activity.onActivity { engine.advance(24_000) }
                    val partial = checkpoint(advance, finished = false, durationMs = 24_000)
                    assertEquals(PlaybackStatus.PLAYING, engine.state.value.status)
                    assertTrue(data.playbackBusy.value)
                    waitForReader("analysis")
                    val firstStop = now()
                    click("Stop")
                    finished += checkpoint(firstStop, finished = true, durationMs = 60_000)
                    assertEquals(partial.id, finished.first().id)
                    startPlayback(2)
                    waitForReader("analysis")
                    val secondStop = now()
                    click("Stop")
                    finished += checkpoint(secondStop, finished = true, durationMs = 60_000)
                    waitText("Znany przebieg: ${dailyPracticeDuration(initialKnown + 120_000L)}")
                    result.put("automaticAnalysisRefresh", true)
                    startPlayback(3)
                    click("Podsumowanie")
                    click("Analiza")
                    waitForReader("analysis")
                    val thirdStop = now()
                    click("Stop")
                    finished += checkpoint(thirdStop, finished = true, durationMs = 60_000) {
                        waitText("Zapisywanie sesji…")
                        compose.onNodeWithText("Zapisywanie sesji…").assertIsNotEnabled()
                        compose.waitUntil(5_000) { !readerRunning("analysis") }
                        assertTrue(data.playbackBusy.value)
                        click("Podsumowanie")
                        // Hold only this controlled checkpoint, separate from the latency observations.
                        repeat(5) { delay(25); assertFalse(readerRunning("analysis") || readerRunning("summary")) }
                        holdThirdFinal.complete(Unit)
                    }
                    waitText("Zaliczony czas dzisiaj: 6 min 0 s")
                    repeat(10) { delay(25); assertFalse("Analysis restarted outside its tab", readerRunning("analysis")) }
                    result.put("noAnalysisRestartAfterLeaving", true)
                    val reopenAnalysis = now()
                    click("Analiza")
                    waitText("Znany przebieg: ${dailyPracticeDuration(initialKnown + 180_000L)}")
                    result.put("idleAnalysisMs", ms(reopenAnalysis))
                    val reopenSummary = now()
                    click("Podsumowanie")
                    waitText("Zaliczony czas dzisiaj: 6 min 0 s")
                    result.put("idleSummaryMs", ms(reopenSummary))
                } else {
                    waitForReader("summary")
                    val stop = now()
                    click("Stop")
                    finished += checkpoint(stop, finished = true, durationMs = 60_000)
                    waitText("Zaliczony czas dzisiaj: 4 min 0 s")
                    result.put("automaticSummaryRefresh", true)
                }
                assertEquals(finished.size, finished.map { it.id }.distinct().size)
                finished
            }
            data.closeTestStorage()
            reopened = AppData(context, dir)
            reopened.ready.await()
            val rows = reopened.dao.sessions().first().associateBy { it.id }
            finalRows.forEach { row ->
                assertEquals(row, rows[row.id])
                assertEquals(60_000L, row.durationMs)
                assertTrue(row.finished && !row.interrupted)
                assertTrue(SessionTimelineCodec.decode(requireNotNull(row.timeline), row.durationMs).complete)
                val days = reopened.database.openHelper.readableDatabase.query(androidx.sqlite.db.SimpleSQLiteQuery(
                    "SELECT SUM(durationMs) FROM practice_days WHERE sessionId=?", arrayOf(row.id))).use {
                        check(it.moveToFirst()); it.getLong(0)
                    }
                assertEquals(row.durationMs, days)
            }
            assertEquals(PracticeTotal(100_000L + finalRows.size, 99_999L * 300_000 + 180_000 + finalRows.size * 60_000),
                reopened.dao.total().first())
            assertTrue(File(dir, "session-writes").listFiles().orEmpty().isEmpty())
            result.put("reopenedFinalRows", finalRows.size).put("status", "PASS")
            save()
        } finally {
            holdThirdFinal.complete(Unit)
            app.backupBaselineData = null
            app.simulatedEngine = null
            reopened?.closeTestStorage()
            data.closeTestStorage()
            if (result.optString("status") == "PASS") check(dir.deleteRecursively())
        }
    }

    private suspend fun seed(data: AppData, zone: ZoneId, config: MetronomeConfig) {
        data.ready.await()
        data.settings.save(config)
        data.settings.saveStatistics(StatisticsPreferences())
        val encoded = ConfigCodec.encode(config)
        val timeline = SessionTimelineCodec.encode(SessionTimeline(true, listOf(SessionConfiguration(0, encoded),
            SessionConfiguration(150_000, ConfigCodec.encode(config.copy(tempo = Tempo(90)))))))
        val origin = 1_577_836_800_000L
        for (offset in 0 until 99_999 step 256) data.database.withTransaction {
            val items = (offset until minOf(99_999, offset + 256)).map { i ->
                val start = origin + i * 1_800_000L
                PracticeSession(UUID(1, i.toLong()).toString(), start, start + 300_000, 300_000,
                    true, false, zone.id, encoded, timeline.takeIf { i % 4 == 0 })
            }
            data.dao.insertSessions(items)
            data.dao.insertPracticeDays(items.flatMap { PracticeTimeline.days(it.id, it.startedAt, it.durationMs, zone) })
        }
        val recent = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli() + 10_000
        val last = PracticeSession(UUID(1, 99_999).toString(), recent, recent + 180_000, 180_000, true, false, zone.id, encoded)
        check(System.currentTimeMillis() > last.checkpointAt + 60_000)
        data.dao.checkpoint(last, PracticeTimeline.days(last.id, last.startedAt, last.durationMs, zone))
    }
}
