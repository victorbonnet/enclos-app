package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Characterizes the action guards [HeldTaskClient] has today, through its own synchronous seam:
 * inbound frames by [HeldTaskClient.received], the person's taps by `resume` and `answer`, and
 * the connection's `authenticated`, `synced` and `ended`. Each guard has a negative control (no
 * request sent) and a positive one (the evidence that restores the actions, then a send).
 *
 * The client applies each frame as it arrives: there is no asynchronous persistence step here,
 * so these tests say nothing about one, nor about what is saved.
 */
class HeldTaskClientGuardTest {
    private val held = HeldTask(
        host = "mac", agent = "lab/main", conversation = "home.lab.main", task = "t_1", title = "Write the report",
        reason = "Gave up after 3 failures", since = 1_763_000_000, resume = "Runs it again with a fresh retry budget.",
        stateWire = "held", revision = 3,
    )

    private class Fixture {
        var connected = true
        val sent = mutableListOf<HeldTaskRequest>()
        val changed = mutableListOf<HeldTask>()
        val timers = mutableListOf<() -> Unit>()
        val resyncs = mutableListOf<String>()
        val home = Conversation("mac", "lab/main", "home.lab.main", home = true)
        val client = HeldTaskClient(
            send = { sent += it; true }, connected = { connected }, accepts = { it.belongsTo(home) },
            changed = { changed += it }, later = { _, callback -> timers += callback },
            resync = { resyncs += it; true },
        )

        /** [card] as a live `held_task` frame on the host's connection. */
        fun live(card: HeldTask): Boolean = client.received(card.host, frame("held_task", card))

        fun error(of: String, code: String): Boolean = client.received(
            "mac", JSONObject().put("v", 1).put("id", "e-1").put("type", "error").put("of", of).put("code", code),
        )

        /** Neither action can be tapped, and trying both sends nothing. */
        fun assertBlocked(card: HeldTask) {
            val before = sent.size
            assertFalse(client.canResume(card))
            assertFalse(client.canAnswer(card))
            assertNotNull(client.unavailable(card))
            assertNotNull(client.answerUnavailable(card))
            assertNull(client.resume(card))
            assertNull(client.answer(card, HeldTaskAnswer.Agent))
            assertNull(client.answer(card, HeldTaskAnswer.Text("Go ahead")))
            assertEquals(before, sent.size)
            assertFalse(card.key in client.pending)
        }

        /** Both actions can be tapped (nothing is sent here). */
        fun assertActionable(card: HeldTask) {
            assertNull(client.unavailable(card))
            assertNull(client.answerUnavailable(card))
            assertTrue(client.canResume(card))
            assertTrue(client.canAnswer(card))
        }
    }

    /** A host that takes answers, its connection synced, and [card] received live on it. */
    private fun ready(card: HeldTask = held): Fixture = Fixture().apply {
        client.authenticated(card.host, answers = true)
        assertTrue(live(card))
        client.synced(card.host)
    }

    /** A `held_task` frame naming [held]'s agent and task at [revision], whose card cannot be read. */
    private fun unreadableFrame(revision: Long): JSONObject =
        frame("held_task", held.copy(revision = revision)).apply { getJSONObject("held_task").put("resumable", "false") }

    // (1) A conflicting payload at the kept card's revision.

    @Test fun a_conflicting_payload_at_the_same_revision_keeps_the_card_and_blocks_both_actions() {
        val f = ready()
        f.assertActionable(held)
        f.client.edit(held, "Wait for Monday")
        val conflicting = held.copy(reason = "Blocked for a different decision")
        assertTrue(f.live(conflicting))
        // The kept card stays shown, unchanged, and the changed callback gets no new card.
        assertEquals(held, f.client.cards[held.key])
        assertEquals(listOf(held), f.changed)
        val why = "mac did not send this task since it connected, so its current state is unknown."
        assertEquals(why, f.client.unavailable(held))
        assertEquals(why, f.client.answerUnavailable(held))
        f.assertBlocked(held)
        // The conflicting payload is not the current card either.
        assertNull(f.client.resume(conflicting))
        assertNull(f.client.answer(conflicting, HeldTaskAnswer.Agent))
        assertTrue(f.sent.isEmpty())
        // The text typed for the kept card stays in Your answer.
        assertEquals("Wait for Monday", f.client.draftFor(held))
    }

    @Test fun after_a_conflict_a_sync_end_a_cached_copy_or_an_older_receipt_restores_nothing() {
        val f = ready()
        f.live(held.copy(reason = "Blocked for a different decision"))
        f.client.synced("mac")
        f.assertBlocked(held)
        f.client.merge(held, cached = true)
        f.assertBlocked(held)
        f.live(held.copy(reason = "An older decision", revision = 2))
        assertEquals(held, f.client.cards[held.key])
        f.assertBlocked(held)
        assertTrue(f.sent.isEmpty())
    }

    @Test fun after_a_conflict_the_matching_card_received_again_restores_both_actions() {
        for (action in listOf("resume", "answer")) {
            val f = ready()
            f.client.edit(held, "Wait for Monday")
            f.live(held.copy(reason = "Blocked for a different decision"))
            f.assertBlocked(held)
            assertTrue(f.live(held))
            f.assertActionable(held)
            assertEquals("Wait for Monday", f.client.draftFor(held))
            val id = if (action == "resume") f.client.resume(held) else f.client.answer(held, HeldTaskAnswer.Text("Wait for Monday"))
            assertNotNull(action, id)
            assertEquals(action, id, f.sent.single().id)
            assertEquals(action, held, f.sent.single().card)
        }
    }

    @Test fun after_a_conflict_a_newer_card_restores_both_actions_for_it_only() {
        val f = ready()
        f.live(held.copy(reason = "Blocked for a different decision"))
        val newer = held.copy(reason = "Asked again", revision = 4)
        assertTrue(f.live(newer))
        assertEquals(newer, f.client.cards[held.key])
        f.assertActionable(newer)
        // The card shown before is not the current one.
        assertNull(f.client.resume(held))
        assertNull(f.client.answer(held, HeldTaskAnswer.Agent))
        assertTrue(f.sent.isEmpty())
        assertNotNull(f.client.answer(newer, HeldTaskAnswer.Agent))
        assertEquals(newer, f.sent.single().card)
    }

    @Test fun an_older_payload_says_nothing_of_the_kept_card() {
        // Control: only a payload at the kept card's own revision unverifies it.
        val f = ready()
        f.live(held.copy(reason = "An older decision", revision = 2))
        assertEquals(held, f.client.cards[held.key])
        f.assertActionable(held)
        assertNotNull(f.client.resume(held))
        assertEquals(1, f.sent.size)
    }

    // (2) A newer revision this app cannot read.

    @Test fun a_newer_unreadable_card_is_recorded_and_blocks_both_actions() {
        val f = ready()
        assertTrue(f.client.received("mac", unreadableFrame(4)))
        assertEquals(4L, f.client.unreadable[held.key])
        // The kept card stays shown.
        assertEquals(held, f.client.cards[held.key])
        assertEquals(listOf(held), f.changed)
        assertEquals("mac sent a newer version of this task that this app cannot read. Update the app to resume it.", f.client.unavailable(held))
        assertEquals("mac sent a newer version of this task that this app cannot read. Update the app to answer.", f.client.answerUnavailable(held))
        f.assertBlocked(held)
        // The kept card received again, and the sync's end, are not that newer card.
        f.live(held)
        f.client.synced("mac")
        assertEquals(4L, f.client.unreadable[held.key])
        f.assertBlocked(held)
        assertTrue(f.sent.isEmpty())
    }

    @Test fun an_equal_or_older_unreadable_card_records_no_newer_version() {
        val f = ready()
        for (revision in listOf(3L, 2L, 0L)) {
            assertTrue(f.client.received("mac", unreadableFrame(revision)))
            assertTrue("revision $revision", f.client.unreadable.isEmpty())
            assertEquals(held, f.client.cards[held.key])
            // Characterized as it is today: such a frame leaves the kept card verified.
            f.assertActionable(held)
        }
        // A frame that does not name its revision, agent or task records nothing either.
        for (field in listOf("revision", "agent", "task")) {
            val frame = unreadableFrame(9).apply { getJSONObject("held_task").remove(field) }
            assertTrue(f.client.received("mac", frame))
            assertTrue(field, f.client.unreadable.isEmpty())
        }
        assertTrue(f.sent.isEmpty())
        assertNotNull(f.client.resume(held))
        assertEquals(1, f.sent.size)
    }

    @Test fun an_unreadable_card_with_no_kept_card_records_nothing() {
        // Characterized as it is today: the newer version is measured against a kept card only.
        val f = Fixture()
        f.client.authenticated("mac", answers = true)
        assertTrue(f.client.received("mac", unreadableFrame(4)))
        assertTrue(f.client.unreadable.isEmpty())
        assertTrue(f.client.cards.isEmpty())
        assertTrue(f.sent.isEmpty())
    }

    @Test fun only_a_readable_live_card_at_least_as_new_clears_the_unreadable_version() {
        val f = ready()
        f.client.received("mac", unreadableFrame(4))
        // An equal or older unreadable frame does not lower it; a newer one raises it.
        f.client.received("mac", unreadableFrame(3))
        f.client.received("mac", unreadableFrame(4))
        assertEquals(4L, f.client.unreadable[held.key])
        f.client.received("mac", unreadableFrame(5))
        assertEquals(5L, f.client.unreadable[held.key])
        // A readable card newer than the kept one but older than the unreadable one: kept, still blocked.
        val four = held.copy(reason = "Asked again", revision = 4)
        f.live(four)
        assertEquals(four, f.client.cards[held.key])
        assertEquals(5L, f.client.unreadable[held.key])
        f.assertBlocked(four)
        // The same revision from the cache is not a receipt.
        val five = held.copy(reason = "Asked once more", revision = 5)
        f.client.merge(five, cached = true)
        assertEquals(five, f.client.cards[held.key])
        assertEquals(5L, f.client.unreadable[held.key])
        f.assertBlocked(five)
        assertTrue(f.sent.isEmpty())
        // Received live on this connection: cleared, and both actions back.
        f.live(five)
        assertNull(f.client.unreadable[held.key])
        f.assertActionable(five)
        assertNotNull(f.client.resume(five))
        assertEquals(five, f.sent.single().card)
    }

    @Test fun a_doubt_with_a_newer_unreadable_card_stays_unknown_after_the_sync() {
        val f = ready()
        val id = f.client.resume(held)!!
        f.error(id, "unconfirmed")
        f.client.received("mac", unreadableFrame(4))
        // Even the kept card received after the doubt does not settle it.
        f.live(held)
        f.client.synced("mac")
        assertEquals(true, f.client.uncertain[held.key])
        assertEquals("The task may have resumed. mac sent a newer version of this task that this app cannot read.", f.client.notes[held.key])
        f.assertBlocked(held)
        assertEquals(1, f.sent.size)
        // A readable card of that revision, then a sync: settled.
        val four = held.copy(reason = "Asked again", revision = 4)
        f.live(four)
        f.client.synced("mac")
        assertNull(f.client.uncertain[held.key])
        assertNull(f.client.unreadable[held.key])
        assertEquals("Checked: mac still lists it as held.", f.client.notes[held.key])
        f.assertActionable(four)
        assertEquals(1, f.sent.size)
    }

    // (3) A receipt before or after the doubt: only one received since the doubt settles it.

    @Test fun a_matching_card_received_before_an_unconfirmed_resume_does_not_settle_it() {
        val f = ready()
        val id = f.client.resume(held)!!
        // The bridge sends the card again while the request waits: before the doubt.
        f.live(held)
        f.error(id, "unconfirmed")
        f.client.synced("mac")
        assertEquals(true, f.client.uncertain[held.key])
        assertEquals("mac did not send this task when it synced. The task may have resumed.", f.client.notes[held.key])
        assertEquals("mac did not send this task when it synced, so the outcome is still unknown. Reconnect to check.", f.client.unavailable(held))
        f.assertBlocked(held)
        assertEquals(1, f.sent.size)
        // The card received after the doubt, then a sync: settled, Resume again by a new tap only.
        f.live(held)
        f.client.synced("mac")
        assertNull(f.client.uncertain[held.key])
        assertEquals("Checked: mac still lists it as held.", f.client.notes[held.key])
        f.assertActionable(held)
        assertEquals(1, f.sent.size)
        assertNotNull(f.client.resume(held))
        assertEquals(2, f.sent.size)
    }

    @Test fun a_matching_card_received_after_an_unconfirmed_resume_settles_it_at_the_sync() {
        val f = ready()
        val id = f.client.resume(held)!!
        f.error(id, "unconfirmed")
        f.live(held)
        // Not before the sync ends.
        f.assertBlocked(held)
        f.client.synced("mac")
        assertNull(f.client.uncertain[held.key])
        assertEquals("Checked: mac still lists it as held.", f.client.notes[held.key])
        f.assertActionable(held)
        assertEquals(1, f.sent.size)
    }

    @Test fun the_doubt_of_a_timeout_begins_when_the_timer_fires_not_when_the_request_was_sent() {
        for (receivedBeforeTimeout in listOf(true, false)) {
            val f = ready()
            f.client.resume(held)!!
            if (receivedBeforeTimeout) f.live(held)
            f.timers.single()()
            if (!receivedBeforeTimeout) f.live(held)
            f.client.synced("mac")
            if (receivedBeforeTimeout) {
                assertEquals(true, f.client.uncertain[held.key])
                f.assertBlocked(held)
            } else {
                assertNull(f.client.uncertain[held.key])
                f.assertActionable(held)
            }
            assertEquals(1, f.sent.size)
        }
    }

    @Test fun an_unconfirmed_answer_follows_the_same_order_and_keeps_its_text() {
        for (receivedBeforeDoubt in listOf(true, false)) {
            val f = ready()
            f.client.edit(held, "Wait for Monday")
            val id = f.client.answer(held, HeldTaskAnswer.Text("Wait for Monday"))!!
            if (receivedBeforeDoubt) f.live(held)
            f.error(id, "unconfirmed")
            if (!receivedBeforeDoubt) f.live(held)
            f.client.synced("mac")
            if (receivedBeforeDoubt) {
                assertEquals(true, f.client.uncertain[held.key])
                assertEquals("mac did not send this task when it synced, so whether your answer reached the agent is unknown.", f.client.notes[held.key])
                f.assertBlocked(held)
            } else {
                assertNull(f.client.uncertain[held.key])
                // A still-held card does not say whether the earlier answer arrived.
                assertEquals("Checked: mac still lists it as waiting for you.", f.client.notes[held.key])
                f.assertActionable(held)
            }
            // Either way the text stays, marked as tried.
            assertEquals("Wait for Monday", f.client.draftFor(held))
            assertTrue(f.client.draftAttempted(held))
            assertEquals(1, f.sent.size)
        }
    }

    @Test fun after_a_doubt_a_cached_copy_a_conflicting_payload_or_an_earlier_connections_receipt_settles_nothing() {
        for (case in listOf("cached", "conflicting", "older", "earlier connection")) {
            val f = ready()
            val id = f.client.resume(held)!!
            f.error(id, "unconfirmed")
            when (case) {
                "cached" -> f.client.merge(held, cached = true)
                "conflicting" -> f.live(held.copy(reason = "Blocked for a different decision"))
                "older" -> f.live(held.copy(reason = "An older decision", revision = 2))
                "earlier connection" -> {
                    // Received after the doubt, but on the connection that then ended.
                    f.live(held)
                    f.client.ended("mac")
                    f.client.authenticated("mac", answers = true)
                }
            }
            f.client.synced("mac")
            assertEquals(case, true, f.client.uncertain[held.key])
            assertEquals(case, held, f.client.cards[held.key])
            f.assertBlocked(held)
            assertEquals(case, 1, f.sent.size)
        }
    }
}

private fun frame(type: String, card: HeldTask): JSONObject =
    JSONObject().put("v", 1).put("id", "b-1").put("type", type).put("held_task", card.json())
