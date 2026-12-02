package io.github.victorbonnet.enclos

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class QuietDecisionSurfacesTest {
    @get:Rule val compose = createComposeRule()

    private val host = "mac"
    private val agent = "lab/main"
    private val card = HeldTask(
        host = host, agent = agent, conversation = "home.lab.main", task = "t_1", title = "Reconnect backoff",
        reason = "Waiting for a choice", since = 100, resume = "Runs it again.", stateWire = "held", revision = 3,
        ask = HeldTaskAsk("Cap the backoff?", "Retries take too long.", listOf("Cap at five minutes"), recommended = 0),
    )
    private val bridge = FakeBridge()
    private lateinit var model: AppModel

    private fun connect(answers: Boolean = true) {
        model = fixtureModel()
        bridge.attach(model, host)
        model.paired.add(fixtureHost(host))
        model.field<MutableMap<String, Set<String>>>("hostCapabilities")[host] =
            setOf(HELD_TASK_DECISIONS, HELD_TASK_ANSWER, "open_items")
        model.heldTasks.authenticated(host, answers = answers)
        model.heldTasks.merge(card)
        model.heldTasks.synced(host)
    }

    @After fun close() {
        if (::model.isInitialized) model.endFixture()
    }

    private fun row(indexRevision: Int, availability: String?, cardRevision: Int = 3) {
        val item = OpenItem(host, card.task, "held_task", agent, card.conversation, card.title, card.since,
            expired = false, version = "held:$cardRevision", availability = availability)
        model.receive(host, message("open_items", "revision" to indexRevision, "reset" to true,
            "complete" to true, "items" to JSONArray().put(item.json())))
    }

    private fun status(availability: String) {
        val request = bridge.ofType("held_tasks.status").last()
        model.receive(host, message("held_tasks.status", "of" to request.getString("id"),
            "agent" to agent, "availability" to availability))
    }

    private fun showSheet() {
        model.focusedRequest = model.attentionItems().single()
        compose.setContent { NeedsYouSheet(model, openChat = {}, openApproval = {}) }
        compose.runOnIdle { assertEquals(1, bridge.ofType("held_tasks.status").size) }
    }

    @Test fun stale_index_revision_and_status_offer_live_refresh_for_index_and_agent() {
        connect()
        row(1, "stale")
        showSheet()
        compose.runOnIdle { status("current") }
        val refresh = compose.onNodeWithText("Refresh")
        refresh.assertIsEnabled()
        compose.runOnIdle { row(2, "current", cardRevision = 2) }
        compose.runOnIdle {
            assertEquals(2, bridge.ofType("held_tasks.status").size)
            status("current")
        }
        refresh.assertIsEnabled()
        compose.runOnIdle { row(3, "current") }
        compose.runOnIdle {
            assertEquals(3, bridge.ofType("held_tasks.status").size)
            status("stale")
            bridge.frames.clear()
        }
        refresh.assertIsEnabled().performClick()
        compose.runOnIdle {
            assertTrue(bridge.ofType("sync").single().getBoolean("open_items"))
            assertEquals(agent, bridge.ofType("held_tasks.status").single().getString("agent"))
            assertTrue(bridge.ofType("held_task.answer").isEmpty())
            model.links.remove(host)
            model.quietDecisions.ended(host)
        }
        refresh.assertDoesNotExist()
    }

    @Test fun pushed_current_row_rechecks_agent_status_while_sheet_stays_open() {
        connect()
        row(1, "stale")
        showSheet()
        // The pushed index arrives before the first status reply. That older reply can still be stale.
        compose.runOnIdle { row(2, "current") }
        compose.runOnIdle { status("stale") }
        compose.runOnIdle {
            assertEquals(2, bridge.ofType("held_tasks.status").size)
            assertTrue(bridge.ofType("sync").isEmpty())
            status("current")
        }
        compose.onNodeWithText("Cap at five minutes").assertIsEnabled()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
    }

    @Test fun answer_layout_explains_stale_and_failed_checks() = checkRefreshCopy(answers = true)

    @Test fun resume_layout_explains_stale_and_failed_checks() = checkRefreshCopy(answers = false)

    private fun checkRefreshCopy(answers: Boolean) {
        connect(answers)
        row(1, "stale")
        showSheet()
        compose.onNodeWithText("Refreshing…").assertIsNotEnabled()
        compose.runOnIdle { status("current") }
        val refresh = compose.onNodeWithText("Refresh")
        val explanation = "Last known state. The hold needs a current check."
        val reason = compose.onNodeWithText(explanation)
        val semantics = compose.onAllNodes(hasText(explanation) or hasText("Refresh")).fetchSemanticsNodes()
        assertEquals(listOf(reason.fetchSemanticsNode().id, refresh.fetchSemanticsNode().id), semantics.map { it.id })
        assertTrue(reason.fetchSemanticsNode().boundsInRoot.bottom <= refresh.fetchSemanticsNode().boundsInRoot.top)
        refresh.performClick()
        compose.onNodeWithText("Refreshing…").assertIsNotEnabled()
        compose.runOnIdle {
            val request = bridge.ofType("held_tasks.status").last()
            model.receive(host, message("held_tasks.status", "of" to request.getString("id"), "agent" to agent))
        }
        compose.onNodeWithText("Could not check this hold with mac.").assertExists()
        compose.onNodeWithText("Checking this hold with mac…").assertDoesNotExist()
        refresh.assertIsEnabled()
        compose.runOnIdle { assertTrue(bridge.ofType("held_task.answer").isEmpty()) }
    }

    @Test fun unsupported_and_legacy_rows_do_not_offer_refresh() {
        connect()
        row(1, "unsupported")
        showSheet()
        compose.runOnIdle { status("unsupported") }
        compose.onNodeWithText("This agent's runtime does not report held decisions.").assertExists()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
        compose.runOnIdle { row(2, "unknown") }
        compose.runOnIdle { status("current") }
        compose.onNodeWithText("mac did not report the state of this hold.").assertExists()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
        compose.runOnIdle { row(3, null) }
        compose.onNodeWithText("Cap at five minutes").assertIsEnabled()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
    }

    @Test fun reconnect_rechecks_open_sheet() {
        connect()
        row(1, "current")
        showSheet()
        compose.runOnIdle { status("current") }
        compose.onNodeWithText("Cap at five minutes").assertIsEnabled()
        compose.runOnIdle {
            model.links.remove(host)
            model.quietDecisions.ended(host)
            model.needsYou.ended(host)
        }
        compose.onNodeWithText("Cap at five minutes").assertIsNotEnabled()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
        compose.runOnIdle { bridge.attach(model, host, files = false) }
        compose.runOnIdle {
            assertEquals(2, bridge.ofType("held_tasks.status").size)
            row(2, "current")
        }
        compose.runOnIdle { status("stale") }
        compose.runOnIdle {
            assertEquals(3, bridge.ofType("held_tasks.status").size)
            status("current")
        }
        compose.onNodeWithText("Cap at five minutes").assertIsEnabled()
    }

    @Test fun conversation_card_explains_stale_state_without_a_refresh_instruction() {
        connect()
        row(1, "stale")
        compose.setContent { HeldTaskCard(model.heldTasks, card) }
        compose.onNodeWithText("Last known state. The hold needs a current check.").assertExists()
        compose.onNodeWithText("Refresh", substring = true).assertDoesNotExist()
    }

    @Test fun answered_card_uses_generic_continuation_even_with_an_assignee() {
        connect()
        val answered = card.copy(stateWire = "answered", assignee = "Engineer")
        compose.setContent { HeldTaskCard(model.heldTasks, answered) }
        compose.onNodeWithText("Waiting on the agent to continue this task.").assertExists()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
    }

    @Test fun progress_shows_distinct_waits_with_reported_stage_owners() {
        connect()
        model.featureProgress.reports[AgentKey(host, agent)] = FeatureReport("current", FeatureSnapshot(
            revision = 1, observedAt = 100, features = listOf(Feature("f1", "Quiet decisions", listOf(
                FeatureStage("Build", "Engineer", "Active", "team", "Waiting on CI"),
                FeatureStage("Review", "Reviewer", "Queued", "scheduled", "Waiting for a slot"),
                FeatureStage("Ship", null, null, null, null),
            ))),
        ))
        compose.setContent { FeatureProgressScreen(model, "$host/$agent", back = {}, now = 110) }
        compose.onAllNodesWithText("CURRENT WAIT").assertCountEquals(2)
        compose.onNodeWithText("Stage owner: Engineer").assertExists()
        compose.onNodeWithText("Stage owner: Reviewer").assertExists()
        compose.onNodeWithText("Who can act", substring = true).assertDoesNotExist()
        compose.onNodeWithText("active tasks", substring = true).assertDoesNotExist()
        compose.onNodeWithText("ready to merge", substring = true).assertDoesNotExist()
    }

    @Test fun offline_conversation_card_shows_last_known_state_after_disconnect() {
        connect()
        row(1, "current")
        assertTrue(model.quietDecisions.refresh(host, agent))
        status("current")
        compose.setContent { HeldTaskCard(model.heldTasks, card) }
        compose.runOnIdle {
            model.links.remove(host)
            model.quietDecisions.ended(host)
            model.needsYou.ended(host)
        }
        compose.onNodeWithText("Offline · last known state. Connect to mac to check it.").assertExists()
        compose.onNodeWithText("Checking this hold with mac…").assertDoesNotExist()
        compose.onNodeWithText("Resume task").assertDoesNotExist()
    }
}
