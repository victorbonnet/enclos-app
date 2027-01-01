package io.github.victorbonnet.enclos

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        // Held cards are shown once written.
        model.flushSaving()
    }

    @After fun close() {
        if (::model.isInitialized) model.endFixture()
    }

    private fun row(indexRevision: Int, availability: String?, cardRevision: Int = 3, owner: WaitsOn = WaitsOn.Person) {
        val item = OpenItem(host, card.task, "held_task", agent, card.conversation, card.title, card.since,
            expired = false, version = "held:$cardRevision", availability = availability, ownershipUnknown = owner == WaitsOn.Unknown)
        model.receive(host, message("open_items", "revision" to indexRevision, "reset" to true,
            "complete" to true, "items" to JSONArray().put(item.json())))
    }

    private fun status(availability: String, resume: Boolean = false) {
        val request = bridge.ofType("held_tasks.status").last()
        model.receive(host, message("held_tasks.status", "of" to request.getString("id"),
            "agent" to agent, "availability" to availability, "resume" to resume))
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

    @Test fun background_sync_keeps_composed_answer_controls_and_blocks_actions() {
        connect()
        row(1, "current")
        showSheet()
        val choice = compose.onNodeWithText("Cap at five minutes")
        val ownWords = compose.onNodeWithText("Answer in your own words")
        choice.assertDoesNotExist()
        ownWords.assertDoesNotExist()
        compose.onNodeWithText("Checking this hold with mac…").assertExists()

        compose.runOnIdle { status("current", resume = true) }
        choice.assertIsEnabled()
        ownWords.performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performScrollTo().performTextInput("Keep my draft")
        val field = compose.onNodeWithText("Keep my draft")
        val fieldId = field.fetchSemanticsNode().id
        val choiceId = choice.fetchSemanticsNode().id
        val send = compose.onNodeWithText("Send")
        send.assertIsEnabled()

        compose.runOnIdle {
            assertTrue(model.heldTasks.canResume(card))
            model.receive(host, message("synced"))
            assertEquals(2, bridge.ofType("held_tasks.status").size)
            assertActionsBlocked()
        }
        compose.onNodeWithText("Checking this hold with mac…").assertExists()
        choice.assertIsNotEnabled()
        field.assertIsNotEnabled()
        send.assertIsNotEnabled()
        compose.onNodeWithText("Details").performScrollTo().performClick()
        compose.onNodeWithText("Resume task").assertDoesNotExist()
        assertEquals(fieldId, field.fetchSemanticsNode().id)
        assertEquals(choiceId, choice.fetchSemanticsNode().id)

        compose.runOnIdle { status("current", resume = true) }
        choice.assertIsEnabled()
        field.assertIsEnabled()
        send.assertIsEnabled()
        compose.onNodeWithText("Resume task").assertIsEnabled()
        assertEquals(fieldId, field.fetchSemanticsNode().id)

        compose.runOnIdle { model.receive(host, message("synced")) }
        choice.assertIsNotEnabled()
        compose.runOnIdle { status("unknown", resume = true) }
        choice.assertDoesNotExist()
        field.assertDoesNotExist()
        send.assertDoesNotExist()
        compose.onNodeWithText("Resume task").assertDoesNotExist()
        compose.runOnIdle { assertActionsBlocked() }
    }

    @Test fun unknown_availability_and_owner_offer_live_recovery_without_a_card() {
        connect()
        model.heldTasks.cards.remove(card.key)
        row(1, "unknown", owner = WaitsOn.Unknown)
        checkUnknownAvailabilityRecovery()
    }

    @Test fun unknown_availability_and_owner_offer_live_recovery_with_a_card() {
        connect()
        row(1, "unknown", owner = WaitsOn.Unknown)
        checkUnknownAvailabilityRecovery()
    }

    @Test fun a_missing_ask_is_only_described_as_current_after_the_owner_and_state_are_verified() {
        connect()
        val noAsk = card.copy(ask = null, revision = 4)
        assertTrue(model.heldTasks.merge(noAsk))
        row(1, "current", cardRevision = 4, owner = WaitsOn.Unknown)
        showSheet()
        compose.runOnIdle { status("current", resume = true) }
        compose.onNodeWithText("Ownership not reported").assertExists()
        compose.onNodeWithText("No answer or Resume is available.").assertExists()
        compose.onNodeWithText("Refresh").assertIsEnabled()
        compose.onNodeWithText(HELD_NO_QUESTION).assertDoesNotExist()
        compose.onNodeWithText(ASK_AGENT).assertDoesNotExist()
        compose.onNodeWithText("Resume task").assertDoesNotExist()

        compose.runOnIdle { row(2, "current", cardRevision = 4) }
        compose.onNodeWithText(HELD_NO_QUESTION).assertDoesNotExist()
        compose.runOnIdle { status("current") }
        compose.onNodeWithText(HELD_NO_QUESTION).assertExists()
        compose.onNodeWithText(ASK_AGENT).assertIsEnabled()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
    }

    @Test fun a_hold_of_unknown_owner_keeps_view_task_and_dismiss_in_view() {
        // Nothing to answer or resume: the person can still look at it or set it aside (enclos ADR 0095).
        connect()
        assertTrue(model.heldTasks.merge(card.copy(ask = null, revision = 4)))
        row(1, "current", cardRevision = 4, owner = WaitsOn.Unknown)
        showSheet()
        compose.runOnIdle { status("current") }
        compose.onNodeWithText("No answer or Resume is available.").assertExists()
        compose.onNodeWithText("View task").assertExists()
        compose.onNodeWithText("Dismiss reminder").assertExists()

        // A person's hold keeps them under Details, below its answer.
        compose.runOnIdle { row(2, "current", cardRevision = 4) }
        compose.onNodeWithText("View task").assertDoesNotExist()
        compose.onNodeWithText("Dismiss reminder").assertDoesNotExist()
        compose.onNodeWithText("Details").performScrollTo().performClick()
        compose.onNodeWithText("View task").assertExists()
        compose.onNodeWithText("Dismiss reminder").assertExists()
    }

    @Test fun a_question_attachment_stays_above_the_actions_when_an_unknown_owner_becomes_the_person() {
        // This host does not advertise question attachments, so the named row shows and nothing is fetched.
        connect()
        val file = Attachment("held-notes", "application/pdf", "review-notes.pdf", 1024)
        assertTrue(model.heldTasks.merge(card.copy(ask = card.ask!!.copy(attachments = listOf(file)), revision = 4)))
        model.flushSaving()
        row(1, "current", cardRevision = 4, owner = WaitsOn.Unknown)
        showSheet()
        compose.runOnIdle { status("current") }
        compose.onNodeWithText("Ownership not reported").assertExists()
        compose.onNodeWithText("No answer or Resume is available.").assertExists()
        compose.onNodeWithText("Cap at five minutes").assertDoesNotExist()
        compose.onNodeWithText("Answer in your own words").assertDoesNotExist()
        assertInOrder("review-notes.pdf", "View task", "Dismiss reminder", "Details")
        compose.onNodeWithText("Task t_1").assertDoesNotExist()

        // The person's hold offers its answer below the attachment and folds the other actions.
        compose.runOnIdle { row(2, "current", cardRevision = 4) }
        compose.runOnIdle { status("current") }
        compose.onNodeWithText("Ownership not reported").assertDoesNotExist()
        compose.onNodeWithText("No answer or Resume is available.").assertDoesNotExist()
        compose.onNodeWithText("Cap at five minutes").assertIsEnabled()
        compose.onNodeWithText("Answer in your own words").assertIsEnabled()
        assertInOrder("review-notes.pdf", "Cap at five minutes", "Answer in your own words", "Details")
        compose.onNodeWithText("View task").assertDoesNotExist()
        compose.onNodeWithText("Dismiss reminder").assertDoesNotExist()

        compose.onNodeWithText("Details").performScrollTo().performClick()
        assertInOrder("review-notes.pdf", "Cap at five minutes", "Hide details", "Task t_1", "View task", "Dismiss reminder")
        compose.runOnIdle {
            assertTrue(bridge.ofType("attachment.get").isEmpty())
            assertTrue(bridge.ofType("held_task.answer").isEmpty())
        }
    }

    /** Each of [texts] is shown once, in this order, both in the semantics tree and down the sheet. */
    private fun assertInOrder(vararg texts: String) {
        val expected = texts.map { compose.onNodeWithText(it).fetchSemanticsNode().id }
        val nodes = compose.onAllNodes(texts.map { hasText(it) }.reduce { a, b -> a or b }).fetchSemanticsNodes()
        assertEquals(expected, nodes.map { it.id })
        // Unclipped positions: part of the sheet can be scrolled out of view.
        assertTrue(nodes.zipWithNext().all { (above, below) ->
            above.positionInRoot.y + above.size.height <= below.positionInRoot.y
        })
    }

    @Test fun unknown_availability_on_a_stale_index_offers_live_recovery_without_a_card() {
        connect()
        model.heldTasks.cards.remove(card.key)
        row(1, "unknown")
        model.receive(host, message("open_items", "revision" to 2, "reset" to true,
            "complete" to true, "unavailable" to true))
        checkUnknownAvailabilityRecovery()
    }

    @Test fun unknown_availability_and_revision_mismatch_offer_live_recovery() {
        connect(answers = false)
        row(1, "unknown", cardRevision = 2)
        checkUnknownAvailabilityRecovery()
    }

    private fun checkUnknownAvailabilityRecovery() {
        showSheet()
        compose.runOnIdle {
            status("current", resume = true)
            bridge.frames.clear()
        }
        compose.onNodeWithText("mac did not report the state of this hold.").assertExists()
        compose.onNodeWithText("Cap at five minutes").assertDoesNotExist()
        compose.onNodeWithText("Resume task").assertDoesNotExist()
        val refresh = compose.onNodeWithText("Refresh")
        refresh.assertIsEnabled().performClick()
        compose.onNodeWithText("Refreshing…").assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(bridge.ofType("sync").single().getBoolean("open_items"))
            assertEquals(agent, bridge.ofType("held_tasks.status").single().getString("agent"))
            assertActionsBlocked()
            model.links.remove(host)
            model.quietDecisions.ended(host)
            model.needsYou.ended(host)
        }
        refresh.assertDoesNotExist()
        compose.onNodeWithText("Refreshing…").assertDoesNotExist()
        compose.runOnIdle { assertActionsBlocked() }
    }

    private fun assertActionsBlocked() {
        assertNull(model.heldTasks.answer(card, HeldTaskAnswer.Choice(0)))
        assertNull(model.heldTasks.answer(card, HeldTaskAnswer.Text("Keep my draft")))
        assertNull(model.heldTasks.answer(card, HeldTaskAnswer.Agent))
        assertNull(model.heldTasks.resume(card))
        assertTrue(bridge.ofType("held_task.answer").isEmpty())
        assertTrue(bridge.ofType("held_task.resume").isEmpty())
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

    @Test fun inbox_keeps_home_access_without_listing_answered_tasks() {
        connect()
        val home = Conversation(host, agent, card.conversation, home = true)
        val answered = card.copy(stateWire = "answered", revision = 4)
        model.conversations.add(home)
        model.agents.add(Agent(host, agent, "hermes", emptyList(), displayName = "Backoff agent"))
        assertTrue(model.heldTasks.merge(answered))
        model.flushSaving()
        var opened: String? = null

        compose.setContent {
            InboxScreen(
                model, query = "", unreadOnly = false, archivedOnly = false,
                open = { opened = it }, start = {}, openAgent = {}, openRoutines = {}, pair = {}, openApproval = {},
            )
        }

        compose.onNodeWithText("Answered · waiting on the agent").assertDoesNotExist()
        compose.onNodeWithText("Cap the backoff?").assertDoesNotExist()
        compose.onNodeWithText("Agents").assertExists()
        compose.onNodeWithText("Backoff agent").performClick()
        compose.runOnIdle {
            assertEquals(home.id, opened)
            assertEquals(listOf(answered), model.heldTasks.unlinked(home, emptySet()))
        }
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
