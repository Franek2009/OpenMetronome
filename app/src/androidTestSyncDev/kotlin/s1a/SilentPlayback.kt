package s1a

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.openmetronome.MainActivity
import org.openmetronome.TestApplication
import org.openmetronome.audio.*
import org.openmetronome.sync.experiment.SyncContentionTest
import org.openmetronome.ui.MetronomeViewModel
import java.util.concurrent.ConcurrentLinkedQueue

/** Playback via the app's normal controller, service, recorder and isolated Room.
 * The only sink is a memory clock. Stop while the peer is waiting for COMMIT_ACK. */
internal class SilentPlayback : AutoCloseable {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as TestApplication
    private val engine = PcmAudioEngine(
        sinks = PcmSinkFactory { SyncContentionTest.TimedMemorySink(ConcurrentLinkedQueue()) },
        focus = AudioFocusGate { AutoCloseable {} },
        sampleBanks = app.data.samples,
    )
    private val main: ActivityScenario<MainActivity>
    private lateinit var model: MetronomeViewModel
    private val previous = runBlocking {
        app.data.ready.await()
        app.data.dao.sessionsForExport().map { it.id }.toSet()
    }
    @Volatile var saved = false

    init {
        app.simulatedEngine = engine
        main = ActivityScenario.launch(MainActivity::class.java)
        main.onActivity {
            model = ViewModelProvider(it)[MetronomeViewModel::class.java]
            model.start()
        }
        runBlocking {
            withTimeout(10000) {
                while (engine.state.value.status != PlaybackStatus.PLAYING) delay(25)
            }
        }
    }

    fun stopAndCheck() = runBlocking {
        check(engine.state.value.status == PlaybackStatus.PLAYING)
        val frames = checkNotNull(engine.state.value.diagnostics).framesPlayed
        check(frames > 0)
        val t = android.os.SystemClock.elapsedRealtime()
        instrumentation.runOnMainSync { model.stop() }
        withTimeout(6000) {
            while (engine.state.value.status != PlaybackStatus.STOPPED || app.data.playbackBusy.value) delay(20)
        }
        check(!app.data.sessionWriteFailed.value)
        val session = app.data.dao.sessionsForExport().single { it.id !in previous }
        check(session.finished && session.durationMs > 0)
        android.util.Log.i("ScreenFlow", "PCM frames=$frames savedMs=${android.os.SystemClock.elapsedRealtime()-t}")
        saved = true
    }

    override fun close() {
        if (!saved) instrumentation.runOnMainSync { model.stop() }
        main.close()
        app.simulatedEngine = null
    }
}
