package org.openmetronome.data

object PresetRules {
    const val MAX_NAME_LENGTH = 120

    // Restores validate the stored value without rewriting user data.
    fun validStoredName(name: String): Boolean = name.isNotBlank() && name.length <= MAX_NAME_LENGTH

    fun nameForWrite(input: String): String = input.trim().also { require(validStoredName(it)) }
}
