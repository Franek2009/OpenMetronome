package org.openmetronome.data

import android.content.Context
import org.openmetronome.ui.theme.Appearance
import org.openmetronome.ui.theme.ThemeCodec
import androidx.datastore.preferences.core.*
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.datastore.core.DataStore
import androidx.room.Room
import androidx.room.withTransaction
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.channels.Channel
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import java.io.File
import java.io.OutputStream
import java.io.InputStream
import java.time.Instant
import java.time.ZoneId
import org.openmetronome.domain.fit.FitSession
import org.openmetronome.domain.model.MetronomeConfig
import org.openmetronome.domain.model.MusicActivity
import org.openmetronome.domain.model.MusicActivityDetails
import org.openmetronome.domain.model.MusicActivityInterval

private val Context.settingsStore by preferencesDataStore("metronome-settings")
private const val BACKUP_RECOVERY_NOTICE = "Nie udało się cofnąć wszystkich zmian. Dane mogą być niepełne. Zachowano pliki odzyskiwania; nie wykonuj kolejnych zmian."

class SettingsRepository(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.settingsStore)
    private val key = stringPreferencesKey("configuration_v1")
    suspend fun load(): MetronomeConfig = store.data.first()[key]?.let(ConfigCodec::decode) ?: MetronomeConfig()
    suspend fun save(config: MetronomeConfig) { store.edit { it[key] = ConfigCodec.encode(config) } }
    private val appearanceKey = stringPreferencesKey("appearance_v1")
    internal val appearance = store.data.map { it[appearanceKey] }.distinctUntilChanged().map {
        if (it == null) Appearance() else ThemeCodec.decode(it)
    }
    internal suspend fun saveAppearance(value: Appearance) {
        val encoded = ThemeCodec.encode(value)
        require(encoded.toByteArray().size <= 96 * 1024)
        store.edit { it[appearanceKey] = encoded }
    }

    private val awakeKey = booleanPreferencesKey("fullscreen_awake")
    private val motionKey = booleanPreferencesKey("reduce_motion")
    private val musicScopeKey = booleanPreferencesKey("music_statistics_scope")
    private val sessionThresholdKey = intPreferencesKey("minimum_session_seconds")
    private val dayThresholdKey = intPreferencesKey("active_day_minutes")
    private val musicZoneKey = stringPreferencesKey("music_statistics_zone")
    private val musicDayKey = intPreferencesKey("music_active_day_minutes")
    private val musicGoalKey = intPreferencesKey("music_weekly_goal_days")
    private val groupingGapKey = stringPreferencesKey("practice_grouping_gap")
    val display = store.data.map { PracticeDisplayPreferences(it[awakeKey] ?: false, it[motionKey] ?: false) }
    val statistics = store.data.map { StatisticsPreferences(it[sessionThresholdKey] ?: 20, it[dayThresholdKey] ?: 5) }
    val musicScope = store.data.map { it[musicScopeKey] ?: false }
    suspend fun saveMusicScope(value: Boolean) { store.edit { it[musicScopeKey] = value } }
    val musicStatistics = store.data.map { it.musicStatistics() }.distinctUntilChanged()
    val groupingGap = store.data.map { it[groupingGapKey]?.let(PracticeGroupingGap::valueOf) ?: PracticeGroupingGap.DEFAULT }
    suspend fun saveDisplay(value: PracticeDisplayPreferences) {
        store.edit { it[awakeKey] = value.keepFullscreenAwake; it[motionKey] = value.reduceMotion }
    }
    suspend fun saveStatistics(value: StatisticsPreferences) {
        store.edit { it[sessionThresholdKey] = value.minimumSessionSeconds; it[dayThresholdKey] = value.activeDayMinutes }
    }
    suspend fun saveMusicStatistics(value: MusicStatisticsPreferences) { store.edit { it.putMusicStatistics(value) } }
    suspend fun saveGroupingGap(value: PracticeGroupingGap) { store.edit { it[groupingGapKey] = value.name } }

    private fun Preferences.musicStatistics() = this[musicZoneKey]?.let { zone ->
        MusicStatisticsPreferences(ZoneId.of(zone), this[musicDayKey] ?: 5, this[musicGoalKey]?.takeUnless { it == 0 })
    }

    private fun MutablePreferences.putMusicStatistics(value: MusicStatisticsPreferences?) {
        if (value == null) {
            remove(musicZoneKey); remove(musicDayKey); remove(musicGoalKey)
        } else {
            this[musicZoneKey] = value.zone.id
            this[musicDayKey] = value.activeDayMinutes
            this[musicGoalKey] = value.weeklyGoalDays ?: 0
        }
    }

    suspend fun preferencesSnapshot(): String {
        val prefs = store.data.first()
        return AppPreferencesCodec.encode(AppPreferences(PracticeDisplayPreferences(prefs[awakeKey] ?: false, prefs[motionKey] ?: false),
            StatisticsPreferences(prefs[sessionThresholdKey] ?: 20, prefs[dayThresholdKey] ?: 5), prefs.musicStatistics(),
            prefs[groupingGapKey]?.let(PracticeGroupingGap::valueOf) ?: PracticeGroupingGap.DEFAULT))
    }
    suspend fun restorePreferences(payload: String?) {
        if (payload == null) return // Old archives have no new display/statistics choices.
        val value = AppPreferencesCodec.decode(payload)
        store.edit { it.putBackupPreferences(value) }
    }

    private fun MutablePreferences.putBackupPreferences(value: AppPreferences) {
        this[awakeKey] = value.display.keepFullscreenAwake
        this[motionKey] = value.display.reduceMotion
        this[sessionThresholdKey] = value.statistics.minimumSessionSeconds
        this[dayThresholdKey] = value.statistics.activeDayMinutes
        putMusicStatistics(value.musicStatistics)
        if (value.groupingGap != null) this[groupingGapKey] = value.groupingGap.name else remove(groupingGapKey)
    }

    internal suspend fun writeRestorePreferences(target: File, header: RestoreArchiveHeader? = null) {
        val original = store.data.first()
        val preferences = if (header == null) original else original.toMutablePreferences().apply {
            this[key] = ConfigCodec.encode(ConfigCodec.decode(header.settings))
            AppPreferencesCodec.forRestore(header.preferences, preferencesSnapshot())?.let {
                putBackupPreferences(AppPreferencesCodec.decode(it))
            }
        }
        target.outputStream().use { PreferencesFileSerializer.writeTo(preferences, it) }
    }

    internal suspend fun readRestorePreferences(source: File): Preferences {
        require(source.length() <= 256 * 1024)
        return source.inputStream().use { PreferencesFileSerializer.readFrom(it) }
    }

    internal suspend fun applyRestorePreferences(preferences: Preferences) {
        store.updateData { preferences }
    }

    internal fun restoreConfig(preferences: Preferences): MetronomeConfig =
        preferences[key]?.let(ConfigCodec::decode) ?: MetronomeConfig()
}

/** Process-scoped repositories; service and UI share storage, never an audio worker. */
class AppData private constructor(
    context: Context, isolatedTestStorage: Boolean, testDirectory: File?, initialCheckpoint: (RestoreCheckpoint) -> Unit,
) {
    constructor(context: Context, isolatedTestStorage: Boolean = false) : this(context, isolatedTestStorage, null, {})
    internal constructor(context: Context, testDirectory: File, checkpoint: (RestoreCheckpoint) -> Unit = {}) :
        this(context, true, testDirectory, checkpoint)

    private val admission = Any()
    val storageReady = MutableStateFlow(false)
    val playbackBusy = MutableStateFlow(false)
    private val finalizingPlayback = MutableStateFlow(false)
    internal val playbackFinalizing = finalizingPlayback.asStateFlow()
    internal var restoreCheckpoint: (RestoreCheckpoint) -> Unit = initialCheckpoint
    internal var restoreReserveAllocator: (File, Long) -> Unit = ::allocateRestoreReserve
    val recoveryRequired = MutableStateFlow(false)
    internal var backupFault: (BackupStage) -> Unit = {}
    private var settingsWriteFailed = false
    private val actions = Channel<suspend () -> Unit>(Channel.UNLIMITED)
    private val applyingBackup = ThreadLocal<Boolean>()

    /** Synchronous admission keeps Start/config edits ordered against backup reservation. */
    fun editConfiguration(action: () -> Unit) = synchronized(admission) {
        val accepted = (storageReady.value && !backupLiveReserved && !recoveryRequired.value) || applyingBackup.get() == true
        if (accepted) action()
        accepted
    }
    fun reservePlayback(): Boolean = synchronized(admission) {
        if (!storageReady.value || backupLiveReserved || exporting.value || recoveryRequired.value || sampleWorking.value || playbackBusy.value) false
        else { playbackBusy.value = true; true }
    }
    internal fun markPlaybackFinalizing() = synchronized(admission) { finalizingPlayback.value = true }
    fun playbackFinished() = synchronized(admission) {
        playbackBusy.value = false
        finalizingPlayback.value = false
    }
    private fun submit(action: suspend () -> Unit): Boolean = synchronized(admission) {
        if (!storageReady.value || backupLiveReserved || recoveryRequired.value) false else actions.trySend(action).isSuccess
    }
    internal suspend fun awaitWrites() {
        ready.await()
        val done = CompletableDeferred<Unit>()
        check(actions.trySend { done.complete(Unit) }.isSuccess)
        done.await()
    }
    internal suspend fun closeTestStorage() {
        check(isTestStorage)
        if (!scope.isActive) return
        try { if (!ready.isCancelled) withTimeout(10000) { awaitWrites() } }
        finally { scope.cancel(); scope.coroutineContext[Job]!!.join(); database.close() }
    }
    private val isTestStorage = isolatedTestStorage
    val diagnosticReportDirectory: File = if (isolatedTestStorage)
        File(testDirectory ?: context.cacheDir, "dev-reports-test-${UUID.randomUUID()}")
        else File(context.filesDir, "dev-reports")

    val error = MutableStateFlow<String?>(null)
    internal val activityEditorVisible = MutableStateFlow(false)
    val exporting = MutableStateFlow(false)
    val exportNotice = MutableStateFlow<String?>(null)
    val backupWorking = MutableStateFlow(false)
    private val backupSnapshotDetached = MutableStateFlow(false)
    internal val backupLiveReserved: Boolean get() = backupWorking.value && !backupSnapshotDetached.value
    internal val backupReservation = combine(backupWorking, backupSnapshotDetached) { working, detached -> working && !detached }
    private val pendingBackupDocument = MutableStateFlow<Int?>(null)
    internal val backupDocumentRequest = pendingBackupDocument.asStateFlow()
    private var backupDocumentResult: CompletableDeferred<(() -> OutputStream)?>? = null
    internal var backupExportPhase: (BackupExportPhase) -> Unit = {}
    val backupNotice = MutableStateFlow<String?>(null)
    val sampleWorking = MutableStateFlow(false)
    val sampleNotice = MutableStateFlow<String?>(null)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settingsFile = when {
        testDirectory != null -> File(testDirectory, "settings.preferences_pb")
        isolatedTestStorage -> File(context.cacheDir, "instrumentation-${UUID.randomUUID()}.preferences_pb")
        else -> context.preferencesDataStoreFile("metronome-settings")
    }
    val settings = if (isolatedTestStorage) SettingsRepository(PreferenceDataStoreFactory.create(scope = scope) { settingsFile })
        else SettingsRepository(context.applicationContext)
    val database = if (testDirectory != null) Room.databaseBuilder(context, PracticeDatabase::class.java,
        File(testDirectory, "practice.db").absolutePath).addMigrations(PracticeDatabase.MIGRATION_1_2, PracticeDatabase.MIGRATION_2_3,
            PracticeDatabase.MIGRATION_3_4, PracticeDatabase.MIGRATION_4_5, PracticeDatabase.MIGRATION_5_6,
            PracticeDatabase.MIGRATION_6_7).build()
        else if (isolatedTestStorage) Room.inMemoryDatabaseBuilder(context.applicationContext, PracticeDatabase::class.java).build()
        else Room.databaseBuilder(context.applicationContext, PracticeDatabase::class.java, "openmetronome.db")
            .addMigrations(PracticeDatabase.MIGRATION_1_2, PracticeDatabase.MIGRATION_2_3,
                PracticeDatabase.MIGRATION_3_4, PracticeDatabase.MIGRATION_4_5, PracticeDatabase.MIGRATION_5_6,
                PracticeDatabase.MIGRATION_6_7).build()
    private val sampleDirectory = if (isolatedTestStorage)
        if (testDirectory != null) File(testDirectory, "samples") else File(context.cacheDir, "sample-library-${UUID.randomUUID()}")
        else File(context.filesDir, "custom-samples")
    val samples = CustomSampleRepository(database, sampleDirectory)
    private val contextDirectory = testDirectory ?: if (isolatedTestStorage) context.cacheDir else context.filesDir
    private val journalRoot = File(contextDirectory, if (isolatedTestStorage && testDirectory == null)
        "restore-journal-${UUID.randomUUID()}" else "restore-journal")
    private val restoreJournal = RestoreJournal(journalRoot, ::syncDirectory)
    private val diskJournal = DiskRestoreJournal(restoreJournal, ::syncDirectory)
    private val backupStagingRoot = File(contextDirectory, if (isolatedTestStorage && testDirectory == null)
        "backup-staging-${UUID.randomUUID()}" else "backup-staging")
    val dao = database.practice()
    private val musicDao = database.musicActivities()
    private val groupingDao = database.grouping()
    private val practiceStatistics = PracticeStatisticsReader(database)

    val musicActivities: Flow<List<MusicActivity>> = flow {
        ready.await()
        emitAll(musicDao.active().map { rows -> rows.map(StoredMusicActivity::toDomain) })
    }

    fun addMusicActivity(details: MusicActivityDetails) {
        val snapshot = details.copy(intervals = details.intervals.toList())
        operation {
            val now = System.currentTimeMillis()
            musicDao.insert(MusicActivity(UUID.randomUUID().toString(), snapshot, now, now))
        }
    }

    fun editMusicActivity(id: String, details: MusicActivityDetails) {
        val snapshot = details.copy(intervals = details.intervals.toList())
        operation { musicDao.edit(id, snapshot, System.currentTimeMillis()) }
    }

    fun deleteMusicActivity(id: String) = operation { musicDao.delete(id, System.currentTimeMillis()) }

    suspend fun saveMusicActivity(details: MusicActivityDetails, id: String? = null) {
        val snapshot = details.copy(intervals = details.intervals.toList())
        val result = CompletableDeferred<Result<Unit>>()
        check(submit {
            try {
                ready.await()
                val now = System.currentTimeMillis()
                if (id == null) musicDao.insert(MusicActivity(UUID.randomUUID().toString(), snapshot, now, now))
                else musicDao.edit(id, snapshot, now)
                result.complete(Result.success(Unit))
            } catch (cancelled: CancellationException) {
                result.cancel(cancelled)
                throw cancelled
            } catch (error: Exception) {
                result.complete(Result.failure(error))
            }
        }) { "Zapis jest obecnie niedostępny" }
        result.await().getOrThrow()
    }
    internal suspend fun fitOrigin(id: String): FitActivityOrigin? {
        ready.await()
        return database.fitOrigins().origin(id)
    }

    internal suspend fun fitMatchDetails(ids: List<String>): List<MusicActivityRow> {
        ready.await()
        return database.withTransaction { ids.distinct().mapNotNull { database.fitOrigins().activityRow(it) } }
    }

    internal suspend fun previewFitImport(candidates: List<FitImportCandidate>): List<FitImportPreview> {
        ready.await()
        return database.withTransaction { FitImportRepository(database.fitOrigins(), musicDao).preview(candidates) }
    }

    internal suspend fun commitFitImport(
        candidates: List<FitImportCandidate>,
        selections: List<FitImportSelection>,
        limits: BackupStreamLimits = BackupStreamLimits(),
    ): List<String> {
        val batch = candidates.map { candidate ->
            val session = candidate.session
            if (session is FitSession.Complete) {
                candidate.copy(session = session.copy(intervals = session.intervals.toList()))
            } else candidate
        }
        val selected = selections.toList()
        return fitWrite { checkActive ->
            FitImportRepository(database.fitOrigins(), musicDao)
                .apply(batch, selected, System.currentTimeMillis()) { checkFitCapacity(checkActive, limits) }
        }
    }

    internal suspend fun completeFitSummary(id: String, intervals: List<MusicActivityInterval>, resolution: Long) {
        val snapshot = intervals.toList()
        fitWrite { checkActive ->
            musicDao.completeFitSummary(id, snapshot, resolution, System.currentTimeMillis())
            checkFitCapacity(checkActive)
        }
    }

    private suspend fun CustomSampleRepository.BackupAccess.checkFitCapacity(
        checkActive: () -> Unit,
        limits: BackupStreamLimits = BackupStreamLimits(),
    ) {
        BackupStaging.create(backupStagingRoot).use { staging ->
            StreamingBackupWriter(database.openHelper.writableDatabase, limits, checkActive)
                .write(staging.archive, 3, ConfigCodec.encode(settings.load()),
                    settings.preferencesSnapshot(), ::backupSample, backupExportPhase)
            backupExportPhase(BackupExportPhase.VALIDATION)
            StreamingBackupValidator(limits, checkActive).validate(staging.archive, staging.index)
        }
    }

    private suspend fun <T> fitWrite(write: suspend CustomSampleRepository.BackupAccess.(() -> Unit) -> T): T {
        val owner = currentCoroutineContext()
        val result = CompletableDeferred<Result<T>>()
        synchronized(admission) {
            check(storageReady.value && !playbackBusy.value && !sampleWorking.value && !exporting.value &&
                !backupWorking.value && !recoveryRequired.value)
            backupWorking.value = true
            if (!actions.trySend {
                val outcome = try {
                    owner.ensureActive()
                    check(!settingsWriteFailed)
                    retrySessionWrites()
                    val value = samples.backup {
                        database.withTransaction {
                            owner.ensureActive()
                            write(owner::ensureActive).also { owner.ensureActive() }
                        }
                    }
                    Result.success(value)
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    Result.failure(error)
                } finally {
                    finishBackup()
                }
                result.complete(outcome)
            }.isSuccess) {
                finishBackup()
                error("FIT storage is unavailable")
            }
        }
        return result.await().getOrThrow()
    }

    internal var sessionCheckpoint: suspend (PracticeSession, List<PracticeDay>) -> Unit = { session, days ->
        dao.checkpoint(session, days)
        syncDatabase()
    }
    private val sessionWrites = SessionWriteQueue(File(contextDirectory, if (isolatedTestStorage && testDirectory == null)
        "session-writes-${UUID.randomUUID()}" else "session-writes"), ::syncDirectory) { session, days -> sessionCheckpoint(session, days) }
    val sessionWriteFailed = MutableStateFlow(false)

    private data class SessionWriteActivity(val pending: Int = 0, val generation: Long = 0)
    private val sessionWriteActivity = MutableStateFlow(SessionWriteActivity())

    private suspend fun prioritizeSessionWrite(write: suspend () -> Unit) {
        // A generation makes even a quick write visible when StateFlow conflates start and finish.
        sessionWriteActivity.update { it.copy(pending = it.pending + 1, generation = it.generation + 1) }
        try { write() }
        finally { sessionWriteActivity.update { it.copy(pending = it.pending - 1) } }
    }

    /** An accepted snapshot stays in process memory even if both journal and database are unwritable. */
    internal suspend fun recordSession(session: PracticeSession) = withContext(NonCancellable) {
        prioritizeSessionWrite {
            scope.async {
                ready.await()
                try { sessionWrites.record(session); sessionWriteFailed.value = false }
                catch (_: Exception) {
                    sessionWriteFailed.value = true
                    error.value = "Nie udało się zapisać całej sesji. Zapis zostanie ponowiony; eksport pozostaje zablokowany. Nie usuwaj danych aplikacji."
                }
            }.await()
        }
    }

    internal fun launchSessionWork(action: suspend CoroutineScope.() -> Unit): Job = scope.launch(Dispatchers.Main.immediate, block = action)

    private suspend fun retrySessionWrites(recovering: Boolean = false) = prioritizeSessionWrite {
        try { sessionWrites.retry(recovering); sessionWriteFailed.value = false }
        catch (error: Exception) { sessionWriteFailed.value = true; throw error }
    }

    val ready = CompletableDeferred<Unit>()
    val presets = dao.presets().catch { error.value = "Nie udało się odczytać presetów"; emit(emptyList()) }
    val sessions = dao.sessions().catch { error.value = "Nie udało się odczytać historii"; emit(emptyList()) }
    val days = dao.days().catch { error.value = "Nie udało się odczytać statystyk"; emit(emptyList()) }
    fun dailyPractice(date: java.time.LocalDate): Flow<DailyPractice> = observeDailyPractice(date, flow {
        ready.await()
        emitAll(dao.durationOn(date.toString()))
    })
    internal fun statisticsHistory(): Flow<StatisticsHistory> = flow {
        emit(StatisticsHistory.Loading)
        ready.await()
        emitAll(dao.statisticsSessions().map<List<PracticeHistoryPlayback>, StatisticsHistory> { StatisticsHistory.Ready(it) })
    }.catch { error -> if (error is CancellationException) throw error else emit(StatisticsHistory.Unavailable) }
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeMusicStatistics(now: Flow<Instant>, retry: Flow<Unit> = emptyFlow()): Flow<MusicStatisticsState> = flow {
        val defaults = MusicStatisticsPreferences()
        emitAll(retry.onStart { emit(Unit) }.flatMapLatest { musicStatisticsAttempt(now, defaults) })
    }.flowOn(Dispatchers.Default)

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun musicStatisticsAttempt(now: Flow<Instant>, defaults: MusicStatisticsPreferences): Flow<MusicStatisticsState> = flow {
        emit(MusicStatisticsState.Loading)
        ready.await()
        emitAll(combine(backupReservation, recoveryRequired) { reserved, recovery ->
            when {
                recovery -> MusicStatisticsState.Unavailable
                reserved -> MusicStatisticsState.Loading
                else -> null
            }
        }.distinctUntilChanged().flatMapLatest { blocked ->
            if (blocked != null) flowOf(blocked)
            else combine(musicDao.statisticsRanges().distinctUntilChanged(), settings.musicStatistics, now) { ranges, prefs, instant ->
                val owner = currentCoroutineContext()
                MusicStatisticsState.Ready(MusicStatisticsCalculator.calculate(ranges, prefs ?: defaults, instant) { owner.ensureActive() })
            }
        })
    }.catch { error ->
        if (error is CancellationException) throw error
        emit(MusicStatisticsState.Unavailable)
    }
    internal fun practiceChanges() = flow {
        ready.await()
        emitAll(database.invalidationTracker.createFlow("practice_sessions"))
    }

    internal suspend fun practiceSummary(preferences: StatisticsPreferences, today: java.time.LocalDate): PracticeSummary =
        observePracticeSummary(preferences, today).filterNotNull().first().getOrThrow()

    internal fun observePracticeSummary(preferences: StatisticsPreferences, today: java.time.LocalDate) =
        observePracticeStatistics { checkWritePriority -> practiceStatistics.summary(preferences, today, checkWritePriority) }

    internal fun observePracticeAnalysis(preferences: StatisticsPreferences) =
        observePracticeStatistics { checkWritePriority -> practiceStatistics.analysis(preferences, checkWritePriority) }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> observePracticeStatistics(read: suspend (() -> Unit) -> T): Flow<Result<T>?> =
        combine(practiceChanges(), sessionWriteActivity) { _, writes -> writes }.transformLatest { observed ->
            emit(null)
            if (observed.pending != 0) return@transformLatest
            // A writer can arrive before the collecting coroutine processes the new StateFlow value.
            fun checkWritePriority() {
                if (sessionWriteActivity.value != observed) throw CancellationException("Session write takes priority")
            }
            val result = try {
                checkWritePriority()
                Result.success(read(::checkWritePriority))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
            checkWritePriority()
            emit(result)
        }.buffer(0).catch { error -> if (error is CancellationException) throw error else emit(Result.failure(error)) }

    internal suspend fun practiceDetails(session: PracticeHistoryPlayback) =
        dao.statisticsDetails(session.id, session.durationMs, session.checkpointAt)

    val total = dao.total().catch { error.value = "Nie udało się odczytać statystyk"; emit(PracticeTotal(0, 0)) }
    internal val appearance = settings.appearance.catch {
        error.value = "Nie udało się odczytać motywów"
    }.stateIn(scope, SharingStarted.Eagerly, Appearance())
    internal fun saveAppearance(value: Appearance) = submitWrite { settings.saveAppearance(value) }
    val displayPreferences = settings.display.catch { error.value = "Nie udało się odczytać ustawień ekranu"; emit(PracticeDisplayPreferences()) }
    fun statisticsPreferences(): Flow<Result<StatisticsPreferences>?> = settings.statistics
        .map<StatisticsPreferences, Result<StatisticsPreferences>?> { Result.success(it) }
        .catch { error -> if (error is CancellationException) throw error else emit(Result.failure(error)) }
    fun saveDisplayPreferences(value: PracticeDisplayPreferences) = operation { settings.saveDisplay(value) }
    fun saveStatisticsPreferences(value: StatisticsPreferences) = operation { settings.saveStatistics(value) }
    fun saveMusicStatisticsPreferences(value: MusicStatisticsPreferences) = operation { settings.saveMusicStatistics(value) }
    fun saveMusicScope(value: Boolean) = operation { settings.saveMusicScope(value) }
    fun savePracticeGroupingGap(value: PracticeGroupingGap) = operation { settings.saveGroupingGap(value) }

    suspend fun practiceGrouping(at: Instant): PracticeGroupingSummary = readGrouping(at) { summarize() }

    /** Cold and lifecycle-collected: no grouping timer runs when the UI is stopped. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observePracticeGrouping(): Flow<Result<PracticeGroupingSummary>> = flow {
        ready.await()
        val storageAvailability = combine(backupReservation, recoveryRequired) { reserved, recovery -> reserved to recovery }
        emitAll(combine(database.invalidationTracker.createFlow("practice_sessions", "grouping_corrections"),
            settings.groupingGap, storageAvailability) { _, gap, _ -> gap }.flatMapLatest { gap ->
            flow {
                while (currentCoroutineContext().isActive) {
                    val now = System.currentTimeMillis()
                    val result = try { Result.success(practiceGrouping(Instant.ofEpochMilli(now))) }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { Result.failure(error) }
                    emit(result)
                    val last = result.getOrNull()?.groups?.lastOrNull()
                    val gapMs = gap.minutes?.times(60_000L)
                    val deadline = if (last != null && !last.completed && gapMs != null)
                        runCatching { Math.addExact(last.endedAt, gapMs) }.getOrNull() else null
                    if (deadline == null || deadline < now) awaitCancellation()
                    delay((deadline - now).coerceAtMost(Long.MAX_VALUE - 1) + 1)
                }
            }
        })
    }.catch { error -> if (error is CancellationException) throw error else emit(Result.failure(error)) }.flowOn(Dispatchers.IO)

    suspend fun previewPracticeGrouping(change: PracticeGroupingChange, at: Instant): PracticeGroupingPreview =
        readGrouping(at) { plan(change).preview }

    fun applyPracticeGrouping(preview: PracticeGroupingPreview) = operation {
        database.withTransaction {
            val plan = groupingProjection(preview.at).plan(preview.change)
            if (preview.change is PracticeGroupingChange.FinishAfter) {
                if (plan.addition == null) return@withTransaction
                check(!playbackBusy.value && !sessionWriteFailed.value) { "Wait for durable playback finalization" }
            }
            check(plan.preview == preview) { "Practice grouping preview changed" }
            plan.addition?.let { groupingDao.insert(listOf(GroupingCorrectionRow(it))) }
            val deletedAt = System.currentTimeMillis()
            preview.correctionsToReset.chunked(900).forEach { groupingDao.markDeleted(it, deletedAt) }
        }
    }

    private suspend fun <T> readGrouping(at: Instant, read: PracticeGrouping.() -> T): T {
        awaitWrites()
        return database.withTransaction {
            check(!backupLiveReserved && !recoveryRequired.value)
            groupingProjection(at).read()
        }
    }

    private suspend fun groupingProjection(at: Instant) = PracticeGrouping(groupingDao.playbacks(),
        groupingDao.corrections().map(GroupingCorrectionRow::toDomain), settings.groupingGap.first(), at)

    init {
        scope.launch {
            for (action in actions) {
                try { action() }
                catch (cancelled: CancellationException) { currentCoroutineContext().ensureActive() }
            }
        }
        scope.launch {
            try {
                BackupStaging.cleanInterrupted(backupStagingRoot)
                samples.load()
                recoverRestore()
                try { retrySessionWrites(recovering = true) }
                catch (_: Exception) { error.value = "Nie udało się odzyskać całej historii sesji. Eksport pozostaje zablokowany; zachowano dane odzyskiwania." }
                dao.recoverInterrupted()
                storageReady.value = true
                ready.complete(Unit)
            } catch (e: Exception) {
                recoveryRequired.value = true
                error.value = "Nie udało się bezpiecznie przygotować danych. Zachowano materiały odzyskiwania; nie usuwaj danych aplikacji."
                ready.completeExceptionally(e)
            }
        }
    }
    fun saveSettings(config: MetronomeConfig) {
        submit {
            try { settings.save(config); settingsWriteFailed = false }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { settingsWriteFailed = true; error.value = "Nie udało się zapisać ustawień" }
        }
    }
    fun operation(action: suspend () -> Unit) {
        submitWrite(action)
    }

    private fun submitWrite(action: suspend () -> Unit): Deferred<Boolean> {
        val result = CompletableDeferred<Boolean>()
        if (!submit {
            try {
                ready.await()
                action()
                result.complete(true)
            } catch (cancelled: CancellationException) {
                result.cancel(cancelled)
                throw cancelled
            } catch (_: Exception) {
                error.value = "Nie udało się zapisać danych. Spróbuj ponownie."
                result.complete(false)
            }
        }) {
            error.value = if (recoveryRequired.value) BACKUP_RECOVERY_NOTICE else "Poczekaj na zakończenie kopii zapasowej."
            result.complete(false)
        }
        return result
    }
    fun savePreset(name: String, config: MetronomeConfig, existing: Preset? = null) = submitWrite {
        require(name.trim().isNotEmpty() && name.trim().length <= 120)
        val now = System.currentTimeMillis()
        database.withTransaction {
            config.sound.customSampleId?.let { id ->
                check(dao.allSamples().any { it.id == id }) { "Brak wybranego sampla." }
            }
            dao.savePreset(Preset(existing?.id ?: UUID.randomUUID().toString(), name.trim(), ConfigCodec.encode(config), existing?.createdAt ?: now, now))
        }
    }
    fun renamePreset(preset: Preset, name: String) = submitWrite {
        require(name.trim().isNotEmpty() && name.trim().length <= 120)
        dao.savePreset(preset.copy(name = name.trim(), updatedAt = System.currentTimeMillis()))
    }
    fun deletePreset(preset: Preset) = operation { dao.deletePreset(preset.id) }

    private fun sampleOperation(action: suspend () -> Unit) {
        synchronized(admission) {
            if (!storageReady.value || backupLiveReserved || recoveryRequired.value || !sampleWorking.compareAndSet(false, true)) return
            sampleNotice.value = null
            actions.trySend {
                try { ready.await(); action() }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (e: Exception) {
                    error.value = if (e.message == null || e.message == "Failed requirement." || e.message == "Check failed.")
                        "Nieobsługiwany lub uszkodzony sample. Wybierz WAV, MP3 lub OGG."
                        else e.message
                }
                finally { sampleWorking.value = false }
            }
        }
    }

    fun importSample(name: () -> String, decode: () -> org.openmetronome.domain.audio.SamplePcm.Audio, selected: (String) -> Unit) = sampleOperation {
        val (id, trimmed) = samples.importSample(name()) { decode() }
        sampleNotice.value = if (trimmed) "Zaimportowano sample. Usunięto ciszę lub przycięto dźwięk do 40 ms." else "Zaimportowano sample (do 40 ms)."
        withContext(Dispatchers.Main) { selected(id) }
    }

    fun renameSample(id: String, name: String) = sampleOperation { samples.rename(id, name) }
    fun deleteSample(id: String, deleted: () -> Unit) = sampleOperation {
        samples.delete(id)
        withContext(Dispatchers.Main) { deleted() }
    }

    /** Process-owned IO job survives screen changes. Only writes the document chosen by the user. */
    fun exportCsv(openOutput: () -> OutputStream) {
        synchronized(admission) {
            if (!storageReady.value || playbackBusy.value || backupWorking.value || recoveryRequired.value || !exporting.compareAndSet(false, true)) {
                exportNotice.value = "Zatrzymaj metronom i poczekaj na zakończenie zapisu oraz innych operacji."
                return
            }
            exportNotice.value = null
            actions.trySend {
                try {
                    ready.await()
                    retrySessionWrites()
                    val snapshot = dao.csvSessions()
                    openOutput().bufferedWriter(Charsets.UTF_8).use { writer ->
                        SessionCsv.write(snapshot.asSequence().map { session -> session.copy(
                            timeline = dao.timelineForStatistics(session.id, session.durationMs, session.checkpointAt)) }, writer)
                    }
                    exportNotice.value = "Zapisano CSV. Liczba sesji: ${snapshot.size}."
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    exportNotice.value = "Nie udało się zapisać CSV. Plik może być niepełny; dane aplikacji nie zostały zmienione."
                } finally {
                    exporting.value = false
                }
            }
        }
    }

    private class PreparedBackup(
        val staging: BackupStaging, val limits: BackupStreamLimits, val openOutput: suspend () -> OutputStream?,
    )

    private fun backup(action: suspend () -> Unit) =
        startBackup("Nie udało się przywrócić kopii. Bieżące dane pozostają bez zmian.") {
            action()
            null
        }

    private fun startBackup(failureNotice: String, prepare: suspend () -> PreparedBackup?) {
        synchronized(admission) {
            if (recoveryRequired.value) {
                backupNotice.value = BACKUP_RECOVERY_NOTICE
                error.value = BACKUP_RECOVERY_NOTICE
                return
            }
            if (!storageReady.value || playbackBusy.value || sampleWorking.value || exporting.value || backupWorking.value) {
                backupNotice.value = "Zatrzymaj metronom i poczekaj na zakończenie zapisu oraz innych operacji."
                return
            }
            backupWorking.value = true
            backupNotice.value = null
            actions.trySend {
                var handedOff = false
                try {
                    ready.await()
                    check(!settingsWriteFailed)
                    retrySessionWrites()
                    val prepared = prepare()
                    if (prepared != null) {
                        validateAndDeliver(prepared)
                        handedOff = true
                    }
                } catch (_: BackupRecoveryException) {
                    recoveryRequired.value = true
                    backupNotice.value = BACKUP_RECOVERY_NOTICE
                    error.value = BACKUP_RECOVERY_NOTICE
                } catch (cancelled: CancellationException) {
                    backupNotice.value = "Operacja kopii zapasowej została anulowana."
                    throw cancelled
                } catch (_: Exception) {
                    backupNotice.value = failureNotice
                } finally {
                    if (!handedOff) finishBackup()
                }
            }
        }
    }

    private fun finishBackup() = synchronized(admission) {
        backupDocumentResult = null
        pendingBackupDocument.value = null
        backupWorking.value = false
        backupSnapshotDetached.value = false
    }

    private fun validateAndDeliver(prepared: PreparedBackup) {
        synchronized(admission) { backupSnapshotDetached.value = true }
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var failureNotice = "Nie udało się zweryfikować kopii zapasowej. Dane aplikacji pozostały bez zmian."
            try {
                val owner = currentCoroutineContext()
                backupExportPhase(BackupExportPhase.VALIDATION)
                StreamingBackupValidator(prepared.limits, owner::ensureActive).validate(prepared.staging.archive, prepared.staging.index)
                backupExportPhase(BackupExportPhase.DELIVERY)
                failureNotice = "Nie udało się zapisać kopii zapasowej. Plik może być niepełny; dane aplikacji nie zostały zmienione."
                prepared.openOutput()?.let { output ->
                    prepared.staging.deliver(output, owner::ensureActive)
                    backupNotice.value = "Kopia zapasowa została zapisana."
                }
            } catch (cancelled: CancellationException) {
                backupNotice.value = "Operacja kopii zapasowej została anulowana."
                throw cancelled
            } catch (_: Exception) {
                backupNotice.value = failureNotice
            }
        }
        job.invokeOnCompletion {
            try { prepared.staging.close() } finally { finishBackup() }
        }
        job.start()
    }

    fun exportBackup(openOutput: () -> OutputStream) = exportBackupVersion(3) { openOutput() }
    fun exportLegacyBackup(openOutput: () -> OutputStream) = exportBackupVersion(1) { openOutput() }
    fun exportV2Backup(openOutput: () -> OutputStream) = exportBackupVersion(2) { openOutput() }

    internal fun prepareBackupDocument(version: Int): Unit = synchronized(admission) {
        if (backupWorking.value) return@synchronized
        val result = CompletableDeferred<(() -> OutputStream)?>()
        backupDocumentResult = result
        exportBackupVersion(version) {
            synchronized(admission) { if (!result.isCompleted) pendingBackupDocument.value = version }
            result.await()?.invoke()
        }
        if (!backupWorking.value) backupDocumentResult = null
    }

    internal fun takeBackupDocumentRequest(): Int? = synchronized(admission) {
        pendingBackupDocument.value.also { pendingBackupDocument.value = null }
    }

    internal fun completeBackupDocument(openOutput: (() -> OutputStream)?) {
        synchronized(admission) {
            if (backupDocumentResult?.complete(openOutput) == true) pendingBackupDocument.value = null
        }
    }

    internal suspend fun awaitBackup() { backupWorking.first { !it } }

    private fun exportBackupVersion(version: Int, openOutput: suspend () -> OutputStream?) = startBackup(
        "Nie udało się przygotować kopii zapasowej. Dane aplikacji pozostały bez zmian."
    ) {
        val staging = BackupStaging.create(backupStagingRoot)
        try {
            val owner = currentCoroutineContext()
            val limits = BackupStreamLimits()
            samples.backup {
                database.withTransaction {
                    StreamingBackupWriter(database.openHelper.writableDatabase, limits, owner::ensureActive)
                        .write(staging.archive, version, ConfigCodec.encode(settings.load()),
                            settings.preferencesSnapshot(), ::backupSample, backupExportPhase)
                }
            }
            PreparedBackup(staging, limits, openOutput)
        } catch (error: Throwable) {
            staging.close()
            if (error !is BackupCapacityExceeded) throw error
            backupNotice.value = buildString {
                append("Kopia przekracza limit pojemności. Dane aplikacji pozostały bez zmian.")
                if (version == 3) append("\n\nMożesz spróbować utworzyć kopię zgodną z 1.1–1.2 (v2). " +
                    "Pomija aktywności muzyczne (w tym FIT), ich ustawienia i korekty grupowania. Może również przekroczyć limit.")
                append("\n\nEksport CSV zachowuje tylko historię odtworzeń do odczytu. Z CSV nie można przywrócić danych aplikacji.")
            }
            null
        }
    }

    fun importBackup(openInput: () -> InputStream, applied: (MetronomeConfig) -> Unit) =
        importBackup(openInput, applied, BackupStreamLimits())

    internal fun importBackup(openInput: () -> InputStream, applied: (MetronomeConfig) -> Unit,
        limits: BackupStreamLimits) = backup {
        val owner = currentCoroutineContext()
        if (restoreJournal.active.exists()) throw BackupRecoveryException(IllegalStateException("Unfinished restore"))
        var appliedStores = false
        try {
            diskJournal.begin()
            val before = diskJournal.preparingBefore()
            val preparedAfter = diskJournal.preparingAfter()
            val header = BackupStaging.create(backupStagingRoot).use { staging ->
                staging.stageInput(openInput(), limits.compressed, owner::ensureActive)
                lateinit var decoded: RestoreArchiveHeader
                preparedAfter.create { decoded = StreamingBackupValidator(limits, owner::ensureActive).validate(staging.archive, staging.index, it) }
                decoded
            }
            samples.backup {
                database.withTransaction {
                    before.create { it.captureRows(database.openHelper.writableDatabase, owner::ensureActive) }
                }
                before.sampleRecords().forEach { record ->
                    owner.ensureActive()
                    val wav = backupSample(record.id)
                    File(before.samples, "${record.id}.wav").outputStream().use { it.write(wav) }
                }
                settings.writeRestorePreferences(before.preferences)
                settings.writeRestorePreferences(preparedAfter.preferences, header)
                val oldPreferences = settings.readRestorePreferences(before.preferences)
                val newPreferences = settings.readRestorePreferences(preparedAfter.preferences)
                val oldConfig = settings.restoreConfig(oldPreferences)
                val config = settings.restoreConfig(newPreferences)
                val sqlite = database.openHelper.writableDatabase
                val liveBytes = sqlite.path?.takeUnless { it == ":memory:" }?.let {
                    File(it).length() + File("$it-wal").length() + File("$it-journal").length()
                } ?: 0
                diskJournal.seal(restoreSpace(liveBytes, preparedAfter), restoreSpace(liveBytes, before),
                    restoreReserveAllocator) {
                    owner.ensureActive()
                    restoreCheckpoint(it)
                }
                restoreCheckpoint(RestoreCheckpoint.PREPARED)
                val after = diskJournal.after
                replace(after.sampleRecords(), after::wav, backupFault, File(restoreJournal.active, "work"),
                    restoreCheckpoint, diskJournal::releaseReserve) {
                    var writeFailure: Exception? = null
                    var originalSuppressedCount = 0
                    try {
                        database.withTransaction {
                            try {
                                after.applyRows(database.openHelper.writableDatabase)
                                backupFault(BackupStage.DATABASE)
                                restoreCheckpoint(RestoreCheckpoint.DATABASE_CHANGED)
                                backupFault(BackupStage.SETTINGS)
                                settings.applyRestorePreferences(newPreferences)
                                restoreCheckpoint(RestoreCheckpoint.SETTINGS_WRITTEN)
                                applyConfiguration(config, applied)
                            } catch (error: Exception) {
                                writeFailure = error
                                originalSuppressedCount = error.suppressed.size
                                throw error
                            }
                        }
                        appliedStores = true
                        restoreCheckpoint(RestoreCheckpoint.DATABASE_COMMITTED)
                    } catch (error: Exception) {
                        // A different failure, or one added by cleanup, means the
                        // transaction outcome is unknown. Keep READY for replay.
                        if (error !== writeFailure || error.suppressed.size != originalSuppressedCount) {
                            throw BackupRecoveryException(error)
                        }
                        try {
                            diskJournal.releaseReserve()
                            backupFault(BackupStage.ROLLBACK_SETTINGS)
                            settings.applyRestorePreferences(oldPreferences)
                            applyConfiguration(oldConfig, applied)
                        } catch (rollback: Exception) {
                            error.addSuppressed(rollback)
                            throw BackupRecoveryException(error)
                        }
                        throw error
                    }
                }
                withContext(NonCancellable) {
                    syncStores()
                    restoreCheckpoint(RestoreCheckpoint.STORES_SYNCED)
                    diskJournal.markCommitted()
                    restoreCheckpoint(RestoreCheckpoint.COMMITTED)
                    restoreJournal.finish()
                    restoreCheckpoint(RestoreCheckpoint.JOURNAL_RETIRED)
                }
            }
            backupNotice.value = "Kopia została przywrócona: ${header.sessions} sesji, ${header.presets} presetów."
        } catch (error: Exception) {
            if (error is BackupRecoveryException || appliedStores) throw BackupRecoveryException(error)
            withContext(NonCancellable) {
                try {
                    diskJournal.discardPreparation()
                    if (diskJournal.readyExists) {
                        diskJournal.releaseReserve()
                        syncStores()
                    }
                    restoreJournal.finish()
                } catch (cleanup: Exception) {
                    error.addSuppressed(cleanup)
                    if (diskJournal.readyExists) throw BackupRecoveryException(error)
                }
            }
            throw error
        }
    }

    private fun restoreSpace(live: Long, snapshot: RestoreDiskSnapshot): Long =
        Math.addExact(Math.multiplyExact(Math.addExact(live, snapshot.sizeOnDisk()), 3), 4L * 1024 * 1024)

    private fun allocateRestoreReserve(file: File, length: Long) {
        java.io.FileOutputStream(file).use {
            android.system.Os.posix_fallocate(it.fd, 0, length)
            val stat = android.system.Os.fstat(it.fd)
            check(stat.st_size == length && stat.st_blocks >= (length - 1) / 512 + 1)
        }
    }

    private suspend fun replaceRows(snapshot: BackupSnapshot) {
        dao.deleteAllPracticeDays(); dao.deleteAllSessions(); dao.deleteAllPresets(); dao.deleteAllSamples()
        dao.insertSamples(snapshot.samples); dao.insertPresets(snapshot.presets)
        dao.insertSessions(snapshot.sessions); dao.insertPracticeDays(snapshot.days)
        musicDao.replaceAll(snapshot.musicActivities)
        groupingDao.clear()
        groupingDao.insert(snapshot.groupingCorrections.map(::GroupingCorrectionRow))
    }

    private suspend fun recoverRestore() {
        diskJournal.discardPreparation()
        if (diskJournal.usesDiskSnapshots()) {
            val pending = diskJournal.pending()
            val snapshot = pending.snapshot
            val prefs = settings.readRestorePreferences(snapshot.preferences)
            diskJournal.releaseReserve()
            restoreCheckpoint(RestoreCheckpoint.RECOVERY_RESERVE_RELEASED)
            samples.backup {
                replace(snapshot.sampleRecords(), snapshot::wav, {}, File(restoreJournal.active, "work"), { stage ->
                    if (stage == RestoreCheckpoint.NEW_FILES_MOVED) restoreCheckpoint(RestoreCheckpoint.RECOVERY_FILES_MOVED)
                }, {}) {
                    database.withTransaction {
                        snapshot.applyRows(database.openHelper.writableDatabase)
                        settings.applyRestorePreferences(prefs)
                        restoreCheckpoint(RestoreCheckpoint.RECOVERY_DATABASE_CHANGED)
                    }
                }
                syncStores()
                restoreCheckpoint(RestoreCheckpoint.RECOVERY_STORES_SYNCED)
                restoreJournal.finish()
            }
            indicateRecovery(pending.committed)
            return
        }
        val pending = restoreJournal.pending() ?: return
        samples.backup {
            replace(pending.snapshot, workDirectory = restoreJournal.active, checkpoint = { stage ->
                if (stage == RestoreCheckpoint.NEW_FILES_MOVED) restoreCheckpoint(RestoreCheckpoint.RECOVERY_FILES_MOVED)
            }) {
                database.withTransaction {
                    replaceRows(pending.snapshot)
                    settings.save(ConfigCodec.decode(pending.snapshot.settings))
                    settings.restorePreferences(pending.snapshot.preferences)
                    restoreCheckpoint(RestoreCheckpoint.RECOVERY_DATABASE_CHANGED)
                }
            }
            syncStores()
            restoreCheckpoint(RestoreCheckpoint.RECOVERY_STORES_SYNCED)
            restoreJournal.finish()
        }
        indicateRecovery(pending.committed)
    }

    private fun indicateRecovery(committed: Boolean) {
        backupNotice.value = if (committed) "Dokończono zatwierdzone przywracanie kopii po przerwaniu aplikacji."
            else "Cofnięto przerwane przywracanie kopii. Zachowano poprzednie dane."
    }

    private fun syncDatabase() {
        val sqlite = database.openHelper.writableDatabase
        val path = sqlite.path
        if (path != null && path != ":memory:") {
            sqlite.query("PRAGMA wal_checkpoint(FULL)").use { cursor ->
                check(cursor.moveToFirst() && cursor.getInt(0) == 0) { "Database checkpoint is busy" }
            }
            val dbFile = File(path)
            for (file in listOf(dbFile, File(path + "-wal"))) syncFile(file)
            syncDirectory(dbFile.parentFile!!)
        }
    }

    private fun syncStores() {
        syncDatabase()
        syncFile(settingsFile)
        if (settingsFile.parentFile!!.exists()) syncDirectory(settingsFile.parentFile!!)
        sampleDirectory.listFiles()?.filter { it.isFile }?.forEach(::syncFile)
        if (sampleDirectory.exists()) syncDirectory(sampleDirectory)
        syncDirectory(sampleDirectory.parentFile!!)
    }

    private fun syncFile(file: File) {
        if (file.exists()) java.io.FileInputStream(file).use { it.fd.sync() }
    }
    private fun syncDirectory(directory: File) {
        val descriptor = android.system.Os.open(directory.absolutePath,
            android.system.OsConstants.O_RDONLY, 0)
        try {
            check(android.system.OsConstants.S_ISDIR(android.system.Os.fstat(descriptor).st_mode))
            android.system.Os.fsync(descriptor)
        } finally { android.system.Os.close(descriptor) }
    }

    private suspend fun applyConfiguration(config: MetronomeConfig, applied: (MetronomeConfig) -> Unit) {
        withContext(Dispatchers.Main) {
            applyingBackup.set(true)
            try { applied(config) } finally { applyingBackup.remove() }
        }
    }
}

internal enum class BackupStage { FILES, DATABASE, SETTINGS, ROLLBACK_FILES, ROLLBACK_SETTINGS }
