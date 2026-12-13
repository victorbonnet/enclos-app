package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Third review on enclos-app#114: what a `pause.result` proves about the
 * state the phone holds, and in which order frames from the host can come.
 *
 * Every frame here is synthetic, built as enclos's bridge would send it
 * (enclos `src/bridge/pausing.rs` `map_host_pause_read`: a host whose pause
 * state cannot be read after the work answers `paused: false, partly: true,
 * revision: 0`, and `broadcast_pause_state` then sends nothing). None of it
 * was observed from a real bridge.
 */
class PauseResultProofTest {
    private val caps = setOf(PAUSE_CAPABILITY, PAUSE_SUBSET_CAPABILITY)
    private val s = "coder-lab"

    private class Harness {
        var connected = true
        val sent = mutableListOf<JSONObject>()
        var resyncs = 0
        val client = PauseClient(
            connected = { connected },
            send = { _, m -> sent += m; true },
            resync = { resyncs++ },
        )

        fun lastId(): String = sent.last().getString("id")

        fun reconnect(caps: Set<String>) {
            connected = false
            client.ended("mac")
            connected = true
            client.authenticated("mac", caps)
        }
    }

    private fun harness(vararg rows: JSONObject, revision: Long = 5L, paused: Boolean = false, partly: Boolean = false): Harness {
        val h = Harness()
        h.client.authenticated("mac", caps)
        h.client.received("mac", pauseStateFrame(revision, *rows, paused = paused, partly = partly))
        return h
    }

    /** Every control on the host is held: nothing goes, whichever sandbox. */
    private fun assertNothingGoes(h: Harness, vararg sandboxes: String) {
        val before = h.sent.size
        for (name in sandboxes) {
            assertFalse("pause $name", h.client.pause("mac", name))
            assertFalse("resume $name", h.client.resume("mac", name))
        }
        assertEquals("nothing sent", before, h.sent.size)
    }

    // Finding 1: an equal revision of zero proves nothing ------------------

    @Test
    fun a_paused_result_at_revision_zero_over_a_state_at_zero_shows_paused_and_holds_every_control() {
        // No pause record yet: the host's state is at revision 0.
        val h = harness(pauseRow(s, paused = false), pauseRow("other", paused = false), revision = 0L)
        assertTrue(h.client.pause("mac", s))
        assertEquals(0L, h.sent.last().getLong("revision"))

        // The host paused it, then could not read its state: the answer
        // carries the fallback revision 0, and no broadcast follows.
        h.client.received("mac", pauseResultFrame(h.lastId(), 0L, s to "paused", partly = true))

        val block = h.client.block()
        assertEquals("coder-lab is paused. Its runtime is stopped.", block.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", false, PauseAction.Resume), block.button)
        assertEquals("paused", sandboxAgentRowStatus(h.client.states["mac"], "running", s))
        assertEquals("paused", sandboxStateWord(h.client.states["mac"], "running", s))

        // The ordinary controls of the host's other sandboxes are held too:
        // revision 0 may no longer be the host's.
        val other = h.client.block(sandbox = "other")
        assertEquals("Running · nothing of other is paused.", other.stateLine)
        assertEquals(PauseBlockButton("Pause every agent in other", false, PauseAction.Pause), other.button)
        assertNothingGoes(h, s, "other")

        // The host's own state, when it comes, gives the controls back at its revision.
        h.client.received("mac", pauseStateFrame(1_764_000_000_000L, pauseRow(s, paused = true), pauseRow("other", paused = false), partly = true))
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), h.client.block().button)
        assertEquals(PauseBlockButton("Pause every agent in other", true, PauseAction.Pause), h.client.block(sandbox = "other").button)
        assertTrue(h.client.pause("mac", "other"))
        assertEquals(1_764_000_000_000L, h.sent.last().getLong("revision"))
    }

    @Test
    fun a_resumed_result_at_revision_zero_never_shows_the_paused_state_before_it() {
        // A paused state the phone held at revision 0 (its first record was
        // never read): the answer at the fallback revision proves nothing either.
        val h = harness(pauseRow(s, paused = true), revision = 0L, partly = true)
        assertTrue(h.client.resume("mac", s))
        h.client.received("mac", pauseResultFrame(h.lastId(), 0L, s to "resumed", partly = true))
        val block = h.client.block()
        assertEquals("Running · nothing of coder-lab is paused.", block.stateLine)
        assertEquals(PauseBlockButton("Pause every agent in coder-lab", false, PauseAction.Pause), block.button)
        assertNull(sandboxAgentRowStatus(h.client.states["mac"], "running", s))
        assertNothingGoes(h, s)
    }

    // Finding 2: a no-op answer never keeps a contradicting lifecycle ------

    @Test
    fun nothing_to_pause_alone_never_leaves_the_sandbox_reading_running() {
        // The host's revision does not move when nothing was written (no
        // record in force), or moves when it widened the record.
        for (revision in listOf(5L, 6L, 0L)) {
            val h = harness(pauseRow(s, paused = false, state = "running"), pauseRow("other", paused = false))
            assertTrue(h.client.pause("mac", s))
            h.client.received("mac", pauseResultFrame(h.lastId(), revision, s to "nothing_to_pause", partly = false))

            // `nothing_to_pause`: no runtime service of the sandbox was
            // installed to stop (enclos `pause_sandboxes`, `NoServices`).
            val block = h.client.block()
            assertNotEquals("$revision", "Running · nothing of coder-lab is paused.", block.stateLine)
            assertEquals("$revision", "coder-lab is stopped. There is nothing running to pause.", block.stateLine)
            assertNull("$revision: no Pause offered for nothing to pause", block.button)
            assertEquals("$revision", "stopped", sandboxAgentRowStatus(h.client.states["mac"], "running", s))
            assertEquals("$revision", "stopped", sandboxStateWord(h.client.states["mac"], "running", s))
            assertNothingGoes(h, s, "other")
        }
    }

    @Test
    fun left_as_it_was_alone_never_leaves_the_sandbox_reading_paused_or_running() {
        for (revision in listOf(5L, 6L, 0L)) {
            val h = harness(pauseRow(s, paused = true), pauseRow("other", paused = true), partly = true)
            assertTrue(h.client.resume("mac", s))
            h.client.received("mac", pauseResultFrame(h.lastId(), revision, s to "left_as_it_was", partly = true))

            // `left_as_it_was`: it had stopped meanwhile, and is left stopped
            // and no longer held by the pause (enclos `resume_sandboxes`).
            val block = h.client.block()
            assertEquals("$revision", "coder-lab is stopped. There is nothing running to pause.", block.stateLine)
            assertNull("$revision", block.button)
            assertEquals("$revision", "stopped", sandboxAgentRowStatus(h.client.states["mac"], "running", s))
            assertEquals("$revision", "stopped", sandboxStateWord(h.client.states["mac"], "running", s))
            assertNothingGoes(h, s, "other")
        }
    }

    @Test
    fun a_no_op_answer_that_agrees_with_the_state_held_at_its_revision_changes_nothing() {
        val h = harness(pauseRow(s, paused = false, state = "stopped"))
        assertTrue(h.client.pause("mac", s))
        h.client.received("mac", pauseResultFrame(h.lastId(), 5L, s to "nothing_to_pause", partly = false))
        assertEquals("coder-lab is stopped. There is nothing running to pause.", h.client.block(listed = "stopped").stateLine)
        assertFalse(h.client.states["mac"]!!.settling)
    }

    // Late answers after a reconnect, against the snapshots around them ----

    @Test
    fun a_late_answer_newer_than_the_reconnects_snapshot_is_shown_until_the_hosts_state_follows() {
        val h = harness(pauseRow(s, paused = false))
        assertTrue(h.client.pause("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        // The sync read the host's state before the pause finished.
        h.client.received("mac", pauseStateFrame(5L, pauseRow(s, paused = false)))
        h.client.received("mac", pauseResultFrame(id, 6L, s to "paused"))

        val block = h.client.block()
        assertEquals("coder-lab is paused. Its runtime is stopped.", block.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", false, PauseAction.Resume), block.button)
        assertNothingGoes(h, s)

        h.client.received("mac", pauseStateFrame(6L, pauseRow(s, paused = true), partly = true))
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), h.client.block().button)
        assertTrue(h.client.resume("mac", s))
        assertEquals(6L, h.sent.last().getLong("revision"))
    }

    @Test
    fun a_late_answer_older_than_the_reconnects_snapshot_leaves_the_newer_state() {
        val h = harness(pauseRow(s, paused = false))
        assertTrue(h.client.pause("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        // Resumed from the CLI after the pause: the snapshot is newer than the answer.
        h.client.received("mac", pauseStateFrame(8L, pauseRow(s, paused = false, why = "released")))
        h.client.received("mac", pauseResultFrame(id, 6L, s to "paused"))

        val block = h.client.block()
        assertEquals("Running · nothing of coder-lab is paused.", block.stateLine)
        assertEquals(PauseBlockButton("Pause every agent in coder-lab", true, PauseAction.Pause), block.button)
        assertTrue(h.client.pause("mac", s))
        assertEquals(8L, h.sent.last().getLong("revision"))
    }

    @Test
    fun a_late_answer_at_revision_zero_that_contradicts_the_snapshot_is_uncertain() {
        val h = harness(pauseRow(s, paused = false))
        assertTrue(h.client.pause("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        h.client.received("mac", pauseStateFrame(5L, pauseRow(s, paused = false)))
        h.client.synced("mac")
        val resyncs = h.resyncs

        // Revision 0 cannot be ordered against the snapshot: neither is shown as settled.
        h.client.received("mac", pauseResultFrame(id, 0L, s to "paused", partly = true))
        val block = h.client.block()
        assertEquals("The pause may have reached mac. Refreshing…", block.notice)
        assertFalse(block.button?.enabled ?: false)
        assertEquals(resyncs + 1, h.resyncs)
        assertNothingGoes(h, s)

        // The host's state, read again, settles it.
        h.client.received("mac", pauseStateFrame(7L, pauseRow(s, paused = true), partly = true))
        val settled = h.client.block()
        assertEquals("coder-lab is paused. Its runtime is stopped.", settled.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), settled.button)
        assertNull("the uncertainty is settled", h.client.notices["mac/$s"])
        assertEquals("The rest of mac keeps running either way.", settled.notice)
    }

    @Test
    fun a_late_answer_that_agrees_with_the_snapshot_changes_nothing() {
        val h = harness(pauseRow(s, paused = false))
        assertTrue(h.client.pause("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        // The sync read the host's state after the pause.
        h.client.received("mac", pauseStateFrame(6L, pauseRow(s, paused = true), partly = true))
        h.client.received("mac", pauseResultFrame(id, 6L, s to "paused"))
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), h.client.block().button)
        assertFalse(h.client.states["mac"]!!.settling)
    }

    // Finding 3: a paused agent's page (v3 render-agent-page-subset) -------

    @Test
    fun a_paused_agents_page_says_paused_in_runs_on_and_shows_no_work() {
        val paused = parsePauseState(pauseStateFrame(6L, pauseRow(s, paused = true), partly = true))
        val page = agentPagePause(paused, listedState = "running", sandbox = s, connected = true)
        assertEquals("coder-lab is paused. Its runtime is stopped.", page.notice)
        assertEquals("paused", page.state)
        assertFalse("no activity line, wave or working ring from a cached activity", page.showsWork)

        // Listed paused, before the host's pause state is read.
        val listed = agentPagePause(null, listedState = "paused", sandbox = s, connected = true)
        assertEquals("paused", listed.state)
        assertFalse(listed.showsWork)
    }

    @Test
    fun a_running_agents_page_keeps_its_work_and_adds_no_state_row() {
        val running = parsePauseState(pauseStateFrame(6L, pauseRow(s, paused = false)))
        val page = agentPagePause(running, listedState = "running", sandbox = s, connected = true)
        assertNull(page.notice)
        assertNull(page.state)
        assertTrue(page.showsWork)

        // Away from the host, its cached word is no longer the host's: no "paused".
        val away = agentPagePause(null, listedState = "paused", sandbox = s, connected = false)
        assertNull(away.notice)
        assertNull(away.state)
    }
}
