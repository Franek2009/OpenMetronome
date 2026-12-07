package org.openmetronome.data

import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.openmetronome.domain.model.MetronomeConfig

@RunWith(AndroidJUnit4::class)
class PracticeStatisticsStorageTest {
    @Test fun summaryReadsOnlyTimingAndAnalysisUsesTwoQueriesForManyTimelines(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val queries = ConcurrentLinkedQueue<String>()
        val database = Room.inMemoryDatabaseBuilder(context, PracticeDatabase::class.java)
            .setQueryCallback(RoomDatabase.QueryCallback { sql, _ ->
                if (sql.startsWith("SELECT") && "FROM practice_sessions" in sql) queries.add(sql)
            }, Executor { it.run() }).build()
        try {
                val dao = database.practice()
                val zone = ZoneId.of("Europe/Warsaw")
                val today = LocalDate.of(2026, 10, 25)
                val start = today.minusDays(1).atTime(23, 59, 50).atZone(zone).toInstant().toEpochMilli()
                val config = ConfigCodec.encode(MetronomeConfig())
                val timeline = SessionTimelineCodec.encode(SessionTimeline(true, listOf(SessionConfiguration(0, config))))
                val incomplete = SessionTimelineCodec.encode(SessionTimeline(false, emptyList()))
                fun playback(i: Int, duration: Long, encoded: String?) = PracticeSession(UUID(0, i.toLong()).toString(),
                    start, start + duration, duration, true, false, zone.id, config, encoded)
                dao.insertSessions(List(513) { playback(it, 30_000, timeline) } + listOf(
                    playback(514, 10_000, timeline), playback(515, 30_000, null), playback(516, 30_000, incomplete),
                    playback(517, 30_000, "invalid"),
                ))
                val reader = PracticeStatisticsReader(database)
                val preferences = StatisticsPreferences()
                queries.clear()
                val summary = reader.summary(preferences, today)
                assertEquals(PracticeTotal(516, 15_480_000), summary.total)
                assertEquals(listOf(5_160_000L, 10_320_000L), summary.days.map(DayTotal::durationMs))
                assertEquals(1, queries.size)
                assertFalse(queries.single().contains("timeline"))
                assertFalse(queries.single().contains("config"))
                queries.clear()
                val analysis = reader.analysis(preferences)
                assertEquals(15_390_000L, analysis.knownMs)
                assertEquals(90_000L, analysis.unknownMs)
                assertEquals(mapOf("4/4" to 15_390_000L), analysis.meterMs)
                assertEquals(15_390_000L, analysis.tempoMs.getValue("120–179.99 BPM"))
                assertEquals(2, queries.size)
                assertTrue(queries.none { "WHERE id" in it })
        } finally { database.close() }
    }

    @Test fun analysisWaitsForEveryQueuedCheckpoint(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val data = AppData(context, isolatedTestStorage = true)
        val results = Channel<PracticeAnalysis>(Channel.UNLIMITED)
        val entered = Channel<String>(Channel.UNLIMITED)
        val firstRelease = CompletableDeferred<Unit>()
        val secondRelease = CompletableDeferred<Unit>()
        val config = ConfigCodec.encode(MetronomeConfig())
        val timeline = SessionTimelineCodec.encode(SessionTimeline(true, listOf(SessionConfiguration(0, config))))
        val firstId = UUID(1, 0).toString()
        val secondId = UUID(1, 1).toString()
        val writeToRoom = data.sessionCheckpoint
        data.sessionCheckpoint = { snapshot, days ->
            entered.send(snapshot.id)
            if (snapshot.id == firstId) firstRelease.await() else secondRelease.await()
            writeToRoom(snapshot, days)
        }
        val observer = launch {
            data.observePracticeAnalysis(StatisticsPreferences()).filterNotNull().collect { results.send(it.getOrThrow()) }
        }
        try {
            assertEquals(0L, withTimeout(5_000) { results.receive().knownMs })
            val first = async(start = CoroutineStart.UNDISPATCHED) {
                data.recordSession(PracticeSession(firstId, 0, 60_000, 60_000, true, false, "UTC", config, timeline))
            }
            assertEquals(firstId, withTimeout(5_000) { entered.receive() })
            val second = async(start = CoroutineStart.UNDISPATCHED) {
                data.recordSession(PracticeSession(secondId, 60_000, 120_000, 60_000, true, false, "UTC", config, timeline))
            }
            firstRelease.complete(Unit)
            assertEquals(secondId, withTimeout(5_000) { entered.receive() })
            first.await()
            assertNull("No intermediate result while the second checkpoint is pending",
                withTimeoutOrNull(400) { results.receive() })
            secondRelease.complete(Unit)
            second.await()
            assertEquals(120_000L, withTimeout(5_000) { results.receive().knownMs })
        } finally {
            firstRelease.complete(Unit)
            secondRelease.complete(Unit)
            observer.cancelAndJoin()
            data.closeTestStorage()
        }
    }

}
