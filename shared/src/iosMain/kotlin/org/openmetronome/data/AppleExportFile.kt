@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import kotlin.time.Clock
import kotlin.uuid.Uuid
import platform.Foundation.*

/** Only this private staging directory belongs to us. The picker copies its file to the destination. */
class AppleExportFile internal constructor(val url: NSURL, val count: Int, private val directory: String) {
    fun discard() {
        NSFileManager.defaultManager.removeItemAtPath(directory, error = null)
    }
}

internal fun stageAppleExport(name: String, extension: String, count: Int, write: (String) -> Unit): AppleExportFile {
    val date = journalTime(Clock.System.now().toEpochMilliseconds(), journalZoneId()).date
    val directory = NSTemporaryDirectory() + "/OpenMetronome-" + Uuid.random()
    val path = "$directory/$name-$date.$extension"
    val result = AppleExportFile(NSURL.fileURLWithPath(path), count, directory)
    check(NSFileManager.defaultManager.createDirectoryAtPath(directory, withIntermediateDirectories = false,
        attributes = null, error = null))
    try {
        write(path)
        return result
    } catch (failure: Throwable) {
        result.discard()
        throw failure
    }
}

internal fun AppleSessionFiles.exportCsv(rows: List<PlaybackSummary>): AppleExportFile =
    stageAppleExport("OpenMetronome-sesje", "csv", rows.size) { path ->
        val stream = checkNotNull(NSOutputStream.outputStreamToFileAtPath(path, append = false))
        stream.open()
        try {
            writeCsv(rows) { line ->
                val bytes = line.encodeToByteArray()
                bytes.usePinned { pinned ->
                    var offset = 0
                    while (offset < bytes.size) {
                        val count = stream.write(pinned.addressOf(offset).reinterpret(), (bytes.size - offset).toULong())
                        check(count > 0)
                        offset += count.toInt()
                    }
                }
            }
        } finally { stream.close() }
        check(stream.streamError == null)
    }
