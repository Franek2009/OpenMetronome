package org.openmetronome.data

import android.content.Intent
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.openmetronome.MainActivity
import org.openmetronome.TestApplication
import org.openmetronome.UnlockedScreenRule
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.MusicActivity
import org.openmetronome.domain.model.MusicActivityDetails
import org.openmetronome.domain.model.MusicActivityKind
import org.openmetronome.domain.model.Tempo

@RunWith(AndroidJUnit4::class)
class StatisticsP1PerformanceTest {
    @get:Rule(order = 0) val screen = UnlockedScreenRule()
    @get:Rule(order = 1) val compose = createEmptyComposeRule()

    @Test
    @BackupBaselineQualification
    fun measureStatistics() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("Explicit qualification only", args.getString("statisticsP1") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish"))
        check(args.getString("allowAudio") == "false" && args.getString("allowHaptics") == "false")
        val count = requireNotNull(args.getString("count")).toInt().also { check(it in setOf(10_000, 50_000, 100_000)) }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val app = context.applicationContext as TestApplication
        val run = PerformanceCapture(File(context.cacheDir, "statistics-$count.json"), "statistics", count)
        val dir = File(context.cacheDir, "statistics-${UUID.randomUUID()}").apply { check(mkdir()) }
        val data = AppData(context, dir)
        val zone = ZoneId.systemDefault()
        val now = Instant.now()
        val today = now.atZone(zone).toLocalDate()
        val startOfToday = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val recent = startOfToday + 10_000L
        check(now.toEpochMilli() >= recent + 550_000L) { "Run after the first ten minutes of the AVD day" }
        val config = ConfigCodec.encode(MetronomeConfig(tempo = Tempo(120)))
        val alternate = ConfigCodec.encode(MetronomeConfig(tempo = Tempo(90)))
        val timeline = SessionTimelineCodec.encode(SessionTimeline(true,
            listOf(SessionConfiguration(0L, config), SessionConfiguration(150_000L, alternate))))
        fun playback(i: Int, at: Long, length: Long, value: String? = null) = PracticeSession(
            UUID(1, i.toLong()).toString(), at, at + length, length, true, false, zone.id, config, value)
        suspend fun insertPlaybacks(sessions: List<PracticeSession>) = data.database.withTransaction {
            data.dao.insertSessions(sessions)
            data.dao.insertPracticeDays(sessions.flatMap { PracticeTimeline.days(it.id, it.startedAt, it.durationMs, zone) })
        }
        suspend fun music(id: Int, at: Long, length: Long, deleted: Boolean = false) {
            val details = MusicActivityDetails.manual(MusicActivityKind.INDIVIDUAL_PRACTICE, at, at + length, zone.id)
            data.database.musicActivities().insert(MusicActivity(UUID(2, id.toLong()).toString(), details,
                startOfToday, startOfToday, startOfToday.takeIf { deleted }))
        }
        try {
            data.ready.await()
            data.settings.saveMusicStatistics(MusicStatisticsPreferences(zone, 5, 5))
            run.measure("fixture") {
                val origin = 1_577_836_800_000L
                for (offset in 0 until count - 1 step 256) {
                    insertPlaybacks((offset until minOf(count - 1, offset + 256)).map { i ->
                        playback(i, origin + i * 1_800_000L, 300_000, timeline.takeIf { i % 4 == 0 })
                    })
                }
                insertPlaybacks(listOf(playback(count - 1, recent, 180_000)))
                music(1, recent + 60_000, 240_000)
                music(2, recent + 500_000, 45_000, deleted = true)
            }
            app.backupBaselineData = data
            val frames = ConcurrentLinkedQueue<FrameMetrics>()
            val frameThread = HandlerThread("qualification-frames").apply { start() }
            val listener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
                frames.add(FrameMetrics(metrics))
            }
            try {
                ActivityScenario.launch<MainActivity>(Intent(context, MainActivity::class.java)).use { activity ->
                    activity.onActivity { it.window.addOnFrameMetricsAvailableListener(listener, Handler(frameThread.looper)) }
                    var playbackRefreshed = false
                    var activityRefreshed = false
                    fun navigate(label: String) {
                        compose.onNodeWithTag("navigation-$label").performSemanticsAction(SemanticsActions.OnClick)
                    }
                    suspend fun visible(phase: String, expected: String, action: suspend () -> Unit): Boolean =
                        run.measure(phase) { result ->
                            frames.clear()
                            val start = SystemClock.elapsedRealtimeNanos()
                            action()
                            result.put("actionDispatchedMs", (SystemClock.elapsedRealtimeNanos() - start) / 1e6)
                            var status = "PASS"
                            try {
                                compose.waitUntil(120_000) {
                                    compose.onAllNodes(hasText(expected, substring = true), useUnmergedTree = true)
                                        .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                                }
                            } catch (timeout: ComposeTimeoutException) {
                                status = "TIMEOUT"
                                val textNodes = compose.onAllNodes(androidx.compose.ui.test.hasText("", substring = true), useUnmergedTree = true)
                                    .fetchSemanticsNodes(atLeastOneRootRequired = false)
                                result.put("finalUiTexts", JSONArray(textNodes.take(40).flatMap { node ->
                                    if (SemanticsProperties.Text in node.config) node.config[SemanticsProperties.Text].map { it.text }
                                    else emptyList()
                                }))
                            }
                            val observed = frames.toList()
                            val sorted = observed.map { it.getMetric(FrameMetrics.TOTAL_DURATION) }.filter { it > 0 }.sorted()
                            result.put("status", status).put("frames", sorted.size)
                            if (sorted.isNotEmpty()) {
                                result.put("frameP95Ms", sorted[(sorted.size * 95 / 100).coerceAtMost(sorted.lastIndex)] / 1e6)
                                result.put("layoutMaxMs", observed.maxOf { it.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) } / 1e6)
                                result.put("drawMaxMs", observed.maxOf { it.getMetric(FrameMetrics.DRAW_DURATION) } / 1e6)
                            }
                            result.put("framesOver50Ms", sorted.count { it > 50_000_000L })
                            status == "PASS"
                        }
                    fun metronomeText(minutes: Int) = "Zaliczony czas dzisiaj: $minutes min 0 s"
                    fun musicText(minutes: Int) = "$minutes\u00a0min 0\u00a0s"
                    if (visible("metronome-first", metronomeText(3)) { navigate("Statystyki") }) {
                        assertTrue(compose.onAllNodes(hasText("Metronom") and isSelected()).fetchSemanticsNodes().isNotEmpty())
                        navigate("Metronom")
                        visible("metronome-reopen", metronomeText(3)) { navigate("Statystyki") }
                        visible("metronome-refresh", metronomeText(4)) {
                            insertPlaybacks(listOf(playback(count, recent + 240_000, 60_000)))
                            playbackRefreshed = true
                        }
                    }
                    navigate("Statystyki")
                    if (visible("music-first", musicText(5)) {
                        compose.onNodeWithText("Cała aktywność").performSemanticsAction(SemanticsActions.OnClick)
                    }) {
                        navigate("Metronom")
                        visible("music-reopen", musicText(5)) { navigate("Statystyki") }
                        visible("music-refresh", musicText(6)) {
                            music(3, recent + 360_000, 60_000)
                            activityRefreshed = true
                        }
                    }
                    val knownBefore = ((count - 2) / 4 + 1) * 300_000L
                    fun knownText(duration: Long) = "Znany przebieg: ${dailyPracticeDuration(duration)}"
                    data.settings.saveMusicScope(false)
                    compose.waitUntil(20_000) {
                        compose.onAllNodes(hasText("Cała aktywność") and isSelected()).fetchSemanticsNodes().isEmpty()
                    }
                    check(visible("analysis-first", knownText(knownBefore)) {
                        compose.onNodeWithText("Analiza").performSemanticsAction(SemanticsActions.OnClick)
                    })
                    val recentSession = playback(count - 1, recent, 180_000)
                    check(visible("analysis-refresh", knownText(knownBefore + 180_000L)) {
                        data.dao.saveSession(recentSession.copy(timeline = timeline))
                    })
                    check(visible("analysis-leave", metronomeText(4)) {
                        data.dao.saveSession(recentSession)
                        compose.onNodeWithText("Podsumowanie").performSemanticsAction(SemanticsActions.OnClick)
                    })
                    check(visible("analysis-reopen", knownText(knownBefore)) {
                        compose.onNodeWithText("Analiza").performSemanticsAction(SemanticsActions.OnClick)
                    })
                    run.measure("ui-navigation") {
                        navigate("Metronom")
                        compose.waitUntil(10_000) {
                            compose.onAllNodes(hasTestTag("navigation-Metronom") and isSelected())
                                .fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
                        }
                    }
                    if (!playbackRefreshed) insertPlaybacks(listOf(playback(count, recent + 240_000, 60_000)))
                    if (!activityRefreshed) music(3, recent + 360_000, 60_000)
                    activity.onActivity { it.window.removeOnFrameMetricsAvailableListener(listener) }
                }
            } finally {
                frameThread.quitSafely()
            }
            val knownSessions = (count - 2) / 4 + 1
            val expectedKnown = knownSessions * 300_000L
            val expectedTotal = (count - 1) * 300_000L + 240_000L
            val queries = ConcurrentLinkedQueue<String>()
            val measuredDatabase = Room.databaseBuilder(context, PracticeDatabase::class.java, File(dir, "practice.db").absolutePath)
                .setQueryCallback(RoomDatabase.QueryCallback { sql, _ ->
                    if (sql.startsWith("SELECT") && "FROM practice_sessions" in sql) queries.add(sql)
                }, Executor { it.run() }).build()
            try {
                    val reader = PracticeStatisticsReader(measuredDatabase)
                    val prefs = StatisticsPreferences()
                    val practice = run.measure("room-and-summary") { result ->
                        reader.summary(prefs, today).also {
                            result.put("queryCount", queries.size).put("totalMs", it.total.durationMs)
                            assertFalse(queries.any { sql -> sql.contains("timeline") || sql.contains("config") })
                            assertEquals((count + 1) / PracticeStatisticsReader.SUMMARY_PAGE_SIZE + 1, queries.size)
                        }
                    }
                    assertEquals(PracticeTotal((count + 1).toLong(), expectedTotal), practice.total)
                    assertEquals(240_000L, practice.todayMs)
                    queries.clear()
                    val analysis = run.measure("room-and-analysis") { result ->
                        reader.analysis(prefs).also {
                            result.put("queryCount", queries.size).put("knownMs", it.knownMs).put("unknownMs", it.unknownMs)
                            assertEquals(2, queries.size)
                            assertTrue(queries.none { sql -> "WHERE id" in sql })
                        }
                    }
                    assertEquals(expectedKnown, analysis.knownMs)
                    assertEquals(expectedTotal - expectedKnown, analysis.unknownMs)
                    assertEquals(mapOf("4/4" to expectedKnown), analysis.meterMs)
                    assertEquals(expectedKnown / 2, analysis.tempoMs.getValue("90–119.99 BPM"))
                    assertEquals(expectedKnown / 2, analysis.tempoMs.getValue("120–179.99 BPM"))
            } finally { measuredDatabase.close() }
            val ranges = run.measure("room-music-ranges") { data.database.musicActivities().statisticsRanges().first() }
            val musicPrefs = MusicStatisticsPreferences(zone, 5, 5)
            val summary = run.measure("calculator-music") {
                MusicStatisticsCalculator.calculate(ranges, musicPrefs, now)
            }
            assertEquals(360_000L, summary.todayMs)
            assertEquals((count - 1) * 300_000L + 360_000L, summary.totalMs)
            val observed = data.observeMusicStatistics(flowOf(now)).first { it is MusicStatisticsState.Ready }
            assertEquals(summary, (observed as MusicStatisticsState.Ready).summary)
            run.complete()
        } finally {
            app.backupBaselineData = null
            data.closeTestStorage()
            check(dir.deleteRecursively())
        }
    }
}

internal class PerformanceCapture(private val reportPath: File, workload: String, size: Int) {
    private val samples = JSONArray()
    private val report = JSONObject().put("api", Build.VERSION.SDK_INT).put("abi", Build.SUPPORTED_ABIS.first())
        .put("heapLimitBytes", Runtime.getRuntime().maxMemory()).put("workload", workload).put("size", size)
        .put("sampleIntervalMs", 500).put("phases", samples).put("status", "running")

    init { save() }

    suspend fun <T> measure(name: String, operation: suspend (JSONObject) -> T): T = coroutineScope {
        val result = JSONObject().put("phase", name)
        samples.put(result)
        save()
        var peakHeap = heap()
        var peakPss = Debug.getPss()
        val baselineHeap = peakHeap
        val baselinePss = peakPss
        val monitor = launch(Dispatchers.Default) {
            while (isActive) {
                delay(500)
                peakHeap = maxOf(peakHeap, heap())
                peakPss = maxOf(peakPss, Debug.getPss())
            }
        }
        val started = SystemClock.elapsedRealtimeNanos()
        try {
            operation(result)
        } catch (error: Throwable) {
            result.put("error", error.toString().take(500))
            throw error
        } finally {
            val duration = SystemClock.elapsedRealtimeNanos() - started
            monitor.cancelAndJoin()
            val finalHeap = heap()
            val finalPss = Debug.getPss()
            result.put("timeMs", duration / 1e6).put("heapBeforeBytes", baselineHeap).put("pssBeforeKiB", baselinePss)
                .put("heapAfterBytes", finalHeap).put("pssAfterKiB", finalPss)
                .put("heapPeakBytes", maxOf(peakHeap, finalHeap)).put("pssPeakKiB", maxOf(peakPss, finalPss))
            save()
        }
    }

    fun complete() { report.put("status", "complete"); save() }
    private fun save() { reportPath.writeText(report.toString(2)) }
    private fun heap(): Long = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
}
