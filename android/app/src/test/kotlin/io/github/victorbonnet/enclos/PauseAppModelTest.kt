package io.github.victorbonnet.enclos

import android.app.Application
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The pause client through the app's real entry points: [AppModel]'s own
 * dispatch of what the bridge sends, its own `sync` request and its main
 * looper's timers, over a synthetic socket ([FakeBridge]).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PauseAppModelTest {
    @get:Rule val compose = createComposeRule()

    private val host = "mac"
    private val s = "coder-lab"
    private lateinit var model: AppModel
    private lateinit var bridge: FakeBridge

    private fun fixture(vararg rows: org.json.JSONObject, revision: Long = 5L) {
        model = fixtureModel()
        bridge = FakeBridge()
        bridge.attach(model, host)
        model.pause.authenticated(host, setOf(PAUSE_CAPABILITY, PAUSE_SUBSET_CAPABILITY))
        model.receive(host, pauseStateFrame(revision, *rows))
    }

    @After fun end() { if (::model.isInitialized) model.endFixture() }

    private fun syncs() = bridge.ofType("sync").size

    @Test
    fun a_conflict_asks_the_host_for_its_state_and_the_retry_carries_the_fresh_revision() {
        fixture(pauseRow(s, paused = false))
        assertTrue(model.pause.pause(host, s))
        val request = bridge.ofType("pause").last()
        assertEquals(5L, request.getLong("revision"))
        val before = syncs()

        model.receive(host, pauseErrorFrame(request.getString("id"), "conflict"))
        assertEquals("one sync asked for", before + 1, syncs())
        assertNull("the conflict is not the bridge's word", model.said[host])

        // The sync's pause.state: the CLI paused it meanwhile.
        model.receive(host, pauseStateFrame(9L, pauseRow(s, paused = true)))
        assertTrue(model.pause.resume(host, s))
        assertEquals(9L, bridge.ofType("resume").last().getLong("revision"))
    }

    @Test
    fun a_sync_that_brings_no_pause_state_ends_the_refresh_without_a_retry_at_the_stale_revision() {
        fixture(pauseRow(s, paused = false))
        assertTrue(model.pause.pause(host, s))
        model.receive(host, pauseErrorFrame(bridge.ofType("pause").last().getString("id"), "conflict"))
        // The host could not read its pause state: it sends `synced` alone.
        model.receive(host, org.json.JSONObject().put("v", 1).put("id", "sy-1").put("type", "synced").put("seq", 0))
        val block = model.pause.block()
        assertEquals("mac could not tell whether coder-lab is paused. Nothing was changed.", block.stateLine)
        assertNull("nothing is refreshing any more", block.notice)
        assertNull("no retry at revision 5", block.button)
        assertTrue(!model.pause.pause(host, s))
        assertEquals(1, bridge.ofType("pause").size)

        // The next pause.state the host sends offers the retry at its revision.
        model.receive(host, pauseStateFrame(9L, pauseRow(s, paused = false)))
        assertTrue(model.pause.pause(host, s))
        assertEquals(9L, bridge.ofType("pause").last().getLong("revision"))
    }

    @Test
    fun an_unreadable_result_or_an_internal_error_asks_for_fresh_state() {
        fixture(pauseRow(s, paused = false))
        assertTrue(model.pause.pause(host, s))
        var before = syncs()
        model.receive(host, pauseResultFrame(bridge.ofType("pause").last().getString("id"), 6L, s to "a_later_word"))
        assertEquals(before + 1, syncs())

        model.receive(host, pauseStateFrame(6L, pauseRow(s, paused = true)))
        assertTrue(model.pause.resume(host, s))
        before = syncs()
        model.receive(host, pauseErrorFrame(bridge.ofType("resume").last().getString("id"), "internal"))
        assertEquals(before + 1, syncs())
        assertNull(model.said[host])
    }

    @Test
    fun the_request_outlives_thirty_seconds_and_its_late_error_is_still_its_own() {
        fixture(pauseRow(s, paused = false))
        assertTrue(model.pause.pause(host, s))
        val id = bridge.ofType("pause").last().getString("id")
        val before = syncs()

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(31))
        assertNotNull("not abandoned at 30 s", model.pause.inFlight[host])
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(120))
        assertNotNull("not abandoned inside the host's documented waits", model.pause.inFlight[host])
        assertEquals("no refresh inside the host's documented waits", before, syncs())

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SLOW_MS))
        assertNotNull("never abandoned", model.pause.inFlight[host])
        assertEquals("a refresh once the host's waits are past", before + 1, syncs())

        // The bridge's answer after all that: consumed, not shown as the bridge's word.
        model.receive(host, pauseErrorFrame(id, "operation_failed"))
        assertNull(model.pause.inFlight[host])
        assertNull(model.said[host])
        assertEquals("Still running · coder-lab could not be paused.", model.pause.block().stateLine)
    }

    @Test
    fun a_late_answer_on_the_next_connection_reaches_the_pause_client() {
        fixture(pauseRow(s, paused = true))
        assertTrue(model.pause.resume(host, s))
        val id = bridge.ofType("resume").last().getString("id")
        model.pause.ended(host)
        model.pause.authenticated(host, setOf(PAUSE_CAPABILITY, PAUSE_SUBSET_CAPABILITY))
        model.receive(host, pauseErrorFrame(id, "internal"))
        assertNull("the late error is the pause's, not the bridge's word", model.said[host])
    }

    @Test
    fun the_confirmation_closes_when_the_request_takes_longer_than_the_hosts_waits() {
        fixture(pauseRow(s, paused = false))
        compose.setContent { EnclosTheme { SandboxPauseSection(model, host, s, Sandbox(host, s, "hermes", state = "running"), 2) } }
        compose.onNodeWithText("Pause every agent in coder-lab").performClick()
        compose.onNodeWithText("Pause coder-lab").performClick()
        compose.waitForIdle()
        assertEquals("the dialog's confirm and the block both read Pausing…", 2, compose.onAllNodesWithText("Pausing…").fetchSemanticsNodes().size)

        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(SLOW_MS + 1))
        compose.waitForIdle()
        // The dialog is gone; the block keeps the request's state and says it may have acted.
        compose.onNodeWithText("Pause every agent in coder-lab?").assertDoesNotExist()
        compose.onNodeWithText("Pausing…").assertIsNotEnabled()
        compose.onNodeWithText("The pause may have reached mac. Refreshing…").assertIsDisplayed()
        assertNotNull("still in flight", model.pause.inFlight[host])
    }

    private fun activityFrame(agent: String, kind: String, id: String) = org.json.JSONObject()
        .put("v", 1).put("id", "a-$agent").put("type", "agent.activity").put("agent", agent).put("since", 1)
        .put("doing", org.json.JSONArray().put(org.json.JSONObject().put("kind", kind).put(if (kind == "answering") "conversation" else kind, id)))

    @Test
    fun the_confirmation_names_the_one_agent_of_this_sandbox_answering_now() {
        fixture(pauseRow(s, paused = false))
        model.agents.add(Agent(host, "$s/adrian", "hermes", emptyList(), displayName = "Adrian"))
        model.agents.add(Agent(host, "$s/lead", "hermes", emptyList(), displayName = "Lead"))
        model.agents.add(Agent(host, "home-lab/other", "hermes", emptyList(), displayName = "Other"))
        assertEquals(emptyList<String>(), model.answeringNow(host, s))

        // Lead runs a routine (not an answer), Other answers in another sandbox.
        model.receive(host, activityFrame("$s/lead", "routine", "r1"))
        model.receive(host, activityFrame("home-lab/other", "answering", "c9"))
        assertEquals(emptyList<String>(), model.answeringNow(host, s))

        model.receive(host, activityFrame("$s/adrian", "answering", "c1"))
        assertEquals(listOf("Adrian"), model.answeringNow(host, s))

        compose.setContent { EnclosTheme { SandboxPauseSection(model, host, s, Sandbox(host, s, "hermes", state = "running"), 2) } }
        compose.onNodeWithText("Pause every agent in coder-lab").performClick()
        compose.onNodeWithText("Adrian is answering now. Pausing stops that answer.", substring = true).assertIsDisplayed()
    }

    @Test
    fun away_from_the_host_an_agent_row_reads_not_known() {
        model = fixtureModel()
        val agent = Agent(host, "$s/adrian", "hermes", emptyList(), displayName = "Adrian")
        model.agents.add(agent)
        // Never connected: no link to the host.
        compose.setContent { EnclosTheme { AgentListRow(model, agent, 0L) {} } }
        compose.onNodeWithText("not known").assertIsDisplayed()
    }

    private companion object {
        /** Past the bridge's documented waits: about two minutes on a resume, plus the first lock wait and the work. */
        const val SLOW_MS = 180_000L
    }
}
