package io.github.victorbonnet.enclos

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * [HeldTaskClient] over the production [Store] (Robolectric's SQLite), with synthetic local
 * events only: a card is shown once it is written with its fence, outcomes apply in the order
 * the writes were asked for, a sync's end waits for the cards before it, a failed write (a
 * test-only SQLite trigger) changes nothing kept and shows the card from memory with no action, and after a
 * close and reopen the fence decides before any incoming card. The writes and their callbacks
 * are queued here as AppModel's saving executor and main thread queue them, and run in order.
 */
@RunWith(RobolectricTestRunner::class)
class HeldTaskDurableClientTest {
    private lateinit var context: Context
    private val name = "held-durable-test.db"
    private val home = Conversation("mac", "lab/main", "home.lab.main", home = true)
    private val held = HeldTask(
        host = "mac", agent = "lab/main", conversation = "home.lab.main", task = "t_1", title = "Write the report",
        reason = "Gave up", since = 1_763_000_000, resume = "", stateWire = "held", revision = 3,
    )

    @Before fun start() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(name)
    }

    @After fun end() {
        context.deleteDatabase(name)
    }

    /** A client whose writes go to [store], in order: [writes] as the saving thread runs them, [callbacks] as the main thread does. */
    private inner class Pipe(val store: Store) {
        val writes = ArrayDeque<() -> Unit>()
        val callbacks = ArrayDeque<() -> Unit>()
        val sent = mutableListOf<HeldTaskRequest>()
        val dropped = mutableListOf<String>()
        var connected = true
        /** The whole store unavailable, its fences unread: a database that cannot be opened. */
        var broken = false
        val timers = ArrayDeque<() -> Unit>()
        val client = HeldTaskClient(
            send = { sent += it; true }, connected = { connected }, accepts = { true }, changed = { error("saved by persist") },
            later = { _, action -> timers += action }, resync = { true }, dropped = { dropped += it }, committed = { error("saved by persist") },
            persist = { cards, done ->
                writes += {
                    val outcomes = if (cards.isEmpty()) emptyList() else if (broken) null else runCatching { store.heldTasks(cards) }.getOrNull()
                    callbacks += { done(outcomes) }
                }
            },
        )

        fun drainWrites() { while (writes.isNotEmpty()) writes.removeFirst()() }
        fun drainCallbacks() { while (callbacks.isNotEmpty()) callbacks.removeFirst()() }
        fun drain() { drainWrites(); drainCallbacks() }

        fun live(card: HeldTask) = client.received("mac", JSONObject().put("type", "held_task").put("held_task", card.json()))

        /** The card kept on the phone. */
        fun kept(): HeldTask? = store.readableDatabase.rawQuery("SELECT info FROM held_tasks WHERE task = ?", arrayOf(held.task)).use { c ->
            if (c.moveToFirst()) HeldTask.from("mac", JSONObject(c.getString(0))) else null
        }

        /** Test-only: every fence write fails, so every held-card transaction rolls back. */
        fun failWrites() {
            store.writableDatabase.execSQL("CREATE TRIGGER fail_cards BEFORE INSERT ON held_task_fences BEGIN SELECT RAISE(ABORT, 'injected'); END")
            store.writableDatabase.execSQL("CREATE TRIGGER fail_updates BEFORE UPDATE ON held_task_fences BEGIN SELECT RAISE(ABORT, 'injected'); END")
        }

        fun healWrites() {
            store.writableDatabase.execSQL("DROP TRIGGER fail_cards")
            store.writableDatabase.execSQL("DROP TRIGGER fail_updates")
        }
    }

    private fun pipe(): Pipe = Pipe(Store(context, name).also { it.conversation(home) })

    /** A connection that sent [card] and ended its sync: the card is current. */
    private fun Pipe.current(card: HeldTask) {
        client.authenticated("mac", answers = true)
        live(card)
        client.synced("mac")
        drain()
        assertTrue(client.canResume(card))
    }

    @Test fun a_card_is_shown_only_once_it_is_written() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac")
            p.live(held)
            assertTrue(p.client.cards.isEmpty())
            p.drainWrites()
            // Written, its callback not run yet: still not shown.
            assertEquals(held, p.kept())
            assertTrue(p.client.cards.isEmpty())
            p.drainCallbacks()
            assertEquals(held, p.client.cards[held.key])
        }
    }

    @Test fun a_sync_end_applies_after_the_cards_sent_before_it() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac")
            p.live(held)
            p.client.synced("mac")
            p.drainWrites()
            assertFalse(p.client.canResume(held))
            p.drainCallbacks()
            // The card's receipt counted at the sync's end: current.
            assertTrue(p.client.canResume(held))
        }
    }

    @Test fun a_sync_end_of_a_connection_that_changed_is_dropped() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac")
            p.live(held)
            p.client.synced("mac")
            p.client.ended("mac")
            p.client.authenticated("mac")
            p.drain()
            assertEquals(held, p.client.cards[held.key])
            // Received on the earlier connection, and the new one has not synced.
            assertFalse(p.client.canResume(held))
            assertEquals("Waiting for the host to sync…", p.client.unavailable(held))
        }
    }

    @Test fun a_delayed_older_card_does_not_replace_the_newer_one_in_memory_or_on_the_phone() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac")
            val newer = held.copy(revision = 6, stateWire = "answered", answer = "Ship it")
            p.live(newer)
            p.live(held)
            p.live(held.copy(revision = 5, stateWire = "released"))
            p.drain()
            assertEquals(newer, p.client.cards[newer.key])
            assertEquals(newer, p.kept())
        }
    }

    @Test fun an_equal_revision_with_other_content_is_an_explicit_conflict_and_writes_nothing() {
        val p = pipe()
        p.store.use {
            p.current(held)
            val other = held.copy(stateWire = "released")
            p.live(other)
            p.drain()
            assertEquals(held, p.client.cards[held.key])
            assertEquals(held, p.kept())
            assertEquals(held.revision, p.client.conflicts[held.key])
            assertFalse(p.client.canResume(held))
            assertNull(p.client.resume(held))
            assertTrue(p.sent.isEmpty())
            // The kept card received again ends it.
            p.live(held)
            p.drain()
            assertNull(p.client.conflicts[held.key])
            assertTrue(p.client.canResume(held))
        }
    }

    /** Every action of [card] is off now and sends nothing. */
    private fun Pipe.assertNoAction(card: HeldTask) {
        assertFalse(client.canResume(card))
        assertFalse(client.canAnswer(card))
        assertNull(client.resume(card))
        assertNull(client.answer(card, HeldTaskAnswer.Agent))
        assertTrue(sent.isEmpty())
    }

    @Test fun a_conflicting_card_waiting_for_its_write_already_turns_the_kept_card_s_actions_off() {
        val p = pipe()
        p.store.use {
            p.current(held)
            p.live(held.copy(stateWire = "released"))
            // Not written yet: the kept card stays shown, but it is no longer current.
            assertEquals(held, p.client.cards[held.key])
            p.assertNoAction(held)
            // Written, its callback not run yet: still off.
            p.drainWrites()
            p.assertNoAction(held)
            p.drainCallbacks()
            assertEquals(held, p.client.cards[held.key])
            assertEquals(held.revision, p.client.conflicts[held.key])
            p.assertNoAction(held)
        }
    }

    @Test fun a_newer_terminal_card_waiting_for_its_write_already_turns_the_kept_card_s_actions_off() {
        val p = pipe()
        p.store.use {
            p.current(held)
            val resumed = held.copy(revision = 4, stateWire = "resumed")
            p.live(resumed)
            assertEquals(held, p.client.cards[held.key])
            p.assertNoAction(held)
            p.drainWrites()
            p.assertNoAction(held)
            p.drainCallbacks()
            assertEquals(resumed, p.client.cards[held.key])
            assertEquals(resumed, p.kept())
            assertTrue(p.sent.isEmpty())
        }
    }

    @Test fun a_conflicting_card_whose_write_fails_still_leaves_the_kept_card_without_actions() {
        val p = pipe()
        p.store.use {
            p.current(held)
            p.failWrites()
            p.live(held.copy(stateWire = "released"))
            p.assertNoAction(held)
            p.drain()
            assertEquals(held, p.client.cards[held.key])
            p.assertNoAction(held)
        }
    }

    @Test fun the_kept_card_received_again_after_a_queued_conflict_is_current_once_written() {
        val p = pipe()
        p.store.use {
            p.current(held)
            p.live(held.copy(stateWire = "released"))
            p.live(held)
            // Both wait: the conflict came first, so no action yet.
            p.assertNoAction(held)
            p.drain()
            assertNull(p.client.conflicts[held.key])
            assertTrue(p.client.canResume(held))
        }
    }

    @Test fun a_replay_received_before_a_doubt_does_not_settle_it_when_its_write_ends_later() {
        val p = pipe()
        p.store.use {
            p.current(held)
            val id = p.client.resume(held)!!
            // The same card again, received before the doubt; its write waits.
            p.live(held)
            assertTrue(p.client.failure("mac", id, "unconfirmed"))
            p.client.synced("mac")
            p.drain()
            assertEquals(true, p.client.uncertain[held.key])
            assertFalse(p.client.canResume(held))
            assertEquals("mac did not send this task when it synced. The task may have resumed.", p.client.notes[held.key])
            assertEquals(1, p.sent.size)
        }
    }

    @Test fun a_replay_received_before_a_doubt_does_not_settle_it_even_once_written_before_the_doubt_s_sync() {
        val p = pipe()
        p.store.use {
            p.current(held)
            val id = p.client.resume(held)!!
            p.live(held)
            // Written before the doubt; its callback runs after.
            p.drainWrites()
            assertTrue(p.client.failure("mac", id, "unconfirmed"))
            p.client.synced("mac")
            p.drain()
            assertEquals(true, p.client.uncertain[held.key])
            assertFalse(p.client.canResume(held))
        }
    }

    @Test fun the_same_card_received_after_a_doubt_settles_it_once_written() {
        val p = pipe()
        p.store.use {
            p.current(held)
            val id = p.client.resume(held)!!
            assertTrue(p.client.failure("mac", id, "unconfirmed"))
            p.live(held)
            p.client.synced("mac")
            // Not written yet: the doubt holds.
            assertEquals(true, p.client.uncertain[held.key])
            p.drain()
            assertNull(p.client.uncertain[held.key])
            assertEquals("Checked: mac still lists it as held.", p.client.notes[held.key])
            assertTrue(p.client.canResume(held))
            // Nothing was sent again on its own.
            assertEquals(1, p.sent.size)
        }
    }

    /** A `held_task` of [card] this app cannot read: no title. */
    private fun Pipe.unreadable(card: HeldTask) =
        client.received("mac", JSONObject().put("type", "held_task").put("held_task", card.json().apply { remove("title") }))

    @Test fun a_newer_unreadable_card_while_the_first_card_s_write_waits_leaves_it_without_actions() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac", answers = true)
            p.live(held)
            p.unreadable(held.copy(revision = 4))
            p.client.synced("mac")
            p.drain()
            assertEquals(held, p.client.cards[held.key])
            assertEquals(4L, p.client.unreadable[held.key])
            assertEquals("mac sent a newer version of this task that this app cannot read. Update the app to resume it.", p.client.unavailable(held))
            p.assertNoAction(held)
            // A readable card of that revision ends it.
            val newer = held.copy(revision = 4)
            p.live(newer)
            p.client.synced("mac")
            p.drain()
            assertNull(p.client.unreadable[held.key])
            assertTrue(p.client.canResume(newer))
        }
    }

    @Test fun a_newer_unreadable_card_between_the_first_card_s_write_and_its_callback_leaves_it_without_actions() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac", answers = true)
            p.live(held)
            p.drainWrites()
            p.unreadable(held.copy(revision = 4))
            p.client.synced("mac")
            p.drain()
            assertEquals(4L, p.client.unreadable[held.key])
            p.assertNoAction(held)
        }
    }

    @Test fun an_abandoned_snapshot_does_not_hide_a_newer_unreadable_live_card() {
        val p = pipe()
        p.store.use {
            p.current(held)
            p.client.authenticated("mac", answers = true, snapshots = true)
            val states = JSONArray(listOf("held", "answered"))
            fun snapshot(type: String) = JSONObject().put("type", type).put("sync_id", "hts-2").put("scope_version", 1).put("states", states)
            p.client.received("mac", snapshot("held_tasks.sync.begin"))
            p.client.received("mac", snapshot("held_tasks.sync.item").put("index", 0).put("held_task", held.copy(revision = 5).json()))
            p.unreadable(held.copy(revision = 4))
            // synced abandons an incomplete snapshot; its staged rev 5 must not erase the rev 4 guard.
            p.client.synced("mac")
            p.drain()
            assertEquals(held, p.client.cards[held.key])
            assertEquals(4L, p.client.unreadable[held.key])
            p.assertNoAction(held)
        }
    }

    @Test fun a_newer_readable_card_while_the_first_card_s_write_waits_is_current_once_written() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac", answers = true)
            p.live(held)
            val newer = held.copy(revision = 4)
            p.live(newer)
            p.client.synced("mac")
            p.drain()
            assertEquals(newer, p.client.cards[held.key])
            assertNull(p.client.unreadable[held.key])
            assertTrue(p.client.canResume(newer))
        }
    }

    @Test fun an_older_unreadable_card_while_the_first_card_s_write_waits_changes_nothing() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac", answers = true)
            p.live(held)
            p.unreadable(held.copy(revision = 2))
            p.client.synced("mac")
            p.drain()
            assertNull(p.client.unreadable[held.key])
            assertTrue(p.client.canResume(held))
        }
    }

    @Test fun a_failed_write_changes_nothing_kept_and_shows_the_newer_card_from_memory_with_no_action() {
        val p = pipe()
        p.store.use {
            p.current(held)
            p.failWrites()
            val newer = held.copy(revision = 4, stateWire = "released")
            p.live(newer)
            p.drain()
            assertEquals(newer, p.client.cards[held.key])
            assertTrue(p.client.notSaved(newer))
            assertEquals(held, p.kept())
            assertTrue(p.dropped.any { "not kept on the phone" in it })
            // A newer card came that the phone could not keep: the kept one offers nothing.
            assertFalse(p.client.canResume(held))
            assertFalse(p.client.canResume(newer))
            p.healWrites()
            p.live(newer)
            p.drain()
            assertEquals(newer, p.client.cards[held.key])
            assertFalse(p.client.notSaved(newer))
            assertEquals(newer, p.kept())
        }
    }

    @Test fun a_card_that_cannot_be_saved_is_shown_but_sends_nothing_until_a_retry_saves_it() {
        val p = pipe()
        p.store.use {
            p.failWrites()
            p.client.authenticated("mac", answers = true)
            p.live(held)
            p.client.synced("mac")
            p.drain()
            assertEquals(held, p.client.cards[held.key])
            assertTrue(p.client.notSaved(held))
            assertNull(p.kept())
            assertTrue(p.client.unavailable(held)!!.contains("could not save"))
            assertTrue(p.client.answerUnavailable(held)!!.contains("could not save"))
            assertNull(p.client.resume(held))
            assertNull(p.client.answer(held, HeldTaskAnswer.Text("Ship it")))
            assertTrue(p.sent.isEmpty())
            // Still failing: tried again later, once at a time.
            p.timers.removeFirst()()
            p.drain()
            assertTrue(p.client.notSaved(held))
            assertEquals(1, p.timers.size)
            p.healWrites()
            p.timers.removeFirst()()
            p.drain()
            assertFalse(p.client.notSaved(held))
            assertEquals(held, p.kept())
            assertTrue(p.client.canResume(held))
            assertTrue(p.timers.isEmpty())
        }
    }

    @Test fun an_unsaved_card_older_than_the_fence_sends_nothing_and_goes_once_the_fence_can_judge() {
        val p = pipe()
        p.store.use {
            // The phone kept revision 5, which this client was not given: only the fence knows.
            p.store.heldTask(held.copy(revision = 5, stateWire = "answered"))
            p.client.authenticated("mac", answers = true)
            p.broken = true
            p.live(held)
            p.client.synced("mac")
            p.drain()
            assertTrue(p.client.notSaved(held))
            assertNull(p.client.answer(held, HeldTaskAnswer.Text("Again")))
            p.broken = false
            p.timers.removeFirst()()
            p.drain()
            assertNull("the fence refused it", p.client.cards[held.key])
            assertFalse(p.client.notSaved(held))
            assertTrue(p.sent.isEmpty())
        }
    }

    @Test fun a_newer_saved_card_or_a_forgotten_host_ends_the_unsaved_one() {
        val p = pipe()
        fun fire() {
            while (p.timers.isNotEmpty()) p.timers.removeFirst()()
            p.drain()
        }
        p.store.use {
            p.current(held)
            p.failWrites()
            val unsaved = held.copy(revision = 4, title = "Second")
            p.live(unsaved)
            p.drain()
            assertTrue(p.client.notSaved(unsaved))
            p.healWrites()
            val newest = held.copy(revision = 5, title = "Third")
            p.live(newest)
            p.drain()
            assertEquals(newest, p.client.cards[held.key])
            assertFalse(p.client.notSaved(newest))
            // The older card's retry finds nothing to do.
            fire()
            assertEquals(newest, p.client.cards[held.key])
            assertEquals(newest, p.kept())
            p.failWrites()
            p.live(held.copy(revision = 6))
            p.drain()
            p.client.forget("mac")
            fire()
            assertTrue(p.client.cards.isEmpty())
        }
    }

    @Test fun a_failed_snapshot_write_keeps_none_of_its_cards_and_makes_none_current() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac", snapshots = true)
            val other = held.copy(task = "t_2")
            val states = JSONArray(listOf("held", "answered"))
            fun frame(type: String) = JSONObject().put("type", type).put("sync_id", "hts-1").put("scope_version", 1).put("states", states)
            p.failWrites()
            p.client.received("mac", frame("held_tasks.sync.begin"))
            listOf(held, other).forEachIndexed { i, c -> p.client.received("mac", frame("held_tasks.sync.item").put("index", i).put("held_task", c.json())) }
            p.client.received("mac", frame("held_tasks.sync.end").put("count", 2).put("complete", true))
            p.client.synced("mac")
            p.drain()
            listOf(held, other).forEach {
                assertTrue(p.client.notSaved(it))
                assertFalse(p.client.canResume(it))
            }
            assertNull(p.kept())
        }
    }

    @Test fun a_result_whose_card_cannot_be_written_keeps_the_doubt_and_the_typed_answer() {
        val p = pipe()
        p.store.use {
            p.current(held)
            p.client.edit(held, "Ship it on Monday")
            val id = p.client.answer(held, HeldTaskAnswer.Text("Ship it on Monday"))
            assertNotNull(id)
            p.failWrites()
            val answered = held.copy(revision = 4, stateWire = "answered", answer = "Ship it on Monday")
            assertTrue(p.client.result("mac", id!!, answered))
            // Waiting for its write: still pending, no action.
            assertEquals(id, p.client.pending[held.key]?.id)
            p.drain()
            assertNull(p.client.pending[held.key])
            assertEquals(true, p.client.uncertain[held.key])
            assertNull(p.client.answered[held.key])
            assertEquals(held, p.client.cards[held.key])
            assertEquals(held, p.kept())
            // The typed text stays, marked as tried: it may have reached the agent.
            assertEquals("Ship it on Monday", p.client.draftFor(held))
            assertTrue(p.client.draftAttempted(held))
        }
    }

    @Test fun a_result_applies_after_its_card_is_written() {
        val p = pipe()
        p.store.use {
            p.current(held)
            val id = p.client.resume(held)!!
            val resumed = held.copy(revision = 4, stateWire = "resumed")
            assertTrue(p.client.result("mac", id, resumed))
            assertNull(p.client.receipts[held.key])
            p.drain()
            assertEquals(resumed, p.client.cards[held.key])
            assertEquals(resumed, p.kept())
            assertEquals(id, p.client.receipts[held.key])
            assertNull(p.client.pending[held.key])
        }
    }

    @Test fun a_card_forgotten_while_its_write_is_under_way_is_not_shown_again() {
        val p = pipe()
        p.store.use {
            p.client.authenticated("mac")
            p.live(held)
            p.drainWrites()
            // As AppModel does: memory first, then the phone's own forget after the write.
            p.client.forget("mac")
            p.store.forget("mac")
            p.drainCallbacks()
            assertTrue(p.client.cards.isEmpty())
            assertNull(p.kept())
        }
    }

    @Test fun after_close_and_reopen_the_fence_decides_before_any_incoming_card() {
        val newer = held.copy(revision = 5, reason = "Still blocked")
        pipe().let { p -> p.store.use { p.current(newer) } }
        // A new process: what the phone kept is read first, then a connection.
        val p = Pipe(Store(context, name))
        p.store.use {
            p.store.recent().heldTasks.forEach { p.client.merge(it, cached = true) }
            assertEquals(newer, p.client.cards[newer.key])
            p.client.authenticated("mac", answers = true)
            p.live(held)
            p.live(newer.copy(stateWire = "resumed"))
            p.client.synced("mac")
            p.drain()
            assertEquals(newer, p.client.cards[newer.key])
            assertEquals(newer, p.kept())
            assertEquals(newer.revision, p.client.conflicts[newer.key])
            assertFalse(p.client.canResume(newer))
            assertFalse(p.client.canAnswer(newer))
            p.live(newer)
            p.client.synced("mac")
            p.drain()
            assertNull(p.client.conflicts[newer.key])
            assertEquals(newer, p.client.cards[newer.key])
            assertTrue(p.client.canResume(newer))
        }
    }

    @Test fun after_reopen_a_dropped_row_still_fences_an_older_card() {
        // Kept before its Home was: the next load drops the row and keeps the fence.
        Store(context, name).use { s -> assertEquals(HeldTaskOutcome.Kept, s.heldTask(held.copy(revision = 5))) }
        val p = Pipe(Store(context, name))
        p.store.use {
            p.store.recent().heldTasks.forEach { p.client.merge(it, cached = true) }
            assertTrue(p.client.cards.isEmpty())
            p.store.conversation(home)
            p.client.authenticated("mac")
            p.live(held)
            p.drain()
            assertTrue(p.client.cards.isEmpty())
            assertNull(p.kept())
            p.live(held.copy(revision = 5))
            p.drain()
            assertEquals(held.copy(revision = 5), p.client.cards[held.key])
        }
    }
}
