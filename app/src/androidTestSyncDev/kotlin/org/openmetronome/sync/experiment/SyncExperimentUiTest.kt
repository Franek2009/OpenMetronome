package org.openmetronome.sync.experiment

import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.openmetronome.UnlockedScreenRule
import org.junit.rules.RuleChain

class SyncExperimentUiTest {
    private val compose = createAndroidComposeRule<SyncExperimentActivity>()
    @get:Rule val rules: RuleChain = RuleChain.outerRule(UnlockedScreenRule()).around(compose)

    @Test fun startsAndShowsCommittedResult() {
        compose.onNodeWithText("25 presetów syntetycznych").performClick()
        compose.waitUntil(30_000) {
            compose.onAllNodesWithText("Transfer zatwierdzony").fetchSemanticsNodes().size == 1
        }
        compose.onNodeWithText("25 presetów · 8 stron").assertExists()
        compose.onNodeWithText("Zatwierdzenie · ", substring = true).assertExists()
    }
}
