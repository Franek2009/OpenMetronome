package org.openmetronome.audio

import org.openmetronome.domain.model.MetronomeConfig

enum class PlaybackStatus { STOPPED, STARTING, PLAYING, STOPPING, ERROR }
enum class AudioFailure { FOCUS_DENIED, INITIALIZATION, WRITE_FAILED, DEVICE_LOST, UNEXPECTED, SAMPLE_UNAVAILABLE, LIBRARY_BUSY }

data class AudioDiagnostics(
    val sampleRate: Int,
    val blockFrames: Int,
    val bufferFrames: Int,
    val framesWritten: Long,
    val underruns: Int,
    val framesPlayed: Long = 0,
    val sessionId: Long = 0,
    val countInFrames: Long = 0,
    val timeline: ConfigurationTimeline? = null,
)

data class PlaybackPulse(val frame: Long, val bar: Long, val beat: Int, val silent: Boolean,
    val configuration: MetronomeConfig? = null, val appliedConfiguration: MetronomeConfig? = null)

data class AudioEngineState(
    val status: PlaybackStatus = PlaybackStatus.STOPPED,
    val activeConfig: MetronomeConfig? = null,
    val failure: AudioFailure? = null,
    val diagnostics: AudioDiagnostics? = null,
    val pulse: PlaybackPulse? = null,
    val appliedConfig: MetronomeConfig? = null,
)

data class MetronomeState(
    val config: MetronomeConfig = MetronomeConfig(),
    val audio: AudioEngineState = AudioEngineState(),
) {
    val keepsScreenOn: Boolean
        get() = audio.status == PlaybackStatus.STARTING || audio.status == PlaybackStatus.PLAYING
    val hasPendingChanges: Boolean
        get() = keepsScreenOn && audio.activeConfig != null && config != (audio.appliedConfig ?: audio.activeConfig)
}
