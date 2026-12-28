package org.openmetronome.data

import java.util.zip.Inflater

internal actual fun inflateBackup(source: ByteArray, offset: Int, length: Int, target: ByteArray) {
    val stream = Inflater(true)
    try {
        stream.setInput(source, offset, length)
        val count = stream.inflate(target)
        require(stream.finished() && stream.remaining == 0 && count == target.size)
    } finally { stream.end() }
}
