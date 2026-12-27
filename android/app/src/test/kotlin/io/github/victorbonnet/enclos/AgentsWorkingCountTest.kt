package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The working count under the agents total and its explanation
 * (docs/spec.md, Agents), on the real [AgentsScreen] and [Screens] over an
 * [AppModel] fixture, in Compose on Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h640dp")
class AgentsWorkingCountTest {
    @get:Rule val compose = createComposeRule()

    private val host = "studio"

    /**
     * Engineer and Designer at work out of four, as the approved frames show;
     * [more] idle agents after them. The same agent listed twice, and one of a
     * host not paired at work, add nothing to either count.
     */
    private fun fixture(more: Int = 0): AppModel {
        val model = fixtureModel()
        FakeBridge().attach(model, host)
        model.paired.add(fixtureHost(host))
        val names = listOf("Engineer", "Designer", "Reviewer", "Assistant") + (1..more).map { "Spare $it" }
        names.forEachIndexed { i, label ->
            model.agents.add(Agent(host, "lab/${label.lowercase().replace(' ', '-')}", "hermes", emptyList(), displayName = label))
        }
        model.agents.add(Agent(host, "lab/engineer", "hermes", emptyList(), displayName = "Engineer again"))
        model.agents.add(Agent("elsewhere", "lab/engineer", "hermes", emptyList(), displayName = "Elsewhere"))
        listOf(host to "lab/engineer", host to "lab/designer", "elsewhere" to "lab/engineer").forEachIndexed { i, (h, a) ->
            val conversation = Conversation(h, a, "fixture-$i", home = true)
            model.conversations.add(conversation)
            model.typing[conversation.id] = true
        }
        return model
    }

    private fun count(n: Int) = compose.onNodeWithContentDescription("$n working, agents shown at work")
    private fun explanation() = compose.onAllNodesWithText(WORK_EXPLANATION)
    private fun switch() = compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
    private fun SemanticsNodeInteraction.assertState(state: String) =
        assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state))

    @Test
    fun a_typing_agent_shows_work_in_a_stopped_sandbox_until_typing_ends() {
        val model = fixture()
        try {
            model.pause.states[host] = HostPauseState(
                false, false, null, null, null, 1,
                mapOf("lab" to SandboxPauseRow("lab", paused = false, state = "stopped")),
            )
            compose.setContent { EnclosTheme(dark = false) { AgentsScreen(model, "Designer", {}, {}, {}, {}, {}) } }
            compose.onNodeWithText("working").assertExists()
            compose.runOnIdle { model.typing["fixture-1"] = false }
            compose.onNodeWithText("stopped").assertExists()
            count(1).assertExists()
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun the_count_is_the_rosters_agents_at_work_whatever_the_search_or_filter() {
        val model = fixture()
        var query by mutableStateOf("")
        try {
            compose.setContent { EnclosTheme(dark = false) { AgentsScreen(model, query, {}, {}, {}, {}, {}) } }
            compose.onNodeWithContentDescription("4 agents total").assertExists()
            count(2).assertExists()

            query = "orchid"
            compose.waitForIdle()
            compose.onNodeWithText("No sandbox or agent matches.").assertExists()
            count(2).assertExists()

            model.agentsWorkingOnly.value = true
            compose.waitForIdle()
            compose.onNodeWithText("No working agents match your search").assertExists()
            count(2).assertExists()

            query = ""
            model.agentsWorkingOnly.value = false
            model.typing["fixture-1"] = false
            compose.waitForIdle()
            count(1).assertExists()
            compose.onNodeWithContentDescription("4 agents total").assertExists()
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun the_count_is_a_button_that_opens_and_closes_the_explanation() {
        val model = fixture()
        try {
            compose.setContent { EnclosTheme(dark = false) { AgentsScreen(model, "", {}, {}, {}, {}, {}) } }
            count(2).assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
                .assertIsEnabled()
                .assertState("Collapsed")
            explanation().assertCountEquals(0)

            count(2).performClick()
            count(2).assertState("Expanded")
            explanation().assertCountEquals(1)

            count(2).performClick()
            count(2).assertState("Collapsed")
            explanation().assertCountEquals(0)
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun working_only_shows_the_explanation_once_and_gives_back_the_prior_choice() {
        val model = fixture()
        try {
            compose.setContent { EnclosTheme(dark = false) { AgentsScreen(model, "", {}, {}, {}, {}, {}) } }

            // Closed before: shown while on, the count unavailable and saying why; closed again after.
            switch().performClick()
            explanation().assertCountEquals(1)
            count(2).assertIsNotEnabled().assertState("Shown while Working only is on")
            count(2).performClick()
            explanation().assertCountEquals(1)
            switch().performClick()
            count(2).assertIsEnabled().assertState("Collapsed")
            explanation().assertCountEquals(0)

            // Open before: one line, not two, while on; still open after.
            count(2).performClick()
            switch().performClick()
            explanation().assertCountEquals(1)
            count(2).assertIsNotEnabled()
            switch().performClick()
            count(2).assertState("Expanded")
            explanation().assertCountEquals(1)
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun scrolling_the_header_away_and_back_keeps_the_explanation_open() {
        val model = fixture(more = 30)
        try {
            compose.setContent { EnclosTheme(dark = false) { AgentsScreen(model, "", {}, {}, {}, {}, {}) } }
            count(2).performClick()
            val list = compose.onNode(hasScrollToIndexAction())
            list.performScrollToIndex(35)
            compose.waitForIdle()
            assertTrue("the header has not left the list",compose.onAllNodesWithContentDescription("2 working, agents shown at work").fetchSemanticsNodes().isEmpty())
            list.performScrollToIndex(0)
            compose.waitForIdle()
            count(2).assertState("Expanded")
            explanation().assertCountEquals(1)
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun with_no_host_the_count_is_zero_and_large_text_still_reaches_pairing() {
        val model = fixtureModel()
        try {
            RuntimeEnvironment.setFontScale(2f)
            compose.setContent { EnclosTheme(dark = false) { AgentsScreen(model, "", {}, {}, {}, {}, {}) } }
            compose.onNodeWithContentDescription("0 agents total").assertExists()
            switch().assertDoesNotExist()
            count(0).assertState("Collapsed").performClick()
            count(0).assertState("Expanded")
            explanation().assertCountEquals(1)
            compose.onNode(hasText("Pair a host →") and hasClickAction()).performScrollTo().assertIsDisplayed()
        } finally {
            RuntimeEnvironment.setFontScale(1f)
            model.endFixture()
        }
    }

    /** A page opened over the agents view and Back: the explanation is closed again. */
    @Test
    fun opening_an_agent_and_coming_back_closes_the_explanation() {
        val model = fixture()
        try {
            compose.setContent { EnclosTheme(dark = false) { Screens(model) { _, _ -> } } }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitForIdle()
            count(2).performClick()
            count(2).assertState("Expanded")

            // The agents page is the one at the window's left edge; the Inbox beside it lists Engineer too.
            val rows = compose.onAllNodes(hasText("Engineer") and hasClickAction())
            val shown = rows.fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.left in -1f..1f }
            assertTrue("Engineer's row is on the agents page", shown >= 0)
            rows[shown].performClick()
            compose.waitUntil(10_000L) { compose.onAllNodesWithContentDescription("Agents").fetchSemanticsNodes().isEmpty() }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.waitUntil(10_000L) { compose.onAllNodesWithContentDescription("Agents").fetchSemanticsNodes().isNotEmpty() }
            compose.waitForIdle()

            count(2).assertState("Collapsed")
            explanation().assertCountEquals(0)
        } finally {
            model.endFixture()
        }
    }

    /** A save that is not for a configuration change (here, the test activity's) closes it. */
    @Test
    fun a_save_and_restore_outside_a_configuration_change_closes_the_explanation() {
        val model = fixture()
        try {
            val restore = StateRestorationTester(compose)
            restore.setContent { EnclosTheme(dark = false) { AgentsScreen(model, "", {}, {}, {}, {}, {}) } }
            count(2).performClick()
            count(2).assertState("Expanded")
            restore.emulateSavedInstanceStateRestore()
            count(2).assertState("Collapsed")
            explanation().assertCountEquals(0)
        } finally {
            model.endFixture()
        }
    }

    /** Recreated for a configuration change, the choice comes back as it was. */
    @Test
    fun a_configuration_change_keeps_the_choice() {
        val restore = StateRestorationTester(compose)
        restore.setContent {
            var open by rememberWorkExplained(kept = { true })
            Column {
                Button(onClick = { open = !open }) { Text(if (open) "Open" else "Closed") }
            }
        }
        compose.onNodeWithText("Closed").performClick()
        compose.onNodeWithText("Open").assertExists()
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText("Open").assertExists()
    }
}
