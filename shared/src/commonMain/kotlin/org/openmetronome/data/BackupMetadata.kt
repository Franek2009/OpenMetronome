package org.openmetronome.data

import kotlin.uuid.Uuid
import org.openmetronome.domain.model.*

data class BackupSession(
    val id: String, val startedAt: Long, val checkpointAt: Long, val durationMs: Long,
    val finished: Boolean, val interrupted: Boolean, val zoneId: String,
    val config: String, val timeline: String? = null,
)

data class BackupDay(val sessionId: String, val date: String, val durationMs: Long)
data class BackupSample(val id: String, val name: String, val createdAt: Long)

/** Raw metadata only. Public restore rebuilds day rows, recovery journals must keep them exact. */
data class BackupMetadata(
    val version: Int,
    val settings: String,
    val presets: List<StoredPreset>,
    val sessions: List<BackupSession>,
    val days: List<BackupDay>,
    val samples: List<BackupSample>,
    val preferences: String? = null,
    val musicActivities: List<MusicActivity> = emptyList(),
    val groupingCorrections: List<GroupingCorrection> = emptyList(),
    val fitOrigins: List<BackupFitOrigin> = emptyList(),
)

internal expect fun requireBackupDate(date: String)

/** Versioned openmetronome.dat payload. ZIP integrity and WAV entries belong to the archive layer. */
object BackupMetadataCodec {
    const val VERSION = 3
    const val METADATA = "openmetronome.dat"
    const val MAX_ARCHIVE_BYTES = 16 * 1024 * 1024
    const val MAX_MUSIC_ACTIVITIES = 10_000
    const val MAX_MUSIC_INTERVALS = 65_536
    const val MAX_ITEMS = 100_000
    const val MAX_GROUPING_CORRECTIONS = 100_000
    const val GROUPING_SECTION = 0x47525031 // GRP1

    /** The buffer is reused. Consume the first size bytes before returning. */
    fun write(snapshot: BackupMetadata, emit: (buffer: ByteArray, size: Int) -> Unit) {
        val version = snapshot.version
        require(version in 1..VERSION)
        require(version >= 3 || (snapshot.musicActivities.isEmpty() && snapshot.groupingCorrections.isEmpty() && snapshot.fitOrigins.isEmpty()))
        require(snapshot.musicActivities.size <= MAX_MUSIC_ACTIVITIES)
        require(snapshot.musicActivities.sumOf { it.details.intervals.size.toLong() } <= MAX_MUSIC_INTERVALS)
        require(snapshot.groupingCorrections.size <= MAX_GROUPING_CORRECTIONS)
        require(snapshot.samples.size <= 32)
        BackupOutput(MAX_ARCHIVE_BYTES, emit).apply {
            writeInt(version); writeString(snapshot.settings)
            writeList(snapshot.presets) { item ->
                writeString(item.id); writeString(item.name); writeString(item.config)
                writeLong(item.createdAt); writeLong(item.updatedAt)
            }
            writeList(snapshot.sessions) { item ->
                writeString(item.id); writeLong(item.startedAt); writeLong(item.checkpointAt)
                writeLong(item.durationMs); writeBoolean(item.finished); writeBoolean(item.interrupted)
                writeString(item.zoneId); writeString(item.config)
                if (version >= 2) { writeBoolean(item.timeline != null); item.timeline?.let { writeString(it) } }
            }
            writeList(snapshot.days) { item ->
                writeString(item.sessionId); writeString(item.date); writeLong(item.durationMs)
            }
            writeList(snapshot.samples) { item ->
                writeString(item.id); writeString(item.name); writeLong(item.createdAt)
            }
            if (version >= 2) { writeBoolean(snapshot.preferences != null); snapshot.preferences?.let { writeString(it) } }
            if (version >= 3) {
                writeList(snapshot.musicActivities) { writeMusicActivity(it) }
                val notes = snapshot.musicActivities.filter { it.details.note != null }
                if (notes.isNotEmpty() || snapshot.groupingCorrections.isNotEmpty() || snapshot.fitOrigins.isNotEmpty()) writeList(notes) { activity ->
                    writeString(activity.id); writeString(requireNotNull(activity.details.note))
                }
                if (snapshot.groupingCorrections.isNotEmpty()) {
                    writeInt(GROUPING_SECTION)
                    writeList(snapshot.groupingCorrections) { correction ->
                        writeString(correction.id); writeLong(correction.sequenceNumber); writeString(correction.kind.name)
                        writeString(correction.playbackId)
                        writeBoolean(correction.otherPlaybackId != null); correction.otherPlaybackId?.let { writeString(it) }
                        writeBoolean(correction.deletedAt != null); correction.deletedAt?.let { writeLong(it) }
                    }
                }
                if (snapshot.fitOrigins.isNotEmpty()) {
                    require(snapshot.fitOrigins.size <= snapshot.musicActivities.size)
                    writeInt(FIT_SECTION)
                    writeInt(FIT_REASON_LAYOUT)
                    writeInt(snapshot.fitOrigins.size)
                    snapshot.fitOrigins.sortedBy { it.activityId }.forEach { writeFitOrigin(it) }
                }
            }
            flush()
        }
    }

    fun read(bytes: ByteArray): BackupMetadata {
        require(bytes.size <= MAX_ARCHIVE_BYTES)
        val metadata = BackupInput(bytes)
        val version = metadata.readInt(); require(version in 1..VERSION)
        val settings = metadata.readString().also(ConfigCodec::decode)
        val presets = metadata.readList { StoredPreset(readString(), readString(), readString().also(ConfigCodec::decode), readLong(), readLong()) }
        val sessions = metadata.readList {
            BackupSession(readString(), readLong(), readLong(), readLong(), readBoolean(), readBoolean(), readString(), readString().also(ConfigCodec::decode),
                if (version >= 2 && readBoolean()) readString() else null)
        }
        val days = metadata.readList { BackupDay(readString(), readString(), readLong()) }
        val samples = metadata.readList(limit = 32) { BackupSample(readString(), readString(), readLong()) }
        val preferences = if (version >= 2 && metadata.readBoolean()) metadata.readString().also(BackupPreferencesCodec::decode) else null
        val musicActivities = if (version >= 3) metadata.readMusicActivities() else emptyList()
        var section = if (version >= 3 && metadata.available() > 0) metadata.readInt() else null
        val groupingCorrections = if (section == GROUPING_SECTION) {
            metadata.readGroupingCorrections().also {
                section = if (metadata.available() > 0) metadata.readInt() else null
            }
        } else emptyList()
        val fitOrigins = if (section != null) {
            require(section == FIT_SECTION)
            val layout = metadata.readInt()
            val withReason = layout == FIT_REASON_LAYOUT
            val count = if (withReason) metadata.readInt() else layout
            require(count in 1..musicActivities.size)
            val origins = List(count) { metadata.readFitOrigin(withReason) }
            val activities = musicActivities.filter { it.details.source == MusicActivitySource.FIT }
                .associateBy { it.id }.toMutableMap()
            require(origins.isNotEmpty())
            for (origin in origins) {
                val details = requireNotNull(activities.remove(origin.activityId)).details
                origin.requireFits(details.startAt, details.endAt, details.timerDurationMs, details.intervalResolutionMs,
                    details.intervals.lastOrNull()?.endAt)
            }
            require(origins.mapTo(hashSetOf()) { it.importKey }.size == origins.size)
            origins
        } else emptyList()
        require(metadata.available() == 0)
        require(presets.map { it.id }.distinct().size == presets.size)
        require(sessions.map { it.id }.distinct().size == sessions.size)
        require(samples.size <= 32 && samples.map { it.id }.distinct().size == samples.size)
        require(presets.all { PresetRules.validStoredName(it.name) })
        require(samples.all { it.name.isNotBlank() && it.name.length <= 80 })
        require(sessions.all { it.durationMs >= 0 && it.checkpointAt >= it.startedAt })
        sessions.forEach { session -> session.timeline?.let { SessionTimelineCodec.decode(it, session.durationMs) } }
        sessions.forEach { requireJournalZone(it.zoneId) }
        val sessionIds = sessions.mapTo(hashSetOf()) { it.id }
        require(days.all { it.sessionId in sessionIds && it.durationMs >= 0 })
        days.forEach { requireBackupDate(it.date) }
        require(days.map { it.sessionId to it.date }.distinct().size == days.size)
        for (sample in samples) require(Uuid.parse(sample.id).toString() == sample.id)
        val sampleIds = samples.mapTo(hashSetOf()) { it.id }
        val configs = buildList {
            add(ConfigCodec.decode(settings))
            presets.forEach { add(ConfigCodec.decode(it.config)) }
        }
        require(configs.all { it.sound.customSampleId == null || it.sound.customSampleId in sampleIds })
        return BackupMetadata(version, settings, presets, sessions, days, samples, preferences, musicActivities,
            groupingCorrections, fitOrigins)
    }

    private fun BackupInput.readGroupingCorrections(): List<GroupingCorrection> {
        val corrections = readList(limit = MAX_GROUPING_CORRECTIONS) {
            GroupingCorrection(readString(36), readLong(), GroupingCorrectionKind.valueOf(readString(12)), readString(36),
                if (readBoolean()) readString(36) else null, if (readBoolean()) readLong() else null)
        }
        require(corrections.isNotEmpty())
        require(corrections.mapTo(hashSetOf()) { it.id }.size == corrections.size)
        require(corrections.mapTo(hashSetOf()) { it.sequenceNumber }.size == corrections.size)
        return corrections
    }

    private fun BackupOutput.writeMusicActivity(activity: MusicActivity) {
        val details = activity.details
        writeString(activity.id)
        writeString(details.kind.name)
        writeString(details.source.name)
        writeLong(details.startAt)
        writeLong(details.endAt)
        writeString(details.zoneId)
        writeLong(details.timerDurationMs)
        writeLong(details.intervalResolutionMs ?: 0)
        writeBoolean(details.instrument != null)
        details.instrument?.let { writeString(it) }
        writeLong(activity.createdAt)
        writeLong(activity.updatedAt)
        writeBoolean(activity.deletedAt != null)
        activity.deletedAt?.let { writeLong(it) }
        writeList(details.intervals) { writeLong(it.startAt); writeLong(it.endAt) }
    }

    private fun BackupInput.readMusicActivities(): List<MusicActivity> {
        var remaining = MAX_MUSIC_INTERVALS
        val activities = readList(limit = MAX_MUSIC_ACTIVITIES) {
            readMusicActivity(remaining).also { remaining -= it.details.intervals.size }
        }
        val ids = activities.mapTo(hashSetOf()) { it.id }
        require(ids.size == activities.size)
        if (available() == 0) return activities // The first test v3 archives had no note section.
        val notes = mutableMapOf<String, String>()
        val noteCount = readInt()
        require(noteCount in 0..activities.size)
        require(noteCount > 0 || available() > 0) // Zero is a delimiter before a grouping trailer.
        repeat(noteCount) {
            val id = readString(36)
            require(id in ids && id !in notes)
            notes[id] = readString(MusicActivityDetails.MAX_NOTE_LENGTH * 3)
        }
        return activities.map { activity ->
            notes[activity.id]?.let { activity.copy(details = activity.details.copy(note = it)) } ?: activity
        }
    }

    private fun BackupInput.readMusicActivity(remainingIntervals: Int): MusicActivity {
        val id = readString()
        val kind = MusicActivityKind.valueOf(readString())
        val source = MusicActivitySource.valueOf(readString())
        val startAt = readLong()
        val endAt = readLong()
        val zoneId = readString()
        val duration = readLong()
        val resolution = readLong().takeUnless { it == 0L }
        val instrument = if (readBoolean()) readString() else null
        val createdAt = readLong()
        val updatedAt = readLong()
        val deletedAt = if (readBoolean()) readLong() else null
        val intervals = readList(limit = minOf(remainingIntervals, MusicActivityDetails.MAX_INTERVALS)) {
            MusicActivityInterval(readLong(), readLong())
        }
        return MusicActivity(id, MusicActivityDetails(kind, source, startAt, endAt, zoneId, duration,
            resolution, intervals, instrument), createdAt, updatedAt, deletedAt)
    }

    private fun <T> BackupOutput.writeList(items: List<T>, writeItem: BackupOutput.(T) -> Unit) {
        require(items.size <= MAX_ITEMS); writeInt(items.size); items.forEach { writeItem(it) }
    }
    private fun <T> BackupInput.readList(limit: Int = MAX_ITEMS, readItem: BackupInput.() -> T): List<T> {
        val count = readInt(); require(count in 0..limit)
        return List(count) { readItem() }
    }
}
