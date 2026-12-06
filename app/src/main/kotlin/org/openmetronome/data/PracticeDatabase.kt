package org.openmetronome.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "presets")
data class Preset(@PrimaryKey val id: String, val name: String, val config: String, val createdAt: Long, val updatedAt: Long)

@Entity(tableName = "practice_sessions")
data class PracticeSession(
    @PrimaryKey val id: String, val startedAt: Long, val checkpointAt: Long,
    val durationMs: Long, val finished: Boolean, val interrupted: Boolean,
    val zoneId: String, val config: String,
    @ColumnInfo(defaultValue = "NULL") val timeline: String? = null,
)

@Entity(tableName = "practice_days", primaryKeys = ["sessionId", "date"],
    foreignKeys = [ForeignKey(entity = PracticeSession::class, parentColumns = ["id"], childColumns = ["sessionId"], onDelete = ForeignKey.CASCADE)])
data class PracticeDay(val sessionId: String, val date: String, val durationMs: Long)
data class DayTotal(val date: String, val durationMs: Long)
data class PracticeTotal(val sessions: Long, val durationMs: Long)

internal data class PracticeHistoryPlayback(val id: String, val startedAt: Long, val durationMs: Long,
    val zoneId: String, val checkpointAt: Long)
internal data class PracticeHistoryDetails(val config: String, val timeline: String?)

@Entity(tableName = "custom_samples")
data class CustomSampleRecord(@PrimaryKey val id: String, val name: String, val createdAt: Long)

@Dao
abstract class PracticeDao {
    @Query("SELECT * FROM custom_samples ORDER BY createdAt, id") abstract suspend fun allSamples(): List<CustomSampleRecord>
    @Insert abstract suspend fun insertSample(sample: CustomSampleRecord)
    @Query("UPDATE custom_samples SET name = :name WHERE id = :id") abstract suspend fun renameSample(id: String, name: String)
    @Query("DELETE FROM custom_samples WHERE id = :id") abstract suspend fun deleteSample(id: String)
    @Query("SELECT * FROM presets") abstract suspend fun allPresets(): List<Preset>
    @Query("SELECT * FROM presets ORDER BY updatedAt DESC") abstract fun presets(): Flow<List<Preset>>
    @Upsert abstract suspend fun savePreset(preset: Preset)
    @Query("DELETE FROM presets WHERE id = :id") abstract suspend fun deletePreset(id: String)
    @Query("SELECT * FROM practice_sessions ORDER BY startedAt DESC LIMIT 100") abstract fun sessions(): Flow<List<PracticeSession>>
    @Query("SELECT id, startedAt, durationMs, zoneId, checkpointAt FROM practice_sessions ORDER BY startedAt DESC, id")
    internal abstract fun statisticsSessions(): Flow<List<PracticeHistoryPlayback>>
    @Query("SELECT config, timeline FROM practice_sessions WHERE id=:id AND durationMs=:duration AND checkpointAt=:checkpoint")
    internal abstract suspend fun statisticsDetails(id: String, duration: Long, checkpoint: Long): PracticeHistoryDetails?
    @Query("SELECT id,startedAt,checkpointAt,durationMs,finished,interrupted,zoneId,config,NULL AS timeline FROM practice_sessions ORDER BY startedAt ASC,id")
    abstract suspend fun csvSessions(): List<PracticeSession>
    @Query("SELECT timeline FROM practice_sessions WHERE id=:id AND durationMs=:duration AND checkpointAt=:checkpoint")
    abstract fun timelineForStatistics(id: String, duration: Long, checkpoint: Long): String?
    @Query("SELECT COALESCE(SUM(length(CAST(config AS BLOB))+COALESCE(length(CAST(timeline AS BLOB)),0)+length(id)+length(zoneId)+64),0) FROM practice_sessions")
    abstract suspend fun backupSessionBytes(): Long
    @Query("SELECT * FROM practice_sessions ORDER BY startedAt ASC, id ASC") abstract suspend fun sessionsForExport(): List<PracticeSession>
    @Query("SELECT * FROM practice_days ORDER BY sessionId, date") abstract suspend fun allPracticeDays(): List<PracticeDay>
    @Query("SELECT COUNT(*) AS sessions, COALESCE(SUM(durationMs), 0) AS durationMs FROM practice_sessions") abstract fun total(): Flow<PracticeTotal>
    @Query("SELECT date, SUM(durationMs) AS durationMs FROM practice_days GROUP BY date ORDER BY date DESC") abstract fun days(): Flow<List<DayTotal>>
    @Query("SELECT COALESCE(SUM(durationMs), 0) FROM practice_days WHERE date = :date")
    abstract fun durationOn(date: String): Flow<Long>
    @Upsert abstract suspend fun saveSession(session: PracticeSession)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun saveDays(days: List<PracticeDay>)
    @Query("DELETE FROM practice_days WHERE sessionId = :id") abstract suspend fun clearDays(id: String)
    @Query("UPDATE practice_sessions SET finished = 1, interrupted = 1 WHERE finished = 0") abstract suspend fun recoverInterrupted()
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun insertPresets(items: List<Preset>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun insertSessions(items: List<PracticeSession>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun insertPracticeDays(items: List<PracticeDay>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) abstract suspend fun insertSamples(items: List<CustomSampleRecord>)
    @Query("DELETE FROM practice_days") abstract suspend fun deleteAllPracticeDays()
    @Query("DELETE FROM practice_sessions") abstract suspend fun deleteAllSessions()
    @Query("DELETE FROM presets") abstract suspend fun deleteAllPresets()
    @Query("DELETE FROM custom_samples") abstract suspend fun deleteAllSamples()
    @Transaction open suspend fun checkpoint(session: PracticeSession, days: List<PracticeDay>) {
        saveSession(session)
        clearDays(session.id)
        saveDays(days)
    }
}

@Database(entities = [Preset::class, PracticeSession::class, PracticeDay::class, CustomSampleRecord::class,
    MusicActivityRow::class, MusicActivityIntervalRow::class, GroupingCorrectionRow::class, FitActivityOrigin::class], version = 7, exportSchema = true)
abstract class PracticeDatabase : RoomDatabase() {
    abstract fun practice(): PracticeDao
    internal abstract fun fitOrigins(): FitOriginDao
    internal abstract fun musicActivities(): MusicActivityDao
    internal abstract fun grouping(): PracticeGroupingDao
    companion object {
        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE fit_activity_origins ADD COLUMN summaryReasonCode INTEGER")
            }
        }
        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE fit_activity_origins (
                        activityId TEXT NOT NULL PRIMARY KEY, importKey TEXT NOT NULL,
                        fingerprintVersion INTEGER NOT NULL, fingerprint TEXT NOT NULL,
                        originalStartAt INTEGER NOT NULL, originalEndAt INTEGER NOT NULL,
                        reportedEndAt INTEGER, reportedElapsedMs INTEGER NOT NULL,
                        reportedTimerMs INTEGER NOT NULL, originalResolutionMs INTEGER,
                        sport INTEGER, subSport INTEGER,
                        FOREIGN KEY (activityId) REFERENCES music_activities (id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX index_fit_activity_origins_importKey ON fit_activity_origins (importKey)")
                db.execSQL("CREATE INDEX index_fit_activity_origins_fingerprintVersion_fingerprint ON fit_activity_origins (fingerprintVersion, fingerprint)")
                db.execSQL("CREATE INDEX index_fit_activity_origins_originalStartAt ON fit_activity_origins (originalStartAt)")
            }
        }
        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE grouping_corrections (
                        id TEXT NOT NULL PRIMARY KEY, sequenceNumber INTEGER NOT NULL, kind TEXT NOT NULL,
                        playbackId TEXT NOT NULL, otherPlaybackId TEXT, deletedAt INTEGER
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX index_grouping_corrections_sequenceNumber ON grouping_corrections (sequenceNumber)")
            }
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE music_activities (
                        id TEXT NOT NULL PRIMARY KEY, kind TEXT NOT NULL, source TEXT NOT NULL,
                        startAt INTEGER NOT NULL, endAt INTEGER NOT NULL, zoneId TEXT NOT NULL,
                        timerDurationMs INTEGER NOT NULL, intervalResolutionMs INTEGER, instrument TEXT, note TEXT,
                        createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL, deletedAt INTEGER
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX index_music_activities_deletedAt_startAt ON music_activities (deletedAt, startAt)")
                db.execSQL("""
                    CREATE TABLE music_activity_intervals (
                        activityId TEXT NOT NULL, startAt INTEGER NOT NULL, endAt INTEGER NOT NULL,
                        PRIMARY KEY (activityId, startAt),
                        FOREIGN KEY (activityId) REFERENCES music_activities(id) ON DELETE CASCADE
                    )
                """.trimIndent())
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE practice_sessions ADD COLUMN timeline TEXT DEFAULT NULL")
            }
        }
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `custom_samples` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            }
        }
    }
}
