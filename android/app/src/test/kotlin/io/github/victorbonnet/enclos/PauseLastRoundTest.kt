package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Fifth review on enclos-app#114: a successful result shown ahead of the
 * host's state asks for that state (F1), and a late `would_not_start` never
 * overrides a row read after it (F3).
 *
 * Frames are synthetic, built from reading enclos's source
 * (`src/bridge/pausing.rs` `map_host_pause_read`: a host that cannot read its
 * state after the work answers at revision 0 and broadcasts nothing). None was
 * observed from a real bridge.
 */
class PauseLastRoundTest {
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

    private fun harness(vararg rows: JSONObject, revision: Long = 5L, partly: Boolean = false): Harness {
        val h = Harness()
        h.client.authenticated("mac", caps)
        h.client.received("mac", pauseStateFrame(revision, *rows, partly = partly))
        return h
    }

    /** cached revision to result revision: the fallback 0 over 0, and an ordinary step. */
    private val revisions = listOf(0L to 0L, 5L to 6L)

    /** A `paused` result for coder-lab, with no `pause.state` after it. */
    private fun pausedWithoutBroadcast(cached: Long, result: Long): Harness {
        val h = harness(pauseRow(s, paused = false), pauseRow("other", paused = false), revision = cached)
        assertTrue(h.client.pause("mac", s))
        assertEquals("the request itself asks for no sync", 0, h.resyncs)
        h.client.received("mac", pauseResultFrame(h.lastId(), result, s to "paused", partly = true))
        return h
    }

    // F1: a settling state asks for the host's state ----------------------

    @Test
    fun a_result_shown_ahead_of_the_hosts_state_asks_for_it_once() {
        for ((cached, result) in revisions) {
            val h = pausedWithoutBroadcast(cached, result)
            assertTrue("$cached->$result settling", h.client.states["mac"]!!.settling)
            assertEquals("$cached->$result one sync asked for", 1, h.resyncs)
            assertTrue("$cached->$result", h.client.isRefreshing("mac"))
        }
    }

    @Test
    fun the_state_the_sync_brings_ends_the_hold_at_its_revision() {
        for ((cached, result) in revisions) {
            val h = pausedWithoutBroadcast(cached, result)
            val fresh = 1_764_000_000_000L + result
            // The sync's reply: the host's state, then the sync's end.
            h.client.received("mac", pauseStateFrame(fresh, pauseRow(s, paused = true), pauseRow("other", paused = false), partly = true))
            h.client.synced("mac")

            assertFalse("$cached->$result", h.client.states["mac"]!!.settling)
            assertFalse("$cached->$result", h.client.isRefreshing("mac"))
            assertEquals("$cached->$result", PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), h.client.block().button)
            assertEquals("$cached->$result", PauseBlockButton("Pause every agent in other", true, PauseAction.Pause), h.client.block(sandbox = "other").button)
            assertTrue(h.client.pause("mac", "other"))
            assertEquals("$cached->$result", fresh, h.sent.last().getLong("revision"))
            assertEquals("$cached->$result no second sync", 1, h.resyncs)
        }
    }

    @Test
    fun a_sync_that_brings_no_state_ends_the_hold_as_unreadable_never_at_the_stale_revision() {
        for ((cached, result) in revisions) {
            val h = pausedWithoutBroadcast(cached, result)
            val before = h.sent.size
            h.client.synced("mac")

            assertTrue("$cached->$result", h.client.states["mac"]!!.unreadable)
            assertFalse("$cached->$result", h.client.isRefreshing("mac"))
            // The pause ran: never "Nothing was changed".
            val block = h.client.block()
            assertEquals("$cached->$result", "mac could not tell whether coder-lab is paused.", block.stateLine)
            assertNull("$cached->$result", block.button)
            assertEquals("$cached->$result", "The pause may have reached mac.", block.notice)
            val other = h.client.block(sandbox = "other")
            assertEquals("$cached->$result", "mac could not tell whether other is paused. Nothing was changed.", other.stateLine)
            assertNull("$cached->$result", other.button)
            assertEquals("$cached->$result", "not known", sandboxStateWord(h.client.states["mac"], "running", s))

            assertFalse(h.client.pause("mac", "other"))
            assertFalse(h.client.resume("mac", s))
            assertEquals("$cached->$result nothing at the stale revision", before, h.sent.size)

            // The host's next state gives the controls back.
            h.client.received("mac", pauseStateFrame(9L, pauseRow(s, paused = true), pauseRow("other", paused = false), partly = true))
            assertNull("$cached->$result settled", h.client.notices["mac/$s"])
            assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), h.client.block().button)
            assertTrue(h.client.pause("mac", "other"))
            assertEquals(9L, h.sent.last().getLong("revision"))
        }
    }

    @Test
    fun a_result_followed_by_its_broadcast_settles_with_the_one_sync_already_asked_for() {
        val h = harness(pauseRow(s, paused = false), pauseRow("other", paused = false))
        assertTrue(h.client.pause("mac", s))
        h.client.received("mac", pauseResultFrame(h.lastId(), 6L, s to "paused", partly = true))
        // The result's own broadcast follows on the same connection.
        h.client.received("mac", pauseStateFrame(6L, pauseRow(s, paused = true), pauseRow("other", paused = false), partly = true))
        assertFalse(h.client.states["mac"]!!.settling)
        assertFalse(h.client.isRefreshing("mac"))
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), h.client.block().button)
        assertEquals("The rest of mac keeps running either way.", h.client.block().notice)

        // The sync asked for at the result then answers too: nothing more is
        // asked for, and the state stays readable at its revision.
        h.client.received("mac", pauseStateFrame(6L, pauseRow(s, paused = true), pauseRow("other", paused = false), partly = true))
        h.client.synced("mac")
        assertEquals("one sync, asked at the result; the broadcast and the sync's end ask for none", 1, h.resyncs)
        assertFalse(h.client.states["mac"]!!.unreadable)
        assertTrue(h.client.pause("mac", "other"))
        assertEquals(6L, h.sent.last().getLong("revision"))
    }

    @Test
    fun a_result_the_state_held_already_follows_asks_for_nothing() {
        val h = harness(pauseRow(s, paused = false, state = "stopped"))
        assertTrue(h.client.pause("mac", s))
        h.client.received("mac", pauseResultFrame(h.lastId(), 5L, s to "nothing_to_pause", partly = false))
        assertFalse(h.client.states["mac"]!!.settling)
        assertEquals(0, h.resyncs)
    }

    // F3: a late would_not_start never overrides a row read after it ------

    @Test
    fun a_late_would_not_start_older_than_the_row_read_since_keeps_it_paused() {
        val h = harness(pauseRow(s, paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        h.client.received("mac", pauseStateFrame(9L, pauseRow(s, paused = true), partly = true))
        h.client.synced("mac")
        h.client.received("mac", pauseResultFrame(id, 7L, s to "would_not_start", partly = true))

        val block = h.client.block()
        assertNotEquals("Still stopped · coder-lab did not start.", block.stateLine)
        assertEquals("coder-lab is paused. Its runtime is stopped.", block.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), block.button)
        assertEquals("paused", sandboxStateWord(h.client.states["mac"], "running", s))
        assertNull(h.client.notices["mac/$s"])
        assertTrue(h.client.resume("mac", s))
        assertEquals(9L, h.sent.last().getLong("revision"))
    }

    @Test
    fun a_late_would_not_start_at_revision_zero_cannot_override_the_row_read_since() {
        val h = harness(pauseRow(s, paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        h.client.received("mac", pauseStateFrame(9L, pauseRow(s, paused = true), partly = true))
        h.client.synced("mac")
        h.client.received("mac", pauseResultFrame(id, 0L, s to "would_not_start", partly = true))

        assertEquals("coder-lab is paused. Its runtime is stopped.", h.client.block().stateLine)
        assertEquals("paused", sandboxStateWord(h.client.states["mac"], "running", s))
        assertNull(h.client.notices["mac/$s"])
    }

    @Test
    fun a_late_would_not_start_that_the_row_read_since_agrees_with_still_reads_still_stopped() {
        val h = harness(pauseRow(s, paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        h.client.received("mac", pauseStateFrame(9L, pauseRow(s, paused = false, why = "would_not_start"), partly = true))
        h.client.synced("mac")
        h.client.received("mac", pauseResultFrame(id, 7L, s to "would_not_start", partly = true))
        assertEquals("Still stopped · coder-lab did not start.", h.client.block().stateLine)
        assertEquals("stopped", sandboxStateWord(h.client.states["mac"], "running", s))
    }

    @Test
    fun a_late_operation_failed_resume_never_overrides_the_paused_row_read_since() {
        val h = harness(pauseRow(s, paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        val id = h.lastId()
        h.reconnect(caps)
        h.client.received("mac", pauseStateFrame(9L, pauseRow(s, paused = true), partly = true))
        h.client.synced("mac")
        val resyncs = h.resyncs
        h.client.received("mac", pauseErrorFrame(id, "operation_failed"))

        assertNull(h.client.notices["mac/$s"])
        assertEquals("coder-lab is paused. Its runtime is stopped.", h.client.block().stateLine)
        assertEquals("paused", sandboxStateWord(h.client.states["mac"], "running", s))
        // It may still have run: the host's state is read again.
        assertEquals(resyncs + 1, h.resyncs)
    }

    @Test
    fun a_would_not_start_for_the_request_in_flight_still_reads_still_stopped() {
        val h = harness(pauseRow(s, paused = true), pauseRow("other", paused = true), revision = 9L, partly = true)
        assertTrue(h.client.resume("mac", s))
        // An answer for the request in flight, even at an older revision than held.
        h.client.received("mac", pauseResultFrame(h.lastId(), 7L, s to "would_not_start", partly = true))
        val block = h.client.block()
        assertEquals("Still stopped · coder-lab did not start.", block.stateLine)
        assertEquals("Resuming again tries it. The rest of mac stays paused.", block.notice)
        assertEquals(PauseNotice.WouldNotStart, h.client.notices["mac/$s"])
    }

    @Test
    fun an_operation_failed_resume_for_the_request_in_flight_still_reads_still_stopped() {
        val h = harness(pauseRow(s, paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        h.client.received("mac", pauseErrorFrame(h.lastId(), "operation_failed"))
        assertEquals("Still stopped · coder-lab did not start.", h.client.block().stateLine)
        assertEquals(PauseNotice.WouldNotStart, h.client.notices["mac/$s"])
    }
}
