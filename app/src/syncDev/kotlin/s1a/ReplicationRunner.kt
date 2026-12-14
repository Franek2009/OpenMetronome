package s1a

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.StatFs
import android.os.SystemClock
import androidx.room.Room
import org.openmetronome.data.ConfigCodec
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.Tempo
import org.openmetronome.sync.isolated.Frame
import org.openmetronome.sync.isolated.PresetRepository
import org.openmetronome.sync.isolated.PresetValue
import org.openmetronome.sync.isolated.ReplicaEndpoint
import org.openmetronome.sync.isolated.Route
import org.openmetronome.sync.isolated.SyncDatabase
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** One foreground operation, with a single owner of the durable pairing store. */
internal class ReplicationRunner(context: Context, args: Bundle, private val screen: NetworkScreen? = null) : Runner(context, args) {
    private val host get() = flag("host")
    private val lanPermission = "android.permission.NEARBY_WIFI_DEVICES"
    private val limits = ReplicaEndpoint.Limits(bytes = 2L * 1024 * 1024, slots = 1, reserve = 8L * 1024 * 1024)
    private val ids = (100L..<125L).map { UUID(0, it).toString() }

    private val library = (100L..<150L).map { UUID(0, it).toString() }
    private var sent = 0L
    private var received = 0L

    override fun approve(hash: ByteArray): Boolean =
        screen?.confirm(Probe.hex(hash).take(12)) ?: super.approve(hash)

    override fun onListening(port: Int) {
        screen?.listening(port, invitation)
    }

    override fun execute(command: String) {
        check(targetContext.packageName == "org.openmetronome.dev.sync.debug")
        check(Build.HARDWARE == "ranchu" && Build.VERSION.SDK_INT in 35..36) { "Isolated API 35/36 emulator required" }
        val id = Identity(if (screen == null) "s1b-dev-replication" else "screen-v1", false)
        if (screen != null) {
            screen.requireForeground()
            if (command == "forget") {
                // Invalidate the grant before allowing new invitations. Preserve PAKE budget and library.
                check(safetyStore.commit(DurableFence.State.REVOKED))
                check(store.edit().remove("pin").remove("sid").remove("role").remove("hash")
                    .remove("state").remove("preparedBoot").remove("preparedUntil").commit())
                check(safetyStore.commit(DurableFence.State.STOPPED))
                return
            }
            if (command == "library" || command == "add") {
                library(id) { db, repo ->
                    if (command == "add") {
                        val parity = if (Build.VERSION.SDK_INT == 35) 0 else 1
                        val record = library.filterIndexed { index, _ -> index % 2 == parity }
                            .first { repo.project(it).status == "missing" }
                        repo.save(record, value(record), null)
                    }
                    screen.showLibrary(db.dao().count(), library.mapNotNull {
                        repo.project(it).values.singleOrNull()?.name
                    })
                }
                return
            }
            if (command == "pairReplica") {
                check(store.getString("state", null) == null)
                if (flag("qr")) {
                    invitation = if (host) random(16) + id.pin + random(32) else screen.takeInvitation()
                    invitationExpiry = SystemClock.elapsedRealtime() + 120000
                }
            }
        }
        when (command) {
            "pairReplica" -> withWindow(requireGrant = false) { channel ->
                pairingSockets = channel.sockets
                pairingAuthorization = Runnable { channel.checkOpen() }
                try {
                    pair(host, id, if (flag("qr")) 1 else 3)
                } finally {
                    invitation?.fill(0)
                    pairingSockets = null
                    pairingAuthorization = null
                }
            }
            "transferReplica" -> withWindow(requireGrant = true) { channel ->
                transfer(id, channel, option("trial", "normal"))
            }
            "reportReplica" -> replica(id) { db, repo, route ->
                val dao = db.dao()
                val cursor = dao.cursor(if (host) "out" else "in", route.binding(1, 1))
                val receipt = dao.receipt(route.key, if (host) "out" else "in")
                val valid = ids.count { repo.project(it).values.singleOrNull() == value(it) }
                note("records=${dao.records().size} revisions=${dao.count()} matching=$valid")
                note("cursor=${cursor?.size ?: 0} receipt=${receipt != null} safety=${safetyStore.read()}")
                note("outbound_pending=${dao.slot(route.key, "out") != null}")
            }
            else -> error("Unknown network qualification action")
        }
    }

    private inner class Channel(private val requireGrant: Boolean) {
        val sockets = ConnectionScope()
        private val fence = SessionFence { abort -> Thread(abort, "s1b-replication-close").start() }
        private val diskFence = DurableFence(safetyStore)
        private val closed = CountDownLatch(1)
        private val durable = CountDownLatch(1)

        fun open() {
            checkOpen()
            check(diskFence.armExplicitly()) { "network recovery required or disabled" }
            fence.attach(sockets::close)
            sockets.admit()
        }

        fun checkOpen() {
            screen?.requireForeground()
            fence.requireOpen()
            check(hasPermission()) { "LAN permission unavailable" }
            if (requireGrant) requireActive()
        }

        fun abort(reason: String) {
            if (!fence.close()) return
            closed.countDown()
            android.util.Log.i(TAG, "data_fence_closed $reason")
            if (reason == "revoke" || reason == "disable") {
                Thread({
                    try {
                        val target = if (reason == "revoke") DurableFence.State.REVOKED else DurableFence.State.DISABLED
                        val recorded = reason != "revoke" || store.edit().putString("state", "REVOKED").commit()
                        if (recorded && diskFence.finish(target)) android.util.Log.i(TAG, "durable_fence $target")
                        else android.util.Log.e(TAG, "gate closed; durable recovery required")
                    } finally {
                        durable.countDown()
                    }
                }, "s1b-replication-fence").start()
            } else {
                durable.countDown()
            }
        }

        fun awaitCut() {
            check(closed.await(8, TimeUnit.SECONDS)) { "test cut did not arrive" }
            checkOpen()
        }

        fun awaitShutdown() {
            check(durable.await(5, TimeUnit.SECONDS)) { "shutdown write pending; recovery required" }
        }

        fun complete() {
            checkOpen()
            check(fence.close()) { "authorization closed before clean shutdown" }
            // The authorized body owns and has already closed every listener and socket.
            try {
                check(diskFence.finish(DurableFence.State.STOPPED)) { "clean shutdown not durable" }
            } finally {
                durable.countDown()
            }
        }

        fun <T> mutate(work: () -> T): T {
            checkOpen()
            check(fence.beginWrite()) { "data write refused" }
            return try {
                work()
            } finally {
                fence.finishRecord()
            }
        }

        fun respond(work: () -> String, write: (String) -> Unit) {
            checkOpen()
            check(fence.beginWrite()) { "data write refused" }
            try {
                val response = work()
                checkOpen()
                check(fence.beginAck()) { "acknowledgment refused" }
                write(response)
            } finally {
                fence.finishRecord()
            }
        }

        fun send(write: () -> Unit) = respond({ "" }) { write() }
    }

    private fun hasPermission(): Boolean = Build.VERSION.SDK_INT < 36 ||
        targetContext.checkSelfPermission(lanPermission) == PackageManager.PERMISSION_GRANTED

    private fun withWindow(requireGrant: Boolean, operation: (Channel) -> Unit) {
        val channel = Channel(requireGrant)
        channel.open()
        val watched = deadlines.scheduleWithFixedDelay({
            if (!hasPermission()) channel.abort("lan-permission-lost")
        }, 0, 125, TimeUnit.MILLISECONDS)
        try {
            if (screen != null) {
                screen.attach(channel::abort)
                channel.checkOpen()
            } else {
                val resumed = CountDownLatch(1)
                GateWindow.resumed = resumed
                GateWindow.closeGate = java.util.function.Consumer(channel::abort)
                targetContext.startActivity(Intent(targetContext, GateWindow::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                check(resumed.await(5, TimeUnit.SECONDS)) { "qualification activity not foreground" }
            }
            val deadline = Deadline(SystemClock::elapsedRealtime, if (requireGrant) 45_000 else 120_000)
            deadline.abortAtDeadline(deadlines, Closeable { channel.abort("absolute-deadline") }).use {
                operation(channel)
            }
            channel.complete()
        } finally {
            watched.cancel(false)
            channel.abort("operation-ended")
            channel.sockets.close()
            channel.awaitShutdown()
            screen?.detach()
            GateWindow.closeGate = null
            GateWindow.resumed = null
        }
    }

    private fun syntheticId(domain: String, bytes: ByteArray): String {
        val digest = ByteBuffer.wrap(Probe.hash(Probe.encode("omsync-dev-replica-v1", domain, bytes)))
        val high = digest.long and -0xF001L or 0x8000L
        val low = digest.long and 0x3fff_ffff_ffff_ffffL or Long.MIN_VALUE
        return UUID(high, low).toString()
    }

    private fun <T> replica(id: Identity, use: (SyncDatabase, PresetRepository, Route) -> T): T {
        val route = Route(syntheticId("actor", load("pin")), syntheticId("grant", load("sid")), UUID(0, 4).toString())
        return library(id, route.grant) { db, repo -> use(db, repo, route) }
    }

    private fun <T> library(id: Identity, grant: String = "", use: (SyncDatabase, PresetRepository) -> T): T {
        val folder = File(targetContext.noBackupFilesDir, "sync-network-qualification").apply {
            check(isDirectory || mkdir())
        }
        val name = if (screen != null) "screen-library" else grant
        val db = Room.databaseBuilder(targetContext, SyncDatabase::class.java, File(folder, "$name.sqlite").path)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()
        return try {
            use(db, PresetRepository(db, syntheticId("actor", id.pin)))
        } finally {
            db.close()
        }
    }

    private fun value(id: String): PresetValue {
        val index = library.indexOf(id)
        return PresetValue("Preset syntetyczny ${index + 1}",
            ConfigCodec.encode(MetronomeConfig(tempo = Tempo(70 + index))))
    }

    private fun transfer(id: Identity, channel: Channel, trial: String) {
        check(trial in setOf("normal", "omit-receipt", "retry", "cut-commit"))
        socket(host, SYNC, id, load("pin"), true, null, channel.sockets).use { tls ->
            channel.checkOpen()
            phase(tls, 13, load("sid"), load("hash"), store.getInt("role", -1))
            channel.checkOpen()
            android.util.Log.i(TAG, "replica_channel_ready")
            replica(id) { db, repo, route ->
                val frames = Payloads(tls, route, repo.actor)
                val endpoint = ReplicaEndpoint(repo, bootCount().also { check(it >= 0) }.toString(),
                    SystemClock::elapsedRealtime, { StatFs(targetContext.noBackupFilesDir.path).availableBytes },
                    limits, beforeCommit = {
                        if (trial == "cut-commit") {
                            android.util.Log.i(TAG, "room_before_commit")
                            channel.awaitCut()
                        }
                        channel.checkOpen()
                    })
                channel.mutate {
                    if (db.dao().policy(route.key) == null) endpoint.enroll(route, (if (screen == null) ids else library).toSet())
                    if (screen == null && host && db.dao().count() == 0) ids.forEach { repo.save(it, value(it), null) }
                }
                if (host) sendReplica(channel, frames, endpoint, route, trial)
                else receiveReplica(channel, frames, endpoint, route, trial)
                if (screen != null) {
                    if (host) receiveReplica(channel, frames, endpoint, route, trial)
                    else sendReplica(channel, frames, endpoint, route, trial)
                    screen.transferred(sent, received)
                }
            }
        }
    }

    private fun sendReplica(channel: Channel, wire: Payloads, replica: ReplicaEndpoint, route: Route, trial: String) {
        if (trial != "retry") {
            val want = wire.read("WANT")
            channel.respond({ checkNotNull(replica.accept(route.peer, want)) }) {
                sent = org.openmetronome.sync.isolated.Manifest.read(Frame.decode(it, limits.frame)).count
                wire.write(it)
            }
        }
        repeat(96) {
            val outbound = channel.mutate { replica.next(route) }
            val kind = Frame.decode(outbound, limits.frame).kind
            check(kind == "FINISH" || kind == "PAGE" && trial != "retry")
            channel.send { wire.write(outbound) }
            if (kind == "PAGE") {
                val ack = wire.read("PAGE_ACK")
                channel.mutate { check(replica.accept(route.peer, ack) == null) }
            } else {
                if (trial == "omit-receipt") {
                    try {
                        wire.read("COMMIT_ACK")
                        error("COMMIT_ACK was expected to be lost")
                    } catch (_: EOFException) {
                        note("commit_ack_lost")
                        return
                    }
                }
                val ack = wire.read("COMMIT_ACK")
                channel.mutate { check(replica.accept(route.peer, ack) == null) }
                note("commit_ack_accepted")
                return
            }
        }
        error("Transfer exceeded page budget")
    }

    private fun receiveReplica(channel: Channel, wire: Payloads, replica: ReplicaEndpoint, route: Route, trial: String) {
        if (trial != "retry") {
            channel.respond({ replica.want(route) }, wire::write)
            val begin = wire.read("BEGIN")
            received = org.openmetronome.sync.isolated.Manifest.read(Frame.decode(begin, limits.frame)).count
            channel.mutate { check(replica.accept(route.peer, begin) == null) }
        }
        repeat(96) {
            val (frame, kind) = wire.readKind()
            when (kind) {
                "PAGE" -> {
                    check(trial != "retry")
                    channel.respond({ checkNotNull(replica.accept(route.peer, frame)) }, wire::write)
                }
                "FINISH" -> {
                    if (trial == "omit-receipt") {
                        channel.mutate { checkNotNull(replica.accept(route.peer, frame)) }
                        note("receiver_committed_without_ack")
                        // Close the real channel after Room committed, before writing the receipt.
                    } else {
                        channel.respond({ checkNotNull(replica.accept(route.peer, frame)) }, wire::write)
                        note("commit_ack_sent")
                    }
                    return
                }
                else -> error("Unexpected replication frame")
            }
        }
        error("Transfer exceeded page budget")
    }

    private inner class Payloads(socket: Socket, val route: Route, val actor: String) {
        private val input = DataInputStream(socket.getInputStream())
        private val output = DataOutputStream(socket.getOutputStream())

        fun readKind(): Pair<String, String> {
            val size = input.readInt()
            check(size in 1..limits.frame) { "Frame budget exceeded" }
            val bytes = ByteArray(size).also(input::readFully)
            val frame = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
            return frame to authorizedFrame(frame, limits.frame, route, actor).kind
        }

        fun read(expected: String): String = readKind().let { (frame, kind) ->
            check(kind == expected) { "Unexpected replication frame" }
            frame
        }

        fun write(frame: String) {
            val bytes = frame.toByteArray(Charsets.UTF_8)
            check(bytes.size in 1..limits.frame) { "Frame budget exceeded" }
            output.writeInt(bytes.size)
            output.write(bytes)
            output.flush()
        }
    }

    private companion object {
        const val TAG = "S1bReplica"
    }
}

// A new pairing with the same SPKI still has a distinct grant. Never select a
// historical policy by a peer-supplied route, even for an authenticated peer.
internal fun authorizedFrame(raw: String, limit: Int, route: Route, actor: String): Frame =
    Frame.decode(raw, limit).also { require(it.route == route && it.to == actor) }
