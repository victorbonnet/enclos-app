package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class InboxStatusTest {
    @get:Rule val compose = createComposeRule()

    private fun today(hour: Int, minute: Int = 0) =
        LocalDate.now().atTime(hour, minute).atZone(ZoneId.systemDefault()).toEpochSecond()

    private fun up(name: String, checkedAt: Long? = today(9, 14)) = InboxHost(name, connected = true, current = true, checkedAt = checkedAt)

    @Test fun nothing_needs_you_is_said_only_when_every_host_was_checked() {
        assertNull("the Inbox's own empty state says no host is paired", inboxStatus(emptyList(), 0))
        assertEquals(
            InboxStatus(InboxState.Clear, "Nothing needs you · 2 hosts connected · checked 09:14"),
            inboxStatus(listOf(up("mac"), up("pi", today(9, 20))), 0),
        )
        val others = listOf(
            InboxHost("pi", connected = false, current = false, lostAt = today(2)),
            InboxHost("pi", connected = false, current = false),
            InboxHost("pi", connected = true, current = false),
            up("pi").copy(incomplete = true),
        )
        for (other in others) {
            assertFalse("$other", inboxStatus(listOf(up("mac"), other), 0)!!.text.contains("Nothing needs you"))
        }
    }

    @Test fun an_unreachable_host_is_named_with_since_when_and_can_be_tried_again() {
        val pi = InboxHost("pi", connected = false, current = false, lostAt = today(2), checkedAt = today(1, 58))
        assertEquals(
            InboxStatus(InboxState.Unreachable, "pi unreachable since 02:00, requests may be missing · last checked 01:58", listOf("pi")),
            inboxStatus(listOf(up("mac"), pi), 3),
        )
        val both = inboxStatus(listOf(pi.copy(name = "mac", lostAt = today(3), checkedAt = null), pi), 0)!!
        assertEquals("mac, pi unreachable since 02:00, requests may be missing", both.text)
        assertEquals(listOf("mac", "pi"), both.reconnect)
    }

    @Test fun connecting_checking_waiting_and_paused_each_say_so() {
        val down = InboxHost("pi", connected = false, current = false)
        assertEquals("Connecting to pi…", inboxStatus(listOf(up("mac"), down), 0)!!.text)
        assertEquals("Checking pi…", inboxStatus(listOf(down.copy(connected = true)), 0)!!.text)
        assertEquals("1 request needs you · 1 host connected · checked 09:14", inboxStatus(listOf(up("mac")), 1)!!.text)
        val paused = inboxStatus(listOf(up("mac").copy(paused = true)), 0)!!
        assertEquals(InboxState.Paused, paused.state)
        assertEquals("Nothing needs you · 1 host connected · mac paused · checked 09:14", paused.text)
        assertEquals("Requests on mac may be incomplete · last checked 09:14", inboxStatus(listOf(up("mac").copy(incomplete = true)), 0)!!.text)
        assertEquals("Requests on mac may be incomplete · mac paused · last checked 09:14", inboxStatus(listOf(up("mac").copy(incomplete = true, paused = true)), 0)!!.text)
    }

    @Test fun lost_time_survives_leaving_and_failed_reconnect_until_that_host_recovers() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("checks-test", Context.MODE_PRIVATE)
        var now = 900L
        val checks = HostChecks(prefs) { now }
        checks.lost("mac")
        now = 960
        checks.left()
        checks.lost("mac") // Foreground reconnect also fails; keep the original outage time.
        checks.lost("pi")
        assertEquals(900L, checks.lost["mac"])
        assertEquals(960L, checks.lost["pi"])

        now = 1020
        checks.heard("mac", current = true)
        assertNull("successful recovery clears only this host", checks.lost["mac"])
        assertEquals("another host remains unreachable", 960L, checks.lost["pi"])
    }

    @Test fun checks_are_kept_across_starts_and_leaving_preserves_unreachable_hosts() {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("checks-test", Context.MODE_PRIVATE)
        var now = 600L
        val checks = HostChecks(prefs) { now }
        checks.heard("mac", current = false)
        assertNull("a list not yet whole is no check", checks.checked["mac"])
        checks.heard("mac", current = true)
        now = 900
        checks.lost("mac")
        now = 960
        checks.lost("mac")
        assertEquals("since the first failure", 900L, checks.lost["mac"])
        checks.left()
        assertEquals("leaving the screen does not erase the host's outage", 900L, checks.lost["mac"])
        assertEquals(600L, HostChecks(prefs) { now }.checked["mac"])
        checks.lost("mac")
        checks.heard("mac", current = true)
        assertTrue("it answered", checks.lost.isEmpty())
        assertEquals(960L, checks.checked["mac"])
        checks.forget("mac")
        assertTrue(HostChecks(prefs) { now }.checked.isEmpty())
    }

    @Test fun a_connected_legacy_host_without_a_request_list_is_unverified() {
        val model = fixtureModel()
        try {
            model.paired.add(fixtureHost("mac"))
            FakeBridge().attach(model, "mac")
            assertEquals(InboxStatus(InboxState.Incomplete, "Requests on mac may be incomplete"), model.inboxStatus())
            assertFalse(model.requestsCurrent("mac"))
        } finally {
            model.endFixture()
        }
    }

    @Test fun the_inbox_tells_an_unreachable_host_from_a_complete_empty_list() {
        val model = fixtureModel()
        try {
            model.paired.add(fixtureHost("mac"))
            FakeBridge().attach(model, "mac")
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")["mac"] = setOf("open_items")
            assertEquals(InboxState.Connecting, model.inboxStatus()?.state)
            model.receive("mac", message("open_items", "revision" to 1, "reset" to true, "complete" to true, "items" to JSONArray()))
            assertEquals(InboxState.Clear, model.inboxStatus()?.state)
            compose.setContent {
                EnclosTheme(dark = false) {
                    InboxScreen(model, "", unreadOnly = false, archivedOnly = false, open = {}, start = {}, openAgent = {}, openRoutines = {}, pair = {}, openApproval = {})
                }
            }
            compose.onNodeWithText("Nothing needs you · 1 host connected").assertIsDisplayed()
            compose.onNodeWithContentDescription("Inbox status: Nothing needs you, 1 host connected").assertExists()
            compose.runOnIdle {
                model.links["mac"] = HostLink.Ended("fixture offline")
                model.hostChecks.lost("mac")
            }
            compose.onNodeWithText("mac unreachable since", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Nothing needs you", substring = true).assertDoesNotExist()
            compose.onNodeWithText("Reconnect").assertIsDisplayed()
        } finally {
            model.endFixture()
        }
    }

    @Test fun reconnect_names_the_hosts_it_tries() {
        var tried = emptyList<String>()
        compose.setContent {
            EnclosTheme(dark = false) { InboxStatusLine(InboxStatus(InboxState.Unreachable, "pi unreachable", listOf("pi"))) { tried = it } }
        }
        compose.onNodeWithText("Reconnect").performClick()
        compose.runOnIdle { assertEquals(listOf("pi"), tried) }
    }
}
