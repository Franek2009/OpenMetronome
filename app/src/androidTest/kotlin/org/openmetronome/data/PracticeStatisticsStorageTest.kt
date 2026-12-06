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
import kotlinx.coroutines.runBlocking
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
}
