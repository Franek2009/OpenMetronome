package org.openmetronome.data

import org.openmetronome.domain.model.MetronomeConfig

/** Called on the UI thread, including completion. Retain at most one newer edit during a write. */
class ConfigurationWriter(
    initial: MetronomeConfig,
    private val write: (MetronomeConfig, (Boolean) -> Unit) -> Unit,
    private val onFailure: (Boolean) -> Unit,
) {
    private var saved = initial
    private var latest = initial
    private var busy = false

    fun submit(value: MetronomeConfig) {
        latest = value
        if (busy) return
        if (latest == saved) {
            onFailure(false)
            return
        }
        busy = true
        write(value) { success ->
            busy = false
            if (success) saved = value
            onFailure(!success && latest == value)
            if (latest != value) submit(latest)
        }
    }
}
