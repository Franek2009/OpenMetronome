package org.openmetronome.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.ComposeUIViewController
import org.openmetronome.data.AppleStorage
import platform.UIKit.UIViewController

/** One coordinator per SwiftUI window. Resigning active stops the silent preview. */
class AppleInstrument(private val nativeAudio: Boolean, testId: String?) {
    private val storage = AppleStorage(testId)
    private var active by mutableStateOf(false)
    private var reduceMotion by mutableStateOf(false)

    fun controller(): UIViewController = ComposeUIViewController {
        ApplePractice(active, reduceMotion, nativeAudio, storage)
    }

    fun update(active: Boolean, reduceMotion: Boolean) {
        this.active = active
        this.reduceMotion = reduceMotion
    }
}
