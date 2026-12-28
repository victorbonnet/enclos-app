package io.github.victorbonnet.enclos

import android.app.Application
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * The app's start when one table of the phone's cache is missing (Robolectric's SQLite): the real
 * [AppModel] start and its read's catch, Settings' words, then a held card the host syncs through
 * [FakeBridge], the real [HeldTaskClient] and the real [Store], and a second start once the table
 * is back.
 *
 * The failure is one missing table in an otherwise valid database at [STORE_VERSION], not a
 * database that cannot be opened. Which writes still work therefore depends on the table: without
 * `open_items` held cards are still kept, without `held_tasks` they are not.
 *
 * Not covered here: a database a newer build wrote, or a corrupt file (the whole database fails);
 * the second read ([Store.lines]) failing on its own, as every table it reads the first read needs
 * too; the card as drawn in its conversation (its state and actions are checked on the client);
 * a `held_tasks.sync.v1` snapshot, which this app does not ask for ([HeldTaskSnapshotAppModelTest]);
 * process death (a new model and Store in one process stand for a restart).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = StartupCacheReadFailureTest.IsolatedDatabases::class, qualifiers = "w400dp-h800dp")
class StartupCacheReadFailureTest {
    /** Gives [AppModel], which opens [Store] by its default name, a database folder of this test's own. */
    class IsolatedDatabases : Application() {
        val folder: File by lazy { File(dataDir, "startup-read-${UUID.randomUUID()}") }
        override fun getDatabasePath(name: String): File = File(folder.apply { mkdirs() }, name)
        /** Where the database would be without this class. */
        fun defaultDatabase(): File = super.getDatabasePath(DATABASE)
    }

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val app: IsolatedDatabases get() = ApplicationProvider.getApplicationContext()
    private val host = "mac"
    private val home = Conversation(host, "lab/main", "home.lab.main", home = true)
    private val card = HeldTask(
        host = host, agent = "lab/main", conversation = home.id, task = "t_1", title = "Write the report",
        reason = "Gave up", since = 1_763_000_000, resume = "", stateWire = "held", revision = 3,
    )

    /** The model running now, ended by [stop]. */
    private var running: AppModel? = null
    /** The model Settings shows. */
    private val shown = mutableStateOf<AppModel?>(null)
    private var composed = false

    @After fun end() {
        try {
            stop()
        } finally {
            val folder = app.folder
            assertTrue("the test's database folder is deleted", folder.deleteRecursively() && !folder.exists())
            assertFalse("the app's default database was never made", app.defaultDatabase().exists())
        }
    }

    // ---------- The database, through a Store of the test's own ----------

    private fun seed(held: HeldTask?) = Store(app).use { store ->
        store.conversation(home)
        store.message(host, home.id, Line(1, "agent", "hello", "message", 1_763_000_000))
        if (held != null) assertEquals(HeldTaskOutcome.Kept, store.heldTask(held))
    }

    private fun drop(table: String) = Store(app).use { it.writableDatabase.execSQL("DROP TABLE $table") }

    /** Makes [table] again, empty, by the statement a new database is made with. */
    private fun heal(table: String) =
        Store(app).use { it.writableDatabase.execSQL(CREATE.single { sql -> sql.startsWith("CREATE TABLE $table ") }) }

    private fun AppModel.stored(): HeldTask? = field<Store>("store").readableDatabase
        .rawQuery("SELECT info FROM held_tasks WHERE host = ? AND agent = ? AND task = ?", arrayOf(host, card.agent, card.task))
        .use { c -> if (c.moveToFirst()) HeldTask.from(host, JSONObject(c.getString(0))) else null }

    private fun AppModel.fences(): Int = field<Store>("store").readableDatabase
        .rawQuery("SELECT COUNT(*) FROM held_task_fences", null).use { c -> c.moveToFirst(); c.getInt(0) }

    // ---------- The app ----------

    /** A start of the app with [host] paired before the cache's rows are applied, its reads over. */
    private fun start(): AppModel {
        check(running == null) { "the last model still runs" }
        val model = AppModel(app)
        running = model
        assertFalse("nothing is applied before the main thread runs", model.ready)
        model.paired.add(fixtureHost(host))
        model.flushSaving()
        assertTrue("the start ends, whether or not the cache was read", model.ready)
        return model
    }

    private fun stop() {
        shown.value = null
        if (composed) compose.waitForIdle()
        running?.also { running = null }?.endFixture()
    }

    private fun showSettings(model: AppModel) {
        shown.value = model
        if (!composed) {
            composed = true
            compose.setContent {
                EnclosTheme(dark = false) {
                    shown.value?.let { now ->
                        key(now) { SettingsScreen(now, back = {}, pair = {}, ask = { _, _ -> }, openHost = {}, core = { "test" }) }
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun assertSettings(model: AppModel, conversations: String, unreadable: Boolean) {
        showSettings(model)
        compose.onNode(hasText("$conversations and the files shown in them", substring = true)).performScrollTo().assertIsDisplayed()
        if (unreadable) compose.onNode(hasText(COULD_NOT_READ)).performScrollTo().assertIsDisplayed()
        else compose.onNode(hasText("could not be read", substring = true)).assertDoesNotExist()
    }

    // ---------- The host ----------

    private fun FakeBridge.deliver(type: String, vararg fields: Pair<String, Any?>) {
        assertNull(connection.receivePlain(message(type, *fields).toString()))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** Connects [host] and authenticates; its `sync` must start after [since]. */
    private fun AppModel.authenticated(since: Long): FakeBridge {
        lateinit var bridge: FakeBridge
        connect(fixtureHost(host)) { bridge = FakeBridge(it) }
        bridge.deliver("authenticated", "person" to "fixture-person", "capabilities" to JSONArray(listOf(HELD_TASK_ANSWER)))
        flushSaving()
        assertEquals(since, bridge.ofType("sync").single().getLong("since"))
        return bridge
    }

    /** The host's sync as this app gets it (it does not ask for `held_tasks.sync.v1`): its held card, then `synced`. */
    private fun FakeBridge.sync(held: HeldTask) {
        deliver("held_task", "held_task" to held.json())
        deliver("synced")
    }

    /** Runs [block] with the saving thread held, then lets the writes it queued end and be applied. */
    private fun AppModel.whileWritesWait(block: () -> Unit) {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val gate = field<ExecutorService>("saving").submit {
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
        flushSaving()
    }

    private fun AppModel.assertNoAction(card: HeldTask, bridge: FakeBridge? = null) {
        assertFalse(heldTasks.canResume(card))
        assertFalse(heldTasks.canAnswer(card))
        assertNull(heldTasks.resume(card))
        assertNull(heldTasks.answer(card, HeldTaskAnswer.Agent))
        if (bridge != null) {
            assertTrue("no request is sent", bridge.ofType("held_task.resume").isEmpty() && bridge.ofType("held_task.answer").isEmpty())
        }
    }

    /** [card] is shown and current, and one tap on Resume sends one request for it. */
    private fun AppModel.assertResumes(card: HeldTask, bridge: FakeBridge) {
        assertEquals(card, heldTasks.cards[card.key])
        assertTrue(heldTasks.canResume(card))
        assertTrue(heldTasks.canAnswer(card))
        assertNotNull(heldTasks.resume(card))
        val request = bridge.ofType("held_task.resume").single()
        assertEquals(card.task, request.getString("task"))
        assertEquals(card.revision, request.getLong("revision"))
    }

    // ---------- Tests ----------

    @Test fun healthy_control_shows_the_kept_card_and_it_acts_only_once_synced() {
        seed(card)
        val model = start()
        assertFalse(model.keptUnreadable.value)
        assertEquals(listOf(home), model.conversations.toList())
        assertEquals(listOf("hello"), model.lines[home.id]?.map { it.text })
        assertEquals(mapOf(card.key to card), model.heldTasks.cards.toMap())
        model.assertNoAction(card)
        assertSettings(model, "1 conversation", unreadable = false)

        val bridge = model.authenticated(since = 1)
        model.assertNoAction(card, bridge)
        bridge.sync(card)
        model.flushSaving()
        assertEquals(card, model.stored())
        model.assertResumes(card, bridge)
    }

    @Test fun without_the_open_items_table_nothing_kept_shows_and_a_synced_card_shows_once_written() {
        seed(card)
        drop("open_items")
        val model = start()
        assertTrue(model.keptUnreadable.value)
        // The first read is all or nothing: rows of tables that are there do not show either.
        assertTrue(model.conversations.isEmpty())
        assertTrue(model.lines.isEmpty())
        assertTrue(model.heldTasks.cards.isEmpty())
        assertEquals("the kept card is still on the phone", card, model.stored())
        assertSettings(model, "0 conversations", unreadable = true)

        // The phone does not know where it stopped: the sync starts from the beginning.
        val bridge = model.authenticated(since = 0)
        val newer = card.copy(revision = 4, title = "Updated report")
        model.whileWritesWait {
            bridge.sync(newer)
            assertTrue("the card stays hidden until its write commits", model.heldTasks.cards.isEmpty())
            model.assertNoAction(newer, bridge)
            assertEquals("the write has not reached SQLite", card, model.stored())
        }
        assertEquals(newer, model.stored())
        model.assertResumes(newer, bridge)
        assertTrue("a later write does not take back the failed read", model.keptUnreadable.value)
        stop()

        heal("open_items")
        val reopened = start()
        assertFalse(reopened.keptUnreadable.value)
        assertEquals(listOf(home), reopened.conversations.toList())
        assertEquals("the card written during the failed run was kept", mapOf(card.key to newer), reopened.heldTasks.cards.toMap())
        reopened.assertNoAction(newer)
        assertSettings(reopened, "1 conversation", unreadable = false)

        val again = reopened.authenticated(since = 1)
        reopened.assertNoAction(newer, again)
        again.sync(newer)
        reopened.flushSaving()
        reopened.assertResumes(newer, again)
    }

    @Test fun without_the_held_tasks_table_a_synced_card_stays_hidden_until_the_table_is_back() {
        seed(held = null)
        drop("held_tasks")
        val model = start()
        assertTrue(model.keptUnreadable.value)
        assertTrue(model.conversations.isEmpty())
        assertSettings(model, "0 conversations", unreadable = true)

        val bridge = model.authenticated(since = 0)
        model.whileWritesWait {
            bridge.sync(card)
            assertTrue(model.heldTasks.cards.isEmpty())
            model.assertNoAction(card, bridge)
        }
        assertTrue("a card the phone could not write is not shown", model.heldTasks.cards.isEmpty())
        model.assertNoAction(card, bridge)
        assertEquals("no fence is left without its card", 0, model.fences())
        assertTrue("the failed write does not end the connection", model.connected(host))
        stop()

        heal("held_tasks")
        val reopened = start()
        assertFalse(reopened.keptUnreadable.value)
        assertEquals(listOf(home), reopened.conversations.toList())
        assertTrue("the card was never written", reopened.heldTasks.cards.isEmpty())
        assertSettings(reopened, "1 conversation", unreadable = false)

        val again = reopened.authenticated(since = 1)
        again.sync(card)
        reopened.flushSaving()
        assertEquals(card, reopened.stored())
        assertEquals(1, reopened.fences())
        reopened.assertResumes(card, again)
    }

    private companion object {
        /** [Store]'s default name, the one [AppModel] opens. */
        const val DATABASE = "conversations.db"

        /** Settings, On this phone, when the cache could not be read. */
        const val COULD_NOT_READ = "The conversations kept here could not be read (a newer version of the app may have written them): " +
            "they show from the hosts only, and some updates may not be kept until the app that wrote them is installed again."
    }
}
