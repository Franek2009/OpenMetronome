package org.openmetronome.data

import android.content.*
import android.os.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.openmetronome.RestoreCrashProbeService
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.*
import java.io.*
import java.time.ZoneId
import java.util.UUID

/** Kills a real separate debug process. Neither the runner nor user storage is ever killed/cleared. */
@RunWith(AndroidJUnit4::class)
class RestoreCrashTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private fun archive(bpm: Int): ByteArray {
        val id = UUID.randomUUID().toString()
        val config = ConfigCodec.encode(MetronomeConfig(tempo = Tempo(bpm), sound = SoundConfig(customSampleId = id)))
        val wav = SamplePcm.encodeCanonical(ShortArray(96).also { it[20] = 1000; it[21] = -1000 })
        val activity = MusicActivity(UUID.randomUUID().toString(),
            MusicActivityDetails.manual(MusicActivityKind.LESSON, bpm.toLong(), 35_000, "UTC", "Kontrabas", "Ćwiczenie $bpm"), 1, 2)
        val fit = activity.copy(id = UUID.randomUUID().toString(),
            details = activity.details.copy(source = MusicActivitySource.FIT, intervalResolutionMs = 1_000))
        val deleted = fit.copy(id = UUID.randomUUID().toString(), deletedAt = 2)
        val origin = FitActivityOrigin(deleted.id, "fit-sha256:v1:${"a".repeat(64)}:0", 1, "b".repeat(64),
            bpm.toLong(), 35_000, 35_000, 35_000L - bpm, 35_000L - bpm, null, 0, 0, summaryReasonCode = 2)
        val musicPreferences = if (bpm == 137) MusicStatisticsPreferences(ZoneId.of("America/Toronto"), 17, null) else null
        val playback = UUID(0, bpm.toLong()).toString()
        val correction = GroupingCorrection(UUID.randomUUID().toString(), 1, GroupingCorrectionKind.FINISH_AFTER, playback)
        return ByteArrayOutputStream().also { BackupArchive.write(BackupSnapshot(config,
            listOf(Preset("preset-$bpm", "Preset $bpm", config, 1, 2)),
            listOf(PracticeSession(playback, 0, 125000, 125000, true, false, "UTC", config,
                SessionTimelineCodec.encode(SessionTimeline(true, listOf(SessionConfiguration(0, config)))))),
            listOf(PracticeDay(playback, "1970-01-01", 125000)),
            listOf(CustomSampleRecord(id, "Klik $bpm", 1)), mapOf(id to wav), AppPreferencesCodec.encode(AppPreferences(PracticeDisplayPreferences(bpm == 137, false),
                if (bpm == 137) StatisticsPreferences(30, 10) else StatisticsPreferences(), musicPreferences,
                if (bpm == 137) PracticeGroupingGap.DISABLED else PracticeGroupingGap.MINUTES_15)),
            listOf(activity, deleted).sortedBy { it.id },
            listOf(correction, correction.copy(id = UUID.randomUUID().toString(), sequenceNumber = 2, deletedAt = 3)),
            listOf(origin)), it) }.toByteArray()
    }
    private inner class Probe(private val fixture: String) : AutoCloseable {
        val connected = Channel<Messenger>(Channel.UNLIMITED)
        val died = Channel<Unit>(Channel.UNLIMITED)
        private val replies = Channel<Bundle>(Channel.UNLIMITED)
        private val reply = Messenger(Handler(Looper.getMainLooper()) { message -> replies.trySend(message.data); true })
        private val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, service: IBinder) { connected.trySend(Messenger(service)) }
            override fun onServiceDisconnected(name: ComponentName) { died.trySend(Unit) }
            override fun onBindingDied(name: ComponentName) { died.trySend(Unit) }
        }
        private var bound = false
        fun bind() {
            InstrumentationRegistry.getInstrumentation().runOnMainSync {
                bound = context.bindService(Intent(context, RestoreCrashProbeService::class.java), connection, Context.BIND_AUTO_CREATE)
            }
            check(bound)
        }
        suspend fun request(archive: ByteArray? = null, cut: RestoreCheckpoint? = null): Bundle {
            val service = withTimeout(30000) { connected.receive() }
            val data = Bundle().apply {
                putString("fixture", fixture); archive?.let { putByteArray("archive", it) }
                cut?.let { putString("cut", it.name) }
            }
            service.send(Message.obtain().apply { this.data = data; replyTo = reply })
            return if (cut != null) { withTimeout(30000) { died.receive() }; Bundle() }
                else withTimeout(30000) { replies.receive() }.also {
                    assertNull(it.getString("error"))
                    assertNotEquals("Probe must never kill the instrumentation process", Process.myPid(), it.getInt("pid"))
                }
        }
        override fun close() {
            if (bound) InstrumentationRegistry.getInstrumentation().runOnMainSync { context.unbindService(connection); bound = false }
        }
    }
    private suspend fun request(fixture: String, archive: ByteArray? = null, cut: RestoreCheckpoint? = null): Bundle =
        Probe(fixture).use { it.bind(); it.request(archive, cut) }
    private fun same(expected: ByteArray, actual: ByteArray) {
        val a = BackupArchive.read(ByteArrayInputStream(expected)); val b = BackupArchive.read(ByteArrayInputStream(actual))
        assertEquals(a.copy(sampleFiles = emptyMap()), b.copy(sampleFiles = emptyMap()))
        assertEquals(a.sampleFiles.keys, b.sampleFiles.keys)
        a.sampleFiles.forEach { (id, bytes) -> assertArrayEquals(bytes, b.sampleFiles[id]) }
    }

    @Test fun actualProcessDeathAtEveryRestoreBoundaryRecoversWholeOldOrCommittedNewState(): Unit = runBlocking {
        val before = archive(91); val after = archive(137)
        for (stage in listOf(RestoreCheckpoint.RESERVE_DURABLE, RestoreCheckpoint.PREPARED, RestoreCheckpoint.OLD_FILES_MOVED,
            RestoreCheckpoint.NEW_FILES_MOVED, RestoreCheckpoint.DATABASE_CHANGED,
            RestoreCheckpoint.SETTINGS_WRITTEN, RestoreCheckpoint.DATABASE_COMMITTED,
            RestoreCheckpoint.STORES_SYNCED, RestoreCheckpoint.COMMITTED, RestoreCheckpoint.JOURNAL_RETIRED)) {
            val fixture = UUID.randomUUID().toString()
            try {
                request(fixture, before)
                request(fixture, after, stage)
                val directory = File(context.cacheDir, "restore-probes/$fixture")
                assertEquals(stage.name, File(directory, "process-cut").readText())
                val actual = requireNotNull(request(fixture).getByteArray("archive"))
                same(if (stage in listOf(RestoreCheckpoint.COMMITTED, RestoreCheckpoint.JOURNAL_RETIRED)) after else before, actual)
                same(actual, requireNotNull(request(fixture).getByteArray("archive")))
            } finally { File(context.cacheDir, "restore-probes/$fixture").deleteRecursively() }
        }
    }

    @Test fun recoveryCanItselfBeKilledAndRepeatedWithoutMixingStores(): Unit = runBlocking {
        val before = archive(91); val after = archive(137)
        for (stage in listOf(RestoreCheckpoint.RECOVERY_RESERVE_RELEASED, RestoreCheckpoint.RECOVERY_FILES_MOVED,
            RestoreCheckpoint.RECOVERY_DATABASE_CHANGED, RestoreCheckpoint.RECOVERY_STORES_SYNCED)) {
            val fixture = UUID.randomUUID().toString()
            try {
                request(fixture, before)
                request(fixture, after, RestoreCheckpoint.SETTINGS_WRITTEN)
                request(fixture, cut = stage)
                same(before, requireNotNull(request(fixture).getByteArray("archive")))
            } finally { File(context.cacheDir, "restore-probes/$fixture").deleteRecursively() }
        }
    }
}
