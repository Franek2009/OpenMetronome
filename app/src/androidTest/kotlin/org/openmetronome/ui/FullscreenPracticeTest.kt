package org.openmetronome.ui

import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.openmetronome.AudioPermissionRule
import org.openmetronome.UnlockedScreenRule
import org.openmetronome.audio.*
import org.openmetronome.domain.model.*
import org.openmetronome.ui.theme.OpenMetronomeTheme

class FullscreenPracticeTest {
    private val compose = createComposeRule()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(AudioPermissionRule()).around(UnlockedScreenRule()).around(compose)

    @Test fun percentagesAndStopFitSmallPracticeWindowWithoutScrolling() {
        val state = mutableStateOf(MetronomeState(MetronomeConfig(tempo = Tempo(121))))
        compose.setContent { OpenMetronomeTheme {
            Box(Modifier.requiredSize(360.dp, 520.dp)) {
                MetronomeScreen(state.value, {}, {}, {}, {}, {}, {},
                    onConfigChange = { state.value = state.value.copy(config = it) }, onFullscreen = {})
            }
        } }
        compose.onNodeWithText("100%").assertIsDisplayed().performClick()
        compose.onNodeWithText("75%").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Tempo wynikowe 90.75 BPM").assertIsDisplayed()
        compose.onNodeWithText("Start").assertIsDisplayed()
    }

    @Test fun lockingKeepsStopAvailableAndDoesNotRestartTheSession() {
        val config = MetronomeConfig(tempo = Tempo(121), tempoPercent = TempoPercent.THREE_QUARTERS)
        val state = mutableStateOf(MetronomeState(config, AudioEngineState(PlaybackStatus.PLAYING, config,
            pulse = PlaybackPulse(48000, 3, 1, false))))
        var starts = 0; var stops = 0; var exits = 0
        compose.setContent { OpenMetronomeTheme {
            FullscreenPractice(state.value, { starts++ }, { stops++; state.value = state.value.copy(audio = AudioEngineState()) }, { exits++ }, true, false)
        } }
        compose.onNodeWithContentDescription("Tempo pełnego ekranu: 90.75 BPM").assertIsDisplayed()
        compose.onNodeWithText("Puls 2 / 4 · takt 4").assertIsDisplayed()
        compose.onNodeWithText("Zablokuj dotyk").performClick()
        compose.onNodeWithText("Wróć").assertIsNotEnabled()
        compose.onNodeWithText("Stop").assertIsEnabled().performClick()
        compose.onNodeWithText("Start").assertIsNotEnabled()
        compose.onNodeWithText("Odblokuj").performClick()
        compose.onNodeWithText("Wróć").performClick()
        compose.runOnIdle { assertEquals(0, starts); assertEquals(1, stops); assertEquals(1, exits) }
    }

    @Test fun fullscreenUsesCustomPulseUnlessMotionIsReduced() {
        val palette = org.openmetronome.ui.theme.Palette("user-test", "Test",
            listOf(0xff000000.toInt(), 0xff202020.toInt(), 0xff00ff00.toInt(), 0xffff00ff.toInt()))
        val config = MetronomeConfig()
        val state = MetronomeState(config, AudioEngineState(PlaybackStatus.PLAYING, config,
            pulse = PlaybackPulse(48000, 3, 1, false)))
        val reduced = mutableStateOf(false)
        compose.setContent {
            org.openmetronome.ui.theme.PaletteTheme(palette) {
                FullscreenPractice(state, {}, {}, {}, true, reduced.value)
            }
        }
        fun center(description: String): Int {
            val pixels = compose.onNodeWithContentDescription(description).performScrollTo().captureToImage().toPixelMap()
            return pixels[pixels.width / 2, pixels.height / 2].toArgb()
        }
        assertEquals(palette.pulse, center("Puls pełnego ekranu 2: teraz"))
        compose.runOnIdle { reduced.value = true }
        assertEquals(palette.surface, center("Puls pełnego ekranu 2"))
    }

    @Test fun changingPresentationPreservesEngineIdentityAndPulse() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val data = org.openmetronome.data.AppData(context, isolatedTestStorage = true)
        kotlinx.coroutines.runBlocking { data.ready.await() }
        val config = MetronomeConfig()
        val snapshot = MetronomeState(config, AudioEngineState(PlaybackStatus.PLAYING, config,
            diagnostics = AudioDiagnostics(48000, 256, 1024, 96000, 0, 48000, 771),
            pulse = PlaybackPulse(48000, 8, 2, false)))
        var commands = 0
        val port = object : MetronomePort {
            override val state = kotlinx.coroutines.flow.MutableStateFlow(snapshot)
            override fun start() { commands++ }
            override fun stop() { commands++ }
            override fun close() = Unit
            override fun editConfig(transform: (MetronomeConfig) -> MetronomeConfig): Boolean { state.value = state.value.copy(config = transform(state.value.config)); return true }
        }
        val model = MetronomeViewModel(port)
        val visible = mutableStateOf(true)
        try {
            compose.setContent { if (visible.value) OpenMetronomeTheme { OpenMetronomeApp(model, data) } }
            compose.onNodeWithText("Pełny ekran").performScrollTo().performClick()
            compose.onNodeWithText("Puls 3 / 4 · takt 9").assertIsDisplayed()
            compose.onNodeWithText("Wróć").performClick()
            compose.onNodeWithText("Pełny ekran").assertIsDisplayed()
            compose.runOnIdle { assertEquals(snapshot, model.state.value); assertEquals(0, commands) }
        } finally {
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            kotlinx.coroutines.runBlocking { data.closeTestStorage() }
        }
    }
    @Test fun widgetNavigationLeavesFullscreenOnceWithoutEngineCommands() {
        val context = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext
        val data = org.openmetronome.data.AppData(context, isolatedTestStorage = true)
        kotlinx.coroutines.runBlocking { data.ready.await() }
        var commands = 0
        val config = MetronomeConfig()
        val snapshot = MetronomeState(config, AudioEngineState(PlaybackStatus.PLAYING, config))
        val port = object : MetronomePort {
            override val state = kotlinx.coroutines.flow.MutableStateFlow(snapshot)
            override fun start() { commands++ }
            override fun stop() { commands++ }
            override fun close() = Unit
            override fun editConfig(transform: (MetronomeConfig) -> MetronomeConfig): Boolean { state.value = state.value.copy(config = transform(state.value.config)); return true }
        }
        val model = MetronomeViewModel(port)
        val request = mutableIntStateOf(0)
        val statistics = mutableStateOf(false)
        val visible = mutableStateOf(true)
        val handled = mutableListOf<Int>()
        try {
            compose.setContent { if (visible.value) OpenMetronomeTheme {
                OpenMetronomeApp(model, data, widgetStatistics = statistics.value, widgetRequest = request.intValue,
                    onWidgetRequestHandled = { handled.add(it) })
            } }
            compose.onNodeWithText("Pełny ekran").performScrollTo().performClick()
            compose.runOnIdle { statistics.value = true; request.intValue++ }
            compose.onNodeWithText("Podsumowanie").assertExists()
            compose.onNodeWithTag("navigation-Metronom").performClick()
            compose.onNodeWithText("Pełny ekran").performScrollTo().performClick()
            compose.onNodeWithText("Wróć").performClick()
            compose.onNodeWithText("Pełny ekran").assertExists()
            compose.onNodeWithText("Pełny ekran").performScrollTo().performClick()
            compose.runOnIdle { statistics.value = false; request.intValue++ }
            compose.onNodeWithText("Pełny ekran").assertExists()
            compose.runOnIdle { assertEquals(0, commands); assertEquals(snapshot, model.state.value); assertEquals(listOf(1, 2), handled) }
        } finally {
            compose.runOnIdle { visible.value = false }
            compose.waitForIdle()
            kotlinx.coroutines.runBlocking { data.closeTestStorage() }
        }
    }

}
