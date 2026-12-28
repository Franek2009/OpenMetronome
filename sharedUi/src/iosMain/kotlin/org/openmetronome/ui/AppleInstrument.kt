package org.openmetronome.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import org.openmetronome.data.AppleStorage
import org.openmetronome.widget.WidgetShortcut
import org.openmetronome.widget.WidgetModel
import platform.UIKit.UIViewController

/** One coordinator per SwiftUI window. Resigning active stops the silent preview. */
class AppleInstrument(private val nativeAudio: Boolean, testId: String?) {
    private var storage by mutableStateOf(AppleStorage(testId))
    private var active by mutableStateOf(false)
    private var reduceMotion by mutableStateOf(false)

    private val widgets = AppleWidgets()

    fun connectWidgets(sink: AppleWidgetSink, statistics: Boolean) {
        widgets.sink = sink
        widgets.statistics = statistics
    }

    fun requestStatistics(music: Boolean) {
        widgets.command = if (music) "music" else "practice"
    }

    /** Only an explicit widget button can submit playback commands. Never accept them from a URL. */
    fun requestControl(command: String) {
        if (command in WidgetModel.commands) widgets.command = command
    }

    /** A link can arrive before SwiftUI has activated the window or the settings have loaded. */
    fun requestNewActivity() { widgets.activity.value = WidgetShortcut() }

    fun requestActivityTemplate(category: String, instrument: String, minutes: Int) {
        WidgetShortcut.fromIntent(category, instrument, minutes)?.let { widgets.activity.value = it }
    }

    fun controller(): UIViewController = ComposeUIViewController {
        key(storage) {
            ApplePractice(active, reduceMotion, nativeAudio, storage, widgets) { storage = it }
        }
    }

    fun update(active: Boolean, reduceMotion: Boolean) {
        this.active = active
        this.reduceMotion = reduceMotion
    }
}
