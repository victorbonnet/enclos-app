package io.github.victorbonnet.enclos

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the phone kept of each host, first read: its agents, its
 * conversations, and the newest messages of the most recent ones.
 */
class Saved(
    val agents: List<Agent>,
    val conversations: List<Conversation>,
    /** By conversation, in `seq` order: the newest messages only. */
    val lines: Map<String, List<Line>>,
    /** By host: the newest `seq` kept, which `sync` starts after. */
    val kept: Map<String, Long>,
    val questions: List<QuestionInfo> = emptyList(),
    val deleted: List<ConversationKey> = emptyList(),
    val heldTasks: List<HeldTask> = emptyList(),
    val openItems: List<OpenItem> = emptyList(),
    val indexedHosts: Set<String> = emptySet(),
    val policyCoverage: Map<String, Map<String, String>> = emptyMap(),
)

/**
 * The phone's copy of what each host's bridge sent: its agents, the
 * conversations, their messages and the tool steps that led to an answer,
 * in the app's private database (never backed up, ADR 0003). The bridge
 * stays the source: the copy is shown at once when the app starts, and a
 * `sync` brings what is newer than its last message.
 *
 * Read off the main thread, in two passes: [recent], what the first screens
 * show, then [lines], every message.
 *
 * [name] is the database's file; instrumented tests use one of their own.
 */
class Store(context: Context, name: String = "conversations.db") : SQLiteOpenHelper(context, name, null, STORE_VERSION) {
    override fun onCreate(db: SQLiteDatabase) = CREATE.forEach(db::execSQL)

    // SQLiteOpenHelper runs it in one transaction: the new tables and their first fences, or none.
    override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {
        upgrades(old).forEach { step ->
            val (table, column) = ADDED.find(step)?.destructured ?: return@forEach db.execSQL(step)
            // Two builds gave version 13 to different columns: the one a table has already is left as it is.
            val has = db.rawQuery("SELECT 1 FROM pragma_table_info(?) WHERE name = ?", arrayOf(table, column)).use { it.moveToFirst() }
            if (!has) db.execSQL(step)
        }
        // 16: each kept card's fence, from the card (a row that no longer reads has none).
        if (old < 16) {
            val rows = db.rawQuery("SELECT host, agent, task, info FROM held_tasks", null).use { c ->
                c.rows { HeldTaskRow(it.getString(0), it.getString(1), it.getString(2), it.getString(3)) }
            }
            rows.forEach { row ->
                val card = runCatching { HeldTask.from(row.host, JSONObject(row.info)) }.getOrNull()
                if (card != null && card.key == HeldTaskKey(row.host, row.agent, row.task)) writeFence(db, card)
            }
        }
    }

    /**
     * What the first screens show: the agents, every conversation with its
     * last message (the inbox), and the last [history] messages of the
     * [open] most recent conversations, the ones likely opened first.
     */
    fun recent(open: Int = 10, history: Int = 40): Saved {
        val db = readableDatabase
        val agents = db.rawQuery("SELECT host, name, runtime, capabilities, display_name, name_revision FROM agents ORDER BY rowid", null).use { c ->
            c.rows {
                Agent(it.getString(0), it.getString(1), it.getString(2), strings(it.getString(3)), displayName = it.getStringOrNull(4), nameRevision = it.getLong(5))
            }
        }
        val conversations = db.rawQuery("SELECT host, agent, id, title, titled_by, home, members, archived, revision FROM conversations ORDER BY rowid", null).use { c ->
            c.rows {
                Conversation(
                    it.getString(0), it.getString(1), it.getString(2), it.getStringOrNull(3), it.getStringOrNull(4), it.getInt(5) != 0,
                    members = it.getStringOrNull(6)?.let(::strings).orEmpty(),
                    archived = it.getInt(7) != 0,
                    revision = it.getLong(8),
                )
            }
        }
        val lines = mutableMapOf<String, List<Line>>()
        // Each conversation's last message, through the (conversation, seq) index.
        db.rawQuery(
            "SELECT $LINE FROM messages m WHERE seq = (SELECT MAX(seq) FROM messages WHERE conversation = m.conversation)",
            null,
        ).use { c -> c.rows { it.getString(0) to line(it) }.forEach { (id, last) -> lines[id] = listOf(last) } }
        lines.entries.sortedByDescending { it.value.last().time }.take(open).map { it.key }.forEach { id ->
            db.rawQuery("SELECT $LINE FROM messages WHERE conversation = ? ORDER BY seq DESC LIMIT $history", arrayOf(id)).use { c ->
                lines[id] = c.rows { line(it) }.reversed()
            }
        }
        val kept = db.rawQuery("SELECT host, MAX(seq) FROM messages GROUP BY host", null).use { c ->
            generateSequence { if (c.moveToNext()) c else null }.associate { it.getString(0) to it.getLong(1) }
        }
        val rows = db.rawQuery("SELECT host, id, info FROM questions", null).use { c ->
            generateSequence { if (c.moveToNext()) c else null }.map { Triple(it.getString(0), it.getString(1), it.getString(2)) }.toList()
        }
        val (questions, stale) = keptQuestions(rows, conversations)
        if (stale.isNotEmpty()) {
            val write = writableDatabase
            stale.forEach { write.delete("questions", "host = ? AND id = ?", arrayOf(it.host, it.id)) }
        }
        val heldRows = db.rawQuery("SELECT host, agent, task, info FROM held_tasks", null).use { c ->
            c.rows { HeldTaskRow(it.getString(0), it.getString(1), it.getString(2), it.getString(3)) }
        }
        val (heldTasks, staleHeld) = keptHeldTasks(heldRows, conversations)
        if (staleHeld.isNotEmpty()) {
            val write = writableDatabase
            staleHeld.forEach { write.delete("held_tasks", "host = ? AND agent = ? AND task = ?", arrayOf(it.host, it.agent, it.task)) }
        }
        val deleted = db.rawQuery("SELECT host,id FROM conversation_deletions", null).use { c -> c.rows { ConversationKey(it.getString(0), it.getString(1)) } }
        val open = mutableListOf<OpenItem>()
        val staleOpen = mutableListOf<Pair<String, String>>()
        db.rawQuery("SELECT host,item_key,info FROM open_items", null).use { c ->
            while (c.moveToNext()) {
                val host = c.getString(0); val key = c.getString(1)
                val item = runCatching { OpenItem.from(host, JSONObject(c.getString(2))) }.getOrNull()?.takeIf { it.key == key }
                if (item != null) open += item else staleOpen += host to key
            }
        }
        if (staleOpen.isNotEmpty()) {
            android.util.Log.w("enclos", "Dropped ${staleOpen.size} unreadable cached request rows")
            staleOpen.forEach { (host, key) -> writableDatabase.delete("open_items", "host=? AND item_key=?", arrayOf(host, key)) }
        }
        val coverage = db.rawQuery("SELECT host,policy_coverage FROM open_item_hosts", null).use { c -> c.rows { row ->
            val versions = runCatching {
                val json = JSONObject(row.getString(1) ?: "{}")
                json.keys().asSequence().associateWith { json.getString(it) }
            }.getOrDefault(emptyMap())
            row.getString(0) to versions
        }.toMap() }
        return Saved(agents, conversations, lines, kept, questions, deleted, heldTasks, open, coverage.keys, coverage)
    }

    /** Every message kept, by conversation, in `seq` order. */
    fun lines(): Map<String, List<Line>> {
        val lines = mutableMapOf<String, MutableList<Line>>()
        readableDatabase.rawQuery("SELECT $LINE FROM messages ORDER BY conversation, seq", null).use { c ->
            c.rows { it.getString(0) to line(it) }.forEach { (id, l) -> lines.getOrPut(id) { mutableListOf() } += l }
        }
        return lines
    }

    /** A message, from a row of [LINE]'s columns. */
    private fun line(c: android.database.Cursor): Line {
        // A task line whose kept details cannot be read is its text, as a `notify`.
        val kept = c.getString(4)
        val (kind, taskEvent) = taskEventOf(kept, c.getStringOrNull(12)?.let { runCatching { JSONObject(it) }.getOrNull() })
        if (kept == TASK_EVENT && taskEvent == null) android.util.Log.d("enclos", "a task line kept on the phone could not be read: shown as its text")
        return Line(
            seq = c.getLong(1),
            from = c.getString(2),
            text = c.getString(3),
            kind = kind,
            time = c.getLong(5),
            attachments = attachments(c.getStringOrNull(6)),
            steps = steps(c.getStringOrNull(7)),
            agent = c.getStringOrNull(8),
            question = c.getStringOrNull(9),
            heldTask = c.getStringOrNull(10),
            suggestedReplies = c.getStringOrNull(11)?.let { runCatching { suggestedReplies(JSONArray(it)) }.getOrDefault(emptyList()) }.orEmpty(),
            taskEvent = taskEvent,
            routine = if (kind == "notify") c.getStringOrNull(13)?.let { runCatching { RoutineRef.from(JSONObject(it)) }.getOrNull() } else null,
            spoken = c.getInt(14) != 0,
            heard = c.getStringOrNull(15),
            voice = c.getStringOrNull(16)?.let { VoiceRef(it, summary = c.getInt(17) != 0) },
        )
    }

    // All reads and writes use AppModel's saving executor. Load once, and update
    // only after the matching SQLite transaction commits.
    private val deletedKeys: MutableSet<ConversationKey> by lazy {
        readableDatabase.rawQuery("SELECT host,id FROM conversation_deletions", null).use { c ->
            c.rows { ConversationKey(it.getString(0), it.getString(1)) }.toMutableSet()
        }
    }

    private fun wasDeleted(host: String, id: String): Boolean = ConversationKey(host, id) in deletedKeys

    /** The deletion record and cached content removal commit together. */
    @Synchronized
    fun deleteConversation(key: ConversationKey) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply { put("host", key.host); put("id", key.id) }
            db.insertWithOnConflict("conversation_deletions", null, values, SQLiteDatabase.CONFLICT_IGNORE)
            val questions = db.rawQuery("SELECT id,info FROM questions WHERE host=?", arrayOf(key.host)).use { c ->
                c.rows { it.getString(0) to it.getString(1) }.filter { (_, info) -> runCatching { JSONObject(info).optString("conversation") }.getOrNull() == key.id }.map { it.first }
            }
            questions.forEach { db.delete("questions", "host=? AND id=?", arrayOf(key.host, it)) }
            db.delete("held_tasks", "host=? AND conversation=?", arrayOf(key.host, key.id))
            db.delete("held_task_fences", "host=? AND conversation=?", arrayOf(key.host, key.id))
            db.delete("open_items", "host=? AND conversation=?", arrayOf(key.host, key.id))
            db.delete("messages", "host=? AND conversation=?", arrayOf(key.host, key.id))
            db.delete("conversations", "host=? AND id=?", arrayOf(key.host, key.id))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
        deletedKeys.add(key)
    }

    /** A conversation the bridge sent, new or renamed. */
    fun conversation(c: Conversation) {
        if (wasDeleted(c.host, c.id)) return
        val values = ContentValues().apply {
            put("host", c.host)
            put("agent", c.agent)
            put("title", c.title)
            put("titled_by", c.titledBy)
            put("home", if (c.home) 1 else 0)
            put("members", if (c.members.isEmpty()) null else JSONArray(c.members).toString())
            put("archived", if (c.archived) 1 else 0)
            put("revision", c.revision)
        }
        // An update, else an insert: Android 9 and 10's SQLite has no upsert.
        // insertOrThrow, not insert, which on a failure (a full disk) logs
        // the row it tried, a conversation's name included, to logcat; the
        // caller logs the failure without it.
        val db = writableDatabase
        if (db.update("conversations", values, "id = ?", arrayOf(c.id)) == 0) {
            db.insertOrThrow("conversations", null, values.apply { put("id", c.id) })
        }
    }

    /** A message of [conversation] on [host]; one already kept stays as it was. */
    fun message(host: String, conversation: String, line: Line) {
        if (wasDeleted(host, conversation)) return
        val values = ContentValues().apply {
            put("host", host)
            put("seq", line.seq)
            put("conversation", conversation)
            put("sender", line.from)
            put("text", line.text)
            put("kind", line.kind)
            put("time", line.time)
            if (line.attachments.isNotEmpty()) put("attachments", attachments(line.attachments))
            if (line.steps.isNotEmpty()) put("steps", steps(line.steps))
            put("speaker", line.agent)
            put("question", line.question)
            put("held_task", line.heldTask)
            put("suggested_replies", JSONArray(line.suggestedReplies).toString())
            put("task_event", line.taskEvent?.json()?.toString())
            put("routine", line.routine?.json()?.toString())
            put("spoken", if (line.spoken) 1 else 0)
            put("heard", line.heard)
            put("voice", line.voice?.id)
            put("voice_summary", if (line.voice?.summary == true) 1 else 0)
        }
        writableDatabase.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_IGNORE)
    }

    /** What the runtime heard in [host]'s spoken message [seq]: its words from now on. */
    fun heard(host: String, seq: Long, text: String) {
        writableDatabase.update("messages", ContentValues().apply { put("heard", text) }, "host = ? AND seq = ? AND spoken = 1", arrayOf(host, seq.toString()))
    }

    fun openItems(host: String, items: List<OpenItem>, coverage: Map<String, String> = emptyMap()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict("open_item_hosts", null, ContentValues().apply { put("host", host); put("policy_coverage", JSONObject(coverage).toString()) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.delete("open_items", "host=?", arrayOf(host))
            items.forEach { item -> db.insertOrThrow("open_items", null, ContentValues().apply {
                put("host", host); put("item_key", item.key); put("conversation", item.conversation); put("info", item.json().toString())
            }) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** A queued old broadcast or cache write cannot reopen a settled question. */
    fun question(question: QuestionInfo) {
        question.validate()
        val db = writableDatabase
        db.beginTransaction()
        try {
            val current = db.rawQuery("SELECT info FROM questions WHERE host = ? AND id = ?", arrayOf(question.host, question.id)).use { c ->
                if (c.moveToFirst()) runCatching { QuestionInfo.from(question.host, JSONObject(c.getString(0))) }.getOrNull() else null
            }
            if (newestQuestion(current, question) != question) return
            val values = ContentValues().apply { put("revision", question.revision); put("info", question.json().toString()) }
            if (db.update("questions", values, "host = ? AND id = ?", arrayOf(question.host, question.id)) == 0) {
                db.insertOrThrow("questions", null, values.apply { put("host", question.host); put("id", question.id) })
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    /** A held task's card, as [heldTasks] keeps it: what was made of it. */
    fun heldTask(card: HeldTask): HeldTaskOutcome = heldTasks(listOf(card)).single()

    /**
     * Held tasks' cards in one transaction: each card with its fence ([HeldTaskFence]), all kept,
     * or none if a write fails (a complete snapshot's, applied together). What was made of each,
     * in order, is returned only once the transaction committed; a failure throws, and leaves
     * every card and fence as they were. A card below its key's fence, or at its revision with
     * other content, writes nothing, even when its row was dropped. Deletes none.
     *
     * Synchronized: one held-task transaction at a time, its fence read and write together.
     */
    @Synchronized
    fun heldTasks(cards: List<HeldTask>): List<HeldTaskOutcome> {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val outcomes = cards.map { keepHeldTask(db, it) }
            db.setTransactionSuccessful()
            return outcomes
        } finally { db.endTransaction() }
    }

    private fun keepHeldTask(db: SQLiteDatabase, card: HeldTask): HeldTaskOutcome {
        if (wasDeleted(card.host, card.conversation)) return HeldTaskOutcome.Refused
        val args = arrayOf(card.host, card.agent, card.task)
        val current = db.rawQuery("SELECT info FROM held_tasks WHERE host = ? AND agent = ? AND task = ?", args).use { c ->
            if (c.moveToFirst()) runCatching { HeldTask.from(card.host, JSONObject(c.getString(0))) }.getOrNull() else null
        }
        // The fence; a card kept before fences (none written yet) is its own.
        val fence = db.rawQuery("SELECT revision, digest FROM held_task_fences WHERE host = ? AND agent = ? AND task = ?", args).use { c ->
            if (c.moveToFirst()) HeldTaskFence(c.getLong(0), c.getString(1)) else null
        } ?: current?.takeIf { it.key == card.key }?.let(::heldTaskFence)
        val outcome = heldTaskOutcome(fence, card)
        // The card its fence holds, whose row was dropped: kept again.
        val restored = outcome == HeldTaskOutcome.Same && current != card
        if (outcome != HeldTaskOutcome.Kept && !restored) return outcome
        val values = ContentValues().apply {
            put("conversation", card.conversation)
            put("revision", card.revision)
            put("info", card.json().toString())
        }
        // insertOrThrow, not insert, which logs the row (the card's text) on a failure.
        if (db.update("held_tasks", values, "host = ? AND agent = ? AND task = ?", args) == 0) {
            db.insertOrThrow("held_tasks", null, values.apply { put("host", card.host); put("agent", card.agent); put("task", card.task) })
        }
        writeFence(db, card)
        return HeldTaskOutcome.Kept
    }

    /** [card]'s fence, in [db]'s open transaction. */
    private fun writeFence(db: SQLiteDatabase, card: HeldTask) {
        val fence = heldTaskFence(card)
        val values = ContentValues().apply {
            put("conversation", card.conversation)
            put("revision", fence.revision)
            put("digest", fence.digest)
        }
        val args = arrayOf(card.host, card.agent, card.task)
        if (db.update("held_task_fences", values, "host = ? AND agent = ? AND task = ?", args) == 0) {
            db.insertOrThrow("held_task_fences", null, values.apply { put("host", card.host); put("agent", card.agent); put("task", card.task) })
        }
    }

    /** [host]'s agents, as its bridge listed them last. */
    fun agents(host: String, agents: List<Agent>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            // A queued older list must not roll back a newer name already written.
            val names = db.rawQuery("SELECT name, display_name, name_revision FROM agents WHERE host = ?", arrayOf(host)).use { cursor ->
                generateSequence { if (cursor.moveToNext()) cursor else null }.associate {
                    val address = "$host/${it.getString(0)}"
                    address to SharedAgentName(address, it.getStringOrNull(1), it.getLong(2))
                }
            }
            db.delete("agents", "host = ?", arrayOf(host))
            agents.forEach { a ->
                val name = newestAgentName(names[a.address], SharedAgentName(a.address, a.displayName, a.nameRevision))
                // insertOrThrow: insert would log the row on a failure.
                db.insertOrThrow(
                    "agents",
                    null,
                    ContentValues().apply {
                        put("host", host)
                        put("name", a.name)
                        put("runtime", a.runtime)
                        put("capabilities", JSONArray(a.capabilities).toString())
                        put("display_name", name.displayName)
                        put("name_revision", name.revision)
                    },
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Canonical shared-name metadata; stale broadcasts and queued cache writes are ignored. */
    fun agentName(name: SharedAgentName) {
        if (name.revision < 0) return
        writableDatabase.update("agents", ContentValues().apply {
            put("display_name", name.displayName)
            put("name_revision", name.revision)
        }, "host = ? AND name = ? AND name_revision <= ?", arrayOf(name.address.substringBefore('/'), name.address.substringAfter('/'), name.revision.toString()))
    }

    /** Forgets all that every host sent: the cache was cleared; each syncs again. */
    @Synchronized
    fun clear() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf("messages", "questions", "held_tasks", "held_task_fences", "open_items", "open_item_hosts", "conversations", "agents").forEach { db.delete(it, null, null) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Forgets all that [host] sent: it was paired again as another device, or forgotten. */
    @Synchronized
    fun forget(host: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            listOf("messages", "questions", "held_tasks", "held_task_fences", "open_items", "open_item_hosts", "conversations", "agents", "conversation_deletions").forEach { db.delete(it, "host = ?", arrayOf(host)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        deletedKeys.removeAll { it.host == host }
    }

    private companion object {
        /** The table and the column of a step that adds one. */
        val ADDED = Regex("""^ALTER TABLE (\w+) ADD COLUMN (\w+)""")

        /** A message's columns, its conversation first, as [line] reads them. */
        const val LINE = "conversation, seq, sender, text, kind, time, attachments, steps, speaker, question, held_task, suggested_replies, task_event, routine, spoken, heard, voice, voice_summary"
    }

    private fun android.database.Cursor.getStringOrNull(i: Int) = if (isNull(i)) null else getString(i)

    /**
     * Every row [read] makes sense of. A row it cannot read (its files,
     * steps or capabilities no longer valid JSON) is skipped and logged
     * without its content: it would otherwise stop the app at every start.
     */
    private fun <T> android.database.Cursor.rows(read: (android.database.Cursor) -> T): List<T> {
        val all = ArrayList<T>()
        while (moveToNext()) {
            try {
                all += read(this)
            } catch (e: org.json.JSONException) {
                android.util.Log.w("enclos", "a row kept on the phone could not be read: skipped")
            }
        }
        return all
    }

    private fun strings(json: String) = JSONArray(json).let { a -> (0 until a.length()).map { a.getString(it) } }

    private fun attachments(list: List<Attachment>) = JSONArray(
        list.map { JSONObject().put("id", it.id).put("mime", it.mime).put("name", it.name).put("size", it.size) },
    ).toString()

    /** The ids of the files of every message and held task kept from [host], to delete them when it is forgotten. */
    fun attachmentIds(host: String, conversation: String? = null): List<String> {
        val ids = mutableListOf<String>()
        val (messageSql, heldSql, args) = if (conversation == null) {
            Triple(
                "SELECT attachments FROM messages WHERE host = ? AND attachments IS NOT NULL",
                "SELECT info FROM held_tasks WHERE host = ?",
                arrayOf(host),
            )
        } else {
            Triple(
                "SELECT attachments FROM messages WHERE host = ? AND conversation = ? AND attachments IS NOT NULL",
                "SELECT info FROM held_tasks WHERE host = ? AND conversation = ?",
                arrayOf(host, conversation),
            )
        }
        readableDatabase.rawQuery(messageSql, args).use { c ->
            while (c.moveToNext()) {
                try {
                    attachments(c.getString(0)).mapTo(ids) { it.id }
                } catch (e: org.json.JSONException) {
                    // A row that cannot be read names no file to delete.
                }
            }
        }
        readableDatabase.rawQuery(heldSql, args).use { c ->
            while (c.moveToNext()) {
                runCatching { HeldTask.from(host, JSONObject(c.getString(0))) }
                    .getOrNull()
                    ?.ask?.attachments
                    ?.mapTo(ids) { it.id }
            }
        }
        return ids
    }

    private fun attachments(json: String?): List<Attachment> {
        val a = JSONArray(json ?: return emptyList())
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Attachment(it.getString("id"), it.getString("mime"), it.getString("name"), it.getLong("size"))
        }
    }

    // Kept once the answer came: every step is done.
    private fun steps(list: List<Step>) = JSONArray(
        list.map { s ->
            JSONObject().put("call", s.call).put("name", s.name).put("label", s.label).put("ok", s.ok)
                .apply { s.durationMs?.let { put("duration_ms", it) } }
        },
    ).toString()

    private fun steps(json: String?): List<Step> {
        val a = JSONArray(json ?: return emptyList())
        return (0 until a.length()).map { a.getJSONObject(it) }.map {
            Step(
                call = it.getString("call"),
                name = it.getString("name"),
                label = it.optString("label").ifBlank { null },
                done = true,
                ok = it.optBoolean("ok", true),
                durationMs = if (it.has("duration_ms")) it.getLong("duration_ms") else null,
            )
        }
    }
}

/** The database's version: [upgrades] brings an older one to it. */
internal const val STORE_VERSION = 16

/** A new database, at [STORE_VERSION]. */
internal val CREATE = listOf(
    "CREATE TABLE conversations (id TEXT PRIMARY KEY, host TEXT NOT NULL, agent TEXT NOT NULL, title TEXT, titled_by TEXT, " +
        "home INTEGER NOT NULL DEFAULT 0, members TEXT, archived INTEGER NOT NULL DEFAULT 0, revision INTEGER NOT NULL DEFAULT 0)",
    // `seq` is the bridge's, increasing per host.
    "CREATE TABLE messages (host TEXT NOT NULL, seq INTEGER NOT NULL, conversation TEXT NOT NULL, sender TEXT NOT NULL, " +
        "text TEXT NOT NULL, kind TEXT NOT NULL, time INTEGER NOT NULL, attachments TEXT, steps TEXT, speaker TEXT, question TEXT, held_task TEXT, suggested_replies TEXT, task_event TEXT, routine TEXT, " +
        "spoken INTEGER NOT NULL DEFAULT 0, heard TEXT, voice TEXT, voice_summary INTEGER NOT NULL DEFAULT 0, " +
        "PRIMARY KEY (host, seq))",
    "CREATE INDEX messages_of ON messages (conversation, seq)",
    "CREATE TABLE agents (host TEXT NOT NULL, name TEXT NOT NULL, runtime TEXT NOT NULL, capabilities TEXT NOT NULL, " +
        "display_name TEXT, name_revision INTEGER NOT NULL DEFAULT 0 CHECK(name_revision>=0), PRIMARY KEY (host, name))",
    QUESTIONS,
    DELETIONS,
    HELD_TASKS,
    OPEN_ITEMS,
    OPEN_ITEM_HOSTS,
    HELD_TASK_FENCES,
)

/**
 * Each held card key's fence ([HeldTaskFence]): its highest revision kept and that card's digest,
 * with its Home, written in the transaction that writes the card. No card text.
 */
private const val HELD_TASK_FENCES =
    "CREATE TABLE held_task_fences (host TEXT NOT NULL, agent TEXT NOT NULL, task TEXT NOT NULL, conversation TEXT NOT NULL, " +
        "revision INTEGER NOT NULL CHECK(revision>=0), digest TEXT NOT NULL, PRIMARY KEY (host, agent, task))"

/** Held tasks' cards, by host, agent and task, each with its Home and the bridge's revision. */
private const val HELD_TASKS =
    "CREATE TABLE held_tasks (host TEXT NOT NULL, agent TEXT NOT NULL, task TEXT NOT NULL, conversation TEXT NOT NULL, " +
        "revision INTEGER NOT NULL CHECK(revision>=0), info TEXT NOT NULL, PRIMARY KEY (host, agent, task))"

private const val OPEN_ITEM_HOSTS = "CREATE TABLE open_item_hosts (host TEXT PRIMARY KEY, policy_coverage TEXT)"

private const val OPEN_ITEMS = "CREATE TABLE open_items (host TEXT NOT NULL, item_key TEXT NOT NULL, conversation TEXT, info TEXT NOT NULL, PRIMARY KEY(host,item_key))"

private const val DELETIONS = "CREATE TABLE conversation_deletions (host TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(host,id))"

/** The questions agents ask, each with its revision, by host. */
private const val QUESTIONS =
    "CREATE TABLE questions (host TEXT NOT NULL, id TEXT NOT NULL, revision INTEGER NOT NULL CHECK(revision>=0), info TEXT NOT NULL, PRIMARY KEY (host, id))"


/** What brings a database of version [old] to [STORE_VERSION]: step by step, never by dropping what was kept. */
internal fun upgrades(old: Int): List<String> = buildList {

    // 2: an agent's Home conversation is marked.
    if (old < 2) add("ALTER TABLE conversations ADD COLUMN home INTEGER NOT NULL DEFAULT 0")
    // 3: a group's members, and who of them said each message.
    if (old < 3) {
        add("ALTER TABLE conversations ADD COLUMN members TEXT")
        add("ALTER TABLE messages ADD COLUMN speaker TEXT")
    }
    // 4: a conversation's archived state, and the revision it came with.
    if (old < 4) {
        add("ALTER TABLE conversations ADD COLUMN archived INTEGER NOT NULL DEFAULT 0")
        add("ALTER TABLE conversations ADD COLUMN revision INTEGER NOT NULL DEFAULT 0")
    }
    // 5: an agent's display name, and the revision it came with.
    if (old < 5) {
        add("ALTER TABLE agents ADD COLUMN display_name TEXT")
        add("ALTER TABLE agents ADD COLUMN name_revision INTEGER NOT NULL DEFAULT 0 CHECK(name_revision>=0)")
    }
    // 6: an agent's questions, and the message each is linked to.
    if (old < 6) {
        add("ALTER TABLE messages ADD COLUMN question TEXT")
        add(QUESTIONS)
    }
    // 7: deletion records prevent delayed frames from restoring removed chats.
    if (old < 7) add(DELETIONS)
    // 8: held tasks' cards, and the message each introduces or closes.
    if (old < 8) {
        add("ALTER TABLE messages ADD COLUMN held_task TEXT")
        add(HELD_TASKS)
    }
    if (old < 9) { add("ALTER TABLE messages ADD COLUMN suggested_replies TEXT"); add(OPEN_ITEMS) }
    if (old < 10) { add("CREATE TABLE open_item_hosts (host TEXT PRIMARY KEY)"); add("INSERT OR IGNORE INTO open_item_hosts(host) SELECT DISTINCT host FROM open_items") }
    if (old < 11) add("ALTER TABLE open_item_hosts ADD COLUMN policy_coverage TEXT")
    // 12: a task line's task and what happened to it (enclos ADR 0071).
    if (old < 12) add("ALTER TABLE messages ADD COLUMN task_event TEXT")
    // 13: the routine a message is the result of.
    if (old < 13) add("ALTER TABLE messages ADD COLUMN routine TEXT")
    // 14: a spoken turn, and what the runtime heard in the person's voice clip (enclos ADR 0085). Test
    // builds of voice mode called these two their version 13, and have no `routine`: it is asked for
    // again here, and [Store.onUpgrade] adds only the columns a table lacks.
    if (old < 14) {
        if (old == 13) add("ALTER TABLE messages ADD COLUMN routine TEXT")
        add("ALTER TABLE messages ADD COLUMN spoken INTEGER NOT NULL DEFAULT 0")
        add("ALTER TABLE messages ADD COLUMN heard TEXT")
    }
    // 15: the voice conversation a message is part of.
    if (old < 15) {
        add("ALTER TABLE messages ADD COLUMN voice TEXT")
        add("ALTER TABLE messages ADD COLUMN voice_summary INTEGER NOT NULL DEFAULT 0")
    }
    // 16: held cards' fences; [Store.onUpgrade] writes those of the cards already kept.
    if (old < 16) add(HELD_TASK_FENCES)

}
