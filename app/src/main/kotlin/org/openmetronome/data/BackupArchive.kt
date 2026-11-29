package org.openmetronome.data

import java.io.*
import java.util.UUID
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.domain.model.MusicActivity
import org.openmetronome.domain.model.MusicActivityDetails
import org.openmetronome.domain.model.MusicActivityInterval
import org.openmetronome.domain.model.MusicActivityKind
import org.openmetronome.domain.model.MusicActivitySource

data class BackupSnapshot(
    val settings: String,
    val presets: List<Preset>,
    val sessions: List<PracticeSession>,
    val days: List<PracticeDay>,
    val samples: List<CustomSampleRecord>,
    val sampleFiles: Map<String, ByteArray>,
    val preferences: String? = null,
    val musicActivities: List<MusicActivity> = emptyList(),
    val groupingCorrections: List<GroupingCorrection> = emptyList(),
    internal val fitOrigins: List<FitActivityOrigin> = emptyList(),
)

/** Versioned, private backup format. Parsing is bounded and validates all data before import. */
object BackupArchive {
    internal const val VERSION = 3
    internal const val METADATA = "openmetronome.dat"
    internal const val MAX_ARCHIVE_BYTES = 16 * 1024 * 1024
    internal const val MAX_MUSIC_ACTIVITIES = 10_000
    internal const val MAX_MUSIC_INTERVALS = 65_536
    internal const val MAX_ITEMS = 100_000
    internal const val MAX_GROUPING_CORRECTIONS = 100_000
    internal const val GROUPING_SECTION = 0x47525031 // GRP1

    fun write(snapshot: BackupSnapshot, output: OutputStream) {
        writeStored(normalize(snapshot), output)
    }

    /** Compatibility export for 1.1/1.2: keep metronome data and omit music activities. */
    fun writeV2(snapshot: BackupSnapshot, output: OutputStream) {
        writeStored(normalize(snapshot.copy(musicActivities = emptyList(), groupingCorrections = emptyList(), fitOrigins = emptyList(),
            preferences = AppPreferencesCodec.forCompatibility(snapshot.preferences))), output, 2)
    }

    /** Compatibility export deliberately omits configuration timelines and newer optional settings. */
    fun writeLegacy(snapshot: BackupSnapshot, output: OutputStream) {
        val configs = listOf(snapshot.settings) + snapshot.presets.map { it.config } + snapshot.sessions.map { it.config }
        configs.forEach(::requireLegacyConfig)
        writeStored(normalize(snapshot.copy(sessions = snapshot.sessions.map { it.copy(timeline = null) }, preferences = null,
            musicActivities = emptyList(), groupingCorrections = emptyList(), fitOrigins = emptyList())), output, 1)
    }

    internal fun requireLegacyConfig(encoded: String) {
        val config = ConfigCodec.decode(encoded)
        require(config.timeSignature in legacyMeters) { "New meters require backup v2" }
        require(config.sound.clickSound !in org.openmetronome.domain.model.ClickSound.sampled) { "Sampled sounds require backup v2" }
    }

    private val legacyMeters = setOf(org.openmetronome.domain.model.TimeSignature.TWO_FOUR,
        org.openmetronome.domain.model.TimeSignature.THREE_FOUR, org.openmetronome.domain.model.TimeSignature.FOUR_FOUR,
        org.openmetronome.domain.model.TimeSignature.SIX_EIGHT)

    internal fun writeStored(snapshot: BackupSnapshot, output: OutputStream, version: Int = VERSION) {
        require(version in 1..VERSION)
        require(version >= 3 || (snapshot.musicActivities.isEmpty() && snapshot.groupingCorrections.isEmpty() && snapshot.fitOrigins.isEmpty()))
        require(snapshot.musicActivities.size <= MAX_MUSIC_ACTIVITIES)
        require(snapshot.musicActivities.sumOf { it.details.intervals.size.toLong() } <= MAX_MUSIC_INTERVALS)
        require(snapshot.groupingCorrections.size <= MAX_GROUPING_CORRECTIONS)
        val encoded = ByteArrayOutputStream()
        encode(snapshot, encoded, version)
        val bytes = encoded.toByteArray()
        readStored(ByteArrayInputStream(bytes)) // Export must satisfy exactly the same limits as import.
        output.write(bytes)
    }

    private fun encode(snapshot: BackupSnapshot, output: OutputStream, version: Int) {
        var total = 0
        ZipOutputStream(BufferedOutputStream(output)).use { zip ->
            val bounded = object : OutputStream() {
                override fun write(value: Int) {
                    require(++total <= MAX_ARCHIVE_BYTES); zip.write(value)
                }
                override fun write(bytes: ByteArray, offset: Int, length: Int) {
                    require(length <= MAX_ARCHIVE_BYTES - total); total += length
                    zip.write(bytes, offset, length)
                }
                override fun flush() = zip.flush()
            }
            zip.putNextEntry(ZipEntry(METADATA))
            DataOutputStream(bounded).apply {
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
            zip.closeEntry()
            snapshot.samples.forEach { sample ->
                val bytes = requireNotNull(snapshot.sampleFiles[sample.id])
                zip.putNextEntry(ZipEntry("samples/${sample.id}.wav")); bounded.write(bytes); zip.closeEntry()
            }
        }
    }

    fun read(input: InputStream): BackupSnapshot = normalize(readStored(input))

    // Recovery journals must replay the exact previous rows, including historical derivatives.
    internal fun readStored(input: InputStream): BackupSnapshot {
        // ZipInputStream alone accepts a missing central directory. Require the complete
        // envelope produced by v1, and bound compressed data as well as inflated entries.
        val raw = ByteArrayOutputStream()
        input.use { source ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = source.read(buffer)
                if (count < 0) break
                require(raw.size() + count <= MAX_ARCHIVE_BYTES + 1024 * 1024)
                raw.write(buffer, 0, count)
            }
        }
        val archive = raw.toByteArray()
        require(archive.size >= 22)
        val envelope = java.nio.ByteBuffer.wrap(archive).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        val end = (archive.size - 22 downTo (archive.size - 65557).coerceAtLeast(0)).firstOrNull {
            envelope.getInt(it) == 0x06054b50 && it + 22 + (envelope.getShort(it + 20).toInt() and 65535) == archive.size
        } ?: throw IllegalArgumentException("Incomplete ZIP")
        require(envelope.getShort(end + 4).toInt() == 0 && envelope.getShort(end + 6).toInt() == 0)
        val entryCount = envelope.getShort(end + 10).toInt() and 65535
        require(entryCount in 1..33 && envelope.getShort(end + 8) == envelope.getShort(end + 10))
        val directorySize = envelope.getInt(end + 12).toLong()
        val directoryOffset = envelope.getInt(end + 16).toLong()
        require(directorySize >= 0 && directoryOffset >= 0 && directorySize + directoryOffset == end.toLong())
        val entries = linkedMapOf<String, ByteArray>()
        var total = 0
        ZipInputStream(ByteArrayInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory && entry.name !in entries && !entry.name.contains(".."))
                require(entries.size < 33) // One metadata entry and at most 32 samples.
                val bytes = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    total += count; require(total <= MAX_ARCHIVE_BYTES); bytes.write(buffer, 0, count)
                }
                entries[entry.name] = bytes.toByteArray(); zip.closeEntry()
            }
        }
        require(entries.size == entryCount)
        var cursor = directoryOffset.toInt()
        val indexed = hashSetOf<String>()
        repeat(entryCount) {
            require(cursor + 46 <= end && envelope.getInt(cursor) == 0x02014b50)
            val nameSize = envelope.getShort(cursor + 28).toInt() and 65535
            val extraSize = envelope.getShort(cursor + 30).toInt() and 65535
            val commentSize = envelope.getShort(cursor + 32).toInt() and 65535
            val next = cursor + 46 + nameSize + extraSize + commentSize
            require(next <= end)
            val name = String(archive, cursor + 46, nameSize, Charsets.UTF_8)
            require(indexed.add(name))
            val content = requireNotNull(entries[name])
            require(envelope.getInt(cursor + 24) == content.size)
            val crc = java.util.zip.CRC32().apply { update(content) }.value
            require((envelope.getInt(cursor + 16).toLong() and 0xffffffffL) == crc)
            cursor = next
        }
        require(cursor == end)
        val metadata = DataInputStream(ByteArrayInputStream(requireNotNull(entries.remove(METADATA))))
        val version = metadata.readInt(); require(version in 1..VERSION)
        val settings = metadata.readString().also(ConfigCodec::decode)
        val presets = metadata.readList { Preset(readString(), readString(), readString().also(ConfigCodec::decode), readLong(), readLong()) }
        val sessions = metadata.readList {
            PracticeSession(readString(), readLong(), readLong(), readLong(), readBoolean(), readBoolean(), readString(), readString().also(ConfigCodec::decode),
                if (version >= 2 && readBoolean()) readString() else null)
        }
        val days = metadata.readList { PracticeDay(readString(), readString(), readLong()) }
        val samples = metadata.readList { CustomSampleRecord(readString(), readString(), readLong()) }
        val preferences = if (version >= 2 && metadata.readBoolean()) metadata.readString().also(AppPreferencesCodec::decode) else null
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
        require(metadata.read() == -1)
        require(presets.map { it.id }.distinct().size == presets.size)
        require(sessions.map { it.id }.distinct().size == sessions.size)
        require(samples.size <= 32 && samples.map { it.id }.distinct().size == samples.size)
        require(presets.all { it.name.isNotBlank() && it.name.length <= 120 })
        require(samples.all { it.name.isNotBlank() && it.name.length <= 80 })
        require(sessions.all { it.durationMs >= 0 && it.checkpointAt >= it.startedAt })
        sessions.forEach { session -> session.timeline?.let { SessionTimelineCodec.decode(it, session.durationMs) } }
        sessions.forEach { ZoneId.of(it.zoneId) }
        val sessionIds = sessions.mapTo(hashSetOf()) { it.id }
        require(days.all { it.sessionId in sessionIds && it.durationMs >= 0 })
        days.forEach { LocalDate.parse(it.date) }
        require(days.map { it.sessionId to it.date }.distinct().size == days.size)
        val files = samples.associate { sample ->
            UUID.fromString(sample.id).also { require(it.toString() == sample.id) }
            val bytes = requireNotNull(entries.remove("samples/${sample.id}.wav"))
            SamplePcm.decodeCanonical(bytes)
            sample.id to bytes
        }
        val sampleIds = samples.mapTo(hashSetOf()) { it.id }
        val configs = buildList {
            add(ConfigCodec.decode(settings))
            presets.forEach { add(ConfigCodec.decode(it.config)) }
        }
        require(configs.all { it.sound.customSampleId == null || it.sound.customSampleId in sampleIds })
        require(entries.isEmpty())
        return BackupSnapshot(settings, presets, sessions, days, samples, files, preferences, musicActivities, groupingCorrections, fitOrigins)
    }

    private fun DataInputStream.readGroupingCorrections(): List<GroupingCorrection> {
        val corrections = readList(limit = MAX_GROUPING_CORRECTIONS) {
            GroupingCorrection(readString(36), readLong(), GroupingCorrectionKind.valueOf(readString(12)), readString(36),
                if (readBoolean()) readString(36) else null, if (readBoolean()) readLong() else null)
        }
        require(corrections.isNotEmpty())
        require(corrections.mapTo(hashSetOf()) { it.id }.size == corrections.size)
        require(corrections.mapTo(hashSetOf()) { it.sequenceNumber }.size == corrections.size)
        return corrections
    }

    internal fun DataOutputStream.writeMusicActivity(activity: MusicActivity) {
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

    private fun DataInputStream.readMusicActivities(): List<MusicActivity> {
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

    internal fun DataInputStream.readMusicActivity(remainingIntervals: Int): MusicActivity {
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

    private fun normalize(snapshot: BackupSnapshot): BackupSnapshot {
        val ids = snapshot.sessions.mapTo(hashSetOf()) { it.id }
        require(snapshot.sessions.all { it.durationMs >= 0 && it.checkpointAt >= it.startedAt })
        require(snapshot.days.all { it.sessionId in ids && it.durationMs >= 0 })
        require(snapshot.days.map { it.sessionId to it.date }.distinct().size == snapshot.days.size)
        snapshot.days.forEach { LocalDate.parse(it.date) }
        var remaining = MAX_ITEMS
        val days = mutableListOf<PracticeDay>()
        val sessions = snapshot.sessions.map { session ->
            val end = Math.addExact(session.startedAt, session.durationMs)
            val rebuilt = PracticeTimeline.days(session.id, session.startedAt, session.durationMs,
                ZoneId.of(session.zoneId), remaining)
            remaining -= rebuilt.size
            days.addAll(rebuilt)
            session.copy(checkpointAt = end)
        }
        return snapshot.copy(sessions = sessions, days = days)
    }

    internal fun DataOutputStream.writeString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8); require(bytes.size <= 1_000_000)
        writeInt(bytes.size); write(bytes)
    }
    internal fun DataInputStream.readString(limit: Int = 1_000_000): String {
        val size = readInt(); require(size in 0..limit)
        return String(ByteArray(size).also(::readFully), Charsets.UTF_8)
    }
    private fun <T> DataOutputStream.writeList(items: List<T>, writeItem: DataOutputStream.(T) -> Unit) {
        require(items.size <= MAX_ITEMS); writeInt(items.size); items.forEach { writeItem(it) }
    }
    private fun <T> DataInputStream.readList(limit: Int = MAX_ITEMS, readItem: DataInputStream.() -> T): List<T> {
        val count = readInt(); require(count in 0..limit)
        return List(count) { readItem() }
    }
}
