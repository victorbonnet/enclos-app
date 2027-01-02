package io.github.victorbonnet.enclos

import android.app.Application
import android.os.Looper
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * `held_tasks.sync.v1` through [AppModel]'s own dispatch and its SQLite cache (Robolectric):
 * frames reach the held-task client, a valid transaction's cards are kept and saved, an invalid
 * one changes neither memory nor the cache, and a kept card it does not list stays.
 * The live update tests gate AppModel's saving executor and compare a newer unreadable frame
 * with a newer readable one. Under durable fences, cards stay hidden until their save commits,
 * and after draining the queue within the same process the tests verify both SQLite and Resume
 * availability. Separate tests check that `synced` requests the card's agent status once
 * whether or not a matching Needs you row arrived before the card's write finished.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HeldTaskSnapshotAppModelTest {
    private val host = "mac"
    private lateinit var model: AppModel
    private lateinit var bridge: FakeBridge

    private val card = HeldTask(
        host = host, agent = "lab/main", conversation = "home.lab.main", task = "t_1", title = "Write the report",
        reason = "Gave up", since = 1_763_000_000, resume = "", stateWire = "held", revision = 3,
    )

    @Before fun start() {
        model = fixtureModel()
        model.paired.add(fixtureHost(host))
        bridge = open()
    }

    @After fun end() { model.endFixture() }

    private fun frame(type: String, vararg fields: Pair<String, Any?>) = message(type, *fields)
    private val states = JSONArray(listOf("held", "answered"))
    private val scope = arrayOf("scope_version" to 1, "states" to states)

    private fun open(): FakeBridge {
        lateinit var socket: FakeBridge
        model.connect(fixtureHost(host)) { socket = FakeBridge(it) }
        return socket
    }

    private fun FakeBridge.deliver(type: String, vararg fields: Pair<String, Any?>) =
        deliverPlain(frame(type, *fields).toString())

    private fun FakeBridge.deliverQueued(type: String, vararg fields: Pair<String, Any?>) {
        assertNull(connection.receivePlain(frame(type, *fields).toString()))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun FakeBridge.deliverPlain(plain: String) {
        assertNull(connection.receivePlain(plain))
        shadowOf(Looper.getMainLooper()).idle()
        // Held cards are written before they are shown.
        model.flushSaving()
    }

    private fun FakeBridge.authenticate(snapshots: Boolean = true, quiet: Boolean = false) {
        val capabilities = buildList {
            add(HELD_TASK_ANSWER)
            if (snapshots) add(HELD_TASKS_SYNC_V1)
            if (quiet) addAll(listOf(HELD_TASK_DECISIONS, "open_items"))
        }
        deliver("authenticated", "person" to "fixture-person", "capabilities" to JSONArray(capabilities))
    }

    private fun FakeBridge.begin(id: String) = deliver("held_tasks.sync.begin", "sync_id" to id, *scope)
    private fun FakeBridge.item(id: String, listed: HeldTask) =
        deliver("held_tasks.sync.item", "sync_id" to id, "index" to 0, "held_task" to listed.json())
    private fun FakeBridge.end(id: String, count: Int = 1) =
        deliver("held_tasks.sync.end", "sync_id" to id, *scope, "count" to count, "complete" to true)

    private fun FakeBridge.snapshot(id: String, listed: HeldTask) {
        begin(id)
        item(id, listed)
        end(id)
    }

    private fun savedTasks(): Set<String> {
        model.field<ExecutorService>("saving").submit {}.get(5, TimeUnit.SECONDS)
        return model.field<Store>("store").readableDatabase.rawQuery("SELECT task FROM held_tasks WHERE host = ?", arrayOf(host)).use { c ->
            generateSequence { if (c.moveToNext()) c.getString(0) else null }.toSet()
        }
    }

    private fun storedCard(): HeldTask? =
        model.field<Store>("store").readableDatabase.rawQuery(
            "SELECT info FROM held_tasks WHERE host = ? AND agent = ? AND task = ?",
            arrayOf(card.host, card.agent, card.task),
        ).use { cursor ->
            if (cursor.moveToFirst()) HeldTask.from(host, JSONObject(cursor.getString(0))) else null
        }

    private fun withSavingGated(block: () -> Unit) {
        val saving = model.field<ExecutorService>("saving")
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = saving.submit {
            entered.countDown()
            check(release.await(15, TimeUnit.SECONDS)) { "saving gate was not released" }
        }
        try {
            assertTrue("saving executor reached the gate", entered.await(5, TimeUnit.SECONDS))
            block()
        } finally {
            release.countDown()
        }
        gate.get(5, TimeUnit.SECONDS)
        saving.submit {}.get(5, TimeUnit.SECONDS)
    }

    @Test fun newer_unreadable_live_event_blocks_resume_while_the_earlier_save_is_queued() {
        bridge.authenticate()
        withSavingGated {
            bridge.deliverQueued("held_task", "held_task" to card.json())
            bridge.deliverQueued("synced")
            assertNull("the card stays hidden until its save commits", model.heldTasks.cards[card.key])
            assertFalse(model.heldTasks.canResume(card))
            assertNull(storedCard())

            val unreadable = card.copy(revision = card.revision + 1).json().apply { remove("reason") }
            bridge.deliverQueued("held_task", "held_task" to unreadable)

            assertFalse(model.heldTasks.canResume(card))
            assertNull(model.heldTasks.resume(card))
            assertTrue("unreadable ingress sends no resume request", bridge.ofType("held_task.resume").isEmpty())
            assertNull("the earlier save has not reached SQLite", storedCard())
        }

        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("the earlier save persists the old readable card", card, storedCard())
        assertEquals("unreadable ingress retains the older readable card", card, model.heldTasks.cards[card.key])
        assertFalse("draining the old save does not clear unreadable evidence", model.heldTasks.canResume(card))
        assertNull(model.heldTasks.resume(card))
        assertTrue(bridge.ofType("held_task.resume").isEmpty())
    }

    @Test fun newer_readable_live_event_control_replaces_card_and_remains_actionable_after_queue_drain() {
        bridge.authenticate()
        val newer = card.copy(revision = card.revision + 1, title = "Updated report")
        withSavingGated {
            bridge.deliverQueued("held_task", "held_task" to card.json())
            bridge.deliverQueued("synced")
            assertNull(model.heldTasks.cards[card.key])
            assertNull(storedCard())

            bridge.deliverQueued("held_task", "held_task" to newer.json())
            assertNull(model.heldTasks.cards[card.key])
            assertNull(model.heldTasks.resume(card))
            assertTrue("the superseded card sends no resume request", bridge.ofType("held_task.resume").isEmpty())
            assertNull(storedCard())
        }

        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("SQLite holds the newer readable card after the queue drains", newer, storedCard())
        assertEquals(newer, model.heldTasks.cards[card.key])
        assertTrue(model.heldTasks.canResume(newer))
        assertNull(model.heldTasks.resume(card))
        assertNotNull(model.heldTasks.resume(newer))
        assertEquals(1, bridge.ofType("held_task.resume").size)
    }

    @Test fun synced_checks_the_agent_of_the_first_queued_live_card_without_a_needs_you_row() {
        checkQuietRefresh(row = null, expectedReason = "$host did not report this hold as waiting on you.")
    }

    @Test fun synced_checks_the_agent_once_when_the_first_queued_live_card_has_a_matching_row() {
        val row = OpenItem(host, card.task, "held_task", card.agent, card.conversation, card.title, card.since,
            expired = false, version = "held:${card.revision}", availability = "current")
        checkQuietRefresh(row, expectedReason = null)
    }

    private fun checkQuietRefresh(row: OpenItem?, expectedReason: String?) {
        bridge.authenticate(quiet = true)
        val initialSync = bridge.ofType("sync").single()
        assertTrue(initialSync.getBoolean("open_items"))
        val agent = AgentKey(host, card.agent)
        val status = HoldStatus("current")

        withSavingGated {
            bridge.deliverQueued("open_items", "revision" to 1, "reset" to true, "complete" to true,
                "items" to JSONArray(listOfNotNull(row?.json())))
            assertEquals(true, model.needsYou.freshHosts[host])
            assertEquals(row, model.needsYou.items[heldItemKey(card)])
            assertTrue(model.heldTasks.cards.isEmpty())

            bridge.deliverQueued("held_task", "held_task" to card.json())
            assertTrue("the card stays hidden until its save commits", model.heldTasks.cards.isEmpty())
            assertNull(storedCard())
            assertTrue("live ingress does not request status", bridge.ofType("held_tasks.status").isEmpty())
            assertTrue(model.quietDecisions.statuses.isEmpty())

            bridge.deliverQueued("synced")
            if (row != null) {
                val request = bridge.ofType("held_tasks.status").single()
                assertEquals(card.agent, request.getString("agent"))
                assertEquals(true, model.quietDecisions.asking[agent])
            } else {
                assertTrue("without a Needs you row, status waits for the card write", bridge.ofType("held_tasks.status").isEmpty())
            }
            assertNull(storedCard())
        }

        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(card, storedCard())
        assertEquals(mapOf(card.key to card), model.heldTasks.cards.toMap())
        val request = bridge.ofType("held_tasks.status").single()
        assertEquals(card.agent, request.getString("agent"))
        assertEquals(true, model.quietDecisions.asking[agent])
        assertEquals(expectedReason ?: "Checking this hold with $host…", model.heldTasks.answerUnavailable(card))
        bridge.deliver("held_tasks.status", "of" to request.getString("id"),
            "agent" to card.agent, "availability" to status.availability)

        assertTrue(model.quietDecisions.asking.isEmpty())
        assertEquals(mapOf(agent to status), model.quietDecisions.statuses.toMap())
        assertEquals(expectedReason, model.heldTasks.answerUnavailable(card))
        assertEquals(listOf(initialSync), bridge.ofType("sync"))
        assertEquals(listOf(card.agent), bridge.ofType("held_tasks.status").map { it.getString("agent") })
    }

    @Test fun a_valid_transaction_is_routed_kept_and_saved_and_an_absent_card_stays() {
        bridge.authenticate()
        bridge.deliver("held_task", "held_task" to card.json())
        assertEquals(setOf("t_1"), savedTasks())
        val listed = card.copy(task = "t_2", revision = 1)
        bridge.begin("hts-1")
        bridge.item("hts-1", listed)
        assertEquals(setOf(card.key), model.heldTasks.cards.keys)
        bridge.end("hts-1")
        assertEquals(setOf(card.key, listed.key), model.heldTasks.cards.keys)
        // t_1 is absent from the snapshot: kept, in memory and in the cache.
        assertEquals(setOf("t_1", "t_2"), savedTasks())
    }

    @Test fun an_invalid_transaction_changes_neither_memory_nor_the_cache() {
        bridge.authenticate()
        val listed = card.copy(task = "t_2", revision = 1)
        bridge.begin("hts-1")
        bridge.item("hts-1", listed)
        bridge.end("hts-1", count = 2)
        assertTrue(model.heldTasks.cards.isEmpty())
        assertTrue(savedTasks().isEmpty())
    }

    @Test fun a_host_that_did_not_negotiate_it_gets_nothing_applied() {
        bridge.authenticate(snapshots = false)
        bridge.snapshot("hts-1", card)
        assertTrue(model.heldTasks.cards.isEmpty())
        assertTrue(savedTasks().isEmpty())
    }

    @Test fun skipped_unreadable_frames_invalidate_the_open_snapshot() {
        bridge.authenticate()
        val skipped = listOf(
            frame("held_tasks.sync.item", "sync_id" to "hts-0", "index" to 1, "held_task" to card.json())
                .apply { remove("v") }.toString(),
            """{"v":1}""",
            "truncated JSON {",
            frame("message").toString(), // Envelope decodes, but AppModel cannot read the payload.
        )
        skipped.forEachIndexed { index, plain ->
            val id = "hts-$index"
            bridge.begin(id)
            bridge.item(id, card)
            bridge.deliverPlain(plain)
            bridge.end(id)
            assertTrue(plain, model.heldTasks.cards.isEmpty())
            assertTrue(plain, savedTasks().isEmpty())
        }
        assertEquals(skipped.size, bridge.ofType("error").count { it.optString("code") == "bad_message" })
        bridge.snapshot("intact", card)
        assertEquals(card, model.heldTasks.cards[card.key])
        assertEquals(setOf(card.task), savedTasks())
    }

    @Test fun replacement_requires_its_own_authentication_and_ignores_old_callbacks() {
        bridge.authenticate()
        bridge.begin("old")
        bridge.item("old", card)
        val replacement = open()
        assertEquals(1, bridge.closes.get())
        bridge.authenticate()
        bridge.end("old")
        replacement.snapshot("too-soon", card)
        assertTrue(model.heldTasks.cards.isEmpty())
        assertTrue(savedTasks().isEmpty())

        replacement.authenticate()
        replacement.begin("current")
        bridge.item("current", card.copy(task = "stale"))
        bridge.end("current")
        bridge.deliverPlain("truncated JSON {")
        assertTrue(model.connected(host))
        assertTrue(model.heldTasks.cards.isEmpty())
        replacement.item("current", card)
        replacement.end("current")
        assertEquals(mapOf(card.key to card), model.heldTasks.cards.toMap())
        assertEquals(setOf(card.task), savedTasks())
    }

    @Test fun reconnect_without_the_offline_release_keeps_the_card_and_the_unconfirmed_outcome() {
        // A kept history cursor and a live card before the connection drops.
        model.field<MutableMap<String, Long>>("kept")[host] = 42
        bridge.authenticate(snapshots = false)
        bridge.deliver("held_task", "held_task" to card.json())
        bridge.deliver("synced")
        assertEquals(setOf(card.task), savedTasks())
        assertEquals(card, model.heldTasks.cards[card.key])
        assertNull(model.heldTasks.unavailable(card))
        assertNull(model.heldTasks.answerUnavailable(card))
        assertNotNull(model.heldTasks.resume(card))
        assertEquals(1, bridge.ofType("held_task.resume").size)
        bridge.connection.close("fixture disconnected")
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(model.connected(host))
        assertEquals(true, model.heldTasks.uncertain[card.key])

        // The synthetic host releases while the phone is away. Its next sync only
        // sends active cards and history past the cursor, with no terminal receipt.
        val hostCard = card.copy(stateWire = "released", revision = card.revision + 1)
        val reconnected = open()
        reconnected.authenticate(snapshots = false)
        assertEquals(42L, reconnected.ofType("sync").single().getLong("since"))
        listOf(hostCard).filter { it.state == HeldTaskState.Held || it.state == HeldTaskState.Answered }
            .forEach { reconnected.deliver("held_task", "held_task" to it.json()) }
        reconnected.deliver("synced")
        assertEquals(card, model.heldTasks.cards[card.key])
        assertEquals(setOf(card.task), savedTasks())
        assertFalse(model.heldTasks.canResume(card))
        assertFalse(model.heldTasks.canAnswer(card))
        assertNull(model.heldTasks.resume(card))
        assertNull(model.heldTasks.answer(card, HeldTaskAnswer.Agent))
        assertEquals(true, model.heldTasks.uncertain[card.key])
        assertEquals("$host did not send this task when it synced. The task may have resumed.", model.heldTasks.notes[card.key])
        assertTrue(reconnected.ofType("held_task.resume").isEmpty())
    }

    @Test fun a_card_and_the_sync_end_after_it_apply_in_order_once_written() {
        bridge.authenticate(snapshots = false)
        // Both frames before the saving thread or the main thread runs anything.
        assertNull(bridge.connection.receivePlain(frame("held_task", "held_task" to card.json()).toString()))
        assertNull(bridge.connection.receivePlain(frame("synced").toString()))
        assertTrue(model.heldTasks.cards.isEmpty())
        model.flushSaving()
        assertEquals(card, model.heldTasks.cards[card.key])
        assertNull(model.heldTasks.unavailable(card))
    }

    private fun FakeBridge.authenticateQuiet() =
        deliver("authenticated", "person" to "fixture-person", "capabilities" to JSONArray(listOf(HELD_TASK_ANSWER, HELD_TASK_DECISIONS)))

    @Test fun a_quiet_host_s_sync_end_checks_the_agent_of_a_first_card_still_being_written() {
        bridge.authenticateQuiet()
        // The card's write is still queued when the sync ends; Needs you has no row for it.
        assertNull(bridge.connection.receivePlain(frame("held_task", "held_task" to card.json()).toString()))
        assertNull(bridge.connection.receivePlain(frame("synced").toString()))
        assertTrue(model.heldTasks.cards.isEmpty())
        model.flushSaving()
        assertEquals(card, model.heldTasks.cards[card.key])
        assertEquals(listOf(card.agent), bridge.ofType("held_tasks.status").map { it.getString("agent") })
    }

    @Test fun a_quiet_host_s_sync_end_checks_the_agent_of_a_card_already_shown_once() {
        bridge.authenticateQuiet()
        bridge.deliver("held_task", "held_task" to card.json())
        assertEquals(card, model.heldTasks.cards[card.key])
        // The same card again, its write queued with the sync's end: the agent is still asked once.
        assertNull(bridge.connection.receivePlain(frame("held_task", "held_task" to card.json()).toString()))
        assertNull(bridge.connection.receivePlain(frame("synced").toString()))
        model.flushSaving()
        assertEquals(listOf(card.agent), bridge.ofType("held_tasks.status").map { it.getString("agent") })
    }

    @Test fun a_sync_end_dropped_with_its_connection_asks_no_status() {
        bridge.authenticateQuiet()
        withSavingGated {
            bridge.deliverQueued("held_task", "held_task" to card.json())
            bridge.deliverQueued("synced")
            // Dispatched, then the connection ends before the writes run.
            model.heldTasks.ended(host)
        }
        model.flushSaving()
        assertTrue(bridge.ofType("held_tasks.status").isEmpty())
    }

    @Test fun a_live_card_the_phone_cannot_keep_is_not_shown_and_the_kept_one_is_not_current() {
        bridge.authenticate(snapshots = false)
        bridge.deliver("held_task", "held_task" to card.json())
        bridge.deliver("synced")
        assertNull(model.heldTasks.unavailable(card))
        val db = model.field<Store>("store").writableDatabase
        // Test-only failure: the fence cannot be written, so the transaction rolls back.
        db.execSQL("CREATE TRIGGER fail_fences BEFORE UPDATE ON held_task_fences BEGIN SELECT RAISE(ABORT, 'injected'); END")
        val newer = card.copy(revision = 4, stateWire = "released")
        bridge.deliver("held_task", "held_task" to newer.json())
        // Shown from memory, never current: the phone keeps the card before it.
        assertEquals(newer, model.heldTasks.cards[card.key])
        assertTrue(model.heldTasks.notSaved(newer))
        assertEquals(3L, model.field<Store>("store").readableDatabase.rawQuery("SELECT revision FROM held_tasks", null).use { it.moveToFirst(); it.getLong(0) })
        assertFalse(model.heldTasks.canResume(card))
        db.execSQL("DROP TRIGGER fail_fences")
        bridge.deliver("held_task", "held_task" to newer.json())
        assertEquals(newer, model.heldTasks.cards[card.key])
        assertEquals(setOf(card.task), savedTasks())
        assertEquals(4L, model.field<Store>("store").readableDatabase.rawQuery("SELECT revision FROM held_task_fences", null).use { it.moveToFirst(); it.getLong(0) })
    }

    @Test fun the_store_saves_a_batch_keeping_the_newest_revision_of_each_card() {
        val store = model.field<Store>("store")
        model.field<ExecutorService>("saving").submit {
            store.heldTask(card.copy(revision = 9))
            store.heldTasks(listOf(card, card.copy(task = "t_2")))
        }.get(5, TimeUnit.SECONDS)
        val revisions = store.readableDatabase.rawQuery("SELECT task, revision FROM held_tasks WHERE host = ?", arrayOf(host)).use { c ->
            generateSequence { if (c.moveToNext()) c.getString(0) to c.getLong(1) else null }.toMap()
        }
        assertEquals(mapOf("t_1" to 9L, "t_2" to 3L), revisions)
        assertEquals(card.copy(revision = 9),
            store.readableDatabase.rawQuery("SELECT info FROM held_tasks WHERE task = 't_1'", null).use { it.moveToFirst(); HeldTask.from(host, JSONObject(it.getString(0))) })
    }
}
