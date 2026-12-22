package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.ZoneId

/**
 * Component-only checks of the Inbox's status, on synthetic inputs: the pure [inboxStatus] on
 * hand-made [InboxHost] values, the [InboxStatusLine] composable with a fake reconnect lambda,
 * and, for the complete-empty and distinct-conversation controls, a standalone [NeedsYou] index
 * with fake lambdas plus the pure [DecisionAlerts.waiting] and [DecisionAlerts.holds].
 *
 * None of it pairs a host, opens a bridge, builds an AppModel or Activity, or posts or cancels a
 * notification. The synthetic hosts do not prove that a real host is paired, connected or
 * current; the reconnect lambda does not prove a reconnection is made; and the [NeedsYou] checks
 * stop at the list handed to its `changed` callback and the notification ids the pure helpers
 * derive from it: AppModel's freshness gate on that callback and the NotificationManager
 * cancellation it drives are not exercised here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class InboxStatusScenarioTest {
    @get:Rule val compose = createComposeRule()

    private val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
    private val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
    private val noLiveRegion = SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion)

    private fun today(hour: Int, minute: Int = 0) =
        LocalDate.now().atTime(hour, minute).atZone(ZoneId.systemDefault()).toEpochSecond()

    /** Connected, its list whole, never checked: so no "checked" time in the text. */
    private fun complete(name: String) = InboxHost(name, connected = true, current = true)
    private fun incomplete(name: String) = complete(name).copy(incomplete = true)
    private fun unreachable(name: String, lostHour: Int) = InboxHost(name, connected = false, current = false, lostAt = today(lostHour))

    // Synthetic inboxStatus results

    @Test fun complete_incomplete_and_unreachable_give_exact_statuses() {
        assertNull("no host paired: the Inbox's own empty state speaks", inboxStatus(emptyList(), 0))

        assertEquals(InboxStatus(InboxState.Clear, "Nothing needs you · 1 host connected"), inboxStatus(listOf(complete("mac")), 0))
        assertEquals(InboxStatus(InboxState.Clear, "Nothing needs you · 2 hosts connected"), inboxStatus(listOf(complete("mac"), complete("pi")), 0))
        assertEquals(InboxStatus(InboxState.Waiting, "2 requests need you · 2 hosts connected"), inboxStatus(listOf(complete("mac"), complete("pi")), 2))

        assertEquals(InboxStatus(InboxState.Incomplete, "Requests on mac may be incomplete"), inboxStatus(listOf(incomplete("mac")), 0))
        assertEquals(InboxStatus(InboxState.Incomplete, "1 request needs you · Requests on mac may be incomplete"), inboxStatus(listOf(incomplete("mac")), 1))

        assertEquals(
            InboxStatus(InboxState.Unreachable, "pi unreachable since 12:00, requests may be missing", listOf("pi")),
            inboxStatus(listOf(unreachable("pi", 12)), 0),
        )
        assertEquals(
            InboxStatus(InboxState.Unreachable, "mac, pi unreachable since 12:00, requests may be missing", listOf("mac", "pi")),
            inboxStatus(listOf(unreachable("mac", 13), unreachable("pi", 12)), 0),
        )
    }

    @Test fun a_complete_empty_host_beside_a_host_not_ready_never_says_nothing_needs_you_and_names_that_host() {
        assertEquals(
            InboxStatus(InboxState.Incomplete, "Requests on pi may be incomplete"),
            inboxStatus(listOf(complete("mac"), incomplete("pi")), 0),
        )
        assertEquals(
            InboxStatus(InboxState.Unreachable, "pi unreachable since 12:00, requests may be missing", listOf("pi")),
            inboxStatus(listOf(complete("mac"), unreachable("pi", 12)), 0),
        )
        // Unreachable is said before incomplete, and only the unreachable host is offered again.
        assertEquals(
            InboxStatus(InboxState.Unreachable, "pi unreachable since 12:00, requests may be missing", listOf("pi")),
            inboxStatus(listOf(complete("mac"), incomplete("lab"), unreachable("pi", 12)), 0),
        )
        // The control: every host complete and empty is the only clear.
        assertEquals(InboxState.Clear, inboxStatus(listOf(complete("mac"), complete("pi")), 0)!!.state)
    }

    // The composable on those statuses

    @Test fun the_line_shows_each_status_with_one_label_and_offers_reconnect_only_when_unreachable() {
        val clear = inboxStatus(listOf(complete("mac"), complete("pi")), 0)!!
        val partial = inboxStatus(listOf(complete("mac"), incomplete("pi")), 0)!!
        val lost = inboxStatus(listOf(complete("mac"), unreachable("pi", 12)), 0)!!
        val status = mutableStateOf(clear)
        val tried = mutableListOf<List<String>>()
        compose.setContent { EnclosTheme(dark = false) { InboxStatusLine(status.value) { tried += it } } }

        compose.onNodeWithText("Nothing needs you · 2 hosts connected").assertExists()
        compose.onNodeWithContentDescription("Inbox status: Nothing needs you, 2 hosts connected").assert(noLiveRegion)
        compose.onNodeWithText("Reconnect").assertDoesNotExist()
        compose.onNodeWithText("Reconnect all").assertDoesNotExist()

        compose.runOnIdle { status.value = partial }
        compose.onNodeWithText("Requests on pi may be incomplete").assertExists()
        compose.onNodeWithContentDescription("Inbox status: Requests on pi may be incomplete").assert(noLiveRegion)
        compose.onNodeWithText("Nothing needs you", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Reconnect").assertDoesNotExist()
        compose.onNodeWithText("Reconnect all").assertDoesNotExist()

        compose.runOnIdle { status.value = lost }
        compose.onNodeWithText("pi unreachable since 12:00, requests may be missing").assertExists()
        compose.onNodeWithContentDescription("Inbox status: pi unreachable since 12:00, requests may be missing").assert(polite)
        compose.onNodeWithText("Nothing needs you", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Reconnect all").assertDoesNotExist()
        compose.runOnIdle { assertTrue("nothing tried before the person asks", tried.isEmpty()) }
        compose.onNodeWithText("Reconnect").assertHasClickAction().assert(button).performClick()
        compose.runOnIdle { assertEquals(listOf(listOf("pi")), tried) }
    }

    @Test fun reconnect_all_hands_every_unreachable_host_once() {
        val status = inboxStatus(listOf(complete("lab"), unreachable("mac", 13), unreachable("pi", 12)), 0)!!
        val tried = mutableListOf<List<String>>()
        compose.setContent { EnclosTheme(dark = false) { InboxStatusLine(status) { tried += it } } }

        compose.onNodeWithContentDescription("Inbox status: mac, pi unreachable since 12:00, requests may be missing").assert(polite)
        compose.onNodeWithText("Reconnect").assertDoesNotExist()
        compose.onNodeWithText("Reconnect all").assertHasClickAction().assert(button).performClick()
        compose.runOnIdle { assertEquals(listOf(listOf("mac", "pi")), tried) }
    }

    // Complete-empty and distinct conversations, on a standalone NeedsYou index

    private fun decision(id: String, conversation: String) = JSONObject()
        .put("id", id).put("kind", "held_task").put("agent", "lab/main").put("conversation", conversation)
        .put("summary", "Allow a fix?").put("since", 1).put("expired", false)

    private fun frame(revision: Long, vararg items: JSONObject, reset: Boolean = true, complete: Boolean = true) =
        JSONObject().put("revision", revision).put("reset", reset).put("complete", complete).put("items", JSONArray(items))

    private class Index {
        val changes = mutableListOf<Pair<String, List<OpenItem>>>()
        val needsYou = NeedsYou { host, items -> changes += host to items }
        fun ids(host: String) = needsYou.items.values.filter { it.host == host }.map { it.id }.toSet()
    }

    @Test fun a_newer_complete_empty_snapshot_is_fresh_and_settles_every_removed_decision() {
        val index = Index()
        assertTrue("a new index holds no host as fresh", index.needsYou.freshHosts.isEmpty())
        assertTrue(index.needsYou.received("mac", frame(1, decision("a", "conv-a"), decision("b", "conv-b"))))
        assertTrue(index.needsYou.received("pi", frame(1, decision("p", "conv-p"))))
        assertEquals("the complete control starts with both indexed mac decisions", setOf("a", "b"), index.ids("mac"))
        assertEquals("the other host starts with its indexed decision", setOf("p"), index.ids("pi"))
        val initialMac = index.changes.first { it.first == "mac" }.second
        assertEquals(setOf(DecisionAlerts.id("conv-a"), DecisionAlerts.id("conv-b")), DecisionAlerts.waiting(initialMac))
        assertTrue(DecisionAlerts.holds(initialMac))
        index.changes.clear()

        assertTrue(index.needsYou.received("mac", frame(2)))
        assertEquals(true, index.needsYou.freshHosts["mac"])
        assertEquals(emptySet<String>(), index.ids("mac"))
        assertEquals(listOf("mac" to emptyList<OpenItem>()), index.changes)
        assertEquals(emptySet<Int>(), DecisionAlerts.waiting(index.changes.single().second))
        assertFalse("no held decision left: the generic reminder has nothing to hold", DecisionAlerts.holds(index.changes.single().second))
        // The other host is untouched.
        assertEquals(setOf("p"), index.ids("pi"))
        assertEquals(true, index.needsYou.freshHosts["pi"])
    }

    @Test fun an_empty_partial_or_an_older_snapshot_establishes_no_freshness_and_settles_nothing() {
        val index = Index()
        assertTrue(index.needsYou.received("mac", frame(5, decision("a", "conv-a"))))
        // A new connection: freshness is cleared, the kept rows stay.
        index.needsYou.authenticated("mac")
        assertNull(index.needsYou.freshHosts["mac"])
        index.changes.clear()

        assertFalse(index.needsYou.received("mac", frame(1, complete = false)))
        assertNull("an empty partial snapshot is not fresh", index.needsYou.freshHosts["mac"])
        assertEquals(setOf("a"), index.ids("mac"))
        assertTrue(index.changes.isEmpty())

        assertTrue(index.needsYou.received("mac", frame(3, decision("a", "conv-a"))))
        index.changes.clear()
        assertFalse(index.needsYou.received("mac", frame(2)))
        assertFalse(index.needsYou.received("mac", frame(3)))
        assertEquals("an older or equal revision is refused", setOf("a"), index.ids("mac"))
        assertTrue(index.changes.isEmpty())
    }

    @Test fun a_partial_snapshot_after_a_complete_one_keeps_the_complete_list_and_its_freshness() {
        val index = Index()
        assertTrue(index.needsYou.received("mac", frame(1, decision("a", "conv-a"))))
        index.changes.clear()
        assertFalse(index.needsYou.received("mac", frame(2, decision("z", "conv-z"), complete = false)))
        assertEquals("the source keeps a host fresh until it completes another list or ends", true, index.needsYou.freshHosts["mac"])
        assertEquals(setOf("a"), index.ids("mac"))
        assertTrue(index.changes.isEmpty())
    }

    @Test fun settling_one_conversation_keeps_another_conversations_decision_on_the_same_host() {
        val index = Index()
        assertTrue(index.needsYou.received("mac", frame(1, decision("a", "conv-a"), decision("b", "conv-b"))))
        assertTrue(index.needsYou.received("pi", frame(1, decision("p", "conv-a"))))
        assertEquals(setOf("a", "b"), index.ids("mac"))
        assertEquals(setOf("p"), index.ids("pi"))
        val initialMac = index.changes.first { it.first == "mac" }.second
        assertEquals(setOf(DecisionAlerts.id("conv-a"), DecisionAlerts.id("conv-b")), DecisionAlerts.waiting(initialMac))
        assertTrue(DecisionAlerts.holds(initialMac))
        assertEquals(setOf(DecisionAlerts.id("conv-a")), DecisionAlerts.waiting(index.changes.first { it.first == "pi" }.second))
        index.changes.clear()

        // A is settled, B still waits.
        assertTrue(index.needsYou.received("mac", frame(2, decision("b", "conv-b"))))
        assertEquals(setOf("b"), index.ids("mac"))
        val (host, items) = index.changes.single()
        assertEquals("mac", host)
        assertEquals(listOf("b"), items.map { it.id })
        assertEquals(setOf(DecisionAlerts.id("conv-b")), DecisionAlerts.waiting(items))
        assertFalse(DecisionAlerts.id("conv-a") in DecisionAlerts.waiting(items))
        assertTrue("B still holds the host's generic reminder", DecisionAlerts.holds(items))
        // The other host, even with a conversation of the same name, is untouched.
        assertEquals(setOf("p"), index.ids("pi"))
    }

    @Test fun two_decisions_sharing_a_conversation_keep_its_one_notification_while_either_waits() {
        val index = Index()
        assertTrue(index.needsYou.received("mac", frame(1, decision("a1", "conv-a"), decision("a2", "conv-a"))))
        assertEquals(setOf("a1", "a2"), index.ids("mac"))
        val initialMac = index.changes.single().second
        assertEquals(listOf("a1", "a2"), initialMac.map { it.id }.sorted())
        assertEquals(setOf(DecisionAlerts.id("conv-a")), DecisionAlerts.waiting(initialMac))
        assertTrue(DecisionAlerts.holds(initialMac))
        index.changes.clear()

        assertTrue(index.needsYou.received("mac", frame(2, decision("a2", "conv-a"))))
        assertEquals(setOf(DecisionAlerts.id("conv-a")), DecisionAlerts.waiting(index.changes.single().second))

        assertTrue(index.needsYou.received("mac", frame(3)))
        assertEquals(emptySet<Int>(), DecisionAlerts.waiting(index.changes.last().second))
    }
}
