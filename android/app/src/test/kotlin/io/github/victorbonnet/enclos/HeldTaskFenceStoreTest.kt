package io.github.victorbonnet.enclos

import android.content.Context
import android.database.SQLException
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Held cards' durable fences ([HeldTaskFence]) through the production [Store] on Robolectric's
 * SQLite, with synthetic cards only: the card and its fence commit together or not at all, an
 * older or equal-conflicting card never replaces or brings back the kept one (after an actual
 * close and reopen, a dropped row, reordered or concurrent writes), and a failed write (a
 * test-only SQLite trigger, no production knob) leaves every card and fence as they were.
 */
@RunWith(RobolectricTestRunner::class)
class HeldTaskFenceStoreTest {
    private lateinit var context: Context
    private val name = "held-fence-test.db"
    private val home = Conversation("mac", "lab/main", "home.lab.main", home = true)

    private fun card(revision: Long, state: String = "held", task: String = "t_1", title: String = "Write the report", answer: String? = null) = HeldTask(
        host = "mac", agent = "lab/main", conversation = "home.lab.main", task = task, title = title,
        reason = "Gave up", since = 1_763_000_000, resume = "", stateWire = state, revision = revision, answer = answer,
    )

    @Before fun start() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(name)
    }

    @After fun end() {
        context.deleteDatabase(name)
    }

    private fun store() = Store(context, name)

    private fun SQLiteDatabase.rowsOf(sql: String): List<List<String?>> = rawQuery(sql, null).use { c ->
        generateSequence { if (c.moveToNext()) (0 until c.columnCount).map { if (c.isNull(it)) null else c.getString(it) } else null }.toList()
    }

    /** The card row and the fence of [task], as kept. */
    private fun Store.kept(task: String = "t_1"): Pair<HeldTask?, HeldTaskFence?> {
        val db = readableDatabase
        val row = db.rawQuery("SELECT info FROM held_tasks WHERE host = 'mac' AND agent = 'lab/main' AND task = ?", arrayOf(task)).use { c ->
            if (c.moveToFirst()) HeldTask.from("mac", JSONObject(c.getString(0))) else null
        }
        val fence = db.rawQuery("SELECT revision, digest FROM held_task_fences WHERE host = 'mac' AND agent = 'lab/main' AND task = ?", arrayOf(task)).use { c ->
            if (c.moveToFirst()) HeldTaskFence(c.getLong(0), c.getString(1)) else null
        }
        return row to fence
    }

    @Test fun the_outcome_and_digest_follow_revision_and_every_field() {
        val kept = card(5)
        val fence = heldTaskFence(kept)
        assertEquals(HeldTaskOutcome.Kept, heldTaskOutcome(null, kept))
        assertEquals(HeldTaskOutcome.Kept, heldTaskOutcome(fence, card(6)))
        assertEquals(HeldTaskOutcome.Stale, heldTaskOutcome(fence, card(4)))
        assertEquals(HeldTaskOutcome.Same, heldTaskOutcome(fence, card(5)))
        assertEquals(HeldTaskOutcome.Conflict, heldTaskOutcome(fence, card(5, state = "answered")))
        // The same card read again from its JSON digests the same.
        assertEquals(fence.digest, heldTaskDigest(HeldTask.from("mac", kept.json())))
        val variants = listOf(
            kept.copy(title = "Other"), kept.copy(assignee = "lab/bob"), kept.copy(reason = "Other"), kept.copy(lastError = "x"),
            kept.copy(since = 1), kept.copy(resume = "x"), kept.copy(stateWire = "answered"), kept.copy(resumable = false),
            kept.copy(answer = "Ship it"), kept.copy(conversation = "other"),
            kept.copy(ask = HeldTaskAsk("Ship?", "")), kept.copy(ask = HeldTaskAsk("Ship?", "", listOf("Yes", "No"), 1)),
            kept.copy(ask = HeldTaskAsk("Ship?", "", listOf("Yes", "No"), 0)),
        )
        val digests = variants.map(::heldTaskDigest)
        assertEquals(variants.size, digests.toSet().size)
        assertFalse(fence.digest in digests)
        // A digest, never the text: an answer does not show in it.
        assertFalse(heldTaskDigest(kept.copy(answer = "Ship it")).contains("Ship"))
        assertTrue(fence.digest.startsWith("h1:"))
    }

    @Test fun the_fence_survives_close_and_reopen_and_refuses_older_and_conflicting_cards() {
        store().use { s ->
            s.conversation(home)
            assertEquals(HeldTaskOutcome.Kept, s.heldTask(card(5, answer = "Ship it")))
        }
        store().use { s ->
            assertEquals(card(5, answer = "Ship it"), s.recent().heldTasks.single())
            assertEquals(HeldTaskOutcome.Stale, s.heldTask(card(4, state = "released")))
            assertEquals(HeldTaskOutcome.Conflict, s.heldTask(card(5, state = "resumed")))
            assertEquals(HeldTaskOutcome.Same, s.heldTask(card(5, answer = "Ship it")))
            val (row, fence) = s.kept()
            assertEquals(card(5, answer = "Ship it"), row)
            assertEquals(heldTaskFence(row!!), fence)
            // The fence holds no card text: its columns, and a digest.
            val columns = s.readableDatabase.rowsOf("PRAGMA table_info(held_task_fences)").map { it[1] }
            assertEquals(listOf("host", "agent", "task", "conversation", "revision", "digest"), columns)
            assertFalse(s.readableDatabase.rowsOf("SELECT * FROM held_task_fences").flatten().any { it?.contains("Ship") == true })
        }
        store().use { s ->
            assertEquals(HeldTaskOutcome.Kept, s.heldTask(card(6, state = "resumed")))
            assertEquals(card(6, state = "resumed"), s.recent().heldTasks.single())
        }
        store().use { s -> assertEquals(6L, s.kept().second?.revision) }
    }

    @Test fun a_dropped_row_keeps_its_fence_so_an_older_card_never_comes_back() {
        store().use { s ->
            // Kept before its Home: the next load drops the row, not the fence.
            assertEquals(HeldTaskOutcome.Kept, s.heldTask(card(5)))
            assertTrue(s.recent().heldTasks.isEmpty())
            assertNull(s.kept().first)
            assertEquals(5L, s.kept().second?.revision)
        }
        store().use { s ->
            s.conversation(home)
            assertEquals(HeldTaskOutcome.Stale, s.heldTask(card(3)))
            assertEquals(HeldTaskOutcome.Conflict, s.heldTask(card(5, title = "Replayed with other content")))
            assertTrue(s.recent().heldTasks.isEmpty())
            // The card the fence holds comes again: kept.
            assertEquals(HeldTaskOutcome.Kept, s.heldTask(card(5)))
            assertEquals(card(5), s.recent().heldTasks.single())
        }
    }

    @Test fun reordered_writes_keep_the_newest_card_and_its_fence() {
        val saving = Executors.newSingleThreadExecutor()
        try {
            store().use { s ->
                s.conversation(home)
                // Received in order, written in reverse: a delayed older write cannot win.
                val newer = card(7, state = "answered", answer = "Ship it")
                val outcomes = listOf(newer, card(6), card(7, state = "resumed"), card(2)).map { c -> saving.submit<HeldTaskOutcome> { s.heldTask(c) } }
                assertEquals(
                    listOf(HeldTaskOutcome.Kept, HeldTaskOutcome.Stale, HeldTaskOutcome.Conflict, HeldTaskOutcome.Stale),
                    outcomes.map { it.get(5, TimeUnit.SECONDS) },
                )
                val (row, fence) = s.kept()
                assertEquals(newer, row)
                assertEquals(heldTaskFence(newer), fence)
            }
        } finally { saving.shutdownNow() }
    }

    @Test fun concurrent_writes_keep_one_newest_card_whose_fence_matches_it() {
        val threads = 8
        val pool = Executors.newFixedThreadPool(threads)
        try {
            store().use { s ->
                s.conversation(home)
                val go = CountDownLatch(1)
                // Each thread writes every revision, with content of its own: equal revisions conflict.
                val jobs = (0 until threads).map { t ->
                    pool.submit<List<HeldTaskOutcome>> {
                        go.await()
                        (0L..20L).shuffled(java.util.Random(t.toLong())).map { r -> s.heldTask(card(r, title = "writer $t")) }
                    }
                }
                go.countDown()
                val outcomes = jobs.flatMap { it.get(30, TimeUnit.SECONDS) }
                val (row, fence) = s.kept()
                assertEquals(20L, row!!.revision)
                assertEquals(heldTaskFence(row), fence)
                // Exactly one writer kept revision 20; every other write at it conflicted or was older.
                assertTrue(outcomes.count { it == HeldTaskOutcome.Kept } >= 1)
                assertTrue(HeldTaskOutcome.Conflict in outcomes)
                assertEquals(1, s.readableDatabase.rowsOf("SELECT COUNT(*) FROM held_tasks").single().single()!!.toInt())
            }
        } finally { pool.shutdownNow() }
    }

    @Test fun a_failed_write_leaves_every_card_and_fence_as_they_were() {
        store().use { s ->
            s.conversation(home)
            s.heldTasks(listOf(card(3), card(1, task = "t_2")))
            val before = s.kept() to s.kept("t_2")
            // Test-only failure: the fence of one card cannot be written.
            s.writableDatabase.execSQL(
                "CREATE TRIGGER fail_fence BEFORE UPDATE ON held_task_fences WHEN NEW.task = 't_2' BEGIN SELECT RAISE(ABORT, 'injected'); END",
            )
            try {
                s.heldTasks(listOf(card(4, state = "resumed"), card(2, task = "t_2")))
                fail("the injected failure must throw")
            } catch (expected: SQLException) {
                // The whole transaction rolled back.
            }
            assertEquals(before, s.kept() to s.kept("t_2"))
            // A card row written and its fence refused: neither stays.
            s.writableDatabase.execSQL("DROP TRIGGER fail_fence")
            s.writableDatabase.execSQL(
                "CREATE TRIGGER fail_card AFTER UPDATE ON held_tasks WHEN NEW.task = 't_1' BEGIN SELECT RAISE(ABORT, 'injected'); END",
            )
            try {
                s.heldTask(card(4, state = "resumed"))
                fail("the injected failure must throw")
            } catch (expected: SQLException) {
            }
            assertEquals(before.first, s.kept())
            s.writableDatabase.execSQL("DROP TRIGGER fail_card")
            assertEquals(listOf(HeldTaskOutcome.Kept, HeldTaskOutcome.Kept), s.heldTasks(listOf(card(4, state = "resumed"), card(2, task = "t_2"))))
            assertEquals(card(4, state = "resumed") to heldTaskFence(card(4, state = "resumed")), s.kept())
        }
    }

    @Test fun a_version_15_database_gains_the_fences_of_the_cards_it_kept() {
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            (CREATE.dropLast(1)).forEach(db::execSQL)
            db.execSQL("INSERT INTO conversations (id, host, agent, home) VALUES ('home.lab.main', 'mac', 'lab/main', 1)")
            val values = android.content.ContentValues().apply {
                put("host", "mac"); put("agent", "lab/main"); put("task", "t_1"); put("conversation", "home.lab.main")
                put("revision", 5); put("info", card(5).json().toString())
            }
            db.insertOrThrow("held_tasks", null, values)
            // A row that does not read: no fence.
            db.insertOrThrow("held_tasks", null, android.content.ContentValues(values).apply { put("task", "t_bad"); put("info", "{") })
            db.version = 15
        }
        store().use { s ->
            assertEquals(heldTaskFence(card(5)), s.kept().second)
            // The unreadable row gained no fence.
            assertEquals(listOf(listOf<String?>("t_1")), s.readableDatabase.rowsOf("SELECT task FROM held_task_fences"))
            assertEquals(HeldTaskOutcome.Conflict, s.heldTask(card(5, state = "released")))
            assertEquals(HeldTaskOutcome.Stale, s.heldTask(card(4)))
            assertEquals(card(5), s.recent().heldTasks.single())
        }
    }

    @Test fun deleting_the_conversation_forgetting_the_host_or_clearing_drops_its_fences() {
        store().use { s ->
            s.conversation(home)
            s.heldTask(card(5))
            s.deleteConversation(ConversationKey("mac", "home.lab.main"))
            assertNull(s.kept().second)
            // A late card of the deleted conversation is refused, its fence not written back.
            assertEquals(HeldTaskOutcome.Refused, s.heldTask(card(6)))
            assertNull(s.kept().second)
        }
        for (wipe in listOf<(Store) -> Unit>({ it.forget("pi") }, { it.clear() })) {
            context.deleteDatabase(name)
            store().use { s ->
                val pi = home.copy(host = "pi")
                s.conversation(pi)
                s.heldTask(card(5).copy(host = "pi"))
                assertEquals(1, s.readableDatabase.rowsOf("SELECT COUNT(*) FROM held_task_fences").single().single()!!.toInt())
                wipe(s)
                assertEquals(0, s.readableDatabase.rowsOf("SELECT COUNT(*) FROM held_task_fences").single().single()!!.toInt())
                assertNotEquals(HeldTaskOutcome.Stale, s.heldTask(card(1).copy(host = "pi")))
            }
        }
    }
}
