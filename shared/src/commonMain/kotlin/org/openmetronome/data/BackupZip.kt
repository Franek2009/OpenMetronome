package org.openmetronome.data

import kotlin.uuid.Uuid
import org.openmetronome.domain.audio.SamplePcm
import org.openmetronome.data.BackupMetadataCodec.MAX_ARCHIVE_BYTES
import org.openmetronome.data.BackupMetadataCodec.METADATA

data class PortableBackup(val metadata: BackupMetadata, val sampleFiles: Map<String, ByteArray>)

internal expect fun inflateBackup(source: ByteArray, offset: Int, length: Int, target: ByteArray)

/** Only the two public .ombak entry types are accepted. Names are never used as filesystem paths. */
object BackupZip {
    const val MAX_FILE_BYTES = MAX_ARCHIVE_BYTES + 1024 * 1024
    private const val LOCAL = 0x04034b50
    private const val CENTRAL = 0x02014b50
    private const val END = 0x06054b50
    private const val DESCRIPTOR = 0x08074b50
    private const val DEFLATE = 8
    private const val HAS_DESCRIPTOR = 8
    private const val UTF8 = 0x800

    private data class Entry(
        val name: String, val offset: Int, val flags: Int, val method: Int,
        val crc: Int, val compressed: Int, val size: Int,
    ) {
        fun matches(bytes: ByteArray, at: Int) = bytes.i32(at) == crc &&
            bytes.i32(at + 4) == compressed && bytes.i32(at + 8) == size
    }

    private fun ByteArray.u16(at: Int) = (this[at].toInt() and 255) or ((this[at + 1].toInt() and 255) shl 8)
    private fun ByteArray.i32(at: Int) = u16(at) or (u16(at + 2) shl 16)

    private val crcTable = IntArray(256) { index ->
        var value = index
        repeat(8) { value = (value ushr 1) xor (if (value and 1 == 0) 0 else 0xedb88320.toInt()) }
        value
    }

    private fun crc32(bytes: ByteArray, from: Int = 0, to: Int = bytes.size): Int {
        var crc = -1
        for (i in from until to) crc = (crc ushr 8) xor crcTable[(crc xor bytes[i].toInt()) and 255]
        return crc.inv()
    }

    private fun sampleId(name: String): String {
        require(name.length == 48 && name.startsWith("samples/") && name.endsWith(".wav"))
        val id = name.substring(8, 44)
        require(Uuid.parseHexDash(id).toString() == id)
        return id
    }

    fun read(bytes: ByteArray): PortableBackup {
        require(bytes.size in 22..MAX_FILE_BYTES)
        val end = (bytes.size - 22 downTo maxOf(0, bytes.size - 65557)).firstOrNull {
            bytes.i32(it) == END && it + 22 + bytes.u16(it + 20) == bytes.size
        } ?: throw IllegalArgumentException("Incomplete ZIP")
        require(bytes.i32(end + 4) == 0)
        val count = bytes.u16(end + 10)
        require(count in 1..33 && bytes.u16(end + 8) == count)
        val directory = bytes.i32(end + 16)
        require(directory in 1..end && bytes.i32(end + 12) == end - directory)
        val entries = readDirectory(bytes, directory, end, count)
        val files = mutableMapOf<String, ByteArray>()
        var metadata: BackupMetadata? = null
        entries.forEachIndexed { index, entry ->
            val limit = entries.getOrNull(index + 1)?.offset ?: directory
            val data = unpack(bytes, entry, limit)
            if (entry.name == METADATA) metadata = BackupMetadataCodec.read(data)
            else {
                SamplePcm.decodeCanonical(data)
                files[sampleId(entry.name)] = data
            }
        }
        val manifest = requireNotNull(metadata)
        require(files.keys == manifest.samples.mapTo(mutableSetOf()) { it.id })
        return PortableBackup(manifest, files)
    }

    private fun readDirectory(bytes: ByteArray, start: Int, end: Int, count: Int): List<Entry> {
        val names = mutableSetOf<String>()
        var pos = start
        var remaining = MAX_ARCHIVE_BYTES
        val entries = List(count) {
            require(pos + 46 <= end && bytes.i32(pos) == CENTRAL && bytes.u16(pos + 34) == 0)
            val length = bytes.u16(pos + 28)
            val next = pos + 46 + length + bytes.u16(pos + 30) + bytes.u16(pos + 32)
            require(length in 1..48 && next <= end)
            val name = bytes.decodeToString(pos + 46, pos + 46 + length, throwOnInvalidSequence = true)
            require(names.add(name))
            val entry = Entry(name, bytes.i32(pos + 42), bytes.u16(pos + 8), bytes.u16(pos + 10),
                bytes.i32(pos + 16), bytes.i32(pos + 20), bytes.i32(pos + 24))
            require(entry.offset in 0 until start && entry.compressed in 1..start && entry.size in 1..remaining)
            if (name != METADATA) {
                sampleId(name)
                require(entry.size <= 44 + SamplePcm.MAX_FRAMES * 2)
            }
            when (entry.method) {
                0 -> require(entry.flags and UTF8.inv() == 0 && entry.compressed == entry.size)
                DEFLATE -> require(entry.flags and (UTF8 or HAS_DESCRIPTOR or 6).inv() == 0)
                else -> throw IllegalArgumentException("Unsupported ZIP method")
            }
            remaining -= entry.size
            pos = next
            entry
        }.sortedBy { it.offset }
        require(pos == end && METADATA in names && entries.first().offset == 0)
        return entries
    }

    private fun unpack(bytes: ByteArray, entry: Entry, limit: Int): ByteArray {
        val pos = entry.offset
        require(pos + 30 <= limit && bytes.i32(pos) == LOCAL)
        require(bytes.u16(pos + 6) == entry.flags && bytes.u16(pos + 8) == entry.method)
        val length = bytes.u16(pos + 26)
        val start = pos + 30 + length + bytes.u16(pos + 28)
        val end = start + entry.compressed
        require(length == entry.name.length && end <= limit)
        require(bytes.decodeToString(pos + 30, pos + 30 + length) == entry.name)
        if (entry.flags and HAS_DESCRIPTOR == 0) {
            require(end == limit && entry.matches(bytes, pos + 14))
        } else {
            require(entry.matches(bytes, pos + 14) || (14 until 26).all { bytes[pos + it] == 0.toByte() })
            val fields = when (limit - end) {
                12 -> end
                16 -> { require(bytes.i32(end) == DESCRIPTOR); end + 4 }
                else -> throw IllegalArgumentException("Invalid ZIP descriptor")
            }
            require(entry.matches(bytes, fields))
        }
        val data = if (entry.method == 0) bytes.copyOfRange(start, end)
            else ByteArray(entry.size).also { inflateBackup(bytes, start, entry.compressed, it) }
        require(crc32(data) == entry.crc) { "Invalid ZIP checksum" }
        return data
    }

    /** STORED is understood by Android's streaming validator. Size the output before allocating it. */
    fun write(backup: PortableBackup): ByteArray {
        val metadata = backup.metadata
        val samples = backup.sampleFiles
        require(metadata.samples.size <= 32 && samples.size == metadata.samples.size)
        require(metadata.version >= 2 || (metadata.preferences == null && metadata.sessions.none { it.timeline != null }))
        val names = mutableListOf(METADATA)
        var expanded = 0
        for (sample in metadata.samples) {
            val name = "samples/${sample.id}.wav"
            require(name !in names && sampleId(name) == sample.id)
            val wav = requireNotNull(samples[sample.id])
            SamplePcm.decodeCanonical(wav)
            expanded += wav.size
            names.add(name)
        }
        BackupMetadataCodec.write(metadata) { _, size ->
            expanded += size
            require(expanded <= MAX_ARCHIVE_BYTES)
        }
        val bytes = ByteArray(expanded + names.sumOf { 30 + 46 + 2 * it.length } + 22)
        val entries = mutableListOf<Entry>()
        var pos = 0
        for (name in names) {
            val local = pos
            pos += 30
            name.encodeToByteArray().copyInto(bytes, pos)
            pos += name.length
            val start = pos
            if (name == METADATA) {
                BackupMetadataCodec.write(metadata) { chunk, size ->
                    chunk.copyInto(bytes, pos, 0, size)
                    pos += size
                }
            } else {
                val wav = samples.getValue(sampleId(name))
                wav.copyInto(bytes, pos)
                pos += wav.size
            }
            val entry = Entry(name, local, UTF8, 0, crc32(bytes, start, pos), pos - start, pos - start)
            bytes.put32(local, LOCAL)
            bytes.header(local + 4, entry)
            entries.add(entry)
        }
        val directory = pos
        for (entry in entries) {
            bytes.put32(pos, CENTRAL)
            bytes.put16(pos + 4, 20)
            bytes.header(pos + 6, entry)
            bytes.put32(pos + 42, entry.offset)
            entry.name.encodeToByteArray().copyInto(bytes, pos + 46)
            pos += 46 + entry.name.length
        }
        check(pos == bytes.size - 22)
        bytes.put32(pos, END)
        bytes.put16(pos + 8, entries.size)
        bytes.put16(pos + 10, entries.size)
        bytes.put32(pos + 12, pos - directory)
        bytes.put32(pos + 16, directory)
        read(bytes) // No invalid snapshot may reach the document picker.
        return bytes
    }

    private fun ByteArray.put16(at: Int, value: Int) {
        this[at] = value.toByte()
        this[at + 1] = (value ushr 8).toByte()
    }

    private fun ByteArray.put32(at: Int, value: Int) {
        put16(at, value)
        put16(at + 2, value ushr 16)
    }

    private fun ByteArray.header(at: Int, entry: Entry) {
        put16(at, 20)
        put16(at + 2, entry.flags)
        put16(at + 4, entry.method)
        put16(at + 8, 33) // DOS date 1980-01-01. No device timestamp in the envelope.
        put32(at + 10, entry.crc)
        put32(at + 14, entry.compressed)
        put32(at + 18, entry.size)
        put16(at + 22, entry.name.length)
    }
}
