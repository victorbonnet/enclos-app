package io.github.victorbonnet.enclos

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class StoreNeedsYouTest {
    @Test fun version_8_upgrade_keeps_history_and_persists_reply_buttons_and_host_scoped_requests() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "needs-you-${UUID.randomUUID()}.db"
        val path = context.getDatabasePath(name)
        try {
            path.parentFile!!.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
                createHistoricalSchema(old, 8)
                old.execSQL("INSERT INTO conversations(id,host,agent) VALUES ('home','one','lab/main')")
                old.execSQL("INSERT INTO messages(host,seq,conversation,sender,text,kind,time) VALUES ('one',1,'home','agent','Earlier message','reply',1)")
            }
            Store(context, name).use { store ->
                val saved = store.recent()
                val earlier = saved.lines.getValue("home").single()
                assertEquals("Earlier message", earlier.text)
                assertTrue(earlier.suggestedReplies.isEmpty())
                assertNull(earlier.taskEvent)
                assertTrue(saved.indexedHosts.isEmpty())
                val reply = Line(2, "agent", "Allow a fix?", "reply", 2, suggestedReplies = listOf("Fix Inbox filters", "Keep paused"))
                store.message("one", "home", reply)
                store.openItems("one", listOf(OpenItem("one", "q", "question", "lab/main", "home", "Allow a fix?", 2, true)))
                store.openItems("two", listOf(OpenItem("two", "q", "question", "lab/main", "other", "Choose a next step", 1, false)))
            }
            Store(context, name).use { restored ->
                val saved = restored.recent()
                assertEquals(2, saved.openItems.size)
                assertEquals(listOf("Fix Inbox filters", "Keep paused"), saved.lines["home"]!!.last().suggestedReplies)
                restored.openItems("one", emptyList())
                assertEquals(listOf("two"), restored.recent().openItems.map { it.host })
                assertEquals(setOf("one", "two"), restored.recent().indexedHosts)
                restored.forget("two")
                assertTrue(restored.recent().openItems.isEmpty())
                assertEquals(setOf("one"), restored.recent().indexedHosts)
            }
        } finally { context.deleteDatabase(name) }
    }
    @Test fun versions_9_through_11_upgrade_and_corrupt_cached_items_are_removed_without_losing_history() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (version in 9..11) {
            val name = "needs-you-$version-${UUID.randomUUID()}.db"
            val path = context.getDatabasePath(name)
            try {
                path.parentFile!!.mkdirs()
                SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
                    createHistoricalSchema(old, version)
                    old.execSQL("INSERT INTO conversations(id,host,agent) VALUES ('home','one','lab/main')")
                    old.execSQL(
                        "INSERT INTO messages(host,seq,conversation,sender,text,kind,time,suggested_replies) VALUES (?,?,?,?,?,?,?,?)",
                        arrayOf<Any>("one", 1, "home", "agent", "History preserved", "reply", 1, "[\"Keep paused\"]"),
                    )
                    val good = OpenItem("one", "good", "question", "lab/main", "home", "Choose", 1, false, "question:1")
                    old.execSQL("INSERT INTO open_items(host,item_key,conversation,info) VALUES (?,?,?,?)", arrayOf("one", good.key, "home", good.json().toString()))
                    old.execSQL("INSERT INTO open_items(host,item_key,info) VALUES ('one','broken','{')")
                    val future = good.copy(id = "future", kind = "future")
                    old.execSQL("INSERT INTO open_items(host,item_key,conversation,info) VALUES (?,?,?,?)", arrayOf("one", future.key, "home", future.json().toString()))
                    if (version >= 10) {
                        // An indexed host with no items cannot be recovered from open_items.
                        old.execSQL("INSERT INTO open_item_hosts(host) VALUES ('one'),('empty')")
                    }
                    if (version == 11) {
                        old.execSQL("UPDATE open_item_hosts SET policy_coverage=? WHERE host='one'", arrayOf("{\"policy\":\"policy:1:failed\"}"))
                    }
                }
                Store(context, name).use { store ->
                    val saved = store.recent()
                    val line = saved.lines.getValue("home").single()
                    assertEquals("from version $version", "History preserved", line.text)
                    assertEquals("from version $version", listOf("Keep paused"), line.suggestedReplies)
                    assertNull("from version $version", line.taskEvent)
                    assertEquals("from version $version", listOf("good"), saved.openItems.map { it.id })
                    val expectedHosts = if (version == 9) setOf("one") else setOf("one", "empty")
                    assertEquals("from version $version", expectedHosts, saved.indexedHosts)
                    val expectedCoverage = if (version == 11) mapOf("policy" to "policy:1:failed") else emptyMap()
                    assertEquals("from version $version", expectedCoverage, saved.policyCoverage["one"])
                    store.readableDatabase.rawQuery("SELECT COUNT(*) FROM open_items", null).use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
                    store.openItems("one", saved.openItems, mapOf("policy" to "policy:2:failed"))
                }
                Store(context, name).use { store ->
                    assertEquals("policy:2:failed", store.recent().policyCoverage["one"]?.get("policy"))
                    store.deleteConversation(ConversationKey("one", "home"))
                    assertTrue(store.recent().openItems.isEmpty())
                    store.forget("one")
                    val afterForget = store.recent()
                    assertFalse("from version $version", afterForget.policyCoverage.containsKey("one"))
                    assertEquals("from version $version", if (version == 9) emptySet() else setOf("empty"), afterForget.indexedHosts)
                }
            } finally { context.deleteDatabase(name) }
        }
    }

    private fun createHistoricalSchema(db: SQLiteDatabase, version: Int) {
        V8_SCHEMA.forEach(db::execSQL)
        if (version >= 9) {
            db.execSQL("ALTER TABLE messages ADD COLUMN suggested_replies TEXT")
            db.execSQL("CREATE TABLE open_items (host TEXT NOT NULL, item_key TEXT NOT NULL, conversation TEXT, info TEXT NOT NULL, PRIMARY KEY(host,item_key))")
        }
        if (version >= 10) db.execSQL("CREATE TABLE open_item_hosts (host TEXT PRIMARY KEY)")
        if (version >= 11) db.execSQL("ALTER TABLE open_item_hosts ADD COLUMN policy_coverage TEXT")
        db.version = version
    }

    private companion object {
        // Store.kt at 8311d18, with the v9–v11 schema changes from 5b59f40 above.
        // Keep this independent of today's CREATE and upgrades.
        val V8_SCHEMA = listOf(
            "CREATE TABLE conversations (id TEXT PRIMARY KEY, host TEXT NOT NULL, agent TEXT NOT NULL, title TEXT, titled_by TEXT, " +
                "home INTEGER NOT NULL DEFAULT 0, members TEXT, archived INTEGER NOT NULL DEFAULT 0, revision INTEGER NOT NULL DEFAULT 0)",
            "CREATE TABLE messages (host TEXT NOT NULL, seq INTEGER NOT NULL, conversation TEXT NOT NULL, sender TEXT NOT NULL, " +
                "text TEXT NOT NULL, kind TEXT NOT NULL, time INTEGER NOT NULL, attachments TEXT, steps TEXT, speaker TEXT, question TEXT, held_task TEXT, " +
                "PRIMARY KEY (host, seq))",
            "CREATE INDEX messages_of ON messages (conversation, seq)",
            "CREATE TABLE agents (host TEXT NOT NULL, name TEXT NOT NULL, runtime TEXT NOT NULL, capabilities TEXT NOT NULL, " +
                "display_name TEXT, name_revision INTEGER NOT NULL DEFAULT 0 CHECK(name_revision>=0), PRIMARY KEY (host, name))",
            "CREATE TABLE questions (host TEXT NOT NULL, id TEXT NOT NULL, revision INTEGER NOT NULL CHECK(revision>=0), info TEXT NOT NULL, PRIMARY KEY (host, id))",
            "CREATE TABLE conversation_deletions (host TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(host,id))",
            "CREATE TABLE held_tasks (host TEXT NOT NULL, agent TEXT NOT NULL, task TEXT NOT NULL, conversation TEXT NOT NULL, " +
                "revision INTEGER NOT NULL CHECK(revision>=0), info TEXT NOT NULL, PRIMARY KEY (host, agent, task))",
        )
    }
}
