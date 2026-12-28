package org.openmetronome.domain.fit

import java.security.MessageDigest

internal actual fun withFitHash(block: (FitHash) -> String): String = block(object : FitHash {
    private val sha = MessageDigest.getInstance("SHA-256")
    override fun update(buffer: ByteArray, length: Int) = sha.update(buffer, 0, length)
    override fun digest(): ByteArray = sha.digest()
})
