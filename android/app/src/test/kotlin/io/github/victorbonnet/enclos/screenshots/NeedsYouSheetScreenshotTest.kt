package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.victorbonnet.enclos.*
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Checks the production modal after the initial status check settles on a fixture connection,
 * and captures it under `-Penclos.screenshots`. The checks, among them the unknown owner's
 * order of explanation and Refresh, run in every unit-test run; only the PNG needs the property.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class NeedsYouSheetScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun unknownOwnershipLight() = draw(WaitsOn.Unknown, Look(Phone.Small, dark = false))
    @Test fun missingQuestionLight() = draw(WaitsOn.Person, Look(Phone.Small, dark = false))
    @Test fun missingQuestionDark() = draw(WaitsOn.Person, Look(Phone.Small, dark = true, fontScale = 1.3f))

    @OptIn(ExperimentalRoborazziApi::class)
    private fun draw(owner: WaitsOn, look: Look) {
        RuntimeEnvironment.setQualifiers("+${look.phone.qualifiers}")
        RuntimeEnvironment.setFontScale(look.fontScale)

        val host = "studio"
        val agent = "studio/lead"
        val label = "studio · Lead"
        val card = HeldTask(
            host = host, agent = agent, conversation = "home.studio.lead", task = "t_1",
            title = "Waiting task", reason = "Review is paused while the agent looks into the task.",
            since = 100, resume = "", stateWire = "held", revision = 1,
        )
        val bridge = FakeBridge()
        val model = fixtureModel()
        try {
            bridge.attach(model, host)
            model.paired.add(fixtureHost(host))
            model.agents.add(Agent(host, agent, "fixture", emptyList(), displayName = label))
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[host] =
                setOf(HELD_TASK_DECISIONS, HELD_TASK_ANSWER, "open_items")
            model.heldTasks.authenticated(host, answers = true)
            model.heldTasks.merge(card)
            model.heldTasks.synced(host)
            val item = OpenItem(host, card.task, "held_task", agent, card.conversation, card.title,
                card.since, expired = false, version = "held:1", availability = "current",
                ownershipUnknown = owner == WaitsOn.Unknown)
            model.receive(host, message("open_items", "revision" to 1, "reset" to true,
                "complete" to true, "items" to JSONArray().put(item.json())))
            val focused = model.attentionItems().single()
            assertEquals(owner, focused.waitsOn)
            model.focusedRequest = focused
            compose.setContent {
                EnclosTheme(dark = look.dark) {
                    Box(Modifier.fillMaxSize().background(palette.bg)) {
                        NeedsYouSheet(model, openChat = {}, openApproval = {})
                    }
                }
            }
            compose.runOnIdle {
                val request = bridge.ofType("held_tasks.status").single()
                model.receive(host, message("held_tasks.status", "of" to request.getString("id"),
                    "agent" to agent, "availability" to "current", "resume" to false))
            }

            val state = if (owner == WaitsOn.Unknown) {
                val orderedNodes = listOf(label, card.title, "Ownership not reported",
                    "studio did not report who this hold is waiting on.",
                    "No answer or Resume is available.", "Refresh").map { labelText ->
                    compose.onNodeWithText(labelText).assertIsDisplayed().fetchSemanticsNode()
                }
                assertTrue(orderedNodes.zipWithNext().all { (above, below) ->
                    above.boundsInRoot.bottom <= below.boundsInRoot.top
                })
                compose.onNodeWithText("Refresh").assertIsEnabled()
                compose.onNodeWithText(HELD_NO_QUESTION).assertDoesNotExist()
                compose.onNodeWithText(ASK_AGENT).assertDoesNotExist()
                "unknownownership"
            } else {
                compose.onNodeWithText(HELD_NO_QUESTION).assertIsDisplayed()
                compose.onNodeWithText(ASK_AGENT).assertIsDisplayed().assertIsEnabled()
                compose.onNodeWithText(ASK_AGENT_HINT).assertIsDisplayed()
                compose.onNodeWithText("Refresh").assertDoesNotExist()
                "missingquestion"
            }
            compose.onNodeWithText("Resume task").assertDoesNotExist()
            screenshotFolder()?.let { folder ->
                val file = folder.resolve("needs-you-sheet/needs-you-sheet-$state-${look.name}.png")
                file.parentFile!!.mkdirs()
                captureScreenRoboImage(file)
            }
        } finally {
            model.endFixture()
        }
    }
}
