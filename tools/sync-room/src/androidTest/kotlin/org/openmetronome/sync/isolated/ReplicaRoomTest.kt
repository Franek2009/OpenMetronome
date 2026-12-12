package org.openmetronome.sync.isolated

import android.content.Context
import android.os.Debug
import android.os.SystemClock
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.UUID

internal fun id(n: Long) = UUID(0,n).toString()
internal fun preset(name: String, bpm: Int) = PresetValue(name,"version=1\nbpm=$bpm")
internal val routeAB = Route(id(2),id(80),id(81))
internal val routeBA = Route(id(1),id(80),id(81))
internal val record = id(101)

internal class Harness(
    val aFile: File,
    val bFile: File,
    private val limits: ReplicaEndpoint.Limits = ReplicaEndpoint.Limits(),
) : AutoCloseable {
    private val context: Context = ApplicationProvider.getApplicationContext()
    var clock = 1_000L
    var available = Long.MAX_VALUE / 2
    var boot = "test-boot"
    var commitHook: () -> Unit = {}
    var validationHook: () -> Unit = {}
    private fun open(path: File) =
        Room.databaseBuilder(context,SyncDatabase::class.java,path.absolutePath)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING).build()

    private var aDb = open(aFile)
    private var bDb = open(bFile)
    var a = PresetRepository(aDb,id(1))
        private set
    var b = PresetRepository(bDb,id(2))
        private set
    var sender = endpoint(a)
        private set
    var receiver = endpoint(b)
        private set

    private fun endpoint(repo: PresetRepository) = ReplicaEndpoint(repo,boot,{ clock },{ available },limits,
        afterValidation = { validationHook() }) { commitHook() }

    fun configure(records: Set<String> = setOf(record)) {
        sender.enroll(routeAB,records)
        receiver.enroll(routeBA,records)
    }

    fun reopen() {
        aDb.close()
        bDb.close()
        aDb = open(aFile)
        bDb = open(bFile)
        a = PresetRepository(aDb,id(1))
        b = PresetRepository(bDb,id(2))
        sender = endpoint(a)
        receiver = endpoint(b)
    }

    fun begin(reverse: Boolean = false): String {
        val (source,dest) = if (reverse) receiver to sender else sender to receiver
        val (to,from) = if (reverse) routeBA to routeAB else routeAB to routeBA
        val begin = requireNotNull(source.accept(to.peer,dest.want(from)))
        dest.accept(from.peer,begin)
        return begin
    }

    fun pages(reverse: Boolean = false): String {
        val (source,dest) = if (reverse) receiver to sender else sender to receiver
        val (to,from) = if (reverse) routeBA to routeAB else routeAB to routeBA
        while (true) {
            val frame = source.next(to)
            if (Frame.decode(frame,32*1024).kind == "FINISH") return frame
            source.accept(to.peer,requireNotNull(dest.accept(from.peer,frame)))
        }
    }

    fun transfer(reverse: Boolean = false): Manifest {
        val manifest = Manifest.read(Frame.decode(begin(reverse),32*1024))
        val finish = pages(reverse)
        if (reverse) receiver.accept(id(1),requireNotNull(sender.accept(id(2),finish)))
        else sender.accept(id(2),requireNotNull(receiver.accept(id(1),finish)))
        return manifest
    }

    override fun close() {
        aDb.close()
        bDb.close()
    }
}

class ReplicaRoomTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val files = mutableListOf<File>()
    private fun harness(limits: ReplicaEndpoint.Limits = ReplicaEndpoint.Limits()): Harness {
        val directory = File(context.cacheDir,UUID.randomUUID().toString()).also { check(it.mkdir()) }
        files += directory
        return Harness(File(directory,"alpha.sqlite"),File(directory,"beta.sqlite"),limits)
    }
    @After fun cleanup() { files.forEach(File::deleteRecursively) }

    @Test fun stagedBytesAreRecheckedAfterValidation() = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Incoming",76))
        h.begin()
        val finish = h.pages()
        val id = requireNotNull(h.b.dao.slot(routeBA.key,"in")).id
        val page = requireNotNull(h.b.dao.page(id,0))
        h.validationHook = {
            h.b.db.openHelper.writableDatabase.execSQL("UPDATE PageRow SET frame = ? WHERE id = ? AND position = 0",
                arrayOf(page.frame + " ", id))
        }
        val error = assertThrows(IllegalArgumentException::class.java) { h.receiver.accept(id(1),finish) }
        assertEquals("Staging changed after validation",error.message)
        assertEquals("missing",h.b.project(record).status)
        assertNull(h.b.dao.cursor("in",routeBA.binding(1,1)))
        assertNull(h.b.dao.receipt(routeBA.key,"in"))
        h.validationHook = {}
        h.b.db.openHelper.writableDatabase.execSQL("UPDATE PageRow SET frame = ? WHERE id = ? AND position = 0",
            arrayOf(page.frame,id))
        h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),finish)))
        assertEquals("Incoming",h.b.project(record).values.single().name)
    }

    @Test fun localEditAfterValidationRequiresFreshReviewAndPreservesBothEdits() = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Original",76))
        h.transfer()
        h.a.save(record,preset("Sender edit",77),h.a.project(record).revision)
        h.begin()
        val finish = h.pages()
        val cursor = h.b.dao.cursor("in",routeBA.binding(1,1))
        val receipt = h.b.dao.receipt(routeBA.key,"in")
        h.validationHook = { h.b.save(record,preset("Local edit",78),h.b.project(record).revision) }
        val error = assertThrows(IllegalArgumentException::class.java) { h.receiver.accept(id(1),finish) }
        assertEquals("Preset changed after validation",error.message)
        assertEquals(cursor,h.b.dao.cursor("in",routeBA.binding(1,1)))
        assertEquals(receipt,h.b.dao.receipt(routeBA.key,"in"))
        assertEquals("Local edit",h.b.project(record).values.single().name)
        h.validationHook = {}
        h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),finish)))
        assertEquals("edit-conflict",h.b.project(record).status)
        assertEquals(setOf("Sender edit","Local edit"),h.b.project(record).values.map(PresetValue::name).toSet())
    }

    @Test fun revokedOrChangedScopeCannotCommitAfterValidation() {
        for (revoke in listOf(false,true)) harness().use { h ->
            h.configure()
            h.a.save(record,preset("Incoming",76))
            h.begin()
            val finish = h.pages()
            h.validationHook = {
                if (revoke) h.receiver.revoke(routeBA)
                else h.receiver.share(routeBA,record,false)
            }
            assertThrows(IllegalArgumentException::class.java) { h.receiver.accept(id(1),finish) }
            assertEquals("missing",h.b.project(record).status)
            assertNull(h.b.dao.cursor("in",routeBA.binding(1,1)))
            assertNull(h.b.dao.receipt(routeBA.key,"in"))
        }
    }

    @Test fun cursorChangedAfterValidationCannotBeReplacedByPreparedCommit() = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Incoming",76))
        h.begin()
        val finish = h.pages()
        val binding = routeBA.binding(1,1)
        val moved = Cursor("in",binding,"f".repeat(64),1)
        h.validationHook = { h.b.dao.cursor(moved) }
        assertThrows(IllegalArgumentException::class.java) { h.receiver.accept(id(1),finish) }
        assertEquals(moved,h.b.dao.cursor("in",binding))
        assertEquals("missing",h.b.project(record).status)
        assertNull(h.b.dao.receipt(routeBA.key,"in"))
    }

    @Test fun lostCommitAckAndReopeningBothDatabases(): Unit = harness().use { h ->
        h.configure()
        h.a.save(record,preset("First",75))
        h.begin()
        val page = h.sender.next(routeAB)
        val checkpoint = requireNotNull(h.receiver.accept(id(1),page))
        h.sender.accept(id(2),checkpoint)
        assertNull(h.a.dao.cursor("out",routeAB.binding(1,1)))
        assertEquals("missing",h.b.project(record).status)
        val finish = h.pages()
        val receipt = requireNotNull(h.receiver.accept(id(1),finish))
        h.reopen()
        assertEquals(finish,h.sender.next(routeAB))
        assertEquals(receipt,h.receiver.accept(id(1),finish))
        val fake = JSONArray(receipt)
        fake.getJSONArray(6).put(1,id(900))
        assertThrows(IllegalArgumentException::class.java) { h.sender.accept(id(2),fake.toString()) }
        assertNull(h.a.dao.cursor("out",routeAB.binding(1,1)))
        h.sender.accept(id(2),receipt)
        h.sender.accept(id(2),receipt)
        assertEquals(1,h.b.dao.count())
        assertEquals(1L,h.a.dao.cursor("out",routeAB.binding(1,1))?.size)
        assertEquals(0L,h.transfer().count)
    }

    @Test fun concurrentEditDeleteAndExplicitRestore(): Unit = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Origin",75))
        h.transfer()
        h.a.delete(record,h.a.project(record).revision)
        h.b.save(record,preset("Offline",77),h.b.project(record).revision)
        h.transfer(reverse = true)
        h.transfer()
        assertEquals("deletion-conflict",h.a.project(record).status)
        assertEquals(h.a.project(record),h.b.project(record))
        assertThrows(IllegalArgumentException::class.java) {
            h.a.save(record,preset("Implicit",78),h.a.project(record).revision)
        }
        h.a.save(record,preset("Reviewed",80),h.a.project(record).revision,restore = true)
        h.transfer()
        assertEquals(h.a.project(record),h.b.project(record))
        assertEquals("Reviewed",h.b.project(record).values.single().name)
        assertEquals(1,h.b.dao.history(record).count { it.changeKind == ChangeKind.DELETE })
    }

    @Test fun sameUuidDistinctConfigurationsAndIdentityDoNotPickWinner(): Unit = harness().use { h ->
        val other = id(102)
        h.configure(setOf(record,other))
        h.a.save(record,preset("Same label",120))
        h.b.save(record,preset("Same label",98))
        h.a.save(other,preset("Same label",90))
        h.transfer()
        h.transfer(reverse = true)
        assertEquals("edit-conflict",h.a.project(record).status)
        assertEquals(2,h.b.project(record).values.size)
        assertEquals("visible",h.b.project(other).status)
        assertThrows(IllegalArgumentException::class.java) { h.a.save(record,preset("Silent override",115)) }
    }

    @Test fun ownSampleStaysLocalAndDoesNotReenableWithdrawnShare(): Unit = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Public",85))
        h.transfer()
        h.sender.share(routeAB,record,false)
        val sample = id(124)
        val custom = PresetValue("Private","version=1\nbpm=84\ncustomSampleId=$sample")
        h.a.save(record,custom,h.a.project(record).revision,samples = setOf(sample))
        assertTrue(h.a.project(record).values.single().config.contains(sample))
        assertEquals(0L,h.transfer().count)
        assertEquals("Public",h.b.project(record).values.single().name)
        h.a.save(record,preset("Portable again",86),h.a.project(record).revision)
        assertEquals(0L,h.transfer().count)
        h.sender.share(routeAB,record,true)
        h.transfer()
        assertEquals("Portable again",h.b.project(record).values.single().name)
        assertFalse(h.b.dao.history(record).any { it.value?.contains(sample) == true })
    }

    @Test fun markQuarantineKeepsLocalUseAndRequiresReviewedImport(): Unit = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Origin",75))
        h.a.quarantine("unknown restore lineage")
        h.a.save(record,preset("Local after restore",76),h.a.project(record).revision)
        assertEquals("Local after restore",h.a.project(record).values.single().name)
        assertThrows(IllegalStateException::class.java) { h.begin() }
        val fresh = id(102)
        val confirm = h.a.reviewImport(record,fresh,id(2))
        assertThrows(IllegalArgumentException::class.java) { h.a.exportReviewed(record,fresh,id(2),"stale") }
        val portable = h.a.exportReviewed(record,fresh,id(2),confirm)
        h.b.save(fresh,portable)
        assertEquals("Local after restore",h.b.project(fresh).values.single().name)
        assertEquals("missing",h.b.project(record).status)
    }

    @Test fun compactedWitnessesKeepScopedDigestsAndTransferAbove96Revisions(): Unit = harness().use { h ->
        h.configure()
        // Unshared writes precede the scoped record and must not affect its numbers.
        h.a.save(id(150),preset("Secret fixture",80))
        h.a.save(record,preset("Initial",80))
        repeat(121) { n -> h.a.save(record,preset("Revision ${n+2}",81),h.a.project(record).revision) }
        h.a.delete(record,h.a.project(record).revision)
        assertEquals(122,h.a.compact(record))
        val view = Manifest.read(Frame.decode(h.begin(),32*1024))
        assertEquals(123L,view.count)
        assertTrue(view.pages > 1)
        val page = Frame.decode(h.sender.next(routeAB),32*1024)
        val first = decodeEvent(page.fields.getJSONArray(3).text(0))
        assertEquals(1L,first.revision)
        assertEquals(null,first.value)
        assertFalse(page.format().contains("Secret fixture"))
        h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),page.format())))
        h.reopen()
        h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),h.pages())))
        assertEquals("deleted",h.b.project(record).status)
        assertEquals(122,h.b.dao.history(record).count { it.value == null && it.changeKind != ChangeKind.DELETE })
        assertEquals(1,h.b.dao.history(record).count { it.changeKind == ChangeKind.DELETE })
    }

    @Test fun policyChangeAndRevocationFenceStagedData(): Unit = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Pending",86))
        h.begin()
        val finish = h.pages()
        h.receiver.share(routeBA,record,false)
        assertThrows(IllegalArgumentException::class.java) { h.receiver.accept(id(1),finish) }
        h.sender.accept(id(2),h.receiver.revoke(routeBA))
        assertThrows(IllegalArgumentException::class.java) { h.sender.next(routeAB) }
        assertEquals("missing",h.b.project(record).status)
        assertEquals("visible",h.a.project(record).status)
    }

    @Test fun realRoomRollbackAndCommitAfterRetry(): Unit = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Durable",86))
        h.begin()
        val finish = h.pages()
        h.commitHook = { throw IllegalStateException("before actual commit") }
        assertThrows(IllegalStateException::class.java) { h.receiver.accept(id(1),finish) }
        assertEquals("missing",h.b.project(record).status)
        assertNull(h.b.dao.cursor("in",routeBA.binding(1,1)))
        h.reopen()
        h.commitHook = {}
        h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),finish)))
        assertEquals("Durable",h.b.project(record).values.single().name)
    }

    @Test fun budgetExpiryAndMalformedFramesPreserveLocalLibrary(): Unit =
        harness(ReplicaEndpoint.Limits(bytes = 512,page = 1,lifetimeMs = 100)).use { h ->
            h.configure()
            h.a.save(record,preset("Keep",80))
            val want = h.receiver.want(routeBA)
            assertThrows(IllegalArgumentException::class.java) { h.sender.accept(id(2),want) }
            assertTrue(h.a.dao.slots().isEmpty())
            h.clock += 100
            assertNotEquals(want,h.receiver.want(routeBA))
            assertThrows(IllegalArgumentException::class.java) { h.sender.accept(id(99),want) }
            assertThrows(IllegalArgumentException::class.java) { h.sender.accept(id(2),"x".repeat(33_000)) }
            h.available = 0
            assertThrows(IllegalArgumentException::class.java) { h.sender.want(routeAB) }
            assertEquals("Keep",h.a.project(record).values.single().name)
        }

    @Test fun receiptExpiryRequiresFreshComparisonWithoutDroppingHistory(): Unit =
        harness(ReplicaEndpoint.Limits(receiptsMs = 1_000)).use { h ->
            h.configure()
            h.a.save(record,preset("First",75))
            h.begin()
            val finish = h.pages()
            h.receiver.accept(id(1),finish) // Drop final ACK.
            h.clock += 121_000
            assertThrows(IllegalArgumentException::class.java) { h.receiver.accept(id(1),finish) }
            val replay = h.transfer()
            assertEquals(1L,replay.count)
            assertEquals(1,h.b.dao.count())
            assertEquals(1L,h.a.dao.cursor("out",routeAB.binding(1,1))?.size)
        }

    @Test fun independentScopesAndScopedRevisionsDoNotExposePrivateCounters(): Unit = harness().use { h ->
        val other = id(102)
        val outSecond = routeAB.copy(scope = id(82))
        val inSecond = routeBA.copy(scope = id(82))
        h.configure()
        h.sender.enroll(outSecond,setOf(other))
        h.receiver.enroll(inSecond,setOf(other))
        repeat(5) { h.a.save(id(150L + it),preset("Private fixture",80)) }
        h.a.save(record,preset("Scope one",82))
        h.a.save(other,preset("Scope two",83))
        h.transfer()
        val want = h.receiver.want(inSecond)
        val begin = requireNotNull(h.sender.accept(id(2),want))
        h.receiver.accept(id(1),begin)
        val page = Frame.decode(h.sender.next(outSecond),32*1024)
        val body = page.fields.getJSONArray(3).text(0)
        val received = decodeEvent(body)
        assertEquals(1L,received.revision)
        assertEquals(other,received.record)
        assertFalse(body.contains("Private fixture"))
        h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),page.format())))
        h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),h.sender.next(outSecond))))
        assertEquals(1L,h.a.dao.cursor("out",routeAB.binding(1,1))?.size)
        assertEquals(1L,h.a.dao.cursor("out",outSecond.binding(1,1))?.size)
        assertEquals("Scope two",h.b.project(other).values.single().name)
    }

    @Test fun invalidLastConfigurationDoesNotApplyFirstPreset(): Unit = harness().use { h ->
        val other = id(102)
        h.configure(setOf(record,other))
        val want = Frame.decode(h.receiver.want(routeBA),32*1024)
        val request = Want.read(want).request
        val good = preset("Good",75).normalize().first.encode()
        val bad = preset("Bad",999).encode()
        val one = EventRow(record=record,author=id(1),revision=1,kind="CREATE",base="[]",
            contentHash=hash(good),value=good)
        val two = EventRow(record=other,author=id(1),revision=1,kind="CREATE",base="[]",
            contentHash=hash(bad),value=bad)
        val sid = id(201)
        val page = want.reply("PAGE",sid,0,EMPTY,JSONArray(listOf(one.encode(),two.encode())))
        val root = hash(page.format())
        val anchor = chain(chain(EMPTY,one.digest()),two.digest())
        h.receiver.accept(id(1),Manifest(request,sid,1,1,EMPTY,anchor,2,1,root).frame(want).format())
        h.receiver.accept(id(1),page.format())
        assertThrows(IllegalArgumentException::class.java) {
            h.receiver.accept(id(1),want.reply("FINISH",sid,id(202),root).format())
        }
        assertEquals(0,h.b.dao.count())
        assertNull(h.b.dao.cursor("in",routeBA.binding(1,1)))
    }

    @Test fun compactedReplayMatchesOriginalFingerprintAndRetainsTombstone(): Unit = harness().use { h ->
        h.configure()
        h.a.save(record,preset("Originally portable",82))
        h.transfer()
        h.a.delete(record,h.a.project(record).revision)
        h.transfer()
        val original = h.b.dao.history(record).first().digest()
        assertEquals(1,h.a.compact(record))
        h.sender.share(routeAB,record,false)
        h.sender.share(routeAB,record,true)
        val full = h.transfer()
        assertEquals(EMPTY,full.base)
        assertEquals(2L,full.count)
        assertEquals(original,h.b.dao.history(record).first().digest())
        assertEquals(2,h.b.dao.count())
        assertEquals("deleted",h.b.project(record).status)
    }

    @Test fun measurementPoint() {
        val count = InstrumentationRegistry.getArguments().getString("presets")?.toInt() ?: 10
        val revisions = InstrumentationRegistry.getArguments().getString("revisions")?.toInt() ?: 2
        harness().use { h ->
            val ids = (1..count).map { id(1000L + it) }.toSet()
            h.configure(ids)
            val baseline = Debug.getPss()
            val start = SystemClock.elapsedRealtime()
            for ((i, key) in ids.withIndex()) repeat(revisions) { n ->
                val expected = h.a.project(key).takeIf { it.status != "missing" }?.revision
                h.a.save(key,preset("Fixture $i/$n",20 + (i + n) % 281),expected)
            }
            val populated = SystemClock.elapsedRealtime()
            val view = Manifest.read(Frame.decode(h.begin(),32*1024))
            val stagedFrom = SystemClock.elapsedRealtime()
            val finish = h.pages()
            val stagedTo = SystemClock.elapsedRealtime()
            val mid = Debug.getPss()
            h.sender.accept(id(2),requireNotNull(h.receiver.accept(id(1),finish)))
            val end = SystemClock.elapsedRealtime()
            val dbSizes = listOf(h.aFile,h.bFile).sumOf(File::length)
            val walSizes = listOf(h.aFile,h.bFile).sumOf { File(it.path+"-wal").length() }
            val after = Debug.getPss()
            for (key in ids) assertEquals(h.a.project(key),h.b.project(key))
            InstrumentationRegistry.getInstrumentation().sendStatus(2,android.os.Bundle().apply {
                putString("sizing","presets=$count revisions=$revisions events=${view.count} pages=${view.pages} " +
                    "populate_ms=${populated-start} manifest_ms=${stagedFrom-populated} stages_ms=${stagedTo-stagedFrom} " +
                    "apply_ms=${end-stagedTo} pss_kib=$baseline,$mid,$after database_bytes=$dbSizes wal_bytes=$walSizes")
            })
        }
    }
}
