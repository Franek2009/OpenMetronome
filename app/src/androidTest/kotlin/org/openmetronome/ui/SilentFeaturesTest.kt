package org.openmetronome.ui

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.test.platform.app.InstrumentationRegistry
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.openmetronome.*
import org.openmetronome.R
import org.openmetronome.audio.PlaybackStatus
import org.openmetronome.data.*
import org.openmetronome.domain.model.*
import org.openmetronome.widget.*

/** Real UI and repositories, but no Start action, hardware audio, or vibration. */
@RunWith(AndroidJUnit4::class)
class SilentFeaturesTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(AudioPermissionRule())
        .around(UnlockedScreenRule()).around(compose)
    private lateinit var model: MetronomeViewModel
    private lateinit var data: AppData

    @Before fun resetTestDataOnly() {
        data = (compose.activity.application as TestApplication).data
        model = ViewModelProvider(compose.activity)[MetronomeViewModel::class.java]
        model.stop()
        compose.waitUntil(10000) { model.state.value.audio.status == PlaybackStatus.STOPPED }
        runBlocking(Dispatchers.IO) {
            data.ready.await()
            data.settings.saveMusicScope(false)
            data.settings.saveGroupingGap(PracticeGroupingGap.DEFAULT)
            data.database.clearAllTables()
            data.samples.load()
        }
        data.error.value = null
        compose.runOnIdle { model.setConfig(MetronomeConfig()) }
    }

    @After fun neverLeavePlaybackRunning() {
        if (::model.isInitialized) {
            model.stop()
            compose.waitUntil(10000) { model.state.value.audio.status == PlaybackStatus.STOPPED }
        }
    }

    @Test fun themePreviewCancellationAndCustomPaletteSurviveRotation() {
        val original = data.appearance.value
        try {
            page("Ustawienia")
            click("Motywy")
            click("Kontrabas")
            compose.onNodeWithText("Anuluj").performClick()
            assertEquals(original, data.appearance.value)
            click("Motywy")
            click("+ Stwórz motyw")
            compose.onNodeWithContentDescription("Błękitny").performClick()
            compose.onNodeWithText("Pomieszaj").performClick()
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("Zapisz i użyj").performClick()
            compose.waitUntil(10000) { data.appearance.value.custom.size == original.custom.size + 1 }
            val stored = data.appearance.value
            assertEquals(stored, org.openmetronome.ui.theme.ThemeCodec.decode(org.openmetronome.ui.theme.ThemeCodec.encode(stored)))
            val item = stored.custom.first()
            val json = org.openmetronome.ui.theme.ThemeCodec.export(item)
            val imported = org.openmetronome.ui.theme.ThemeCodec.import(json)
            assertNotEquals(item.id, imported.id)
            assertEquals(item.colors, imported.colors)
            assertTrue(runCatching { org.openmetronome.ui.theme.ThemeCodec.import(json + "bad") }.isFailure)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        } finally {
            runBlocking(Dispatchers.IO) { data.settings.saveAppearance(original) }
        }
    }

    @Test fun quickHourEndsInThePastAndCanBeSaved() {
        page("Statystyki")
        compose.onNodeWithText("60 min").performScrollTo().performClick()
        compose.onNodeWithText("Aktywność nie może kończyć się w przyszłości.").assertDoesNotExist()
        compose.onNodeWithText("Zapisz").assertIsEnabled().performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Zapisz").fetchSemanticsNodes().isEmpty() }
        assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
    }

    @Test fun trainingEditorsRejectInvalidNumbersAndPreserveConfigAcrossRotation() {
        expandTraining()
        compose.onNodeWithContentDescription("Prawdopodobieństwo wyciszenia")
            .performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(100f) }
        toggle("Wyciszanie całych taktów")
        field("Takty słyszalne", "0")
        compose.runOnIdle { assertEquals(2, model.state.value.config.silence.audibleBars) }
        field("Takty słyszalne", "64")
        compose.onNodeWithContentDescription("Zwiększ: Takty słyszalne").assertIsNotEnabled()
        clickWhenStationary(compose.onNodeWithContentDescription("Zmniejsz: Takty słyszalne"))
        compose.waitUntil(10000) { model.state.value.config.silence.audibleBars == 63 }
        field("Takty ciszy", "1")
        toggle("Progresja wyciszeń")
        field("Wzrost o p.p.", "25")
        field("Co ile sekund", "3")
        toggle("Automatyczne tempo")
        field("Tempo początkowe", "300")
        field("Tempo docelowe", "137")
        field("Krok BPM", "17")
        field("Co ile taktów", "2")
        if (compose.onAllNodesWithText(Subdivision.TRIPLETS.label).fetchSemanticsNodes().isEmpty())
            compose.onNodeWithText("Podział").performScrollTo().performClick()
        compose.onNodeWithText(Subdivision.TRIPLETS.label).performScrollTo().performClick()
        compose.onNode(hasText(Subdivision.TRIPLETS.label) and isSelected()).assertIsSelected()
        compose.onNodeWithText("Akcenty podziałów").performScrollTo().performClick()
        compose.onNodeWithText("Podział 2: zwykły").performScrollTo().performClick()
        compose.onNodeWithText("Podział 2: akcent").performClick()
        val expected = MetronomeConfig(silence = SilenceConfig(100, true, 63, 1),
            progression = SilenceProgression(true, 25, 3), ramp = TempoRamp(true, 300, 137, 17, 2),
            rhythm = RhythmConfig(Subdivision.TRIPLETS, listOf(ClickAccent.NORMAL, ClickAccent.MUTE, ClickAccent.NORMAL)))
        compose.runOnIdle { assertEquals(expected, model.state.value.config) }
        compose.activityRule.scenario.recreate()
        compose.runOnIdle {
            assertEquals(expected, model.state.value.config)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        }
    }

    @Test fun everyMutePercentageIncludingFortyIsSelectableWithoutHardware() {
        expandTraining()
        val slider = compose.onNodeWithContentDescription("Prawdopodobieństwo wyciszenia")
        slider.performScrollTo()
        for (percent in 0..100) {
            slider.performSemanticsAction(SemanticsActions.SetProgress) { it(percent.toFloat()) }
            compose.runOnIdle { assertEquals(percent, model.state.value.config.silence.probability) }
        }
        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(39.999996f) }
        compose.runOnIdle { assertEquals(40, model.state.value.config.silence.probability) }
        compose.onNodeWithContentDescription("Zmniejsz wyciszenia o 1 punkt procentowy").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(39, model.state.value.config.silence.probability) }
        compose.onNodeWithContentDescription("Zwiększ wyciszenia o 1 punkt procentowy").performClick()
        compose.runOnIdle { assertEquals(40, model.state.value.config.silence.probability) }
        assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
    }

    @Test fun lampPatternAndNumericTempoSurviveRecreationWithoutPlayback() {
        compose.onNodeWithContentDescription("Puls 2: zwykły").performScrollTo().assertIsDisplayed().performClick()
        awaitDescription("Puls 2: akcent")
        compose.onNodeWithContentDescription("Puls 2: akcent").performClick()
        awaitDescription("Puls 2: cisza")
        compose.onNodeWithContentDescription("120 BPM").performClick()
        compose.onNodeWithText("Bazowe BPM (20–300)").performTextReplacement("301")
        compose.onNodeWithText("Zastosuj").assertIsNotEnabled()
        compose.onNodeWithText("Anuluj").performClick()
        compose.runOnIdle { assertEquals(120, model.state.value.config.tempo.bpm) }
        compose.onNodeWithContentDescription("120 BPM").performClick()
        compose.onNodeWithText("Bazowe BPM (20–300)").performTextReplacement("87")
        compose.onNodeWithText("Zastosuj").performClick()
        awaitDescription("87 BPM")
        // A physical click must wait for the system keyboard, which is not driven by
        // Compose's test clock. Otherwise its closing animation can intercept the tap.
        compose.waitUntil(10000) {
            ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                ?.isVisible(WindowInsetsCompat.Type.ime()) != true
        }
        compose.onNodeWithContentDescription("Zwiększ tempo o 5 BPM").performScrollTo().assertIsDisplayed().performClick()
        awaitDescription("92 BPM")
        compose.runOnIdle { assertEquals(92, model.state.value.config.tempo.bpm) }
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Puls 2: cisza").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("92 BPM").performScrollTo().assertIsDisplayed()
        assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
    }

    @Test fun widgetRequestIsNotReplayedAfterRecreationOrNavigation() {
        val scenarioIntent = Intent(compose.activity.intent)
        openFromWidget(scenarioIntent, statistics = true)
        compose.onNodeWithText("Podsumowanie").assertExists()
        page("Metronom")
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Pełny ekran").assertExists()
        compose.onNodeWithText("Pełny ekran").performScrollTo().performClick()
        compose.onNodeWithText("Wróć").performClick()
        compose.onNodeWithText("Pełny ekran").assertExists()
        openFromWidget(scenarioIntent, statistics = true)
        compose.onNodeWithText("Podsumowanie").assertExists()
        page("Ustawienia")
        compose.onNodeWithText("Informacje").performScrollTo().performClick()
        compose.onNodeWithText("Informacje i diagnostyka").assertExists()
        openFromWidget(scenarioIntent, statistics = true)
        compose.onNodeWithText("Informacje i diagnostyka").assertDoesNotExist()
        compose.onNodeWithText("Podsumowanie").assertExists()
    }

    @Test fun presetEditingSurvivesRecreationAndClosesWhenPresetIsDeleted() {
        page("Presety")
        field("Nazwa presetu", "Test obrotu")
        click("Zapisz jako nowy")
        awaitPresets { it.size == 1 }
        click("Edytuj")
        field("Nazwa presetu", "Nowa nazwa")
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Edytujesz: Test obrotu").assertExists()
        compose.onNodeWithText("Zmień nazwę").assertExists()
        val preset = runBlocking { data.dao.presets().first().single() }
        runBlocking(Dispatchers.IO) { data.dao.deletePreset(preset.id) }
        awaitPresets { it.isEmpty() }
        compose.onNodeWithText("Zmień nazwę").assertDoesNotExist()
        assertTrue(runBlocking { data.dao.presets().first().isEmpty() })
    }

    @Test fun backupReservationRejectsBothPresetActionsWithoutLeavingTheList() {
        val preset = MetronomeConfig(tempo = Tempo(93))
        data.savePreset("Zablokowany", preset)
        awaitPresets { it.size == 1 }
        page("Presety")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Zablokowany").fetchSemanticsNodes().size == 1 }
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        data.operation { release.await() }
        try {
            data.exportBackup { java.io.ByteArrayOutputStream() }
            assertTrue(data.backupLiveReserved)
            for (label in listOf("Wczytaj", "Zablokowany")) {
                compose.onNodeWithText(label).performScrollTo().performClick()
                compose.onNodeWithText("Nie można teraz wczytać presetu", substring = true).assertExists()
                compose.onNodeWithText("Wczytano", substring = true).assertDoesNotExist()
                compose.onNodeWithText("Wczytaj").assertExists()
                assertEquals(MetronomeConfig(), model.state.value.config)
                data.error.value = null
            }
        } finally {
            release.complete(Unit)
            compose.waitUntil(10000) { !data.backupWorking.value }
        }
        click("Wczytaj")
        compose.runOnIdle { assertEquals(preset, model.state.value.config) }
    }

    @Test fun presetsSupportCreateLoadRenameReplaceAndConfirmedDeletion() {
        val config = MetronomeConfig(tempo = Tempo(87), silence = SilenceConfig(50, true, 3, 2),
            rhythm = RhythmConfig(Subdivision.TRIPLETS), sound = SoundConfig(37, ClickSound.WOOD))
        compose.runOnIdle { model.setConfig(config) }
        page("Presety")
        field("Nazwa presetu", "Trening testowy")
        click("Zapisz jako nowy")
        awaitPresets { it.size == 1 }
        compose.runOnIdle { model.setConfig(MetronomeConfig()) }
        click("Wczytaj")
        compose.runOnIdle { assertEquals(config, model.state.value.config) }
        compose.onNodeWithTag("instrument-panel").assertExists()
        page("Presety")
        // Reopening the screen subscribes to Room again, initially with an empty list.
        compose.waitUntil(10000) { compose.onAllNodesWithText("Trening testowy").fetchSemanticsNodes().size == 1 }
        click("Edytuj")
        field("Nazwa presetu", "Nowa nazwa")
        click("Zmień nazwę")
        awaitPresets { it.singleOrNull()?.name == "Nowa nazwa" }
        click("Edytuj")
        val replacement = config.copy(tempo = Tempo(211))
        compose.runOnIdle { model.setConfig(replacement) }
        click("Zastąp bieżącymi ustawieniami")
        awaitPresets { it.singleOrNull()?.config == ConfigCodec.encode(replacement) }
        click("Usuń")
        compose.onNodeWithText("Anuluj").performClick()
        awaitPresets { it.size == 1 }
        click("Usuń")
        compose.onNode(hasText("Usuń") and hasAnyAncestor(isDialog())).performClick()
        awaitPresets { it.isEmpty() }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Nie zapisano jeszcze presetów.").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Nie zapisano jeszcze presetów.").assertIsDisplayed()
        compose.runOnIdle { assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status) }
    }

    @Test fun soundControlsSurviveRotationWithoutStartingHardware() {
        page("Ustawienia")
        val slider = compose.onNodeWithContentDescription(compose.activity.getString(R.string.app_volume_slider))
        for (percent in listOf(0, 37, 100)) {
            slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(percent.toFloat()) }
            compose.runOnIdle { assertEquals(percent, model.state.value.config.sound.volumePercent) }
        }
        for (sound in ClickSound.visible) {
            compose.onNodeWithContentDescription("Wybierz brzmienie").performScrollTo().performClick()
            val label = compose.activity.getString(sound.labelResource())
            compose.onNode(hasScrollAction() and hasAnyAncestor(isDialog())).performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performClick()
            compose.runOnIdle { assertEquals(sound, model.state.value.config.sound.clickSound) }
        }
        slider.performScrollTo().performSemanticsAction(SemanticsActions.SetProgress) { it(37f) }
        captureUi("sound-controls")
        compose.activityRule.scenario.recreate()
        val lastSound = ClickSound.visible.last()
        val lastLabel = compose.activity.getString(lastSound.labelResource())
        compose.onNodeWithText("Brzmienie: $lastLabel").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(SoundConfig(37, lastSound), model.state.value.config.sound)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        }
    }

    @Test fun controlsRemainVisibleAcrossScrollingTabsAndLandscape() {
        val start = compose.onNodeWithText(compose.activity.getString(R.string.start))
        start.assertIsDisplayed()
        captureUi("initial")
        val bounds = start.fetchSemanticsNode().boundsInRoot
        compose.onNodeWithTag("training-toggle").performScrollTo()
        start.assertIsDisplayed()
        assertEquals(bounds, start.fetchSemanticsNode().boundsInRoot)
        for (tab in listOf("Presety", "Statystyki", "Ustawienia", "Metronom")) {
            page(tab)
            start.assertIsDisplayed()
        }
        val orientation = compose.activity.requestedOrientation
        val originalConfigurationOrientation = compose.activity.resources.configuration.orientation
        try {
            compose.activityRule.scenario.onActivity {
                it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            compose.waitUntil(10000) {
                compose.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            start.assertIsDisplayed()
            compose.activityRule.scenario.recreate()
            start.assertIsDisplayed()
            captureUi("landscape")
            // Restore the original layout explicitly before checking it. Restoring
            // UNSPECIFIED alone follows the sensor and need not return to portrait.
            compose.activityRule.scenario.onActivity {
                it.requestedOrientation = if (originalConfigurationOrientation ==
                    android.content.res.Configuration.ORIENTATION_LANDSCAPE
                ) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            compose.waitUntil(10000) {
                val current = compose.activity
                current.resources.configuration.orientation == originalConfigurationOrientation &&
                    current.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            }
            start.assertIsDisplayed()
            compose.runOnIdle { assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status) }
        } finally {
            // Restore the user's policy without asserting a sensor-selected layout
            // or asking Espresso to idle on a window that may be disappearing.
            compose.activityRule.scenario.onActivity { it.requestedOrientation = orientation }
        }
    }

    @Test fun archivedSoundRemainsUsableButIsNotInTheCuratedPicker() {
        page("Ustawienia")
        compose.runOnIdle { model.setConfig(model.state.value.config.copy(sound = SoundConfig(37, ClickSound.CLASSIC))) }
        compose.onNodeWithText("Brzmienie: Archiwalne: Klasyczny").performScrollTo().assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithContentDescription("Wybierz brzmienie").performScrollTo().performClick()
        compose.onNodeWithText("Klasyczny").assertDoesNotExist()
        captureUi("sound-picker")
        compose.onNodeWithText(compose.activity.getString(R.string.sound_close)).performClick()
        compose.runOnIdle {
            assertEquals(ClickSound.CLASSIC, model.state.value.config.sound.clickSound)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        }
    }

    @Test fun diagnosticsOpensAndClosesWithoutStartingPlayback() {
        page("Ustawienia")
        compose.onNodeWithText("Informacje").performScrollTo().assertIsDisplayed().performClick()
        compose.onNodeWithText("Informacje i diagnostyka").assertIsDisplayed()
        compose.onNodeWithText("Stan audio: STOPPED", substring = true).assertExists()
        compose.onNodeWithText("Kopiuj raport").assertIsDisplayed()
        compose.onNodeWithText("Zamknij").performClick()
        compose.onNodeWithText("Kopiuj raport").assertDoesNotExist()
        compose.runOnIdle { assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status) }
    }

    @Test fun importedSampleCanBeSelectedRenamedAndDeletedWithoutHardware() {
        page("Ustawienia")
        val file = java.io.File(compose.activity.cacheDir, "picker-${java.util.UUID.randomUUID()}.wav")
        val pcm = org.openmetronome.domain.audio.SamplePcm.prepare(
            org.openmetronome.domain.audio.SamplePcm.Audio(48000, DoubleArray(4800) { kotlin.math.sin(2 * Math.PI * 1000 * it / 48000) })).pcm
        file.writeBytes(org.openmetronome.domain.audio.SamplePcm.encodeCanonical(pcm))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE); addDataType("*/*")
        }
        val monitor = android.app.Instrumentation.ActivityMonitor(filter,
            android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK, android.content.Intent().setData(android.net.Uri.fromFile(file))), true)
        instrumentation.addMonitor(monitor)
        try {
            compose.onNodeWithText("Importuj sample").performScrollTo().performClick()
            compose.waitUntil(10000) { model.state.value.config.sound.customSampleId != null && !data.sampleWorking.value }
            assertEquals(1, monitor.hits)
        } finally { instrumentation.removeMonitor(monitor); file.delete() }
        val id = model.state.value.config.sound.customSampleId!!
        val name = data.samples.items.value.single().name
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Brzmienie: $name").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Zmień nazwę sampla $name").performScrollTo().performClick()
        compose.onNode(hasSetTextAction() and hasAnyAncestor(isDialog())).performTextReplacement("Moje kliknięcie")
        compose.onNodeWithText("Zapisz").performClick()
        compose.waitUntil(10000) { data.samples.items.value.any { it.name == "Moje kliknięcie" } && !data.sampleWorking.value }
        compose.onNodeWithContentDescription("Usuń sample Moje kliknięcie").performScrollTo().performClick()
        compose.onNodeWithText("Anuluj").performClick()
        compose.runOnIdle { assertEquals(id, model.state.value.config.sound.customSampleId) }
        captureUi("sample-library")
        compose.onNodeWithContentDescription("Usuń sample Moje kliknięcie").performScrollTo().performClick()
        compose.onNode(hasText("Usuń") and hasAnyAncestor(isDialog())).performClick()
        compose.waitUntil(10000) { model.state.value.config.sound.customSampleId == null && data.samples.items.value.isEmpty() && !data.sampleWorking.value }
        compose.runOnIdle {
            assertEquals(ClickSound.IMPULSE_FULL, model.state.value.config.sound.clickSound)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        }
    }

    @Test fun cancelledDocumentPickerDoesNotChangeSettingsOrLibrary() {
        page("Ustawienia")
        val before = model.state.value.config
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE); addDataType("*/*")
        }
        val monitor = android.app.Instrumentation.ActivityMonitor(filter,
            android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_CANCELED, null), true)
        instrumentation.addMonitor(monitor)
        try {
            compose.onNodeWithText("Importuj sample").performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(1, monitor.hits)
            compose.runOnIdle {
                assertEquals(before, model.state.value.config)
                assertTrue(data.samples.items.value.isEmpty())
                assertFalse(data.sampleWorking.value)
                assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
            }
        } finally { instrumentation.removeMonitor(monitor) }
    }

    @Test fun tapButtonDoesNotAutoplayAndFirstTapAfterNavigationKeepsTempo() {
        compose.onNodeWithText("Tap tempo").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(120, model.state.value.config.tempo.bpm)
            model.setTempo(87)
        }
        page("Presety")
        page("Metronom")
        compose.onNodeWithText("Tap tempo").assertIsDisplayed().performClick()
        compose.runOnIdle {
            assertEquals(87, model.state.value.config.tempo.bpm)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        }
    }

    @Test fun syntheticStatisticsAndNavigationSurviveRotationWithoutPlayback() {
        val config = ConfigCodec.encode(MetronomeConfig())
        runBlocking(Dispatchers.IO) {
            data.dao.checkpoint(PracticeSession("fixture", 0, 125000, 125000, true, false, "UTC", config),
                listOf(PracticeDay("fixture", "1970-01-01", 125000)))
        }
        page("Statystyki")
        compose.waitUntil(10000) { compose.onAllNodesWithText("Sesje").fetchSemanticsNodes().isNotEmpty() }
        compose.onAllNodesWithText("2 min 5 s")[0].performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Od 1969-12-29").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("7 dni").performScrollTo().assertIsDisplayed()
        compose.activityRule.scenario.recreate()
        compose.onNodeWithText("Sesje").performScrollTo().assertIsDisplayed()
        page("Metronom")
        compose.runOnIdle { assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status) }
        assertEquals(PracticeTotal(1, 125000), runBlocking { data.dao.total().first() })
    }

    @Test fun dataErrorsAreVisibleAndDismissibleWithoutChangingStoredData() {
        runBlocking(Dispatchers.IO) { data.dao.savePreset(Preset("broken", "Uszkodzony", "version=999", 1, 1)) }
        page("Presety")
        awaitPresets { it.size == 1 }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Wczytaj").fetchSemanticsNodes().isNotEmpty() }
        click("Wczytaj")
        val message = "Nie można odczytać tego presetu. Nie został zmieniony."
        compose.onNodeWithText(message).assertIsDisplayed()
        compose.onNodeWithText("Zamknij komunikat").performClick()
        compose.onNodeWithText(message).assertDoesNotExist()
        compose.runOnIdle {
            assertEquals(MetronomeConfig(), model.state.value.config)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        }
        assertEquals("version=999", runBlocking { data.dao.presets().first().single().config })
    }

    @Test fun csvExportReportsSuccessAndFailureWithoutChangingSessions() {
        val config = ConfigCodec.encode(MetronomeConfig())
        runBlocking(Dispatchers.IO) {
            data.dao.saveSession(PracticeSession("csv-fixture", 0, 1000, 1000, false, false, "UTC", config))
        }
        val output = java.io.ByteArrayOutputStream()
        data.exportCsv { output }
        runBlocking { kotlinx.coroutines.withTimeout(10000) { data.exporting.first { !it } } }
        assertTrue(output.toString("UTF-8").contains("\"csv-fixture\""))
        assertEquals("Zapisano CSV. Liczba sesji: 1.", data.exportNotice.value)
        data.exportCsv { throw java.io.IOException("isolated fixture") }
        runBlocking { kotlinx.coroutines.withTimeout(10000) { data.exporting.first { !it } } }
        assertTrue(data.exportNotice.value!!.startsWith("Nie udało się zapisać CSV."))
        assertEquals(PracticeTotal(1, 1000), runBlocking { data.dao.total().first() })
        assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        page("Statystyki")
        compose.onNodeWithText("Eksportuj CSV").performScrollTo().assertIsEnabled()
    }

    @Test fun adaptivePanelsUseAvailableWindowAndExposeTrainingOnTablet() {
        val tags = listOf("layout-phone", "layout-phone-wide", "layout-tablet-portrait", "layout-tablet-landscape")
        val tag = tags.single { compose.onAllNodesWithTag(it).fetchSemanticsNodes().isNotEmpty() }
        val viewport = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot
        val density = compose.activity.resources.displayMetrics.density
        val layout = InstrumentLayout.choose(viewport.width / density, compose.activity.resources.configuration.screenHeightDp.toFloat())
        assertEquals("layout-${layout.name.lowercase().replace('_', '-')}", tag)
        val instrument = compose.onNodeWithTag("instrument-panel").fetchSemanticsNode().boundsInRoot
        if (layout == InstrumentLayout.TABLET_PORTRAIT) assertTrue(instrument.width > viewport.width * .8f)
        if (layout == InstrumentLayout.TABLET_LANDSCAPE) assertTrue(instrument.width < viewport.width * .7f)
        if (layout.tablet) {
            compose.onNodeWithContentDescription("Prawdopodobieństwo wyciszenia").assertExists()
            compose.onNodeWithTag("training-panel").assertExists()
        }
        compose.onNodeWithText("Start").assertIsDisplayed()
        assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
    }

    @Test fun tempoEditorKeepsDraftThroughKeyboardAndRotation() {
        compose.onNodeWithContentDescription("120 BPM").performScrollTo().performClick()
        compose.onNodeWithText("Bazowe BPM (20–300)").performClick().performTextReplacement("137")
        val originalOrientation = compose.activity.requestedOrientation
        try {
            compose.activityRule.scenario.onActivity {
                it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            }
            compose.waitUntil(10000) {
                compose.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
            }
            compose.onNodeWithText("Bazowe BPM (20–300)").assertTextContains("137")
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("Bazowe BPM (20–300)").assertTextContains("137")
            compose.runOnIdle { assertEquals(120, model.state.value.config.tempo.bpm) }
            compose.onNodeWithText("Zastosuj").performClick()
            awaitDescription("137 BPM")
        } finally {
            compose.activityRule.scenario.onActivity { it.requestedOrientation = originalOrientation }
        }
        assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
    }

    @Test fun readmeCapturesCurrentFullscreenAndStatisticsWithoutPlayback() {
        compose.onNodeWithText("Pełny ekran").performScrollTo().performClick()
        compose.onNodeWithContentDescription("Tempo pełnego ekranu: 120 BPM").assertIsDisplayed()
        captureUi("fullscreen")
        compose.onNodeWithText("Wróć").performClick()
        page("Statystyki")
        compose.onNodeWithText("Podsumowanie").assertIsDisplayed()
        captureUi("statistics")
        assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
    }

    @Test fun musicActivityCanBeAddedAndScopeSurvivesRecreation() {
        if (InstrumentationRegistry.getArguments().getString("layoutLandscape") == "true") {
            compose.activityRule.scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE }
            compose.waitUntil(10000) { compose.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE }
        }
        val start = System.currentTimeMillis() - 3_600_000
        val date = java.time.Instant.ofEpochMilli(start).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString()
        runBlocking(Dispatchers.IO) {
            data.dao.checkpoint(PracticeSession("ui-fixture", start, start + 600_000, 600_000, true, false,
                java.time.ZoneId.systemDefault().id, ConfigCodec.encode(MetronomeConfig())),
                listOf(PracticeDay("ui-fixture", date, 600_000)))
        }
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Dzisiaj").fetchSemanticsNodes().isNotEmpty() }
        captureUi("music-summary")
        compose.onNodeWithText("Analiza").performClick()
        compose.onNodeWithText("Analiza całej aktywności").assertExists()
        captureUi("music-analysis")
        compose.onNodeWithText("Historia").performClick()
        compose.onNodeWithText("+ Dodaj aktywność").performScrollTo().performClick()
        captureUi("music-form")
        compose.onNodeWithText("Lekcja").performClick()
        compose.onNodeWithText("Minuty").performTextReplacement("10")
        compose.onNodeWithText("Instrument (opcjonalnie)").performTextReplacement("Kontrabas")
        compose.onNodeWithText("Zapisz").performClick()
        compose.activityRule.scenario.recreate()
        compose.waitUntil(10000) { runBlocking { data.musicActivities.first().any { it.details.instrument == "Kontrabas" } } }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Dodaj aktywność").fetchSemanticsNodes().isEmpty() }
        assertEquals(1, runBlocking { data.musicActivities.first().count { it.details.instrument == "Kontrabas" } })
        compose.onNodeWithText("Cała aktywność").assertIsSelected()
        compose.onNodeWithText("Kontrabas").performScrollTo().assertExists()
        captureUi("music-history")
        compose.onNodeWithText("Dane").performScrollTo()
        compose.onNodeWithText("Edytuj").performScrollTo()
        repeat(8) {
            if (runCatching { compose.onNodeWithText("Edytuj").assertIsDisplayed() }.isFailure) {
                compose.onNodeWithTag("statistics-content").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -80f) }
            }
        }
        compose.onNodeWithText("Edytuj").assertIsDisplayed().performClick()
        compose.onNodeWithText("Edytuj aktywność").assertExists()
        compose.onNodeWithText("Notatka (opcjonalnie)").performScrollTo().performTextReplacement("Próba")
        compose.activityRule.scenario.recreate()
        val noteField = hasText("Notatka (opcjonalnie)") and hasSetTextAction()
        compose.waitUntil(10000) { compose.onAllNodes(noteField).fetchSemanticsNodes().size == 1 }
        compose.onNode(noteField).performScrollTo().assertIsDisplayed().assertTextContains("Próba")
        compose.onNodeWithText("Zapisz").performClick()
        compose.waitUntil(10000) { runBlocking { data.musicActivities.first().any { it.details.note == "Próba" } } }
        compose.waitUntil(10000) { compose.onAllNodesWithText("1 odtw.", substring = true).fetchSemanticsNodes().isNotEmpty() }
        val group = hasText("1 odtw.", substring = true)
        showInStatistics(group)
        compose.onNode(group).performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Resetuj").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Dane").performScrollTo()
        compose.onNodeWithText("Resetuj").performScrollTo().assertIsDisplayed()
        captureUi("music-group")
        page("Ustawienia")
        compose.onNodeWithText("Grupowanie sesji").performScrollTo()
        captureUi("music-settings")
    }

    @Test fun fitImportKeepsThePreviewSnapshotThroughRecreationAndSavesOnce() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val fitModel = ViewModelProvider(compose.activity)[FitImportViewModel::class.java]
        val bytes = assets.open("continuous.fit").use { it.readBytes() }
        val summaryOnly = assets.open("summary-only.fit").use { it.readBytes() }
        var mutableFile = bytes
        val opens = java.util.concurrent.atomic.AtomicInteger()
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.onNodeWithText("Historia").performClick()
        compose.onNodeWithText("Importuj FIT").performScrollTo().assertIsDisplayed()
        compose.runOnIdle {
            fitModel.load(data, listOf(
                FitInput("continuity.fit") { opens.incrementAndGet(); mutableFile.inputStream() },
                FitInput("summary.fit") { summaryOnly.inputStream() },
                FitInput("broken.fit") { byteArrayOf(0).inputStream() },
            ))
        }
        compose.waitUntil(10000) { fitModel.screen.value is FitImportScreen.Preview }
        val preview = fitModel.screen.value as FitImportScreen.Preview
        assertEquals(2, preview.rows.size)
        assertEquals(1, preview.issues.size)
        assertTrue(preview.rows[1].match.summaryOnly)
        assertFalse(preview.rows[1].selected)
        compose.onNodeWithText("Podgląd importu FIT").assertIsDisplayed()
        captureUi("fit-preview")
        compose.runOnIdle {
            fitModel.update(preview.revision, 0) { it.copy(selected = true, confirmPossible = true) }
            fitModel.applyDescription(preview.revision, MusicActivityKind.LESSON, "Skrzypce")
            fitModel.update(preview.revision, 1) { it.copy(selected = true, confirmPossible = true, confirmSummary = true) }
        }
        val interval = (preview.rows[0].session as org.openmetronome.domain.fit.FitSession.Complete).intervals.first()
        val duration = interval.endAt - interval.startAt
        val playbackDay = java.time.Instant.ofEpochMilli(interval.startAt).atZone(java.time.ZoneOffset.UTC).toLocalDate()
        runBlocking(Dispatchers.IO) {
            data.dao.checkpoint(PracticeSession("fit-overlap", interval.startAt, interval.endAt, duration, true, false,
                "UTC", ConfigCodec.encode(MetronomeConfig())), listOf(PracticeDay("fit-overlap", playbackDay.toString(), duration)))
        }
        mutableFile = summaryOnly
        compose.activityRule.scenario.recreate()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Zapisz (2)").fetchSemanticsNodes().size == 1 }
        compose.onNodeWithText("Zapisz (2)").assertIsEnabled().performClick()
        compose.runOnIdle { fitModel.commit(data, preview.revision) }
        compose.waitUntil(10000) { fitModel.screen.value is FitImportScreen.Saved }
        captureUi("fit-saved")
        val imported = runBlocking { data.musicActivities.first() }
        assertEquals(2, imported.size)
        assertEquals(1, opens.get())
        assertEquals("Skrzypce", imported.single { it.details.intervals.isNotEmpty() }.details.instrument)
        assertNull(imported.single { it.details.intervals.isEmpty() }.details.instrument)
        val stats = runBlocking {
            kotlinx.coroutines.withTimeout(10_000) {
                data.observeMusicStatistics(kotlinx.coroutines.flow.flowOf(java.time.Instant.now()))
                    .first { it is MusicStatisticsState.Ready } as MusicStatisticsState.Ready
            }
        }
        val active = imported.single { it.details.intervals.isNotEmpty() }.details.intervals
        assertEquals(active.sumOf { it.endAt - it.startAt }, stats.summary.totalMs)
        compose.onNodeWithText("Gotowe").performClick()
        compose.runOnIdle { fitModel.load(data, List(21) { FitInput("too many") { null } }) }
        compose.onNodeWithText("Wybierz maksymalnie 20 plików FIT.").assertIsDisplayed()
        captureUi("fit-error")
    }

    @Test fun fitMultipleSafResultsReadRealProviderAndCancelPreview() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val authority = context.packageName + ".backup-documents"
        fun uri(name: String) = android.provider.DocumentsContract.buildDocumentUri(authority, name)
        val assets = instrumentation.context.assets
        for ((name, fixture) in listOf("one.fit" to "continuous.fit", "two.fit" to "summary-only.fit")) {
            context.contentResolver.openOutputStream(uri(name), "wt")!!.use { output ->
                assets.open(fixture).use { it.copyTo(output) }
            }
        }
        val filter = android.content.IntentFilter(android.content.Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(android.content.Intent.CATEGORY_OPENABLE)
            addDataType("*/*")
        }
        val result = android.content.Intent().apply {
            clipData = android.content.ClipData.newUri(context.contentResolver, "FIT", uri("one.fit")).also {
                it.addItem(android.content.ClipData.Item(uri("two.fit")))
            }
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val monitor = android.app.Instrumentation.ActivityMonitor(filter,
            android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK, result), true)
        instrumentation.addMonitor(monitor)
        try {
            page("Statystyki")
            compose.onNodeWithText("Cała aktywność").performClick()
            compose.onNodeWithText("Historia").performClick()
            compose.onNodeWithText("Importuj FIT").performScrollTo().performClick()
            compose.waitUntil(10000) { monitor.hits == 1 }
            compose.waitUntil(10000) { compose.onAllNodesWithText("Podgląd importu FIT").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("one.fit", substring = true).assertExists()
            compose.onNodeWithText("Anuluj").performClick()
            assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    @Test fun fitLoadingSurvivesRecreationAndCancellingPreviewDoesNotSave() {
        val bytes = InstrumentationRegistry.getInstrumentation().context.assets.open("continuous.fit").use { it.readBytes() }
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val fitModel = ViewModelProvider(compose.activity)[FitImportViewModel::class.java]
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.onNodeWithText("Historia").performClick()
        showInStatistics(hasText("Importuj FIT"))
        compose.runOnIdle {
            fitModel.load(data, listOf(FitInput("test.fit") {
                entered.countDown()
                check(release.await(10, java.util.concurrent.TimeUnit.SECONDS))
                bytes.inputStream()
            }))
        }
        try {
            assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
            compose.onNodeWithText("Przygotowywanie podglądu…").assertIsDisplayed()
            compose.activityRule.scenario.recreate()
            assertSame(fitModel, ViewModelProvider(compose.activity)[FitImportViewModel::class.java])
            assertEquals(FitImportScreen.Loading, fitModel.screen.value)
            compose.onNodeWithText("Przygotowywanie podglądu…").assertExists()
        } finally { release.countDown() }
        compose.waitUntil(10000) { fitModel.screen.value is FitImportScreen.Preview }
        compose.onNodeWithText("Anuluj").performClick()
        assertEquals(FitImportScreen.Closed, fitModel.screen.value)
        assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
    }

    @Test fun fitProviderFailureAndBlockedReadAreHandledWithoutSaving() {
        val fitModel = ViewModelProvider(compose.activity)[FitImportViewModel::class.java]
        val opened = java.util.concurrent.CountDownLatch(1)
        val closed = java.util.concurrent.CountDownLatch(1)
        val cancellationEntered = java.util.concurrent.CountDownLatch(1)
        val allowCancellationReturn = java.util.concurrent.CountDownLatch(1)
        val signal = android.os.CancellationSignal().apply {
            setOnCancelListener {
                cancellationEntered.countDown()
                check(allowCancellationReturn.await(15, java.util.concurrent.TimeUnit.SECONDS))
            }
        }
        val blocking = object : java.io.InputStream() {
            override fun read(): Int {
                opened.countDown()
                closed.await(10, java.util.concurrent.TimeUnit.SECONDS)
                throw java.io.IOException("closed")
            }
            override fun close() { closed.countDown() }
        }
        compose.runOnIdle {
            fitModel.load(data, listOf(FitInput("blocked.fit", cancel = signal::cancel) { blocking }))
        }
        try {
            assertTrue(opened.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val main = android.os.Handler(android.os.Looper.getMainLooper())
            main.post { fitModel.close() }
            assertTrue("Cancellation callback reached", cancellationEntered.await(5, java.util.concurrent.TimeUnit.SECONDS))
            val uiHeartbeat = java.util.concurrent.CountDownLatch(1)
            main.post { uiHeartbeat.countDown() }
            assertTrue("The main thread must respond while the cancellation callback is stalled",
                uiHeartbeat.await(3, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("An open stream must close independently of the stalled callback",
                closed.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(FitImportScreen.Closed, fitModel.screen.value)
        } finally {
            allowCancellationReturn.countDown()
        }
        compose.runOnIdle { fitModel.load(data, listOf(FitInput("failed.fit") { throw java.io.IOException("provider") })) }
        compose.waitUntil(10000) { fitModel.screen.value is FitImportScreen.Preview }
        assertEquals("Nie udało się odczytać pliku.", (fitModel.screen.value as FitImportScreen.Preview).issues.single().message)
        compose.runOnIdle { fitModel.close() }
        assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
    }

    @Test fun fitSafProviderFailuresAndLateOpenKeepImportsIsolated() {
        val fitModel = ViewModelProvider(compose.activity)[FitImportViewModel::class.java]
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val systemPicker = InstrumentationRegistry.getArguments().getString("fitSystemPicker") == "true"
        val automation = if (systemPicker) instrumentation.uiAutomation else null
        val providerTitle = "OpenMetronome test backup (${compose.activity.packageName})"
        val probe = FitSafDocumentsProbe()

        fun clickInPicker(label: String, predicate: (android.view.accessibility.AccessibilityNodeInfo) -> Boolean) {
            val picker = checkNotNull(automation)
            fun find(node: android.view.accessibility.AccessibilityNodeInfo): android.view.accessibility.AccessibilityNodeInfo? {
                if (node.isVisibleToUser && predicate(node)) {
                    generateSequence(node) { it.parent }.firstOrNull { it.isClickable }?.let { return it }
                }
                return (0 until node.childCount).firstNotNullOfOrNull { node.getChild(it)?.let(::find) }
            }
            var found: android.view.accessibility.AccessibilityNodeInfo? = null
            try {
                compose.waitUntil(10000) {
                    val root = picker.rootInActiveWindow
                    found = root?.takeIf { it.packageName?.endsWith(".documentsui") == true }?.let(::find)
                    found != null
                }
            } catch (error: ComposeTimeoutException) {
                throw AssertionError("Could not find $label in DocumentsUI", error)
            }
            assertTrue("Cannot click $label in DocumentsUI",
                checkNotNull(found).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
            picker.waitForIdle(250, 5000)
        }

        fun chooseDocument(name: String) {
            showInStatistics(hasText("Importuj FIT"))
            if (systemPicker) {
                compose.onNodeWithText("Importuj FIT").performClick()
                clickInPicker("Show roots") { it.contentDescription?.toString() == "Show roots" }
                clickInPicker(providerTitle) { it.viewIdResourceName?.endsWith(":id/title") == true && it.text?.toString() == providerTitle }
                clickInPicker(name) { it.text?.toString() == name }
            } else {
                // Inject only the picker result. The application opens this URI through ContentResolver.
                val uri = android.provider.DocumentsContract.buildDocumentUri("${compose.activity.packageName}.backup-documents", name)
                val filter = android.content.IntentFilter(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    addDataType("*/*")
                }
                val monitor = android.app.Instrumentation.ActivityMonitor(filter,
                    android.app.Instrumentation.ActivityResult(android.app.Activity.RESULT_OK,
                        Intent().setData(uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)), true)
                instrumentation.addMonitor(monitor)
                try {
                    compose.onNodeWithText("Importuj FIT").performClick()
                    compose.waitUntil(10000) { monitor.hits == 1 }
                } finally {
                    instrumentation.removeMonitor(monitor)
                }
            }
        }

        fun awaitRead(latch: java.util.concurrent.CountDownLatch) {
            assertTrue(latch.await(5, java.util.concurrent.TimeUnit.SECONDS))
            compose.waitUntil(5000) {
                Thread.getAllStackTraces().values.any { frames ->
                    frames.any { it.className.endsWith(".FitBinaryReader") } &&
                        frames.any { it.className == "java.io.FileInputStream" && it.methodName == "read" }
                }
            }
        }

        BackupDocumentsProvider.fitProbe = probe
        try {
            page("Statystyki")
            compose.onNodeWithText("Cała aktywność").performClick()
            compose.onNodeWithText("Historia").performClick()

            chooseDocument(probe.documents[0])
            val openError = "01-failure.fit: Nie udało się odczytać pliku."
            compose.waitUntil(10000) {
                compose.onAllNodesWithText(openError).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
            }
            compose.onNodeWithText(openError).assertIsDisplayed()
            compose.onNodeWithText("Zapisz (0)").assertIsNotEnabled()
            compose.onNodeWithText("Anuluj").performClick()

            chooseDocument(probe.documents[1])
            awaitRead(probe.blockedOpened)
            compose.onNodeWithText("Anuluj").performClick()
            // On API 26 a kernel read may still hold the pipe even after the app closes its descriptor.
            compose.waitUntil(5000) { probe.blockedDescriptorClosed() }
            assertEquals(FitImportScreen.Closed, fitModel.screen.value)

            chooseDocument(probe.documents[2])
            assertTrue(probe.lateOpening.await(5, java.util.concurrent.TimeUnit.SECONDS))
            compose.onNodeWithText("Anuluj").performClick()
            assertEquals(FitImportScreen.Closed, fitModel.screen.value)

            chooseDocument(probe.documents[3])
            awaitRead(probe.replacementOpened)
            probe.allowLateOpenReturn.countDown()
            assertTrue(probe.lateReturning.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue("The descriptor returned after cancellation must close", probe.lateReaderClosed(5000))
            assertFalse("The old import must leave the new descriptor open", probe.replacementDescriptorClosed())
            assertEquals(FitImportScreen.Loading, fitModel.screen.value)
            compose.onNodeWithText("Anuluj").performClick()
            compose.waitUntil(5000) { probe.replacementDescriptorClosed() }
            assertEquals(FitImportScreen.Closed, fitModel.screen.value)
            assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
        } finally {
            probe.close()
            BackupDocumentsProvider.fitProbe = null
            if (automation?.rootInActiveWindow?.packageName?.endsWith(".documentsui") == true) {
                automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            }
        }
    }

    @Test fun lateFitOpenClosesItsStreamWithoutLosingTheReplacementStream() {
        val fitModel = ViewModelProvider(compose.activity)[FitImportViewModel::class.java]
        val opening = java.util.concurrent.CountDownLatch(1)
        val returnLateStream = java.util.concurrent.CountDownLatch(1)
        val lateStreamClosed = java.util.concurrent.CountDownLatch(1)
        val replacementReading = java.util.concurrent.CountDownLatch(1)
        val replacementClosed = java.util.concurrent.CountDownLatch(1)
        val releaseReplacement = java.util.concurrent.CountDownLatch(1)
        val lateReads = java.util.concurrent.atomic.AtomicInteger()
        val lateStream = object : java.io.InputStream() {
            override fun read(): Int {
                lateReads.incrementAndGet()
                return -1
            }
            override fun close() { lateStreamClosed.countDown() }
        }
        val replacementStream = object : java.io.InputStream() {
            override fun read(): Int {
                replacementReading.countDown()
                releaseReplacement.await()
                return -1
            }
            override fun close() {
                replacementClosed.countDown()
                releaseReplacement.countDown()
            }
        }
        try {
            compose.runOnIdle {
                fitModel.load(data, listOf(FitInput("late.fit") {
                    opening.countDown()
                    check(returnLateStream.await(15, java.util.concurrent.TimeUnit.SECONDS))
                    lateStream
                }))
            }
            assertTrue("The first provider is still in open()", opening.await(5, java.util.concurrent.TimeUnit.SECONDS))
            compose.runOnIdle {
                fitModel.load(data, listOf(FitInput("replacement.fit") { replacementStream }))
            }
            assertTrue("The replacement is reading", replacementReading.await(5, java.util.concurrent.TimeUnit.SECONDS))
            returnLateStream.countDown()
            assertTrue("A stream returned after cancellation must close",
                lateStreamClosed.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(0, lateReads.get())
            assertEquals(1L, replacementClosed.count)
            assertEquals(FitImportScreen.Loading, fitModel.screen.value)

            compose.runOnIdle { fitModel.close() }
            assertTrue("Cancelling the replacement must close its own stream",
                replacementClosed.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(FitImportScreen.Closed, fitModel.screen.value)
            assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
        } finally {
            compose.runOnIdle { fitModel.close() }
            returnLateStream.countDown()
            releaseReplacement.countDown()
        }
    }

    @Test fun fitPickerCanBeOpenedAndCancelledWithoutSaving() {
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.onNodeWithText("Historia").performClick()
        compose.onNodeWithText("Importuj FIT").performScrollTo().performClick()
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        automation.waitForIdle(1000, 10000)
        val root = automation.rootInActiveWindow
        assertNotNull(root)
        assertNotEquals(compose.activity.packageName, root.packageName?.toString())
        automation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        compose.waitUntil(10000) { compose.onAllNodesWithText("Importuj FIT").fetchSemanticsNodes().isNotEmpty() }
        assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
    }

    @Test fun fitSummaryCanBeEditedAndCompletedWithoutInventingPauses() {
        val id = java.util.UUID.randomUUID().toString()
        val start = System.currentTimeMillis() - 300_000
        val details = MusicActivityDetails(MusicActivityKind.OTHER, MusicActivitySource.FIT,
            start, start + 120_000, "UTC", 60_000, null, emptyList())
        runBlocking(Dispatchers.IO) {
            data.database.musicActivities().insert(MusicActivity(id, details, 1, 1))
        }
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.onNodeWithText("Historia").performClick()
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Uzupełnij przedziały").fetchSemanticsNodes().isNotEmpty() }
        showInStatistics(hasText("Edytuj"))
        click("Edytuj")
        compose.onNodeWithText("Edytuj aktywność FIT").assertIsDisplayed()
        click("Lekcja")
        compose.onNodeWithText("Instrument").performTextReplacement("Kontrabas")
        compose.onNodeWithText("Notatka").performTextReplacement("Ćwiczenie")
        compose.onNodeWithText("Zapisz").performClick()
        compose.waitUntil(10_000) {
            runBlocking { data.musicActivities.first().single().details.note == "Ćwiczenie" }
        }
        compose.onNodeWithText("Edytuj aktywność FIT").assertDoesNotExist()
        showInStatistics(hasText("Uzupełnij przedziały"))
        click("Uzupełnij przedziały")
        val enteredIntervals = "0-30\n60-90"
        compose.onNodeWithText("Przedziały w sekundach").performTextReplacement(enteredIntervals)
        captureUi("fit-intervals")
        compose.activityRule.scenario.recreate()
        val intervalField = hasText("Przedziały w sekundach") and hasSetTextAction()
        compose.waitUntil(10_000) { compose.onAllNodes(intervalField).fetchSemanticsNodes().size == 1 }
        assertEquals(enteredIntervals, compose.onNode(intervalField).fetchSemanticsNode()
            .config[SemanticsProperties.EditableText].text)
        val writeCount = java.util.concurrent.atomic.AtomicInteger()
        val entered = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        data.backupExportPhase = { phase ->
            if (phase == BackupExportPhase.ENCODING) {
                writeCount.incrementAndGet()
                entered.countDown()
                check(release.await(15, java.util.concurrent.TimeUnit.SECONDS))
            }
        }
        val dialogSave = compose.onNode(hasText("Zapisz") and hasAnyAncestor(isDialog()))
        val dialogTitle = compose.onNode(hasText("Uzupełnij przedziały") and hasAnyAncestor(isDialog()))
        val editor = ViewModelProvider(compose.activity)[FitIntervalSaveViewModel::class.java]
        try {
            dialogSave.performClick()
            assertTrue(entered.await(10, java.util.concurrent.TimeUnit.SECONDS))
            compose.activityRule.scenario.recreate()
            assertSame(editor, ViewModelProvider(compose.activity)[FitIntervalSaveViewModel::class.java])
            assertEquals(ActivitySaveState.SAVING, editor.state.value)
            compose.waitUntil(10_000) { dialogTitle.isDisplayed() && dialogSave.isDisplayed() }
            dialogTitle.assertIsDisplayed()
            dialogSave.assertIsDisplayed().assertIsNotEnabled()
            assertEquals(1, writeCount.get())
            release.countDown()
            compose.waitUntil(10_000) {
                compose.onAllNodesWithText("Przedziały w sekundach").fetchSemanticsNodes().isEmpty()
            }
        } finally {
            release.countDown()
            data.backupExportPhase = {}
        }
        assertEquals(1, writeCount.get())
        compose.activityRule.scenario.recreate()
        val updated = runBlocking(Dispatchers.IO) { data.musicActivities.first().single() }
        assertEquals(id, updated.id)
        assertEquals("Ćwiczenie", updated.details.note)
        assertEquals(MusicActivityKind.LESSON, updated.details.kind)
        assertEquals("Kontrabas", updated.details.instrument)
        assertEquals(listOf(MusicActivityInterval(start, start + 30_000),
            MusicActivityInterval(start + 60_000, start + 90_000)), updated.details.intervals)
    }

    @Test fun fitMatchDetailsShowAllCategoryLabels() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val bytes = assets.open("continuous.fit").use { it.readBytes() }
        val fit = org.openmetronome.domain.fit.FitActivityReader.read(bytes.inputStream())
        val summary = (fit.sessions.single() as org.openmetronome.domain.fit.FitSession.Complete).summary
        val labels = mapOf(
            MusicActivityKind.LESSON to "Lekcja",
            MusicActivityKind.INDIVIDUAL_PRACTICE to "Ćwiczenie indywidualne",
            MusicActivityKind.ENSEMBLE_REHEARSAL to "Próba zespołowa",
            MusicActivityKind.CONCERT to "Koncert",
            MusicActivityKind.OTHER to "Inne",
        )
        assertEquals(MusicActivityKind.entries.toSet(), labels.keys)
        runBlocking(Dispatchers.IO) {
            for (kind in labels.keys) {
                data.saveMusicActivity(MusicActivityDetails(
                    kind = kind, source = MusicActivitySource.FIT, startAt = summary.startAt,
                    endAt = summary.startAt + summary.reportedElapsedMs, zoneId = "UTC",
                    timerDurationMs = summary.reportedTimerMs, intervalResolutionMs = null,
                    intervals = emptyList(), instrument = "Kontrabas",
                ))
            }
        }
        val fitModel = ViewModelProvider(compose.activity)[FitImportViewModel::class.java]
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.onNodeWithText("Historia").performClick()
        compose.onNodeWithText("Importuj FIT").performScrollTo().assertIsDisplayed()
        compose.runOnIdle { fitModel.load(data, listOf(FitInput("possible.fit") { bytes.inputStream() })) }
        val showMatches = hasText("Pokaż dopasowania")
        compose.waitUntil(10000) { compose.onAllNodes(showMatches).fetchSemanticsNodes().size == 1 }
        compose.onNode(showMatches).performScrollTo().performClick()
        val matchedDate = " · ${historyDate(summary.startAt, java.time.ZoneOffset.UTC)} · "
        compose.waitUntil(10000) {
            compose.onAllNodesWithText(matchedDate, substring = true).fetchSemanticsNodes().size == labels.size
        }
        for ((kind, label) in labels) {
            compose.onNodeWithText("$label · ", substring = true).assertExists()
            compose.onNodeWithText("${kind.name} · ", substring = true).assertDoesNotExist()
        }
        compose.onNodeWithText("Ukryj dopasowania").performScrollTo().performClick()
        compose.onNodeWithText("Pokaż dopasowania").assertExists()
        compose.onAllNodesWithText(matchedDate, substring = true).assertCountEquals(0)
        compose.onNode(showMatches).performScrollTo().performClick()
        compose.waitUntil(10000) {
            compose.onAllNodesWithText(matchedDate, substring = true).fetchSemanticsNodes().size == labels.size
        }
    }

    @Test fun fitImportRefreshesConflictingPreviewAndRejectsStaleConfirmation() {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val fitModel = ViewModelProvider(compose.activity)[FitImportViewModel::class.java]
        val bytes = assets.open("continuous.fit").use { it.readBytes() }
        val input = FitInput("continuity.fit") { bytes.inputStream() }
        compose.runOnIdle { fitModel.load(data, listOf(input)) }
        compose.waitUntil(10000) { fitModel.screen.value is FitImportScreen.Preview }
        val first = fitModel.screen.value as FitImportScreen.Preview
        assertTrue(first.canSave)
        val parsed = org.openmetronome.domain.fit.FitActivityReader.read(bytes.inputStream())
        val candidates = parsed.sessions.map { FitImportCandidate(parsed.sha256, it) }
        runBlocking(Dispatchers.IO) {
            val match = data.previewFitImport(candidates).single()
            data.commitFitImport(candidates, listOf(FitImportSelection(0, match,
                FitDescription(MusicActivityKind.OTHER, "UTC"))))
        }
        compose.runOnIdle { fitModel.commit(data, first.revision) }
        compose.waitUntil(10000) { (fitModel.screen.value as? FitImportScreen.Preview)?.message != null }
        val refreshed = fitModel.screen.value as FitImportScreen.Preview
        assertNotEquals(first.revision, refreshed.revision)
        assertFalse(refreshed.canSave)
        assertFalse(refreshed.rows.single().selectable)

        compose.runOnIdle {
            fitModel.close()
            fitModel.commit(data, first.revision)
        }
        assertEquals(FitImportScreen.Closed, fitModel.screen.value)
        assertEquals(1, runBlocking { data.musicActivities.first().size })
    }

    @Test fun widgetLinksCanNavigateRepeatedlyWithoutChangingConfiguration() {
        val scenarioIntent = Intent(compose.activity.intent)
        openFromWidget(scenarioIntent, statistics = true)
        compose.onNodeWithText("Podsumowanie").assertIsDisplayed()
        page("Metronom")
        openFromWidget(scenarioIntent, statistics = true)
        compose.onNodeWithText("Podsumowanie").assertIsDisplayed()
        openFromWidget(scenarioIntent, statistics = false)
        compose.onNodeWithText("Pełny ekran").assertIsDisplayed()
        compose.runOnIdle {
            assertEquals(120, model.state.value.config.tempo.bpm)
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        }
    }

    @Test fun activityWidgetOpensTemplateOnceAndNeverSavesWithoutConfirmation() {
        val context = compose.activity.applicationContext
        val host = android.appwidget.AppWidgetHost(context, (java.util.UUID.randomUUID().hashCode() and 0x3fffffff) + 1)
        val id = host.allocateAppWidgetId()
        val nextId = host.allocateAppWidgetId()
        try {
            val manager = android.appwidget.AppWidgetManager.getInstance(context)
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, android.content.ComponentName(context, ActivityTemplateWidget::class.java)))
            assertTrue(manager.bindAppWidgetIdIfAllowed(nextId, android.content.ComponentName(context, ActivityTemplateWidget::class.java)))
            WidgetConfigurationStore(context).put(id, WidgetConfiguration(category = MusicActivityKind.LESSON, instrument = "Kontrabas", durationMinutes = 45))
            WidgetConfigurationStore(context).put(nextId, WidgetConfiguration(category = MusicActivityKind.CONCERT, instrument = "Gitara", durationMinutes = 15))
            compose.onNodeWithText("Pełny ekran").performScrollTo().performClick()
            val identity = Intent(compose.activity.intent)
            compose.activityRule.scenario.onActivity { activity ->
                activity.startActivity(Intent(identity).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("widget_activity_id", id).putExtra("widget_activity_slot", -1))
            }
            compose.waitUntil(10000) { compose.onAllNodesWithText("Dodaj aktywność").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
            compose.onNodeWithText("Lekcja").assertIsSelected()
            compose.onNodeWithText("Minuty").performScrollTo().assertTextContains("45")
            compose.onNodeWithText("Instrument (opcjonalnie)").performScrollTo().assertTextContains("Kontrabas")
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("Minuty").performScrollTo().assertTextContains("45")
            compose.activityRule.scenario.onActivity { activity ->
                activity.startActivity(Intent(identity).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("widget_activity_id", nextId).putExtra("widget_activity_slot", -1))
            }
            compose.waitUntil(10000) { compose.activity.intent.getIntExtra("widget_activity_id", -1) == nextId }
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("Instrument (opcjonalnie)").performScrollTo().assertTextContains("Kontrabas")
            compose.onNodeWithText("Anuluj").performClick()
            compose.waitUntil(10000) { compose.onAllNodes(hasText("Koncert") and isSelected()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
            compose.onNodeWithText("Koncert").assertIsSelected()
            compose.onNodeWithText("Instrument (opcjonalnie)").performScrollTo().assertTextContains("Gitara")
            compose.onNodeWithText("Anuluj").performClick()
            compose.activityRule.scenario.recreate()
            compose.onAllNodesWithText("Dodaj aktywność").assertCountEquals(0)
            assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
            assertEquals(PlaybackStatus.STOPPED, model.state.value.audio.status)
        } finally {
            host.deleteAppWidgetId(id); host.deleteAppWidgetId(nextId)
            WidgetConfigurationStore(context).remove(intArrayOf(id, nextId))
        }
    }

    @Test fun widgetActivitySavesExactlyOnceAcrossRecreationDuringWrite() {
        val context = compose.activity.applicationContext
        val host = android.appwidget.AppWidgetHost(context, (java.util.UUID.randomUUID().hashCode() and 0x3fffffff) + 1)
        val id = host.allocateAppWidgetId()
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        try {
            val manager = android.appwidget.AppWidgetManager.getInstance(context)
            assertTrue(manager.bindAppWidgetIdIfAllowed(id, android.content.ComponentName(context, ActivityTemplateWidget::class.java)))
            WidgetConfigurationStore(context).put(id, WidgetConfiguration(category = MusicActivityKind.LESSON, instrument = "Kontrabas", durationMinutes = 45))
            val identity = Intent(compose.activity.intent)
            compose.activityRule.scenario.onActivity { activity ->
                activity.startActivity(Intent(identity).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("widget_activity_id", id).putExtra("widget_activity_slot", -1))
            }
            compose.waitUntil(10000) { compose.onAllNodesWithText("Dodaj aktywność").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
            data.operation { entered.complete(Unit); release.await() }
            runBlocking { kotlinx.coroutines.withTimeout(10000) { entered.await() } }
            compose.onNodeWithText("Zapisz").performClick()
            compose.waitUntil(10000) { compose.onAllNodesWithText("Zapisywanie…").fetchSemanticsNodes().isNotEmpty() }
            compose.activityRule.scenario.recreate()
            compose.onNodeWithText("Zapisywanie…").assertIsNotEnabled()
            release.complete(Unit)
            compose.waitUntil(10000) { runBlocking { data.musicActivities.first().size == 1 } }
            compose.waitUntil(10000) { compose.onAllNodesWithText("Dodaj aktywność").fetchSemanticsNodes().isEmpty() }
            compose.activityRule.scenario.recreate()
            val saved = runBlocking { data.musicActivities.first() }
            assertEquals(1, saved.size)
            assertEquals(MusicActivityKind.LESSON, saved.single().details.kind)
            assertEquals("Kontrabas", saved.single().details.instrument)
            assertEquals(45 * 60_000L, saved.single().details.timerDurationMs)
            compose.onAllNodesWithText("Dodaj aktywność").assertCountEquals(0)
        } finally {
            release.complete(Unit)
            host.deleteAppWidgetId(id)
            WidgetConfigurationStore(context).remove(intArrayOf(id))
        }
    }

    @Test fun statisticsWidgetInstancesOpenTheirOwnScope() {
        val context = compose.activity.applicationContext
        val host = android.appwidget.AppWidgetHost(context, (java.util.UUID.randomUUID().hashCode() and 0x3fffffff) + 1)
        val metronome = host.allocateAppWidgetId()
        val music = host.allocateAppWidgetId()
        try {
            val manager = android.appwidget.AppWidgetManager.getInstance(context)
            for (id in listOf(metronome, music)) assertTrue(manager.bindAppWidgetIdIfAllowed(id, android.content.ComponentName(context, StatisticsWidget::class.java)))
            val first = WidgetHost.statisticsIntent(context, metronome, false)
            val second = WidgetHost.statisticsIntent(context, music, true)
            assertNotEquals(first, second)
            val identity = Intent(compose.activity.intent)
            fun openScope(musicScope: Boolean) {
                compose.activityRule.scenario.onActivity { activity ->
                    activity.startActivity(Intent(identity).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        .putExtra("widget_statistics", true).putExtra("widget_music_scope", musicScope))
                }
            }
            openScope(true)
            compose.waitUntil(10000) { runBlocking { data.settings.musicScope.first() } }
            compose.waitUntil(10000) { compose.onAllNodes(hasText("Cała aktywność") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Cała aktywność").assertIsSelected()
            openScope(false)
            compose.waitUntil(10000) { !runBlocking { data.settings.musicScope.first() } }
            compose.waitUntil(10000) { compose.onAllNodes(hasText("Metronom") and isSelected()).fetchSemanticsNodes().isNotEmpty() }
            compose.onAllNodesWithText("Metronom").filter(isSelected()).assertCountEquals(1)
            compose.activityRule.scenario.recreate()
            compose.onAllNodesWithText("Metronom").filter(isSelected()).assertCountEquals(1)
        } finally {
            host.deleteAppWidgetId(metronome); host.deleteAppWidgetId(music)
            WidgetConfigurationStore(context).remove(intArrayOf(metronome, music))
        }
    }

    @Test fun addAndBarWidgetOpenExpectedFormsWithoutSaving() {
        val context = compose.activity.applicationContext
        val host = android.appwidget.AppWidgetHost(context, (java.util.UUID.randomUUID().hashCode() and 0x3fffffff) + 1)
        val add = host.allocateAppWidgetId()
        val bar = host.allocateAppWidgetId()
        try {
            val manager = android.appwidget.AppWidgetManager.getInstance(context)
            assertTrue(manager.bindAppWidgetIdIfAllowed(add, android.content.ComponentName(context, AddActivityWidget::class.java)))
            assertTrue(manager.bindAppWidgetIdIfAllowed(bar, android.content.ComponentName(context, ActivityShortcutsWidget::class.java)))
            val shortcut = WidgetShortcut(MusicActivityKind.CONCERT, "Gitara", 90)
            WidgetConfigurationStore(context).put(bar, WidgetConfiguration(shortcuts = listOf(WidgetShortcut(), shortcut, WidgetShortcut(), WidgetShortcut())))
            val identity = Intent(compose.activity.intent)
            fun launch(id: Int, slot: Int) = compose.activityRule.scenario.onActivity { activity ->
                activity.startActivity(Intent(identity).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("widget_activity_id", id).putExtra("widget_activity_slot", slot))
            }
            launch(add, -1)
            compose.waitUntil(10000) { compose.onAllNodesWithText("Dodaj aktywność").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
            compose.onNodeWithText("Ćwiczenie indywidualne").assertIsSelected()
            compose.onNodeWithText("Anuluj").performClick()
            launch(bar, 1)
            compose.waitUntil(10000) { compose.onAllNodes(hasText("Koncert") and isSelected()).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty() }
            compose.onNodeWithText("Instrument (opcjonalnie)").performScrollTo().assertTextContains("Gitara")
            compose.onNodeWithText("Godziny").performScrollTo().assertTextContains("1")
            compose.onNodeWithText("Minuty").performScrollTo().assertTextContains("30")
            compose.onNodeWithText("Anuluj").performClick()
            assertTrue(runBlocking { data.musicActivities.first().isEmpty() })
        } finally {
            host.deleteAppWidgetId(add); host.deleteAppWidgetId(bar)
            WidgetConfigurationStore(context).remove(intArrayOf(add, bar))
        }
    }

    @Test fun groupingResetAndChangedGapAreReflectedAfterRecreation() {
        compose.activityRule.scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
        compose.waitUntil(10000) { compose.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT }
        val config = ConfigCodec.encode(MetronomeConfig())
        val start = System.currentTimeMillis() - 7_200_000
        val first = PracticeSession(java.util.UUID.randomUUID().toString(), start, start + 60_000, 60_000, true, false, "UTC", config)
        val second = PracticeSession(java.util.UUID.randomUUID().toString(), start + 1_200_000, start + 1_260_000, 60_000, true, false, "UTC", config)
        runBlocking(Dispatchers.IO) {
            data.dao.insertSessions(listOf(first, second))
            data.savePracticeGroupingGap(PracticeGroupingGap.MINUTES_5)
            data.awaitWrites()
            val preview = data.previewPracticeGrouping(PracticeGroupingChange.Join(first.id, second.id), java.time.Instant.now())
            data.applyPracticeGrouping(preview)
            data.awaitWrites()
            assertEquals(1, data.practiceGrouping(java.time.Instant.now()).groups.size)
        }
        page("Ustawienia")
        val entered = kotlinx.coroutines.CompletableDeferred<Unit>()
        val release = kotlinx.coroutines.CompletableDeferred<Unit>()
        data.operation { entered.complete(Unit); release.await() }
        try {
            runBlocking { kotlinx.coroutines.withTimeout(10000) { entered.await() } }
            compose.onNodeWithText("Resetuj korekty grupowania").performScrollTo().performClick()
            compose.onNodeWithText("Potwierdź zmianę grupowania").assertDoesNotExist()
        } finally {
            release.complete(Unit)
        }
        compose.waitUntil(10000) {
            compose.onAllNodesWithText("Potwierdź zmianę grupowania").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText("Potwierdź zmianę grupowania").assertExists()
        compose.onNodeWithText("Resetowane korekty: 1").assertExists()
        compose.onNodeWithText("Zastosuj").performClick()
        compose.waitUntil(10000) { runBlocking { data.practiceGrouping(java.time.Instant.now()).groups.size == 2 } }
        compose.activityRule.scenario.recreate()
        page("Statystyki")
        compose.onNodeWithText("Historia").assertIsDisplayed().performClick()
        compose.onNodeWithText("Dane").performScrollTo()
        compose.waitUntil(10000) { compose.onAllNodesWithText("1 odtw.", substring = true).fetchSemanticsNodes().size == 2 }
    }

    @Test fun completedActivityCannotEndInFuture() {
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.onNodeWithText("Historia").performClick()
        compose.onNodeWithText("+ Dodaj aktywność").performScrollTo().performClick()
        compose.onNodeWithText("60 min").performScrollTo().performClick()
        compose.onNodeWithText("Zapisz").assertIsEnabled()
        compose.onNodeWithText("Aktywność nie może kończyć się w przyszłości.").assertDoesNotExist()

        // A quick duration counts back from now. A manual start must stay fixed.
        compose.onNodeWithText("Data RRRR-MM-DD").performTextReplacement(java.time.LocalDate.now().plusDays(1).toString())
        compose.onNodeWithText("30 min").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        compose.onNodeWithText("Aktywność nie może kończyć się w przyszłości.").assertExists()
        compose.onNodeWithText("Zapisz").assertIsNotEnabled()
    }

    @Test fun groupingCorrectionRefreshesFinishActionWithoutNavigation() {
        val now = System.currentTimeMillis()
        val session = PracticeSession(java.util.UUID.randomUUID().toString(), now - 60_000, now, 60_000,
            true, false, "UTC", ConfigCodec.encode(MetronomeConfig()))
        runBlocking(Dispatchers.IO) { data.dao.insertSessions(listOf(session)) }
        compose.waitUntil(10000) { compose.onAllNodesWithText("Zakończ sesję").fetchSemanticsNodes().isNotEmpty() }
        runBlocking(Dispatchers.IO) {
            val preview = data.previewPracticeGrouping(PracticeGroupingChange.FinishAfter(session.id), java.time.Instant.now())
            data.applyPracticeGrouping(preview); data.awaitWrites()
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Zakończ sesję").fetchSemanticsNodes().isEmpty() }
    }

    @Test fun metronomeAnalysisRefreshesAndLeavingItReturnsToCurrentSummary() {
        val start = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        val config = ConfigCodec.encode(MetronomeConfig())
        val timeline = SessionTimelineCodec.encode(SessionTimeline(true, listOf(SessionConfiguration(0, config))))
        val session = PracticeSession(java.util.UUID.randomUUID().toString(), start, start + 60_000, 60_000,
            true, false, java.time.ZoneId.systemDefault().id, config, timeline)
        runBlocking { data.dao.saveSession(session) }
        fun waitForText(value: String) = compose.waitUntil(10000) {
            compose.onAllNodesWithText(value, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        page("Statystyki")
        waitForText("Zaliczony czas dzisiaj: 1 min 0 s")
        compose.onNodeWithText("Znany przebieg", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Analiza").performClick()
        waitForText("Znany przebieg: 1 min 00 s")
        runBlocking { data.dao.saveSession(session.copy(durationMs = 120_000, checkpointAt = start + 120_000)) }
        waitForText("Znany przebieg: 2 min 00 s")
        compose.onNodeWithText("Podsumowanie").performClick()
        waitForText("Zaliczony czas dzisiaj: 2 min 0 s")
        compose.onNodeWithText("Znany przebieg", substring = true).assertDoesNotExist()
    }

    @Test fun groupingCorrectionRefreshesSessionAverageWithoutNavigation() {
        val now = System.currentTimeMillis()
        val start = now - 14_400_000
        val config = ConfigCodec.encode(MetronomeConfig())
        val first = PracticeSession(java.util.UUID.randomUUID().toString(), start, start + 600_000, 600_000, true, false, "UTC", config)
        val second = PracticeSession(java.util.UUID.randomUUID().toString(), start + 3_600_000, start + 4_800_000, 1_200_000, true, false, "UTC", config)
        runBlocking(Dispatchers.IO) { data.dao.insertSessions(listOf(first, second)) }
        page("Statystyki")
        compose.onNodeWithText("Cała aktywność").performClick()
        compose.onNodeWithText("Analiza").performClick()
        compose.waitUntil(10000) { compose.onAllNodesWithText("Średni czas metronomu na zakończoną sesję: 15 min 0 s").fetchSemanticsNodes().isNotEmpty() }
        runBlocking(Dispatchers.IO) {
            val preview = data.previewPracticeGrouping(PracticeGroupingChange.Join(first.id, second.id), java.time.Instant.now())
            data.applyPracticeGrouping(preview); data.awaitWrites()
        }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Średni czas metronomu na zakończoną sesję: 30 min 0 s").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun openGroupExpiresWhileScreenRemainsVisible() {
        val now = System.currentTimeMillis()
        val end = now - 300_000 + 10_000
        val session = PracticeSession(java.util.UUID.randomUUID().toString(), end - 60_000, end, 60_000,
            true, false, "UTC", ConfigCodec.encode(MetronomeConfig()))
        runBlocking(Dispatchers.IO) { data.savePracticeGroupingGap(PracticeGroupingGap.MINUTES_5); data.awaitWrites(); data.dao.insertSessions(listOf(session)) }
        compose.waitUntil(5000) { compose.onAllNodesWithText("Zakończ sesję").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(20000) { compose.onAllNodesWithText("Zakończ sesję").fetchSemanticsNodes().isEmpty() }
    }

    private fun openFromWidget(scenarioIntent: Intent, statistics: Boolean) {
        // Preserve ActivityScenario's original intent identity while Android delivers onNewIntent.
        compose.activityRule.scenario.onActivity { activity ->
            activity.startActivity(Intent(scenarioIntent)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("widget_statistics", statistics))
        }
        val destination = if (statistics) "Podsumowanie" else "Pełny ekran"
        // A paused Activity can temporarily have no registered Compose roots.
        compose.waitUntil(10000) {
            compose.onAllNodesWithText(destination).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
        }
    }

    private fun expandTraining() {
        val collapsed = compose.onAllNodesWithText("Trening pulsu").fetchSemanticsNodes().isNotEmpty()
        val toggle = compose.onNodeWithTag("training-toggle").performScrollTo()
        if (collapsed) toggle.performClick()
    }
    private fun showInStatistics(matcher: SemanticsMatcher) {
        val node = compose.onNode(matcher)
        node.performScrollTo()
        repeat(16) {
            if (runCatching { node.assertIsDisplayed() }.isSuccess) return
            // boundsInRoot is empty when clipped; use the un-clipped layout position.
            val targetY = node.fetchSemanticsNode().positionInRoot.y
            val viewport = compose.onNodeWithTag("statistics-content").fetchSemanticsNode().boundsInRoot
            val amount = if (targetY < viewport.center.y) -80f else 80f
            compose.onNodeWithTag("statistics-content").performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, amount) }
        }
        node.assertIsDisplayed()
    }
    private fun captureUi(name: String) {
        if (InstrumentationRegistry.getArguments().getString("captureUi") != "true") return
        check(compose.activity.application is TestApplication)
        compose.waitForIdle()
        // Capture the actual window, including dialogs hosted outside the Compose root.
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        java.io.File(compose.activity.cacheDir, "ui-v012-$name.png").outputStream().use {
            assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it))
        }
    }
    private fun awaitDescription(description: String) {
        compose.waitUntil(10000) {
            compose.onAllNodesWithContentDescription(description).fetchSemanticsNodes().size == 1
        }
    }
    private fun toggle(label: String) {
        val node = compose.onNodeWithContentDescription(label)
        val wasOn = node.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.ToggleableState] ==
            androidx.compose.ui.state.ToggleableState.On
        // Like the other controls, switches can move while the IME/scroll settles.
        clickWhenStationary(node)
        if (wasOn) node.assertIsOff() else node.assertIsOn()
    }
    private fun field(label: String, value: String) {
        compose.onNodeWithText(label).performScrollTo().performClick().performTextReplacement(value)
        compose.waitForIdle()
        compose.onNodeWithText(label).performImeAction()
        compose.waitUntil(10000) {
            compose.onNodeWithText(label).fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsProperties.Focused] != true
        }
        compose.onNodeWithText(label).assertIsNotFocused()
        compose.runOnIdle {
            compose.activity.currentFocus?.let { view ->
                (compose.activity.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager)
                    .hideSoftInputFromWindow(view.windowToken, 0)
                view.clearFocus()
            }
        }
        // Focus/IME requests can arrive after Compose becomes idle. Keep requesting
        // dismissal while waiting for the platform window to finish resizing.
        compose.waitUntil(10000) {
            compose.activity.runOnUiThread {
                androidx.core.view.WindowCompat.getInsetsController(compose.activity.window,
                    compose.activity.window.decorView).hide(WindowInsetsCompat.Type.ime())
            }
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                ViewCompat.getRootWindowInsets(compose.activity.window.decorView)
                    ?.isVisible(WindowInsetsCompat.Type.ime()) != true
            } else {
                val frame = android.graphics.Rect()
                compose.activity.window.decorView.getWindowVisibleDisplayFrame(frame)
                val physical = android.util.DisplayMetrics()
                @Suppress("DEPRECATION")
                compose.activity.windowManager.defaultDisplay.getRealMetrics(physical)
                physical.heightPixels - frame.bottom < 100 * physical.density
            }
        }
        compose.waitForIdle()
    }
    private fun clickWhenStationary(node: SemanticsNodeInteraction) {
        node.performScrollTo()
        var bounds = node.fetchSemanticsNode().boundsInWindow
        var stationarySince = android.os.SystemClock.uptimeMillis()
        compose.waitUntil(10000) {
            if (!node.isDisplayed()) node.performScrollTo()
            val current = node.fetchSemanticsNode().boundsInWindow
            if (current != bounds) {
                bounds = current
                stationarySince = android.os.SystemClock.uptimeMillis()
            }
            node.isDisplayed() && android.os.SystemClock.uptimeMillis() - stationarySince >= 200
        }
        node.assertIsDisplayed().performClick()
        compose.waitForIdle()
    }
    private fun click(label: String) = clickWhenStationary(compose.onNodeWithText(label))
    private fun page(label: String) {
        compose.onNodeWithTag("navigation-$label").performClick()
    }
    private fun awaitPresets(predicate: (List<Preset>) -> Boolean) {
        try {
            compose.waitUntil(10000) { runBlocking { predicate(data.dao.presets().first()) } }
        } catch (failure: ComposeTimeoutException) {
            throw AssertionError("Stored presets: ${runBlocking { data.dao.presets().first() }}\n${compose.onRoot().printToString()}", failure)
        }
        compose.waitForIdle()
    }
}
