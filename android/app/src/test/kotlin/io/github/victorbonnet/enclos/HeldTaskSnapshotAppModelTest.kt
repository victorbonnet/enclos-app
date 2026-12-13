package io.github.victorbonnet.enclos

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * `held_tasks.sync.v1` through [AppModel]'s own dispatch and its SQLite cache (Robolectric):
 * frames reach the held-task client, a valid transaction's cards are kept and saved, an invalid
 * one changes neither memory nor the cache, and a kept card it does not list stays.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HeldTaskSnapshotAppModelTest {
    private val host = "mac"
    private lateinit var model: AppModel

    private val card = HeldTask(
        host = host, agent = "lab/main", conversation = "home.lab.main", task = "t_1", title = "Write the report",
        reason = "Gave up", since = 1_763_000_000, resume = "", stateWire = "held", revision = 3,
    )

    @Before fun start() {
        model = fixtureModel()
        model.paired.add(fixtureHost(host))
        FakeBridge().attach(model, host)
    }

    @After fun end() { model.endFixture() }

    private fun frame(type: String, vararg fields: Pair<String, Any?>) = message(type, *fields)
    private val states = JSONArray(listOf("held", "answered"))

    private fun savedTasks(): Set<String> {
        model.field<ExecutorService>("saving").submit {}.get(5, TimeUnit.SECONDS)
        return model.field<Store>("store").readableDatabase.rawQuery("SELECT task FROM held_tasks WHERE host = ?", arrayOf(host)).use { c ->
            generateSequence { if (c.moveToNext()) c.getString(0) else null }.toSet()
        }
    }

    @Test fun a_valid_transaction_is_routed_kept_and_saved_and_an_absent_card_stays() {
        model.receive(host, frame("held_task", "held_task" to card.json()))
        assertEquals(setOf("t_1"), savedTasks())
        model.heldTasks.authenticated(host, answers = true, snapshots = true)
        val listed = card.copy(task = "t_2", revision = 1)
        model.receive(host, frame("held_tasks.sync.begin", "sync_id" to "hts-1", "scope_version" to 1, "states" to states))
        model.receive(host, frame("held_tasks.sync.item", "sync_id" to "hts-1", "index" to 0, "held_task" to listed.json()))
        assertEquals(setOf(card.key), model.heldTasks.cards.keys)
        model.receive(host, frame("held_tasks.sync.end", "sync_id" to "hts-1", "scope_version" to 1, "states" to states, "count" to 1, "complete" to true))
        assertEquals(setOf(card.key, listed.key), model.heldTasks.cards.keys)
        // t_1 is absent from the snapshot: kept, in memory and in the cache.
        assertEquals(setOf("t_1", "t_2"), savedTasks())
    }

    @Test fun an_invalid_transaction_changes_neither_memory_nor_the_cache() {
        model.heldTasks.authenticated(host, answers = true, snapshots = true)
        val listed = card.copy(task = "t_2", revision = 1)
        model.receive(host, frame("held_tasks.sync.begin", "sync_id" to "hts-1", "scope_version" to 1, "states" to states))
        model.receive(host, frame("held_tasks.sync.item", "sync_id" to "hts-1", "index" to 0, "held_task" to listed.json()))
        model.receive(host, frame("held_tasks.sync.end", "sync_id" to "hts-1", "scope_version" to 1, "states" to states, "count" to 2, "complete" to true))
        assertTrue(model.heldTasks.cards.isEmpty())
        assertTrue(savedTasks().isEmpty())
    }

    @Test fun a_host_that_did_not_negotiate_it_gets_nothing_applied() {
        model.heldTasks.authenticated(host, answers = true, snapshots = false)
        model.receive(host, frame("held_tasks.sync.begin", "sync_id" to "hts-1", "scope_version" to 1, "states" to states))
        model.receive(host, frame("held_tasks.sync.item", "sync_id" to "hts-1", "index" to 0, "held_task" to card.json()))
        model.receive(host, frame("held_tasks.sync.end", "sync_id" to "hts-1", "scope_version" to 1, "states" to states, "count" to 1, "complete" to true))
        assertTrue(model.heldTasks.cards.isEmpty())
        assertTrue(savedTasks().isEmpty())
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
