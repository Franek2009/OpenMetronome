package org.openmetronome.data

import java.io.*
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
    internal const val VERSION = BackupMetadataCodec.VERSION
    internal const val METADATA = BackupMetadataCodec.METADATA
    internal const val MAX_ARCHIVE_BYTES = BackupMetadataCodec.MAX_ARCHIVE_BYTES
    internal const val MAX_MUSIC_ACTIVITIES = BackupMetadataCodec.MAX_MUSIC_ACTIVITIES
    internal const val MAX_MUSIC_INTERVALS = BackupMetadataCodec.MAX_MUSIC_INTERVALS
    internal const val MAX_ITEMS = BackupMetadataCodec.MAX_ITEMS
    internal const val MAX_GROUPING_CORRECTIONS = BackupMetadataCodec.MAX_GROUPING_CORRECTIONS
    internal const val GROUPING_SECTION = BackupMetadataCodec.GROUPING_SECTION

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
            val metadata = BackupMetadata(version, snapshot.settings,
                snapshot.presets.map { StoredPreset(it.id, it.name, it.config, it.createdAt, it.updatedAt) },
                snapshot.sessions.map { BackupSession(it.id, it.startedAt, it.checkpointAt, it.durationMs,
                    it.finished, it.interrupted, it.zoneId, it.config, it.timeline) },
                snapshot.days.map { BackupDay(it.sessionId, it.date, it.durationMs) },
                snapshot.samples.map { BackupSample(it.id, it.name, it.createdAt) },
                snapshot.preferences, snapshot.musicActivities, snapshot.groupingCorrections,
                snapshot.fitOrigins.map { it.forBackup() })
            BackupMetadataCodec.write(metadata) { bytes, count -> bounded.write(bytes, 0, count) }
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
        val metadata = BackupMetadataCodec.read(requireNotNull(entries.remove(METADATA)))
        val files = metadata.samples.associate { sample ->
            val bytes = requireNotNull(entries.remove("samples/${sample.id}.wav"))
            SamplePcm.decodeCanonical(bytes)
            sample.id to bytes
        }
        require(entries.isEmpty())
        return with(metadata) {
            BackupSnapshot(settings,
                presets.map { Preset(it.id, it.name, it.config, it.createdAt, it.updatedAt) },
                sessions.map { PracticeSession(it.id, it.startedAt, it.checkpointAt, it.durationMs,
                    it.finished, it.interrupted, it.zoneId, it.config, it.timeline) },
                days.map { PracticeDay(it.sessionId, it.date, it.durationMs) },
                samples.map { CustomSampleRecord(it.id, it.name, it.createdAt) }, files, preferences,
                musicActivities, groupingCorrections, fitOrigins.map { it.forRoom() })
        }
    }

    // The streaming path consumes one activity at a time from the Room cursor or ZIP stream.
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
