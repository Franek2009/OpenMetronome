@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package org.openmetronome.domain.fit

import kotlinx.cinterop.*
import platform.CoreCrypto.*

internal actual fun withFitHash(block: (FitHash) -> String): String = memScoped {
    val context = alloc<CC_SHA256_CTX>()
    check(CC_SHA256_Init(context.ptr) == 1)
    block(object : FitHash {
        override fun update(buffer: ByteArray, length: Int) {
            buffer.usePinned { check(CC_SHA256_Update(context.ptr, it.addressOf(0), length.toUInt()) == 1) }
        }

        override fun digest(): ByteArray = ByteArray(32).also { result ->
            result.usePinned { check(CC_SHA256_Final(it.addressOf(0).reinterpret(), context.ptr) == 1) }
        }
    })
}
