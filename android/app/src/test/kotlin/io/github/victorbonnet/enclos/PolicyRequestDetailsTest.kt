package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The policy request page's details and decisions, drawn by [PolicyRequestDetails] and [PolicyDecisions]
 * (`docs/spec.md`, the sandbox policy request): the same words, links and controls whether the real
 * [PolicyRequestScreen] gives them the model's state or a probe gives them synthetic state. Synthetic
 * requests only; no decision, close or question is sent: the decisions are checked with their callbacks
 * recorded, not the model's. Phone-sized scrolling is exercised in `PolicyRequestLayoutTest`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h2000dp")
class PolicyRequestDetailsTest {
    @get:Rule val compose = createComposeRule()

    private val host = "test-host"
    private val request = PolicyRequest(
        host, "fixture-1", "lab", "lab/worker", "c1", "network", "api.example.test", false,
        "Connect to api.example.test:443", 1_700_000_000, "pending", "Allow network access to api.example.test", false,
        "fixture-1", true, "Fetch a dependency", "api.example.test",
    )
    private val worker = Agent(host, "lab/worker", "hermes", emptyList(), displayName = "Worker")

    private fun screen(shown: PolicyRequest, listed: Boolean = true, holds: Boolean = true, asked: MutableList<String>, opened: MutableList<String>, body: (AppModel) -> Unit) {
        val model = fixtureModel()
        try {
            FakeBridge().attach(model, host, files = false)
            model.paired.add(fixtureHost(host))
            if (listed) model.agents.add(worker)
            if (holds) model.conversations.add(Conversation(host, "lab/worker", "c1"))
            model.approvals[shown.key] = shown
            compose.setContent {
                EnclosTheme(dark = false) {
                    PolicyRequestScreen(model, shown.key, back = {}, openChat = { opened += it }, ask = { asked += it }, insets = WindowInsets(bottom = 24.dp))
                }
            }
            compose.waitForIdle()
            body(model)
        } finally {
            model.endFixture()
        }
    }

    @Test fun the_screen_asks_the_agent_that_asked_and_opens_its_conversation() {
        val asked = mutableListOf<String>()
        val opened = mutableListOf<String>()
        screen(request, asked = asked, opened = opened) {
            compose.onNodeWithText("Worker · lab sandbox · test-host").assertExists()
            compose.onNodeWithText(POLICY_ASK_NOTE).assertExists()
            compose.onNode(hasText("Ask Worker why") and hasClickAction()).performScrollTo().performClick()
            compose.onNode(hasText("Open conversation") and hasClickAction()).performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(listOf("test-host/lab/worker"), asked)
            assertEquals(listOf("c1"), opened)
        }
    }

    @Test fun no_conversation_link_when_the_phone_does_not_hold_it() {
        screen(request, holds = false, asked = mutableListOf(), opened = mutableListOf()) {
            compose.onNodeWithText("Ask Worker why").assertExists()
            compose.onNodeWithText("Open conversation").assertDoesNotExist()
        }
    }

    @Test fun an_agent_the_phone_does_not_list_is_named_and_not_asked() {
        screen(request, listed = false, holds = false, asked = mutableListOf(), opened = mutableListOf()) {
            compose.onNodeWithText("why, this phone needs to list it: it was removed, or its host has not listed it yet.", substring = true).assertExists()
            compose.onNode(hasText("why", substring = true) and hasClickAction()).assertDoesNotExist()
        }
    }

    @Test fun a_proxy_refusal_asks_the_first_listed_agent_when_none_wrote() {
        val asked = mutableListOf<String>()
        screen(request.copy(agent = "", conversation = null), holds = false, asked = asked, opened = mutableListOf()) {
            compose.onNodeWithText("The proxy records this for the sandbox; it cannot identify which agent tried it.").assertExists()
            compose.onNodeWithText("No agent of lab has a message here yet: this asks the first listed; you can pick another before sending.").assertExists()
            compose.onNode(hasText("Ask Worker why") and hasClickAction()).performScrollTo().performClick()
            compose.waitForIdle()
            assertEquals(listOf("test-host/lab/worker"), asked)
        }
    }

    @Test fun a_failed_request_offers_no_question() {
        screen(request.copy(state = "failed"), asked = mutableListOf(), opened = mutableListOf()) {
            compose.onNode(hasText("why", substring = true) and hasClickAction()).assertDoesNotExist()
            compose.onNodeWithText("To ask", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Decision needs review on the host").assertExists()
            compose.onNodeWithText("Open conversation").assertExists()
        }
    }

    @Test fun a_proxy_refusal_names_the_agent_with_the_newest_message() {
        compose.setContent {
            EnclosTheme(dark = false) {
                Column {
                    PolicyRequestDetails(request.copy(agent = "", conversation = null), agentLabel = { "Worker" }, asked = worker,
                        askedWrote = true, ask = {}, openConversation = null)
                }
            }
        }
        compose.onNodeWithText("This asks the agent of lab with the newest message here; you can pick another before sending.").assertExists()
    }

    /** Which control the decisions call, and only from an enabled one. */
    @Test fun the_decisions_call_back_only_from_enabled_controls() {
        val calls = mutableListOf<String>()
        var live by mutableStateOf(true)
        var closable by mutableStateOf(true)
        var operation by mutableStateOf<PolicyRequestAction?>(null)
        compose.setContent {
            EnclosTheme(dark = false) {
                Column {
                    PolicyDecisions(request, operation, live, closable, error = null, consentReviewed = true,
                        decide = { calls += if (it) "approve" else "deny" }, close = { calls += "close" })
                }
            }
        }
        compose.onNodeWithText("Approve").assertIsEnabled().performClick()
        compose.onNodeWithText("Deny").assertIsEnabled().performClick()
        compose.onNodeWithText("Close request").assertIsEnabled().performClick()
        compose.waitForIdle()
        assertEquals(listOf("approve", "deny", "close"), calls)

        calls.clear()
        compose.runOnIdle { closable = false }
        compose.onNodeWithText("Close request").assertIsNotEnabled().performClick()
        compose.onNodeWithText("This host cannot close requests yet.").assertExists()
        compose.onNodeWithText("Approve").assertIsEnabled()

        compose.runOnIdle { closable = true; live = false }
        compose.onNodeWithText("Approve").assertIsNotEnabled().performClick()
        compose.onNodeWithText("Deny").assertIsNotEnabled().performClick()
        compose.onNodeWithText("Close request").assertIsNotEnabled().performClick()
        compose.onNodeWithText("Reconnect to test-host and sync to respond.").assertExists()

        compose.runOnIdle { operation = PolicyRequestAction.Approve }
        compose.onNodeWithText("Saving decision…").assertIsNotEnabled()
        compose.onNodeWithText("Deny").assertIsNotEnabled()
        compose.onNodeWithText("Close request").assertIsNotEnabled()

        compose.runOnIdle { operation = PolicyRequestAction.Close; live = true }
        compose.onNodeWithText("Closing request…").assertIsNotEnabled()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun a_decision_in_flight_offline_says_to_reconnect_to_check_it() {
        compose.setContent {
            EnclosTheme(dark = false) {
                Column {
                    PolicyDecisions(request.copy(state = "applying"), operation = null, live = false, closable = true, error = "Nothing was sent.",
                        decide = {}, close = {})
                }
            }
        }
        compose.onNodeWithText("Saving decision…").assertIsNotEnabled()
        compose.onNodeWithText("Reconnect to test-host and sync to check the decision.").assertExists()
        compose.onNodeWithText("Close request").assertDoesNotExist()
        compose.onNodeWithText("Nothing was sent.").assertExists()
    }

    // A scope the host says the phone cannot approve (issue #244): a synthetic request with a concrete host reason.
    private val unavailableReason = "Host step 244: widening lab's network policy needs the host operator; run the policy edit on test-host."
    private val unavailable = request.copy(available = false, reason = unavailableReason, change = "")

    /** The generic explanation and the host's reason, each once; no Approve, no review gate and no Ask why. */
    private fun assertUnavailableExplained() {
        compose.onAllNodesWithText(POLICY_CANNOT_APPROVE).assertCountEquals(1)
        compose.onAllNodesWithText(unavailableReason).assertCountEquals(1)
        compose.onNodeWithText("What approval changes").assertDoesNotExist()
        listOf("Approve", "Approve & restart").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText(POLICY_REVIEW_REQUIRED).assertDoesNotExist()
        compose.onNode(hasText("why", substring = true) and hasClickAction()).assertDoesNotExist()
    }

    /**
     * An unavailable request with this phone's Deny in flight while the host still says pending: the explanation and
     * reason stay, Approve never appears, the in-flight decision and Deny are disabled, and no state change or
     * recomposition calls a decision, Close, Ask or Open. Deny stays behind the ordinary gates (answerable, live, busy).
     */
    @Test fun an_unavailable_request_being_denied_keeps_its_explanation_and_calls_nothing() {
        val calls = mutableListOf<String>()
        var shown by mutableStateOf(unavailable)
        var live by mutableStateOf(true)
        var reviewed by mutableStateOf(false)
        var answerable by mutableStateOf(true)
        var operation by mutableStateOf<PolicyRequestAction?>(null)
        compose.setContent {
            EnclosTheme(dark = false) {
                Column {
                    PolicyRequestDetails(shown, agentLabel = { "Worker" }, asked = worker, askedWrote = true,
                        ask = { calls += "ask" }, openConversation = { calls += "open" })
                    PolicyDecisions(shown, operation, live, closable = true, error = null,
                        decide = { calls += if (it) "approve" else "deny" }, consentReviewed = reviewed,
                        answerable = answerable) { calls += "close" }
                }
            }
        }
        // Pending, live, answerable: only Deny, enabled whether or not the consent was reviewed.
        assertUnavailableExplained()
        compose.onNodeWithText("Deny").assertIsEnabled()
        compose.onNodeWithText("Close request").assertIsEnabled()
        compose.onNodeWithText("Open conversation →").assertExists()
        compose.runOnIdle { reviewed = true }
        assertUnavailableExplained()
        compose.onNodeWithText("Deny").assertIsEnabled()

        // This phone's Deny in flight, the request still pending on the host.
        compose.runOnIdle { operation = PolicyRequestAction.Deny }
        assertUnavailableExplained()
        compose.onNodeWithText("Saving decision…").assertIsNotEnabled().performClick()
        compose.onNodeWithText("Deny").assertIsNotEnabled().performClick()
        compose.onNodeWithText("Close request").assertIsNotEnabled().performClick()

        // A new revision of the same pending request, the host going stale, and review reset: nothing changes that.
        compose.runOnIdle { shown = unavailable.copy(revision = "fixture-2"); live = false; reviewed = false }
        assertUnavailableExplained()
        compose.onNodeWithText("Saving decision…").assertIsNotEnabled()
        compose.onNodeWithText("Deny").assertIsNotEnabled()
        compose.onNodeWithText("Reconnect to test-host and sync to respond.").assertExists()
        compose.runOnIdle { live = true; reviewed = true }
        assertUnavailableExplained()
        compose.onNodeWithText("Deny").assertIsNotEnabled()

        // Not answerable (consent and decisions cannot show whole at once): no Deny at all, the saving status stays.
        compose.runOnIdle { answerable = false }
        assertUnavailableExplained()
        compose.onNodeWithText("Saving decision…").assertExists()
        compose.onNodeWithText("Deny").assertDoesNotExist()
        // Nothing in flight, still not answerable: still no Deny; Close request is back.
        compose.runOnIdle { operation = null }
        assertUnavailableExplained()
        compose.onNodeWithText("Saving decision…").assertDoesNotExist()
        compose.onNodeWithText("Deny").assertDoesNotExist()
        compose.onNodeWithText("Close request").assertIsEnabled()
        // Answerable but not live: Deny shows, disabled.
        compose.runOnIdle { answerable = true; live = false }
        assertUnavailableExplained()
        compose.onNodeWithText("Deny").assertIsNotEnabled().performClick()
        compose.waitForIdle()
        assertEquals(emptyList<String>(), calls)
    }

    /**
     * The real screen (the reduced page in this tall window) with this phone's Deny of an unavailable request in
     * flight: the explanation and reason stay, no decision is offered, Close request and Open conversation are
     * disabled, and nothing is sent or routed as the model's state changes under it.
     */
    @Test fun the_screen_saving_a_deny_of_an_unavailable_request_explains_it_and_calls_nothing() {
        val asked = mutableListOf<String>()
        val opened = mutableListOf<String>()
        val backs = mutableListOf<String>()
        val model = fixtureModel()
        val bridge = FakeBridge()
        try {
            bridge.attach(model, host, files = false)
            model.paired.add(fixtureHost(host))
            model.agents.add(worker)
            model.conversations.add(Conversation(host, "lab/worker", "c1"))
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[host] = setOf("approval.close")
            model.approvalsFresh[host] = true
            model.approvals[unavailable.key] = unavailable
            model.pendingApprovalActions[unavailable.key] = PendingPolicyRequestAction("m-deny", PolicyRequestAction.Deny)
            compose.setContent {
                EnclosTheme(dark = false) {
                    PolicyRequestScreen(model, unavailable.key, back = { backs += "back" }, openChat = { opened += it },
                        ask = { asked += it }, insets = WindowInsets(bottom = 24.dp))
                }
            }
            compose.waitForIdle()
            fun assertSaving() {
                compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Saving decision")
                assertUnavailableExplained()
                compose.onNodeWithText(unavailableReason).performScrollTo().assertIsDisplayed()
                compose.onNode(hasText("Deny") and hasClickAction()).assertDoesNotExist()
                compose.onNode(hasText("Close request") and hasClickAction()).performScrollTo().assertIsNotEnabled().performClick()
                compose.onNodeWithText(POLICY_SAVING_WAIT).assertExists()
                compose.onNode(hasText("Open conversation") and hasClickAction()).performScrollTo().assertIsNotEnabled().performClick()
            }
            assertSaving()
            // Stale on the host: still saving, and it says how to check the decision.
            compose.runOnIdle { model.approvalsFresh[host] = false }
            assertSaving()
            compose.onNodeWithText("Reconnect to $host and sync to check the decision.").assertExists()
            // Fresh again, with a new revision of the same pending request.
            compose.runOnIdle {
                model.approvalsFresh[host] = true
                model.approvals[unavailable.key] = unavailable.copy(revision = "fixture-2")
            }
            assertSaving()
            // Nothing in flight any more and still pending: Deny alone comes back, behind the ordinary gates.
            compose.runOnIdle { model.pendingApprovalActions.remove(unavailable.key) }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Pending · connected and freshly synced")
            assertUnavailableExplained()
            compose.onNode(hasText("Deny") and hasClickAction()).assertIsDisplayed().assertIsEnabled()
            compose.runOnIdle {
                assertEquals(emptyList<String>(), asked)
                assertEquals(emptyList<String>(), opened)
                assertEquals(emptyList<String>(), backs)
                assertTrue(bridge.types().isEmpty())
            }
        } finally {
            model.endFixture()
        }
    }
}
