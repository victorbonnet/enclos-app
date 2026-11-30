package io.github.victorbonnet.enclos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A `pause.state` frame as enclos's bridge sends it (docs/protocol.md at 8bcdd756). */
internal fun pauseStateFrame(
    revision: Long,
    vararg rows: JSONObject,
    paused: Boolean = false,
    partly: Boolean = false,
): JSONObject = JSONObject()
    .put("v", 1).put("id", "ps-$revision").put("type", "pause.state")
    .put("paused", paused).put("partly", partly)
    .put("since", "2026-11-25T17:00:00Z").put("by", "owner")
    .put("revision", revision)
    .put("sandboxes", JSONArray(rows.toList()))

/** One `pause.state` row; `why` only on a sandbox that is not paused. */
internal fun pauseRow(sandbox: String, paused: Boolean, state: String = "running", why: String? = null): JSONObject =
    JSONObject().put("sandbox", sandbox).put("paused", paused).put("state", state)
        .apply { if (why != null) put("why", why) }

/** A `pause.result` for request [of], with one row per named sandbox. */
internal fun pauseResultFrame(of: String, revision: Long, vararg outcomes: Pair<String, String>, partly: Boolean = true): JSONObject =
    JSONObject()
        .put("v", 1).put("id", "pr-$of").put("type", "pause.result")
        .put("of", of).put("paused", false).put("partly", partly).put("revision", revision)
        .put("sandboxes", JSONArray(outcomes.map { (s, o) -> JSONObject().put("sandbox", s).put("outcome", o) }))

/** An `error` the bridge correlates to request [of]. */
internal fun pauseErrorFrame(of: String, code: String): JSONObject =
    JSONObject().put("v", 1).put("id", "e-$of").put("type", "error").put("of", of).put("code", code).put("message", "host words")

/** The sandbox page's pause block for [sandbox], as the page derives it from [client]. */
internal fun PauseClient.block(host: String = "mac", sandbox: String = "coder-lab", listed: String? = "running") =
    sandboxPauseBlock(
        host = host,
        sandbox = sandbox,
        connected = true,
        hasBothCapabilities = hasBothCapabilities(host),
        notAllowed = notAllowed[host] == true,
        hostState = states[host],
        listedState = listed,
        hasRuntime = true,
        inFlight = inFlight[host],
        notice = notices["$host/$sandbox"],
        refreshing = isRefreshing(host),
    )!!

/**
 * Review findings 1–4 on enclos-app#114: how the client reconciles what the
 * host actually sends after a pause or resume (enclos 8bcdd756:
 * `src/bridge/server.rs` begin_pause, `src/engine/pause_state.rs` derive_sandbox).
 */
class PauseReconcileTest {
    private val caps = setOf(PAUSE_CAPABILITY, PAUSE_SUBSET_CAPABILITY)
    private val s = "coder-lab"

    private class Harness {
        var connected = true
        val sent = mutableListOf<JSONObject>()
        val timers = mutableListOf<Pair<Long, () -> Unit>>()
        val client = PauseClient(
            connected = { connected },
            send = { _, m -> sent += m; true },
            later = { wait, action -> timers += wait to action },
        )

        /** Runs the timers due within [ms] of the request, as the main looper would. */
        fun elapse(ms: Long) {
            val due = timers.filter { it.first <= ms }
            timers.removeAll(due)
            due.forEach { it.second() }
        }
    }

    private fun harness(vararg rows: JSONObject, revision: Long = 5L, partly: Boolean = false): Harness {
        val h = Harness()
        h.client.authenticated("mac", caps)
        h.client.received("mac", pauseStateFrame(revision, *rows, partly = partly))
        return h
    }

    // Finding 1 ------------------------------------------------------------

    @Test
    fun a_resume_that_did_not_start_stays_still_stopped_after_the_result_and_the_hosts_broadcast() {
        val h = harness(pauseRow(s, paused = true), pauseRow("other", paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        val id = h.sent.last().getString("id")

        h.client.received("mac", pauseResultFrame(id, 6L, s to "would_not_start"))
        val afterResult = h.client.block()
        assertEquals("Still stopped · coder-lab did not start.", afterResult.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), afterResult.button)

        // The bridge then broadcasts the host's state: the owed member reads
        // not paused, in the `running` lifecycle state, with `why: would_not_start`.
        h.client.received(
            "mac",
            pauseStateFrame(6L, pauseRow(s, paused = false, state = "running", why = "would_not_start"), pauseRow("other", paused = true), partly = true),
        )
        val afterBroadcast = h.client.block()
        assertEquals("Still stopped · coder-lab did not start.", afterBroadcast.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), afterBroadcast.button)
        assertEquals("Resuming again tries it. The rest of mac stays paused.", afterBroadcast.notice)
        assertEquals("stopped", sandboxAgentRowStatus(h.client.states["mac"], "running", s))

        // The retry the block offers is a resume, at the broadcast's revision.
        assertTrue(h.client.resume("mac", s))
        assertEquals("resume", h.sent.last().getString("type"))
        assertEquals(6L, h.sent.last().getLong("revision"))
    }

    @Test
    fun a_reconnect_shows_did_not_start_from_the_hosts_row_alone() {
        val h = harness(pauseRow(s, paused = true))
        h.client.ended("mac")
        h.client.authenticated("mac", caps)
        for (lifecycle in listOf("running", "stopped")) {
            h.client.received("mac", pauseStateFrame(7L, pauseRow(s, paused = false, state = lifecycle, why = "would_not_start"), partly = false))
            val block = h.client.block(listed = lifecycle)
            assertEquals(lifecycle, "Still stopped · coder-lab did not start.", block.stateLine)
            assertEquals(lifecycle, PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), block.button)
            assertEquals(lifecycle, "stopped", sandboxAgentRowStatus(h.client.states["mac"], lifecycle, s))
        }
    }

    @Test
    fun did_not_start_ends_when_the_host_says_it_runs_again() {
        val h = harness(pauseRow(s, paused = true))
        assertTrue(h.client.resume("mac", s))
        h.client.received("mac", pauseResultFrame(h.sent.last().getString("id"), 6L, s to "would_not_start"))
        h.client.received("mac", pauseStateFrame(7L, pauseRow(s, paused = false, why = "released")))
        assertEquals("Running · nothing of coder-lab is paused.", h.client.block().stateLine)
        assertNull(sandboxAgentRowStatus(h.client.states["mac"], "running", s))
    }

    // Finding 2 ------------------------------------------------------------

    @Test
    fun a_conflict_holds_the_stale_revision_back_until_fresh_state_arrives() {
        val h = harness(pauseRow(s, paused = false))
        assertTrue(h.client.pause("mac", s))
        h.client.received("mac", pauseErrorFrame(h.sent.last().getString("id"), "conflict"))

        val refreshing = h.client.block()
        assertEquals("mac's state changed since you looked. Refreshing…", refreshing.notice)
        assertFalse("no retry with the stale revision", refreshing.button?.enabled ?: false)
        val before = h.sent.size
        assertFalse(h.client.pause("mac", s))
        assertEquals(before, h.sent.size)

        // The CLI had paused it: the refreshed state says so, at its own revision.
        h.client.received("mac", pauseStateFrame(9L, pauseRow(s, paused = true)))
        val fresh = h.client.block()
        assertEquals("coder-lab is paused. Its runtime is stopped.", fresh.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), fresh.button)
        assertTrue(h.client.resume("mac", s))
        assertEquals(9L, h.sent.last().getLong("revision"))
    }

    // Finding 3 ------------------------------------------------------------

    @Test
    fun a_request_is_not_given_up_at_thirty_seconds_and_its_late_result_still_counts() {
        val h = harness(pauseRow(s, paused = false))
        assertTrue(h.client.pause("mac", s))
        val id = h.sent.last().getString("id")

        // The bridge may hold the state lock about a minute (two on a resume)
        // before answering (protocol.md, "Partial failures").
        h.elapse(30_000L)
        assertNotNull("still in flight after 30 s", h.client.inFlight["mac"])
        h.elapse(120_000L)
        assertNotNull("still in flight inside the host's documented waits", h.client.inFlight["mac"])
        assertEquals(PauseBlockButton("Pausing…", false, PauseAction.Pause), h.client.block().button)

        // However long it waits, the request is never dropped: no second
        // operation goes out while the host may still be running the first.
        h.elapse(Long.MAX_VALUE)
        assertNotNull(h.client.inFlight["mac"])
        val slow = h.client.block()
        assertEquals(PauseBlockButton("Pausing…", false, PauseAction.Pause), slow.button)
        assertEquals("The pause may have reached mac. Refreshing…", slow.notice)
        val before = h.sent.size
        assertFalse(h.client.pause("mac", s))
        assertFalse(h.client.resume("mac", "other"))
        assertEquals(before, h.sent.size)

        // The real result, late, is still this request's.
        h.client.received("mac", pauseResultFrame(id, 6L, s to "would_not_stop"))
        assertNull(h.client.inFlight["mac"])
        assertEquals("Still running · coder-lab could not be paused.", h.client.block().stateLine)
    }

    @Test
    fun a_late_error_after_a_long_wait_is_this_requests() {
        val h = harness(pauseRow(s, paused = false))
        assertTrue(h.client.pause("mac", s))
        val id = h.sent.last().getString("id")
        h.elapse(Long.MAX_VALUE)
        assertTrue("consumed, not the bridge's word", h.client.received("mac", pauseErrorFrame(id, "operation_failed")))
        assertNull(h.client.inFlight["mac"])
        assertEquals("Still running · coder-lab could not be paused.", h.client.block().stateLine)
    }

    @Test
    fun an_answer_that_arrives_on_the_next_connection_is_reconciled() {
        val h = harness(pauseRow(s, paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        val id = h.sent.last().getString("id")

        h.connected = false
        h.client.ended("mac")
        h.connected = true
        h.client.authenticated("mac", caps)
        h.client.received("mac", pauseStateFrame(5L, pauseRow(s, paused = true), partly = true))

        // The bridge answers the device, not the connection: the result comes here.
        assertTrue(h.client.received("mac", pauseResultFrame(id, 6L, s to "would_not_start")))
        assertEquals("Still stopped · coder-lab did not start.", h.client.block().stateLine)

        // And so does a late error for an earlier request.
        assertTrue(h.client.resume("mac", s))
        val second = h.sent.last().getString("id")
        h.connected = false
        h.client.ended("mac")
        h.connected = true
        h.client.authenticated("mac", caps)
        assertTrue("consumed, not the bridge's word", h.client.received("mac", pauseErrorFrame(second, "internal")))
    }

    // Finding 4 ------------------------------------------------------------

    @Test
    fun an_unreadable_result_says_the_request_may_have_acted_and_fresh_state_settles_it() {
        for (frame in listOf<(String) -> JSONObject>(
            { id -> pauseResultFrame(id, 6L, s to "an_outcome_a_later_version_adds") },
            { id -> pauseResultFrame(id, 6L) },
            { id -> pauseResultFrame(id, 6L, "another" to "paused") },
        )) {
            val h = harness(pauseRow(s, paused = false))
            assertTrue(h.client.pause("mac", s))
            h.client.received("mac", frame(h.sent.last().getString("id")))

            val uncertain = h.client.block()
            val words = listOfNotNull(uncertain.stateLine, uncertain.notice)
            assertTrue(words.toString(), words.none { "Nothing was changed" in it })
            assertEquals("The pause may have reached mac. Refreshing…", uncertain.notice)
            assertFalse(uncertain.button?.enabled ?: false)

            // The host's state, read again, says what happened.
            h.client.received("mac", pauseStateFrame(6L, pauseRow(s, paused = true)))
            val settled = h.client.block()
            assertEquals("coder-lab is paused. Its runtime is stopped.", settled.stateLine)
            assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), settled.button)
            assertNull(settled.notice)
        }
    }

    @Test
    fun an_internal_error_may_follow_the_work_so_it_never_says_nothing_changed() {
        val h = harness(pauseRow(s, paused = true))
        assertTrue(h.client.resume("mac", s))
        h.client.received("mac", pauseErrorFrame(h.sent.last().getString("id"), "internal"))
        val uncertain = h.client.block()
        assertFalse("Nothing was changed" in uncertain.stateLine)
        assertEquals("The resume may have reached mac. Refreshing…", uncertain.notice)

        // A fresh state the host cannot read either still makes no claim.
        h.client.received("mac", JSONObject().put("v", 1).put("id", "ps-x").put("type", "pause.state"))
        val unknown = h.client.block()
        assertFalse(unknown.stateLine, "Nothing was changed" in unknown.stateLine)
        assertEquals("mac could not tell whether coder-lab is paused.", unknown.stateLine)
        assertNull(unknown.button)

        h.client.received("mac", pauseStateFrame(8L, pauseRow(s, paused = false, why = "released")))
        val settled = h.client.block()
        assertEquals("Running · nothing of coder-lab is paused.", settled.stateLine)
        assertNull(settled.notice)
    }

    // Second review on enclos-app#114 --------------------------------------

    /** A `pause.state` the phone cannot read: no `revision`. */
    private val unreadableState = JSONObject().put("v", 1).put("id", "ps-x").put("type", "pause.state")
        .put("paused", false).put("partly", false).put("sandboxes", JSONArray())

    @Test
    fun a_conflict_then_a_sync_without_usable_state_never_retries_at_the_stale_revision() {
        // The sync ends with no pause.state at all, or with one the phone cannot read.
        for (between in listOf<JSONObject?>(null, unreadableState)) {
            val h = harness(pauseRow(s, paused = false))
            assertTrue(h.client.pause("mac", s))
            assertEquals(5L, h.sent.last().getLong("revision"))
            h.client.received("mac", pauseErrorFrame(h.sent.last().getString("id"), "conflict"))
            between?.let { h.client.received("mac", it) }
            h.client.synced("mac")

            val after = h.client.block()
            assertFalse("$between: no retry offered at the stale revision", after.button?.enabled ?: false)
            assertEquals("$between", "mac could not tell whether coder-lab is paused. Nothing was changed.", after.stateLine)
            val before = h.sent.size
            assertFalse(h.client.pause("mac", s))
            assertFalse(h.client.resume("mac", s))
            assertEquals("$between: nothing sent with revision 5", before, h.sent.size)

            // A fresh state, whenever it comes, offers the retry at its revision.
            h.client.received("mac", pauseStateFrame(9L, pauseRow(s, paused = false)))
            val fresh = h.client.block()
            assertEquals(PauseBlockButton("Pause every agent in coder-lab", true, PauseAction.Pause), fresh.button)
            assertTrue(h.client.pause("mac", s))
            assertEquals(9L, h.sent.last().getLong("revision"))
        }
    }

    @Test
    fun a_new_paused_row_ends_an_old_did_not_start() {
        val h = harness(pauseRow(s, paused = true), pauseRow("other", paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        h.client.received("mac", pauseResultFrame(h.sent.last().getString("id"), 6L, s to "would_not_start"))
        h.client.received(
            "mac",
            pauseStateFrame(6L, pauseRow(s, paused = false, why = "would_not_start"), pauseRow("other", paused = true), partly = true),
        )
        assertEquals("Still stopped · coder-lab did not start.", h.client.block().stateLine)

        // Paused again (from the CLI or another device): the host's new row wins.
        h.client.received("mac", pauseStateFrame(7L, pauseRow(s, paused = true), pauseRow("other", paused = true), partly = true))
        val block = h.client.block()
        assertEquals("coder-lab is paused. Its runtime is stopped.", block.stateLine)
        assertEquals(PauseBlockButton("Resume every agent in coder-lab", true, PauseAction.Resume), block.button)
        assertEquals("The rest of mac keeps running either way.", block.notice)
        assertEquals("paused", sandboxAgentRowStatus(h.client.states["mac"], "running", s))
        assertEquals("paused", sandboxStateWord(h.client.states["mac"], "running", s))
    }

    @Test
    fun a_failed_resume_keeps_its_failure_over_the_unchanged_state_and_yields_to_a_new_one() {
        val h = harness(pauseRow(s, paused = true), partly = true)
        assertTrue(h.client.resume("mac", s))
        h.client.received("mac", pauseErrorFrame(h.sent.last().getString("id"), "operation_failed"))
        // The refresh: nothing changed on the host, same revision.
        h.client.received("mac", pauseStateFrame(5L, pauseRow(s, paused = true), partly = true))
        assertEquals("Still stopped · coder-lab did not start.", h.client.block().stateLine)

        // Re-paused at a new revision: the old failure no longer describes it.
        h.client.received("mac", pauseStateFrame(7L, pauseRow(s, paused = true), partly = true))
        assertEquals("coder-lab is paused. Its runtime is stopped.", h.client.block().stateLine)
    }

    @Test
    fun a_result_that_says_it_acted_never_shows_the_state_before_it() {
        data class Case(val start: Boolean, val outcome: String, val line: String, val action: PauseAction, val word: String?)
        for (c in listOf(
            Case(start = false, outcome = "paused", line = "coder-lab is paused. Its runtime is stopped.", action = PauseAction.Resume, word = "paused"),
            Case(start = true, outcome = "resumed", line = "Running · nothing of coder-lab is paused.", action = PauseAction.Pause, word = null),
        )) {
            // The broadcast that follows the result is missing, or arrives.
            for (broadcast in listOf(false, true)) {
                val h = harness(pauseRow(s, paused = c.start), pauseRow("other", paused = false))
                assertTrue(if (c.start) h.client.resume("mac", s) else h.client.pause("mac", s))
                h.client.received("mac", pauseResultFrame(h.sent.last().getString("id"), 6L, s to c.outcome))

                val confirmed = h.client.block()
                assertEquals(c.outcome, c.line, confirmed.stateLine)
                assertEquals(c.outcome, c.action, confirmed.button?.action)
                assertFalse("${c.outcome}: no request at the stale revision", confirmed.button?.enabled ?: false)
                assertEquals(c.outcome, c.word, sandboxAgentRowStatus(h.client.states["mac"], "running", s))
                val before = h.sent.size
                assertFalse(h.client.pause("mac", s))
                assertFalse(h.client.resume("mac", s))
                assertEquals(before, h.sent.size)
                if (!broadcast) continue

                h.client.received("mac", pauseStateFrame(6L, pauseRow(s, paused = !c.start), pauseRow("other", paused = false), partly = !c.start))
                val settled = h.client.block()
                assertEquals(c.outcome, c.line, settled.stateLine)
                assertEquals(c.outcome, PauseBlockButton(settled.button!!.label, true, c.action), settled.button)
                assertTrue(if (c.start) h.client.pause("mac", s) else h.client.resume("mac", s))
                assertEquals(6L, h.sent.last().getLong("revision"))
            }
        }
    }

    @Test
    fun an_unreadable_or_stopped_state_while_a_request_is_in_flight_keeps_it_pending() {
        for (frame in listOf(
            unreadableState,
            pauseStateFrame(6L, pauseRow(s, paused = false, why = "a_later_word")),
            pauseStateFrame(6L, pauseRow(s, paused = false, state = "stopped")),
        )) {
            val h = harness(pauseRow(s, paused = false))
            assertTrue(h.client.pause("mac", s))
            h.client.received("mac", frame)

            val pending = h.client.block()
            val words = listOfNotNull(pending.stateLine, pending.notice)
            assertTrue(words.toString(), words.none { "Nothing was changed" in it || "unaffected" in it })
            assertEquals(words.toString(), PauseBlockButton("Pausing…", false, PauseAction.Pause), pending.button)

            // Past the host's waits it says the pause may have acted.
            h.elapse(Long.MAX_VALUE)
            val slow = h.client.block()
            assertEquals(PauseBlockButton("Pausing…", false, PauseAction.Pause), slow.button)
            assertEquals("The pause may have reached mac. Refreshing…", slow.notice)
            assertFalse(slow.stateLine, "Nothing was changed" in slow.stateLine)
        }
    }
}
