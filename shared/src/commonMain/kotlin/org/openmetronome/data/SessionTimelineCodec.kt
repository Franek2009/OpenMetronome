package org.openmetronome.data

import kotlin.io.encoding.Base64

/** Bounded per-session history. A missing timeline means legacy/unknown. */
object SessionTimelineCodec {
    const val MAX_BYTES = 512 * 1024
    const val MAX_CHANGES = 4096
    private val base64 = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

    fun encode(value: SessionTimeline): String {
        require(value.changes.size <= MAX_CHANGES)
        val chunks = mutableListOf<ByteArray>()
        val out = BackupOutput(MAX_BYTES) { bytes, size -> chunks.add(bytes.copyOf(size)) }
        out.writeInt(1)
        out.writeBoolean(value.complete)
        out.writeInt(value.changes.size)
        value.changes.forEach { change ->
            out.writeLong(change.offsetMs)
            out.writeString(change.config, 16384)
        }
        out.flush()
        val bytes = ByteArray(chunks.sumOf { it.size })
        var offset = 0
        chunks.forEach { it.copyInto(bytes, offset); offset += it.size }
        return base64.encode(bytes)
    }

    fun decode(payload: String, durationMs: Long): SessionTimeline {
        require(payload.length <= (MAX_BYTES + 2) / 3 * 4)
        val bytes = base64.decode(payload)
        require(bytes.size <= MAX_BYTES)
        val input = BackupInput(bytes)
        require(input.readInt() == 1)
        val complete = input.readBoolean()
        val count = input.readInt()
        require(count in 0..MAX_CHANGES)
        val changes = List(count) {
            val offset = input.readLong()
            val config = input.readString(16384).also(ConfigCodec::decode)
            SessionConfiguration(offset, config)
        }
        require(input.available() == 0)
        return SessionTimeline(complete, changes).also { it.validateOffsets(durationMs) }
    }
}
