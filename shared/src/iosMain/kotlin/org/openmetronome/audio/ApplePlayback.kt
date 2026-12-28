package org.openmetronome.audio

import kotlinx.cinterop.ExperimentalForeignApi
import org.openmetronome.data.AppleSessionHistory
import org.openmetronome.domain.model.MetronomeConfig
import platform.AVFAudio.*
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.darwin.*

/** Only created for the native playback path. No AVAudioSession is opened before Start. */
@OptIn(ExperimentalForeignApi::class)
class ApplePlayback(history: AppleSessionHistory, onState: (AudioEngineState) -> Unit) {
    private val worker = dispatch_queue_create("org.openmetronome.playback", null)
    private val playback = BufferedPlayback(
        dispatch = { work -> dispatch_async(worker, work) },
        createOutput = { AppleOutput() },
        publish = { state -> dispatch_async(dispatch_get_main_queue()) { onState(state) } },
        checkpoint = history::record,
    )

    fun start(config: MetronomeConfig, customSamples: Map<String, ShortArray> = emptyMap()) = playback.start(config, customSamples)
    fun update(config: MetronomeConfig) = playback.update(config)
    fun stop() = playback.stop()
}

@OptIn(ExperimentalForeignApi::class)
private class AppleOutput : BufferedOutput {
    private val session = AVAudioSession.sharedInstance()
    private val center = NSNotificationCenter.defaultCenter
    private val observers = mutableListOf<Any>()
    private val engine = AVAudioEngine()
    private val player = AVAudioPlayerNode()
    private var activated = false
    private var attached = false
    private var sampleRate = 0
    private lateinit var blocks: Array<ApplePcmBlock>

    override fun open(onLost: () -> Unit): Int {
        observers += center.addObserverForName(AVAudioSessionInterruptionNotification, session, null) { note ->
            val kind = note?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber
            if (kind?.unsignedLongValue == AVAudioSessionInterruptionTypeBegan) onLost()
        }
        observers += center.addObserverForName(AVAudioSessionMediaServicesWereLostNotification, null, null) { onLost() }
        observers += center.addObserverForName(AVAudioSessionMediaServicesWereResetNotification, null, null) { onLost() }
        check(session.setCategory(AVAudioSessionCategoryPlayback, error = null))
        check(session.setActive(true, error = null))
        activated = true
        observers += center.addObserverForName(AVAudioSessionRouteChangeNotification, session, null) { note ->
            val reason = note?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber
            when (reason?.unsignedLongValue) {
                AVAudioSessionRouteChangeReasonOldDeviceUnavailable,
                AVAudioSessionRouteChangeReasonNewDeviceAvailable,
                AVAudioSessionRouteChangeReasonNoSuitableRouteForCategory -> onLost()
            }
        }
        observers += center.addObserverForName(AVAudioEngineConfigurationChangeNotification, engine, null) { onLost() }
        sampleRate = session.sampleRate.toInt()
        return sampleRate
    }

    override fun prepare(slots: Int, blockFrames: Int) {
        blocks = Array(slots) { ApplePcmBlock(sampleRate, blockFrames) }
        engine.attachNode(player)
        attached = true
        engine.connect(player, to = engine.mainMixerNode, format = blocks.first().buffer.format)
        engine.prepare()
        check(engine.startAndReturnError(null))
    }

    override fun schedule(slot: Int, pcm: ShortArray, consumed: () -> Unit) {
        val block = blocks[slot]
        block.fill(pcm)
        player.scheduleBuffer(block.buffer, completionCallbackType = AVAudioPlayerNodeCompletionDataConsumed) {
            consumed()
        }
    }

    override fun play() {
        check(engine.running)
        player.play()
    }

    override fun playerFrame(): Long? {
        check(engine.running)
        val time = player.lastRenderTime ?: return null
        return player.playerTimeForNodeTime(time)?.sampleTime
    }

    override fun close() {
        observers.forEach { center.removeObserver(it) }
        observers.clear()
        if (attached) {
            player.stop()
            engine.stop()
            engine.detachNode(player)
        }
        if (activated) {
            check(session.setActive(false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation,
                error = null))
        }
    }
}
