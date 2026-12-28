@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.data

import kotlinx.cinterop.*
import platform.zlib.*

/** A ZIP member uses raw DEFLATE. Never grow the caller's validated output buffer. */
internal actual fun inflateBackup(source: ByteArray, offset: Int, length: Int, target: ByteArray) {
    memScoped {
        val stream = alloc<z_stream>()
        stream.zalloc = null
        stream.zfree = null
        stream.opaque = null
        check(inflateInit2_(stream.ptr, -15, zlibVersion(), sizeOf<z_stream>().toInt()) == Z_OK)
        try {
            source.usePinned { input ->
                target.usePinned { output ->
                    stream.next_in = input.addressOf(offset).reinterpret()
                    stream.avail_in = length.toUInt()
                    stream.next_out = output.addressOf(0).reinterpret()
                    stream.avail_out = target.size.toUInt()
                    require(inflate(stream.ptr, Z_FINISH) == Z_STREAM_END)
                    require(stream.avail_in == 0u && stream.avail_out == 0u)
                }
            }
        } finally { inflateEnd(stream.ptr) }
    }
}
