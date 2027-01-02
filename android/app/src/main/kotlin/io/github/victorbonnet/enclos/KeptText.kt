package io.github.victorbonnet.enclos

import android.content.SharedPreferences
import androidx.core.content.edit
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import org.json.JSONArray
import org.json.JSONObject

/** One text handed to the connection and not confirmed: whether it is [back] in the field, and whether what is there is still it, untouched. */
data class KeptSend(val text: String, val back: Boolean = false, val untouched: Boolean = false)

/** What a conversation's field keeps on the phone ([Outgoing.kept]): its [text], [why] it was not sent, and what was sent and not confirmed. */
data class KeptOutgoing(val text: String, val why: String? = null, val sends: List<KeptSend> = emptyList())

/** A conversation's [KeptOutgoing], with its owner; [draft] when the bridge does not know the conversation yet. */
data class KeptChat(
    val host: String, val conversation: String, val agent: String, val draft: Boolean, val outgoing: KeptOutgoing,
    val newChat: Boolean = false, val groupMembers: List<String> = emptyList(),
    val groupAttempted: Boolean = false,
)

/** An unsent answer to a question; [tried] once a send was tried with it. */
data class KeptAnswer(val key: QuestionKey, val conversation: String, val selection: QuestionSelection, val tried: Boolean)

/** An unsent answer to a held task, with the [card] it was typed for; [tried] once a send was tried with it. */
data class KeptHeldText(val text: String, val card: HeldTask, val tried: Boolean)

/**
 * The text the person wrote and has not seen confirmed, kept so that it survives Android closing
 * the app (docs/adr/0021): a conversation's field, an answer to a question, an answer to a held
 * task. Text only: files stay in memory (docs/adr/0014). In the app's private preferences, which
 * no backup takes (docs/adr/0003), one entry per item, under its host. Nothing here is ever sent
 * on its own, and nothing of it is logged.
 *
 * Called on the main thread; [write] does the writes, in order, off it.
 */
internal class KeptText(private val prefs: SharedPreferences, private val write: (() -> Unit) -> Unit) {
    /** By key: what was last asked to be written, so an unchanged entry writes nothing. */
    private val last = mutableMapOf<String, String>()

    /** Everything kept, for the app's start: read off the main thread, then given to [loaded] on it. */
    fun read(): Map<String, String> = prefs.all.mapNotNull { (key, value) -> (value as? String)?.let { key to it } }.toMap()

    /** What [read] found: an entry that cannot be read is dropped. */
    fun loaded(entries: Map<String, String>): Loaded {
        val chats = mutableListOf<KeptChat>()
        val answers = mutableListOf<KeptAnswer>()
        val held = mutableListOf<List<KeptHeldText>>()
        entries.forEach { (key, json) ->
            if (key in last) return@forEach
            last[key] = json
            val read = runCatching {
                val o = JSONObject(json)
                when (key.substringBefore('/')) {
                    CHAT -> chats.add(chat(o))
                    QUESTION -> answers.add(answer(o))
                    HELD -> held.add(held(o))
                    else -> error("Unknown entry")
                }
            }
            if (read.isFailure) put(key, null)
        }
        return Loaded(chats, answers, held)
    }

    class Loaded(val chats: List<KeptChat>, val answers: List<KeptAnswer>, val held: List<List<KeptHeldText>>)

    /** Keeps [chat]. */
    fun chat(chat: KeptChat) = put("$CHAT/${chat.host}/${chat.conversation}", json(chat))

    /**
     * Serialize the marker behind older draft writes. A queued write or an in-memory preference
     * update is not enough to hand the text to transport. Always commit, even on an equal retry.
     */
    fun commitSend(chat: KeptChat) = commit("$CHAT/${chat.host}/${chat.conversation}", json(chat))

    fun commitAnswer(answer: KeptAnswer) = commit(questionKey(answer.key), json(answer))

    fun commitHeld(key: HeldTaskKey, texts: List<KeptHeldText>) = commit(heldKey(key), json(key.host, texts))

    private fun commit(key: String, value: JSONObject): Boolean {
        val text = value.toString()
        val commit = FutureTask { prefs.edit().putString(key, text).commit() }
        // Even a failed commit can update the in-memory preferences. The caller reports the
        // unchanged field on failure so put() will restore it behind this attempt.
        try {
            write { commit.run() }
        } catch (_: RejectedExecutionException) {
            return false
        }
        last[key] = text
        return try {
            // Send is synchronous on the UI thread. A stalled writer must not block it indefinitely.
            commit.get(1, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            commit.cancel(false)
            false
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        } catch (_: ExecutionException) {
            false
        }
    }

    /** Drops the field's text of [conversation], whatever its host: the phone keeps one conversation per id. */
    fun dropChat(conversation: String) =
        last.keys.filter { it.startsWith("$CHAT/") && it.endsWith("/$conversation") }.forEach { put(it, null) }

    private fun questionKey(key: QuestionKey) = "$QUESTION/${key.host}/${key.id}"
    private fun heldKey(key: HeldTaskKey) = "$HELD/${key.host}/${key.agent}/${key.task}"

    /** Keeps [answer], or, null, drops that of [key]. */
    fun answer(key: QuestionKey, answer: KeptAnswer?) = put(questionKey(key), answer?.let { json(it) })

    /** Keeps the texts typed for the held task [key]; none drops it. */
    fun held(key: HeldTaskKey, texts: List<KeptHeldText>) =
        put(heldKey(key), texts.takeIf { it.isNotEmpty() }?.let { json(key.host, it) })

    /** Drops all of [host]. */
    fun forgetHost(host: String) =
        last.keys.filter { key -> KINDS.any { key.startsWith("$it/$host/") } }.forEach { put(it, null) }

    /** Drops everything. */
    fun clear() {
        last.clear()
        write { prefs.edit { clear() } }
    }

    private fun put(key: String, value: JSONObject?) {
        val text = value?.toString()
        if (last[key] == text) return
        if (text == null) last.remove(key) else last[key] = text
        write { prefs.edit { if (text == null) remove(key) else putString(key, text) } }
    }

    private fun json(chat: KeptChat) = JSONObject()
        .put("host", chat.host).put("conversation", chat.conversation).put("agent", chat.agent).put("draft", chat.draft)
        .put("newChat", chat.newChat)
        .put("groupMembers", JSONArray(chat.groupMembers))
        .put("groupAttempted", chat.groupAttempted)
        .put("text", chat.outgoing.text).put("why", chat.outgoing.why)
        .put("sends", JSONArray(chat.outgoing.sends.map { JSONObject().put("text", it.text).put("back", it.back).put("untouched", it.untouched) }))

    private fun chat(o: JSONObject) = KeptChat(
        o.getString("host"), o.getString("conversation"), o.getString("agent"), o.getBoolean("draft"),
        KeptOutgoing(
            o.getString("text"),
            if (o.has("why")) o.getString("why") else null,
            o.getJSONArray("sends").objects().map { KeptSend(it.getString("text"), it.getBoolean("back"), it.getBoolean("untouched")) },
        ),
        newChat = o.optBoolean("newChat"),
        groupAttempted = o.optBoolean("groupAttempted"),
        groupMembers = o.optJSONArray("groupMembers")?.let { names -> List(names.length()) { names.getString(it) } }.orEmpty(),
    )

    private fun json(answer: KeptAnswer) = JSONObject()
        .put("host", answer.key.host).put("question", answer.key.id).put("conversation", answer.conversation)
        .put("indices", JSONArray(answer.selection.indices.sorted())).put("other", answer.selection.other)
        .put("text", answer.selection.text).put("tried", answer.tried)

    private fun answer(o: JSONObject): KeptAnswer {
        val indices = o.getJSONArray("indices")
        return KeptAnswer(
            QuestionKey(o.getString("host"), o.getString("question")), o.getString("conversation"),
            QuestionSelection((0 until indices.length()).map { indices.getInt(it) }.toSet(), o.getBoolean("other"), o.getString("text")),
            o.getBoolean("tried"),
        )
    }

    private fun json(host: String, texts: List<KeptHeldText>) = JSONObject().put("host", host)
        .put("texts", JSONArray(texts.map { JSONObject().put("text", it.text).put("tried", it.tried).put("card", it.card.json()) }))

    private fun held(o: JSONObject): List<KeptHeldText> {
        val host = o.getString("host")
        return o.getJSONArray("texts").objects()
            .map { KeptHeldText(it.getString("text"), HeldTask.from(host, it.getJSONObject("card")), it.getBoolean("tried")) }
            .also { require(it.isNotEmpty()) }
    }

    private fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }

    private companion object {
        const val CHAT = "chat"
        const val QUESTION = "question"
        const val HELD = "held"
        val KINDS = listOf(CHAT, QUESTION, HELD)
    }
}
