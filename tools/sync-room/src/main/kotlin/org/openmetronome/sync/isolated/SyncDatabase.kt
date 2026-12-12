package org.openmetronome.sync.isolated

import androidx.room.*
import java.util.concurrent.Callable

@Entity(indices = [Index(value = ["record","author","revision"], unique = true)])
internal data class EventRow(
    @PrimaryKey(autoGenerate = true) val ordinal: Long = 0,
    val record: String, val author: String, val revision: Long, val kind: String,
    val base: String, val contentHash: String, val value: String?,
)

@Entity internal data class Identity(@PrimaryKey val id: Int = 1, val actor: String, val blocked: String? = null)
@Entity internal data class LocalPreset(@PrimaryKey val record: String, val value: String?, val quarantined: Boolean)
@Entity internal data class Policy(@PrimaryKey val route: String, val allowed: String, val generation: Long,
                                  val remote: Long = 0, val revoked: Boolean = false)
@Entity(primaryKeys = ["direction","binding"])
internal data class Cursor(val direction: String, val binding: String, val anchor: String, val size: Long)
@Entity(primaryKeys = ["route","direction"], indices = [Index("id", unique = true)])
internal data class Slot(
    val route: String, val direction: String, val id: String, val expires: Long, val boot: String,
    val want: String, val begin: String? = null, val progress: Long = 0, val head: String = EMPTY,
    val challenge: String? = null, val sent: Boolean = false, val bytes: Long = 0,
)
@Entity(primaryKeys = ["id","position"])
internal data class PageRow(val id: String, val position: Long, val frame: String)
@Entity(primaryKeys = ["route","direction"])
internal data class Receipt(val route: String, val direction: String, val frame: String, val expires: Long, val boot: String)

/** Existing events are append-only. Compaction can only clear their retained value. */
internal data class EventVersion(val record: String, val ordinal: Long, val hasValue: Boolean)

@Dao internal interface SyncDao {
    @Query("SELECT * FROM Identity WHERE id=1") fun identity(): Identity?
    @Upsert fun identity(value: Identity)
    @Query("SELECT count(*) FROM EventRow") fun count(): Int
    @Query("SELECT * FROM EventRow WHERE record=:record ORDER BY ordinal") fun history(record: String): List<EventRow>
    @Query("SELECT * FROM EventRow WHERE record IN (:records) ORDER BY record, ordinal")
    fun histories(records: List<String>): List<EventRow>
    @Query("SELECT record, ordinal, value IS NOT NULL AS hasValue FROM EventRow WHERE record IN (:records) ORDER BY record, ordinal")
    fun versions(records: List<String>): List<EventVersion>
    @Query("SELECT count(*) FROM LocalPreset WHERE record IN (:records)")
    fun countLocal(records: List<String>): Int
    @Query("SELECT DISTINCT record FROM EventRow") fun records(): List<String>
    @Query("SELECT * FROM EventRow WHERE ordinal>:after AND author=:author AND record IN (:records) ORDER BY ordinal LIMIT :size")
    fun authored(after: Long, author: String, records: List<String>, size: Int): List<EventRow>
    @Insert fun insert(row: EventRow)
    @Insert fun insertAll(rows: List<EventRow>)
    @Query("UPDATE EventRow SET value=NULL WHERE ordinal=:ordinal") fun strip(ordinal: Long)
    @Query("SELECT * FROM LocalPreset WHERE record=:record") fun local(record: String): LocalPreset?
    @Upsert fun local(value: LocalPreset)
    @Query("DELETE FROM LocalPreset WHERE record=:record") fun clearLocal(record: String)
    @Query("SELECT * FROM Policy WHERE route=:route") fun policy(route: String): Policy?
    @Query("SELECT * FROM Policy") fun policies(): List<Policy>
    @Upsert fun policy(value: Policy)
    @Query("SELECT * FROM Slot WHERE route=:route AND direction=:direction") fun slot(route: String, direction: String): Slot?
    @Query("SELECT * FROM Slot") fun slots(): List<Slot>
    @Upsert fun slot(value: Slot)
    @Query("DELETE FROM Slot WHERE id=:id") fun clearSlot(id: String)
    @Insert fun page(value: PageRow)
    @Query("SELECT * FROM PageRow WHERE id=:id AND position=:position") fun page(id: String, position: Long): PageRow?
    @Query("SELECT * FROM PageRow WHERE id=:id AND position>=:from ORDER BY position LIMIT :size")
    fun pages(id: String, from: Long, size: Int): List<PageRow>
    @Query("SELECT count(*) FROM PageRow WHERE id=:id")
    fun countPages(id: String): Long
    @Query("DELETE FROM PageRow WHERE id=:id") fun clearPages(id: String)
    @Query("SELECT * FROM Cursor WHERE direction=:direction AND binding=:binding") fun cursor(direction: String, binding: String): Cursor?
    @Upsert fun cursor(value: Cursor)
    @Query("DELETE FROM Cursor WHERE binding LIKE :prefix AND binding <> :retained AND direction=:direction")
    fun pruneCursors(prefix: String, retained: String, direction: String)
    @Query("SELECT * FROM Receipt WHERE route=:route AND direction=:direction") fun receipt(route: String, direction: String): Receipt?
    @Upsert fun receipt(value: Receipt)
    @Query("DELETE FROM Receipt WHERE expires<=:now OR boot<>:boot") fun expireReceipts(now: Long, boot: String)
    @Query("DELETE FROM Receipt WHERE route=:route") fun clearReceipts(route: String)
}

@Database(entities = [EventRow::class, Identity::class, LocalPreset::class, Policy::class, Cursor::class,
    Slot::class, PageRow::class, Receipt::class], version = 1, exportSchema = false)
internal abstract class SyncDatabase : RoomDatabase() {
    abstract fun dao(): SyncDao
    fun <T> tx(block: () -> T): T = runInTransaction(Callable(block))
}
