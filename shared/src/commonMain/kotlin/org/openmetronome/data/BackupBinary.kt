package org.openmetronome.data

/** Big-endian fields shared by openmetronome.dat and embedded configuration timelines. */
internal class BackupInput(private val bytes: ByteArray) {
    private var position = 0
    fun available() = bytes.size - position

    private fun octet(): Int {
        require(position < bytes.size) { "Truncated backup field" }
        return bytes[position++].toInt() and 255
    }

    fun readBoolean() = octet() != 0
    fun readInt() = (octet() shl 24) or (octet() shl 16) or (octet() shl 8) or octet()
    fun readLong() = (readInt().toLong() shl 32) or (readInt().toLong() and 0xffffffffL)

    fun readString(limit: Int = 1_000_000) = text(readInt(), limit)

    // FIT1 identifiers are ASCII with a two-byte length (Java writeUTF).
    fun readIdentifier(limit: Int) = text((octet() shl 8) or octet(), limit).also {
        require(it.isNotEmpty() && it.all { c -> c.code in 1..127 })
    }

    private fun text(size: Int, limit: Int): String {
        require(size in 0..limit && size <= available())
        val start = position
        position += size
        return bytes.decodeToString(start, position)
    }
}

/** Deliver bounded chunks to the caller without closing its ZIP stream. */
internal class BackupOutput(private val limit: Int, private val emit: (ByteArray, Int) -> Unit) {
    private val buffer = ByteArray(8192)
    private var count = 0
    private var total = 0

    fun flush() {
        if (count > 0) emit(buffer, count)
        count = 0
    }

    private fun octet(value: Int) {
        require(total < limit)
        buffer[count++] = value.toByte()
        total++
        if (count == buffer.size) flush()
    }

    fun writeBoolean(value: Boolean) = octet(if (value) 1 else 0)

    fun writeInt(value: Int) {
        octet(value ushr 24)
        octet(value ushr 16)
        octet(value ushr 8)
        octet(value)
    }

    fun writeLong(value: Long) {
        writeInt((value ushr 32).toInt())
        writeInt(value.toInt())
    }

    fun writeString(value: String, max: Int = 1_000_000) {
        require(value.length <= max)
        val bytes = value.encodeToByteArray()
        require(bytes.size <= max && bytes.size <= limit - total - 4)
        writeInt(bytes.size)
        var offset = 0
        while (offset < bytes.size) {
            val size = minOf(buffer.size - count, bytes.size - offset)
            bytes.copyInto(buffer, count, offset, offset + size)
            count += size
            total += size
            offset += size
            if (count == buffer.size) flush()
        }
    }

    fun writeIdentifier(value: String) {
        require(value.length in 1..65535 && value.all { it.code in 1..127 })
        octet(value.length ushr 8)
        octet(value.length)
        value.forEach { octet(it.code) }
    }
}
