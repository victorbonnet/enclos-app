package io.github.victorbonnet.enclos

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Per-card freshness from a card actually received on the current connection, and the
 * `held_tasks.sync.v1` snapshot transaction (docs/spec.md, Held tasks, Kept): staged per
 * authenticated connection, validated whole before anything is applied, committed only for the
 * cards it lists. Absence retires nothing in this version.
 */
class HeldTaskSnapshotTest {
    private val held = HeldTask(
        host = "mac", agent = "lab/main", conversation = "home.lab.main", task = "t_1", title = "Write the report",
        reason = "Gave up after 3 failures", since = 1_763_000_000, resume = "Runs it again with a fresh retry budget.",
        stateWire = "held", revision = 3,
    )
    private val other = held.copy(task = "t_2", title = "Other", revision = 5)

    private class Fixture(val hosts: Set<String> = setOf("mac")) {
        var connected = true
        val sent = mutableListOf<HeldTaskRequest>()
        val changed = mutableListOf<HeldTask>()
        val committed = mutableListOf<List<HeldTask>>()
        val timers = mutableListOf<Pair<Long, () -> Unit>>()
        val resyncs = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        val homes = hosts.map { Conversation(it, "lab/main", "home.lab.main", home = true) }
        val client = HeldTaskClient(
            send = { sent += it; true }, connected = { connected }, accepts = { c -> homes.any(c::belongsTo) },
            changed = { changed += it }, later = { wait, callback -> timers += wait to callback },
            resync = { resyncs += it; true }, dropped = { dropped += it },
            committed = { committed += it },
        )
    }

    private fun begin(id: String = "hts-1", scope: Any = 1, states: Any = JSONArray(listOf("held", "answered"))) =
        JSONObject().put("v", 1).put("id", "f-b").put("type", "held_tasks.sync.begin")
            .put("sync_id", id).put("scope_version", scope).put("states", states)

    private fun item(card: HeldTask, index: Any, id: String = "hts-1") =
        JSONObject().put("v", 1).put("id", "f-i").put("type", "held_tasks.sync.item")
            .put("sync_id", id).put("index", index).put("held_task", card.json())

    private fun end(
        count: Any, id: String = "hts-1", complete: Any = true, scope: Any = 1,
        states: Any = JSONArray(listOf("held", "answered")),
    ) = JSONObject().put("v", 1).put("id", "f-e").put("type", "held_tasks.sync.end")
        .put("sync_id", id).put("scope_version", scope).put("states", states).put("count", count).put("complete", complete)

    private fun live(card: HeldTask) = JSONObject().put("v", 1).put("id", "f-l").put("type", "held_task").put("held_task", card.json())

    private fun Fixture.snapshot(host: String, vararg cards: HeldTask, id: String = "hts-1") {
        assertTrue(client.received(host, begin(id)))
        cards.forEachIndexed { i, c -> assertTrue(client.received(host, item(c, i, id))) }
        assertTrue(client.received(host, end(cards.size, id)))
    }

    /** A cached card on a host whose new connection negotiated the snapshot transaction. */
    private fun Fixture.cachedAndConnected(vararg cards: HeldTask, snapshots: Boolean = true) {
        cards.forEach { client.merge(it, cached = true) }
        client.authenticated("mac", answers = true, snapshots = snapshots)
    }

    // Generic `synced` is history only.

    @Test fun a_sync_that_did_not_send_the_card_does_not_make_it_actionable() {
        val f = Fixture()
        f.cachedAndConnected(held, snapshots = false)
        f.client.synced("mac")
        assertFalse(f.client.canResume(held))
        assertFalse(f.client.canAnswer(held))
        assertEquals("mac did not send this task since it connected, so its current state is unknown.", f.client.unavailable(held))
        assertNull(f.client.resume(held))
        // Kept as last known: an old bridge's omission deletes nothing.
        assertEquals(held, f.client.cards[held.key])
        // Received live afterwards: actionable.
        f.client.received("mac", live(held))
        assertTrue(f.client.canResume(held))
    }

    @Test fun a_card_received_on_an_earlier_connection_is_not_fresh_on_the_next() {
        val f = Fixture()
        f.client.authenticated("mac")
        f.client.received("mac", live(held))
        f.client.synced("mac")
        assertTrue(f.client.canResume(held))
        f.client.ended("mac")
        f.client.authenticated("mac")
        f.client.synced("mac")
        assertFalse(f.client.canResume(held))
    }

    @Test fun an_older_revision_received_does_not_verify_the_newer_card_kept() {
        val f = Fixture()
        val newer = held.copy(revision = 7)
        f.client.merge(newer, cached = true)
        f.client.authenticated("mac")
        f.client.received("mac", live(held))
        f.client.synced("mac")
        assertEquals(newer, f.client.cards[held.key])
        assertFalse(f.client.canResume(newer))
    }

    @Test fun a_reused_revision_only_verifies_the_kept_card_if_its_content_matches() {
        for (inSnapshot in listOf(false, true)) {
            val f = Fixture()
            f.cachedAndConnected(held)
            val restored = held.copy(stateWire = "answered")
            fun receive(card: HeldTask, id: String) {
                if (inSnapshot) f.snapshot("mac", card, id = id)
                else f.client.received("mac", live(card))
                f.client.synced("mac")
            }

            receive(restored, "conflict")
            assertEquals(held, f.client.cards[held.key])
            assertFalse(f.client.canResume(held))
            assertFalse(f.client.canAnswer(held))
            assertNull(f.client.resume(held))
            receive(held, "identical")
            assertTrue(f.client.canResume(held))
            assertTrue(f.client.canAnswer(held))
            receive(restored, "conflict-after-receipt")
            assertFalse(f.client.canResume(held))
            assertTrue(f.sent.isEmpty())
        }
    }

    @Test fun the_device_does_not_advertise_held_task_snapshots() {
        assertFalse(HELD_TASKS_SYNC_V1 in DEVICE_CAPABILITIES)
    }

    @Test fun a_conflicting_correlated_result_cannot_confirm_resume_or_answer() {
        for (answer in listOf(false, true)) {
            val f = Fixture()
            f.client.authenticated("mac", answers = true)
            f.client.received("mac", live(held))
            f.client.synced("mac")
            val id = if (answer) f.client.answer(held, HeldTaskAnswer.Agent)!! else f.client.resume(held)!!
            val conflicting = held.copy(stateWire = if (answer) "answered" else "resumed")

            assertFalse(f.client.result("mac", id, conflicting))
            assertEquals(id, f.client.pending[held.key]?.id)
            f.timers.single().second()
            val doubt = f.client.notes[held.key]
            assertNotNull(doubt)
            assertFalse(f.client.result("mac", id, conflicting))
            assertEquals(doubt, f.client.notes[held.key])
            assertEquals(true, f.client.uncertain[held.key])
            f.client.synced("mac")
            assertEquals(held, f.client.cards[held.key])
            assertEquals(true, f.client.uncertain[held.key])
            assertNull(f.client.receipts[held.key])
            assertNull(f.client.answered[held.key])
            assertFalse(f.client.canResume(held))
            assertFalse(f.client.canAnswer(held))
            assertNull(f.client.resume(held))
            assertNull(f.client.answer(held, HeldTaskAnswer.Agent))
            assertEquals(id, f.sent.single().id)

            val confirmed = conflicting.copy(revision = held.revision + 1)
            f.client.received("mac", live(confirmed))
            assertTrue(f.client.result("mac", id, confirmed))
            assertEquals(confirmed, f.client.cards[held.key])
            assertNull(f.client.uncertain[held.key])
            assertNull(f.client.notes[held.key])
            assertEquals(if (answer) null else id, f.client.receipts[held.key])
            assertEquals(if (answer) id else null, f.client.answered[held.key])
        }
    }

    @Test fun an_unreadable_update_keeps_the_doubt_and_notice_until_a_readable_resolution() {
        val f = Fixture()
        f.client.authenticated("mac", answers = true)
        f.client.received("mac", live(held))
        f.client.synced("mac")
        val id = f.client.resume(held)!!
        f.client.received("mac", JSONObject().put("type", "error").put("of", id).put("code", "unconfirmed"))
        val refreshing = "The task may have resumed. Refreshing…"
        val newer = held.copy(revision = held.revision + 1)
        val malformed = live(newer).apply { getJSONObject("held_task").remove("title") }
        f.client.received("mac", malformed)
        assertEquals(true, f.client.uncertain[held.key])
        assertEquals(refreshing, f.client.notes[held.key])
        f.client.synced("mac")
        val notice = "The task may have resumed. mac sent a newer version of this task that this app cannot read."
        assertEquals(newer.revision, f.client.unreadable[held.key])
        assertEquals(true, f.client.uncertain[held.key])
        assertEquals(notice, f.client.notes[held.key])
        assertFalse(f.client.canResume(held))
        assertTrue(f.client.unavailable(held)!!.contains("cannot read"))

        f.client.received("mac", live(held))
        f.client.synced("mac")
        assertEquals(true, f.client.uncertain[held.key])
        assertEquals(notice, f.client.notes[held.key])

        f.client.received("mac", live(newer))
        f.client.synced("mac")
        assertNull(f.client.unreadable[held.key])
        assertNull(f.client.uncertain[held.key])
        assertEquals("Checked: mac still lists it as held.", f.client.notes[held.key])
        assertTrue(f.client.canResume(newer))
    }

    @Test fun a_doubt_is_not_settled_by_a_sync_that_did_not_send_the_card_again() {
        val f = Fixture()
        f.client.authenticated("mac")
        f.client.received("mac", live(held))
        f.client.synced("mac")
        val id = f.client.resume(held)!!
        f.client.received("mac", JSONObject().put("type", "error").put("of", id).put("code", "unconfirmed"))
        assertEquals(true, f.client.uncertain[held.key])
        f.client.synced("mac")
        // Not listed since the doubt: still unknown, never "still held".
        assertEquals(true, f.client.uncertain[held.key])
        assertFalse(f.client.canResume(held))
        assertFalse(f.client.notes[held.key]!!.contains("Checked"))
        assertTrue(f.client.notes[held.key]!!.contains("may have resumed"))
        assertEquals("mac did not send this task when it synced, so the outcome is still unknown. Reconnect to check.", f.client.unavailable(held))
        // The next sync that sends it settles it.
        f.client.received("mac", live(held))
        f.client.synced("mac")
        assertNull(f.client.uncertain[held.key])
        assertEquals("Checked: mac still lists it as held.", f.client.notes[held.key])
        assertTrue(f.client.canResume(held))
        assertEquals(1, f.sent.size)
    }

    @Test fun a_connection_that_ended_mid_answer_is_settled_only_by_a_card_of_the_next_connection() {
        val f = Fixture()
        f.client.authenticated("mac", answers = true)
        f.client.received("mac", live(held))
        f.client.synced("mac")
        f.client.edit(held, "Wait for Monday")
        assertNotNull(f.client.answer(held, HeldTaskAnswer.Text("Wait for Monday")))
        f.connected = false; f.client.ended("mac")
        f.connected = true; f.client.authenticated("mac", answers = true)
        f.client.synced("mac")
        assertEquals(true, f.client.uncertain[held.key])
        assertTrue(f.client.notes[held.key]!!.contains("whether your answer reached the agent"))
        // The typed text is kept apart for review, as before.
        assertEquals("Wait for Monday", f.client.earlier(held)?.text)
        assertFalse(f.client.useEarlier(held))
    }

    // The snapshot transaction.

    @Test fun a_complete_snapshot_commits_its_cards_at_its_end_only() {
        val f = Fixture()
        f.client.authenticated("mac", snapshots = true)
        f.client.received("mac", begin())
        f.client.received("mac", item(held, 0))
        f.client.received("mac", item(other, 1))
        // Staged: nothing shown, saved or fresh yet.
        assertTrue(f.client.cards.isEmpty())
        assertTrue(f.changed.isEmpty())
        assertTrue(f.committed.isEmpty())
        f.client.received("mac", end(2))
        assertEquals(setOf(held.key, other.key), f.client.cards.keys)
        // Saved together, once.
        assertEquals(listOf(listOf(held, other)), f.committed)
        assertTrue(f.changed.isEmpty())
        f.client.synced("mac")
        assertTrue(f.client.canResume(held))
        assertTrue(f.client.canResume(other))
    }

    @Test fun an_empty_complete_snapshot_is_valid_and_retires_nothing() {
        val f = Fixture()
        f.cachedAndConnected(held)
        f.snapshot("mac")
        f.client.synced("mac")
        // Absence is not acted on in this version: the card stays as last known, unverified.
        assertEquals(held, f.client.cards[held.key])
        assertEquals(HeldTaskState.Held, f.client.cards[held.key]!!.state)
        assertFalse(f.client.canResume(held))
        assertTrue(f.committed.isEmpty())
        assertTrue(f.dropped.none { "retire" in it })
    }

    @Test fun a_card_absent_from_a_complete_snapshot_keeps_its_pending_doubt_and_draft() {
        val f = Fixture()
        f.client.authenticated("mac", answers = true, snapshots = true)
        f.snapshot("mac", held, other)
        f.client.synced("mac")
        f.client.edit(held, "Keep me")
        val id = f.client.answer(held, HeldTaskAnswer.Text("Keep me"))!!
        f.client.received("mac", JSONObject().put("type", "error").put("of", id).put("code", "internal"))
        assertEquals(true, f.client.uncertain[held.key])
        // The resync's snapshot lists only the other card.
        f.snapshot("mac", other, id = "hts-2")
        f.client.synced("mac")
        assertEquals(held, f.client.cards[held.key])
        assertEquals(true, f.client.uncertain[held.key])
        assertNull(f.client.answered[held.key])
        assertEquals("Keep me", f.client.draftFor(held))
        assertTrue(f.client.draftAttempted(held))
        assertEquals(1, f.sent.size)
    }

    @Test fun a_snapshot_that_still_lists_the_card_does_not_settle_an_earlier_answer() {
        val f = Fixture()
        f.client.authenticated("mac", answers = true, snapshots = true)
        f.snapshot("mac", held)
        f.client.synced("mac")
        val id = f.client.answer(held, HeldTaskAnswer.Agent)!!
        f.client.received("mac", JSONObject().put("type", "error").put("of", id).put("code", "unconfirmed"))
        f.snapshot("mac", held, id = "hts-2")
        f.client.synced("mac")
        assertNull(f.client.uncertain[held.key])
        // Listed again: still waiting, never "answered" or "delivered".
        assertNull(f.client.answered[held.key])
        assertEquals("Checked: mac still lists it as waiting for you.", f.client.notes[held.key])
        assertEquals(HeldTaskState.Held, f.client.cards[held.key]!!.state)
    }

    @Test fun a_staged_card_never_replaces_a_newer_live_one_and_does_not_verify_it() {
        val f = Fixture()
        f.client.authenticated("mac", snapshots = true)
        f.client.received("mac", begin())
        f.client.received("mac", item(held, 0))
        val newer = held.copy(stateWire = "released", revision = 9)
        f.client.received("mac", live(newer))
        f.client.received("mac", end(1))
        assertEquals(newer, f.client.cards[held.key])
        assertTrue(f.committed.isEmpty())
    }

    @Test fun every_invalid_transaction_applies_nothing_and_keeps_the_cache() {
        val newer = held.copy(reason = "Asked again", revision = 4)
        val cases: Map<String, Fixture.() -> Unit> = mapOf(
            "unknown scope version" to { client.received("mac", begin(scope = 2)); client.received("mac", item(newer, 0)); client.received("mac", end(1, scope = 2)) },
            "scope version not an integer" to { client.received("mac", begin(scope = "1")); client.received("mac", item(newer, 0)); client.received("mac", end(1)) },
            "other states" to { client.received("mac", begin(states = JSONArray(listOf("held")))); client.received("mac", item(newer, 0)); client.received("mac", end(1)) },
            "repeated state" to { client.received("mac", begin(states = JSONArray(listOf("held", "held")))); client.received("mac", item(newer, 0)); client.received("mac", end(1)) },
            "end with other states" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end(1, states = JSONArray(listOf("answered", "held", "resumed")))) },
            "end with other scope" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end(1, scope = 3)) },
            "no sync id" to { client.received("mac", begin(id = "")); client.received("mac", item(newer, 0, id = "")); client.received("mac", end(1, id = "")) },
            "duplicate card" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", item(newer, 1)); client.received("mac", end(2)) },
            "reordered index" to { client.received("mac", begin()); client.received("mac", item(other, 1)); client.received("mac", item(newer, 0)); client.received("mac", end(2)) },
            "missing index" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", item(other, 2)); client.received("mac", end(2)) },
            "index not an integer" to { client.received("mac", begin()); client.received("mac", item(newer, "0")); client.received("mac", end(1)) },
            "count too high" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end(2)) },
            "count too low" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", item(other, 1)); client.received("mac", end(1)) },
            "count not an integer" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end("1")) },
            "incomplete" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end(1, complete = false)) },
            "complete not a boolean" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end(1, complete = "true")) },
            "item of another sync" to { client.received("mac", begin()); client.received("mac", item(newer, 0, id = "hts-x")); client.received("mac", end(1)) },
            "end of another sync" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end(1, id = "hts-x")) },
            "unreadable card" to {
                client.received("mac", begin())
                client.received("mac", item(newer, 0).apply { getJSONObject("held_task").put("resumable", "no") })
                client.received("mac", end(1))
            },
            "card without its state" to {
                client.received("mac", begin())
                client.received("mac", item(newer, 0).apply { getJSONObject("held_task").remove("state") })
                client.received("mac", end(1))
            },
            "card out of scope" to { client.received("mac", begin()); client.received("mac", item(newer.copy(stateWire = "resumed"), 0)); client.received("mac", end(1)) },
            "item without card" to { client.received("mac", begin()); client.received("mac", item(newer, 0).apply { remove("held_task") }); client.received("mac", end(1)) },
            "overlapping begin" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", begin("hts-2")); client.received("mac", end(1)); client.received("mac", end(0, id = "hts-2")) },
            "begin again with the same id" to { client.received("mac", begin()); client.received("mac", end(0)); client.received("mac", begin()); client.received("mac", item(newer, 0)); client.received("mac", end(1)) },
            "interrupted by the connection's end" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.ended("mac"); client.received("mac", end(1)) },
            "interrupted by a new connection" to {
                client.received("mac", begin()); client.received("mac", item(newer, 0))
                client.authenticated("mac", answers = true, snapshots = true)
                client.received("mac", end(1))
            },
            "interrupted by the sync's end" to { client.received("mac", begin()); client.received("mac", item(newer, 0)); client.synced("mac"); client.received("mac", end(1)) },
            "end alone" to { client.received("mac", end(0)); client.received("mac", item(newer, 0)); client.received("mac", end(1)) },
            "too many cards" to {
                client.received("mac", begin())
                (0..MAX_HELD_TASKS_SYNC_ITEMS).forEach { i -> client.received("mac", item(newer.copy(task = "t_$i"), i)) }
                client.received("mac", end(MAX_HELD_TASKS_SYNC_ITEMS + 1))
            },
        )
        for ((name, run) in cases) {
            val f = Fixture()
            f.cachedAndConnected(held)
            f.run()
            assertEquals(name, held, f.client.cards[held.key])
            assertNull(name, f.client.cards[HeldTaskKey("mac", "lab/main", "t_0")])
            assertTrue(name, f.committed.isEmpty())
            assertTrue(name, f.changed.isEmpty())
            f.client.synced("mac")
            assertFalse(name, f.client.canResume(held))
        }
    }

    @Test fun an_oversized_transaction_applies_nothing() {
        val f = Fixture()
        f.cachedAndConnected(held)
        // Wide characters, so the byte bound is reached before the count bound.
        val reason = "€".repeat(MAX_HELD_REASON_CHARS)
        val error = "€".repeat(MAX_HELD_ERROR_CHARS)
        f.client.received("mac", begin())
        var i = 0
        var bytes = 0L
        while (bytes <= MAX_HELD_TASKS_SYNC_BYTES) {
            val frame = item(held.copy(task = "t_$i", reason = reason, lastError = error), i)
            bytes += frame.toString().toByteArray(Charsets.UTF_8).size
            f.client.received("mac", frame)
            i++
        }
        assertTrue(i < MAX_HELD_TASKS_SYNC_ITEMS)
        f.client.received("mac", end(i))
        assertEquals(setOf(held.key), f.client.cards.keys)
        assertTrue(f.committed.isEmpty())
    }

    @Test fun a_host_without_the_capability_never_applies_a_transaction() {
        val f = Fixture()
        f.cachedAndConnected(held, snapshots = false)
        val newer = held.copy(revision = 4)
        f.client.received("mac", begin()); f.client.received("mac", item(newer, 0)); f.client.received("mac", end(1))
        assertEquals(held, f.client.cards[held.key])
        assertTrue(f.committed.isEmpty())
    }

    @Test fun one_hosts_transaction_never_touches_another_hosts_cards() {
        val f = Fixture(setOf("mac", "pi"))
        val pi = held.copy(host = "pi")
        f.client.merge(held, cached = true); f.client.merge(pi, cached = true)
        f.client.authenticated("mac", snapshots = true)
        f.client.authenticated("pi", snapshots = true)
        // Frames of pi's connection: the cards are read as pi's, whatever host they would name.
        f.client.received("pi", begin())
        f.client.received("mac", begin())
        f.client.received("pi", item(held.copy(revision = 8), 0))
        f.client.received("pi", end(1))
        assertEquals(pi.copy(revision = 8), f.client.cards[pi.key])
        assertEquals(held, f.client.cards[held.key])
        // Mac's own transaction is still open, and pi's frames did not end it.
        f.client.received("mac", item(held.copy(revision = 6), 0))
        f.client.received("mac", end(1))
        assertEquals(held.copy(revision = 6), f.client.cards[held.key])
        // Forgetting pi drops a transaction staged there.
        f.client.received("pi", begin("hts-9")); f.client.received("pi", item(pi.copy(revision = 11), 0))
        f.client.forget("pi")
        f.client.received("pi", end(1, id = "hts-9"))
        assertNull(f.client.cards[pi.key])
    }

    @Test fun a_card_of_a_deleted_home_in_a_snapshot_is_dropped_alone() {
        val f = Fixture()
        f.client.authenticated("mac", snapshots = true)
        val elsewhere = held.copy(task = "t_9", conversation = "deleted.conv")
        f.snapshot("mac", held, elsewhere)
        assertEquals(setOf(held.key), f.client.cards.keys)
        assertEquals(listOf(listOf(held)), f.committed)
        assertEquals(1, f.dropped.count { "t_9" in it })
    }

    @Test fun a_snapshot_keeps_the_text_typed_for_the_same_card_and_moves_it_apart_for_a_newer_one() {
        val f = Fixture()
        f.client.authenticated("mac", answers = true, snapshots = true)
        f.snapshot("mac", held)
        f.client.synced("mac")
        f.client.edit(held, "Draft")
        f.snapshot("mac", held, id = "hts-2")
        assertEquals("Draft", f.client.draftFor(held))
        val newer = held.copy(revision = 4, reason = "Asked again")
        f.snapshot("mac", newer, id = "hts-3")
        assertEquals("", f.client.draftFor(newer))
        assertEquals(HeldTaskEarlier("Draft", HeldTaskEarlierReason.RequestChanged), f.client.earlier(newer))
        assertTrue(f.sent.isEmpty())
    }

    @Test fun transaction_frames_never_throw_on_missing_fields() {
        val f = Fixture()
        f.cachedAndConnected(held)
        for (type in listOf("held_tasks.sync.begin", "held_tasks.sync.item", "held_tasks.sync.end")) {
            assertTrue(type, f.client.received("mac", JSONObject().put("type", type)))
        }
        assertEquals(setOf(held.key), f.client.cards.keys)
    }

    @Test fun the_transaction_types_are_known_to_the_app() {
        for (type in listOf("held_tasks.sync.begin", "held_tasks.sync.item", "held_tasks.sync.end")) {
            assertTrue(type, type in BRIDGE_TYPES)
        }
        assertEquals("held_tasks.sync.v1", HELD_TASKS_SYNC_V1)
    }
}
