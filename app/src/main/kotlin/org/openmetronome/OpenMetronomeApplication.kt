package org.openmetronome

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.os.Process
import android.util.Log
import org.openmetronome.audio.AudioEngine
import org.openmetronome.audio.PcmAudioEngine
import org.openmetronome.platform.audio.AndroidAudioFocusGate
import org.openmetronome.platform.audio.AndroidPcmSinkFactory
import org.openmetronome.data.AppData

open class OpenMetronomeApplication : Application() {
    open val data: AppData by lazy { AppData(this) }

    override fun onCreate() {
        super.onCreate()
        org.openmetronome.widget.WidgetHost.widgetsChanged(this)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        org.openmetronome.widget.WidgetHost.appearanceChanged(this)
    }

    /** Platform composition root; instrumentation can guard or replace hardware output. */
    open fun createAudioEngine(context: Context): AudioEngine {
        val manager = context.getSystemService(AudioManager::class.java)
        val diagnosticHooks = org.openmetronome.diagnostics.engineDiagnosticHooks(context, data)
        return PcmAudioEngine(
            AndroidPcmSinkFactory(manager), AndroidAudioFocusGate(context, manager),
            configureThread = { Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO) },
            log = { message, error ->
                if (error == null) Log.i("OpenMetronomeAudio", message)
                else Log.e("OpenMetronomeAudio", message, error)
            },
            sampleBanks = data.samples,
            traceFactory = diagnosticHooks.traceFactory, controls = diagnosticHooks.controls,
        )
    }
}
