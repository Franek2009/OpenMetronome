package org.openmetronome.sync.experiment

import android.content.Context
import android.os.StatFs
import android.os.SystemClock
import androidx.room.Room
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import org.openmetronome.data.ConfigCodec
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.Tempo
import org.openmetronome.sync.isolated.*
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

internal data class TransferResult(val records: Int, val pages: Int, val receiverBytes: Long, val phases: Map<String, Long>)

/** One bounded worker shared by synthetic trials. Independent Room files and no AppData access. */
internal class SyntheticPresetTransfer(private val context: Context) {
    companion object {
        private val dispatcher = Executors.newSingleThreadExecutor { task ->
            Thread({
                android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
                task.run()
            }, "SyntheticPresetTransfer")
        }.asCoroutineDispatcher()
    }

    suspend fun run(
        count: Int,
        onPhase: (String) -> Unit = {},
    ): TransferResult = withContext(dispatcher) {
        require(count in setOf(25, 100, 250))
        val root = File(context.cacheDir, "sync-experiment").apply { check(isDirectory || mkdir()) }
        val dir = File(root, UUID.randomUUID().toString()).apply { check(mkdir()) }
        val phases = linkedMapOf<String, Long>()
        fun <T> phase(name: String, work: () -> T): T {
            onPhase(name)
            val start = SystemClock.elapsedRealtimeNanos()
            return work().also { phases[name] = (SystemClock.elapsedRealtimeNanos() - start) / 1_000_000 }
        }
        fun open(name: String) = Room.databaseBuilder(context, SyncDatabase::class.java, File(dir, name).absolutePath)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
        fun id(number: Int) = UUID(0, number.toLong()).toString()
        try {
            val sourceDb = open("a.sqlite")
            try {
                val destDb = open("b.sqlite")
                try {
                    val recordIds = (100..<(100 + count)).map(::id)
                    val a = PresetRepository(sourceDb, id(1))
                    val b = PresetRepository(destDb, id(2))
                    val grant = id(3)
                    val to = Route(b.actor, grant, id(4))
                    val from = Route(a.actor, grant, id(4))
                    val limits = ReplicaEndpoint.Limits(bytes = 2L * 1024 * 1024, slots = 1, reserve = 8L * 1024 * 1024)
                    fun endpoint(repo: PresetRepository, timing: ((Long, Long) -> Unit)? = null) =
                        ReplicaEndpoint(repo, dir.name, SystemClock::elapsedRealtime, { StatFs(dir.path).availableBytes },
                            limits, finishTiming = timing)
                    val sender = endpoint(a)
                    val receiver = endpoint(b) { validationNs, receiverNs ->
                        phases["validation"] = validationNs / 1_000_000
                        phases["receiverTransaction"] = receiverNs / 1_000_000
                    }
                    phase("seed") {
                        sender.enroll(to, recordIds.toSet())
                        receiver.enroll(from, recordIds.toSet())
                        recordIds.forEachIndexed { index, id ->
                            repeat(5) { revision ->
                                val config = MetronomeConfig(tempo = Tempo(70 + (index + revision) % 120))
                                val expected = a.project(id).takeIf { it.status != "missing" }?.revision
                                a.save(id, PresetValue("Preset syntetyczny ${index + 1}", ConfigCodec.encode(config)), expected)
                            }
                        }
                    }
                    val manifest = phase("snapshot") {
                        val begin = checkNotNull(sender.accept(b.actor, receiver.want(from)))
                        receiver.accept(a.actor, begin)
                        Manifest.read(Frame.decode(begin, limits.frame))
                    }
                    val finish = phase("staging") {
                        var frame = sender.next(to)
                        while (Frame.decode(frame, limits.frame).kind != "FINISH") {
                            sender.accept(b.actor, checkNotNull(receiver.accept(a.actor, frame)))
                            frame = sender.next(to)
                        }
                        frame
                    }
                    val receipt = phase("apply") { checkNotNull(receiver.accept(a.actor, finish)) }
                    phase("commitAck") { sender.accept(b.actor, receipt) }
                    phase("verify") {
                        for (id in recordIds) check(a.project(id).values.single() == b.project(id).values.single())
                        check(sourceDb.dao().cursor("out", to.binding(1, 1))?.anchor == manifest.anchor)
                        check(destDb.dao().cursor("in", from.binding(1, 1))?.anchor == manifest.anchor)
                    }
                    TransferResult(count, phases = phases.toMap(), pages = manifest.pages.toInt(),
                        receiverBytes = listOf("b.sqlite", "b.sqlite-wal", "b.sqlite-shm").sumOf { File(dir, it).length() })
                } finally {
                    destDb.close()
                }
            } finally {
                sourceDb.close()
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
