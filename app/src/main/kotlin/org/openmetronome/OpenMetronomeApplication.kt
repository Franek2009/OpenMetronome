package org.openmetronome

import android.app.Application
import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.os.Process
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.util.Log
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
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

    open fun vibratePulse() {
        val vibrator = getSystemService(Vibrator::class.java) ?: return
        sendMetronomeVibration(
            legacy = vibrator::vibrate,
            media = { effect, usage -> MetronomeMediaVibration.vibrate(vibrator, effect, usage) },
        )
    }
}

@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU)
internal fun supportsMediaVibration(sdk: Int): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU

@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.TIRAMISU, lambda = 1)
internal fun sendMetronomeVibration(
    legacy: (VibrationEffect) -> Unit,
    media: (VibrationEffect, Int) -> Unit,
) {
    val effect = VibrationEffect.createOneShot(20, VibrationEffect.DEFAULT_AMPLITUDE)
    if (supportsMediaVibration(Build.VERSION.SDK_INT)) {
        media(effect, VibrationAttributes.USAGE_MEDIA)
    } else {
        legacy(effect)
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object MetronomeMediaVibration {
    fun attributes(usage: Int): VibrationAttributes = VibrationAttributes.createForUsage(usage)

    fun vibrate(vibrator: Vibrator, effect: VibrationEffect, usage: Int) {
        vibrator.vibrate(effect, attributes(usage))
    }
}
