package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import java.util.UUID

/**
 * What the person writes and sends, by conversation, while the app runs.
 *
 * A message leaves the field when its frame is handed to the connection,
 * but that only means it is queued on the phone: it is sent once the
 * bridge shows it back as stored (its `message`, from the person). Until
 * then it is kept here; should the connection end, or the bridge refuse
 * it, first, the text goes back into the field with a warning or refusal.
 * Nothing is queued to go later: the person sends it again.
 *
 * [changed] is told of each conversation whose text may have changed: the app keeps it on the
 * phone ([kept]), and gives it back at its next start ([bringBack]).
 */
class Outgoing(
    private val beforeSend: (String, String, KeptOutgoing) -> Boolean = { _, _, _ -> true },
    private val changed: (String) -> Unit = {},
) {
    /** Files settle by the original operation id, independently of text history. */
    internal val files = SendingFiles()

    /** By conversation: what the person wrote and has not sent yet. */
    val unsent: SnapshotStateMap<String, String> = mutableStateMapOf()

    /** By conversation: why delivery is uncertain or the message was refused. */
    val notSent: SnapshotStateMap<String, String> = mutableStateMapOf()

    /** By conversation: a note on the field, such as a draft kept in place of a question. It goes once the person writes. */
    val notes: SnapshotStateMap<String, String> = mutableStateMapOf()

    /** By conversation: the question the app last put in the field ([prefill]), to tell it from what the person wrote. */
    private val prefilled = mutableMapOf<String, String>()

    /**
     * Puts [text] in [conversation]'s field for the person to read, change
     * and send, when the field is empty or still holds, untouched, what was
     * put there before. Text the person wrote is kept, with a note saying
     * [text] was not added. Returns whether [text] is in the field.
     */
    fun prefill(conversation: String, text: String): Boolean {
        val current = unsent[conversation]
        if (!current.isNullOrEmpty() && current != prefilled[conversation]) {
            notes[conversation] = QUESTION_NOT_ADDED
            return false
        }
        unsent[conversation] = text
        prefilled[conversation] = text
        notSent.remove(conversation)
        notes.remove(conversation)
        changed(conversation)
        return true
    }

    /** [conversation]'s screen was left: a question put in its field and left untouched goes, with any note. */
    fun leave(conversation: String) {
        notes.remove(conversation)
        val put = prefilled.remove(conversation) ?: return
        if (unsent[conversation] == put) unsent.remove(conversation)
        changed(conversation)
    }

    /** A message handed to the connection: [id] is its frame's, [back] whether its text was put back in the field since. */
    private data class Sent(val host: String, val id: String, val text: String, val back: Boolean = false, val ownsRestored: Boolean = false)

    /** By conversation: what was sent and the bridge has not shown back yet, oldest first. */
    private val sent = mutableStateMapOf<String, List<Sent>>()

    fun waiting(conversation: String): Boolean = sent[conversation].orEmpty().any { !it.back }

    /** Literal reply path, rechecked at tap time; preserve drafts on both success and failure. */
    fun sendSuggested(conversation: String, line: Line, reply: String, history: List<Line>, send: (String) -> String?): String? {
        if (waiting(conversation) || reply !in offeredReplies(line, history)) return "This reply is no longer available."
        val draft = unsent[conversation]
        val restored = sent[conversation].orEmpty().filter { it.ownsRestored }.map { it.id }.toSet()
        val error = send(reply)
        if (error == null) {
            if (draft != null) unsent[conversation] = draft
            // Sending the literal temporarily removes the field. Putting that same
            // draft back is not a user edit of an older restored ordinary send.
            put(conversation, sent[conversation].orEmpty().map {
                if (it.id in restored) it.copy(ownsRestored = true) else it
            })
        } else if (unsent[conversation] != reply) {
            restore(conversation, listOf(reply), error)
        } else notSent[conversation] = error
        changed(conversation)
        return error
    }

    /** The person wrote [text] in [conversation]'s field. */
    fun write(conversation: String, text: String) {
        notes.remove(conversation)
        relinquish(conversation)
        if (text.isEmpty()) unsent.remove(conversation) else unsent[conversation] = text
        changed(conversation)
    }

    /**
     * Sends [text] in [conversation], on [host], with [transmit], which
     * returns the id of the frame it handed to the connection, or none when
     * it could not (not connected, the frame refused). The text leaves the
     * field only once handed over; returns whether it was.
     */
    fun send(conversation: String, host: String, text: String, keepDraft: Boolean = false, transmit: () -> String?): Boolean {
        // A suggested reply leaves the person's separate draft and its restoration ownership intact.
        val draft = if (keepDraft) kept(conversation)?.text.orEmpty() else ""
        val earlier = sent[conversation].orEmpty().map { KeptSend(it.text, it.back, keepDraft && it.ownsRestored) }
        val pending = KeptOutgoing(draft, sends = earlier + KeptSend(text))
        val id = if (beforeSend(conversation, host, pending)) transmit() else null
        if (id == null) {
            changed(conversation) // undo the speculative marker, keeping the original field
            return false
        }
        notSent.remove(conversation)
        if (!keepDraft) {
            // A deliberate send owns the question even if it comes back word for word.
            prefilled.remove(conversation)
            unsent.remove(conversation)
            relinquish(conversation)
        }
        sent[conversation] = sent[conversation].orEmpty() + Sent(host, id, text)
        changed(conversation)
        return true
    }

    /**
     * The bridge shows a message of the person's in [conversation] (as it
     * stores it, or at a sync): the one sent with that [text] is sent. If
     * its text had been put back in the field and is still there as it was,
     * it leaves the field again, so it is not sent twice.
     */
    fun shown(conversation: String, text: String, host: String? = null, hasAttachments: Boolean = false) {
        if (hasAttachments) return
        val now = sent[conversation] ?: return
        // One still waited for first: one put back may have been sent again since.
        val at = now.indexOfFirst { it.text == text && (host == null || it.host == host) && !it.back }.takeIf { it >= 0 } ?: now.indexOfFirst { it.text == text && (host == null || it.host == host) }
        if (at < 0) return
        if (now[at].ownsRestored && unsent[conversation] == text) {
            unsent.remove(conversation)
            notSent.remove(conversation)
        }
        put(conversation, now.filterIndexed { i, _ -> i != at })
        changed(conversation)
    }

    /** The connection ended before confirmation. Its reason does not tell us whether the message arrived. */
    fun ended(host: String, why: String) {
        files.ended(host)
        for ((conversation, now) in sent.toList()) {
            val lost = now.filter { it.host == host && !it.back }
            if (lost.isEmpty()) continue
            restore(conversation, lost.map { it.text }, MAY_NOT_HAVE_ARRIVED)
            put(conversation, sent[conversation].orEmpty().map {
                if (it in lost) it.copy(back = true, ownsRestored = unsent[conversation] == it.text) else it
            })
            changed(conversation)
        }
    }

    /** The group never started. Its queued messages are drafts again, even without individual errors. */
    internal fun groupRefused(conversation: String, why: String) {
        val pending = sent.remove(conversation).orEmpty().filterNot { it.back }
        if (pending.isNotEmpty()) restore(conversation, pending.map { it.text }, why)
        notSent[conversation] = why
        changed(conversation)
    }

    /** The bridge refused the frame [of], saying [why]: its text goes back in its field. Returns its conversation, if it was a message. */
    fun refused(of: String, why: String): String? {
        for ((conversation, now) in sent.toList()) {
            val one = now.firstOrNull { it.id == of } ?: continue
            if (!one.back) restore(conversation, listOf(one.text), why)
            else if (conversation !in notSent) notSent[conversation] = why
            // Refused, it will not be shown back.
            put(conversation, sent[conversation].orEmpty().filter { it.id != one.id })
            changed(conversation)
            return conversation
        }
        return null
    }

    /** Forgets everything of [conversations] (a host forgotten, the cache cleared). */
    fun forget(conversations: Collection<String>) {
        conversations.forEach {
            files.forget(it)
            unsent.remove(it)
            notSent.remove(it)
            sent.remove(it)
            notes.remove(it)
            prefilled.remove(it)
            changed(it)
        }
    }

    /**
     * What of [conversation] outlives the app: the text in its field, unless it is a question the
     * app put there and the person left as it was, and what was sent with no confirmation yet.
     * None when there is neither. Files are not part of it (docs/adr/0014).
     */
    fun kept(conversation: String): KeptOutgoing? {
        val text = unsent[conversation]?.takeIf { it != prefilled[conversation] }.orEmpty()
        val sends = sent[conversation].orEmpty().map { KeptSend(it.text, it.back, it.ownsRestored) }
        if (text.isEmpty() && sends.none { !it.back }) return null
        return KeptOutgoing(text, notSent[conversation]?.takeIf { text.isNotEmpty() }, sends)
    }

    /**
     * Gives [conversation] back what it [kept] when the app was closed. What was sent and not
     * confirmed goes back in the field marked [APP_CLOSED_BEFORE_CONFIRMATION]:
     * never sent again from here, and taken out again if the next sync shows it untouched.
     */
    fun bringBack(conversation: String, host: String, kept: KeptOutgoing) {
        if (!unsent[conversation].isNullOrEmpty() || conversation in sent) return
        if (kept.text.isNotEmpty()) unsent[conversation] = kept.text
        kept.why?.let { notSent[conversation] = it }
        val lost = kept.sends.filter { !it.back }
        if (lost.isNotEmpty()) restore(conversation, lost.map { it.text }, APP_CLOSED_BEFORE_CONFIRMATION)
        put(conversation, kept.sends.map {
            // Its frame's id went with the connection: a new one, which no error names.
            Sent(host, UUID.randomUUID().toString(), it.text, back = true,
                ownsRestored = (!it.back || it.untouched) && unsent[conversation] == it.text)
        })
        changed(conversation)
    }

    /** Forgets everything in memory (the cache cleared, or the app's model ending): [changed] is not told. */
    fun clear(closing: Boolean = false) {
        if (closing) files.close() else files.clear()
        notes.clear()
        prefilled.clear()
        unsent.clear()
        notSent.clear()
        sent.clear()
    }

    /** What was sent goes before what the person wrote since, a blank line between. */
    private fun restore(conversation: String, texts: List<String>, why: String) {
        relinquish(conversation)
        unsent[conversation] = (texts + unsent[conversation].orEmpty()).filter { it.isNotBlank() }.joinToString("\n\n")
        notSent[conversation] = why
    }

    // Ownership belongs to a restoration, not a text value. Even an equal user
    // write replaces it. Keep this bit on the pending send rather than a second map.
    private fun relinquish(conversation: String) {
        val now = sent[conversation] ?: return
        put(conversation, now.map { if (it.ownsRestored) it.copy(ownsRestored = false) else it })
    }

    private fun put(conversation: String, now: List<Sent>) {
        if (now.isEmpty()) sent.remove(conversation) else sent[conversation] = now
    }
}

internal const val QUESTION_NOT_ADDED = "Your draft is kept: the question was not added."

/** A missing confirmation can follow a disconnect while the app is still open. */
internal const val MAY_NOT_HAVE_ARRIVED =
    "This may not have arrived. Check the conversation before sending it again."

private const val APP_CLOSED_BEFORE_CONFIRMATION =
    "This may not have arrived: the app closed before the host confirmed it. Check the conversation before sending it again."

/**
 * The line above the field for [why] its text is back there: an uncertain delivery in its own
 * words, a refusal with exactly one `Not sent:` prefix and its own closing mark or one period.
 */
internal fun notSentNotice(why: String): String = when (why) {
    MAY_NOT_HAVE_ARRIVED, APP_CLOSED_BEFORE_CONFIRMATION -> why
    else -> "Not sent: ${refusalSentence(why.removePrefix("Not sent: "))}"
}
