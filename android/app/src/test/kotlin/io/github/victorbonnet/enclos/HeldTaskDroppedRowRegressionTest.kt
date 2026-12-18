package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class HeldTaskDroppedRowRegressionTest {
    @Test fun an_older_card_cannot_repopulate_a_dropped_cache_row() {
        val context = RuntimeEnvironment.getApplication()
        val database = "held-task-dropped-row-regression.db"
        context.deleteDatabase(database)
        val home = Conversation("mac", "lab/main", "home.lab.main", home = true)
        val newer = HeldTask(
            host = home.host, agent = home.agent, conversation = home.id, task = "t_1",
            title = "Write the report", reason = "Waiting for a decision", since = 1_763_000_000,
            resume = "", stateWire = "held", revision = 5,
        )
        try {
            Store(context, database).use { store ->
                // The card arrives before its Home is in the cache. recent() drops that
                // orphaned cached row through the production pruning path but keeps its fence.
                store.heldTask(newer)
                assertEquals(emptyList<HeldTask>(), store.recent().heldTasks)
                assertEquals(0, store.readableDatabase.rawQuery("SELECT COUNT(*) FROM held_tasks", null).use { c ->
                    c.moveToFirst(); c.getInt(0)
                })
            }
            Store(context, database).use { store ->
                store.conversation(home)
                store.heldTask(newer.copy(revision = 3))
                assertEquals("Loaded revisions after replaying an older card", emptyList<Long>(),
                    store.recent().heldTasks.map { it.revision })
                store.heldTask(newer.copy(title = "Conflicting card at the fenced revision"))
                assertEquals("Loaded cards after replaying conflicting content", emptyList<HeldTask>(),
                    store.recent().heldTasks)
                store.heldTask(newer)
                assertEquals(listOf(newer), store.recent().heldTasks)
            }
        } finally {
            context.deleteDatabase(database)
        }
    }
}
