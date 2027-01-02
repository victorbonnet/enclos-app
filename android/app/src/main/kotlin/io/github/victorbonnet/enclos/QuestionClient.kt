package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject
import java.util.UUID

/** Captures the canonical revision and answer so only its exact receipt finishes a submission. */
data class QuestionRequest(val id: String, val question: QuestionInfo, val answer: QuestionAnswer) {
    fun matches(host: String, of: String, incoming: QuestionInfo): Boolean = host == question.host && id == of &&
        incoming.key == question.key && incoming.conversation == question.conversation && incoming.agent == question.agent

    fun confirms(incoming: QuestionInfo): Boolean = incoming.revision > question.revision &&
        question.copy(state = incoming.state, revision = incoming.revision, answer = incoming.answer, confirmed = incoming.confirmed) == incoming &&
        if (answer == QuestionAnswer.Skip) incoming.state == QuestionState.Skipped && incoming.answer == null
        else incoming.state == QuestionState.Answered && incoming.answer?.normalized() == answer.normalized()

    fun command(): JSONObject = message("question.answer", "question" to question.id, "revision" to question.revision, "answer" to answer.json()).put("id", id)
}

/** Canonical metadata, independent drafts and exact receipts; nothing queues or resends offline. */
class QuestionClient(
    private val send: (QuestionRequest) -> Boolean,
    private val connected: (String) -> Boolean,
    private val accepts: (QuestionInfo) -> Boolean,
    private val changed: (QuestionInfo) -> Unit,
    private val later: (Long, () -> Unit) -> Unit,
    /** Asks the host for a fresh `sync` over its open connection; false when it could not be sent. */
    private val resync: (String) -> Boolean = { false },
    /** Why a question was not shown (never its text), for the log. */
    private val dropped: (String) -> Unit = {},
    private val closeSupported: (String) -> Boolean = { false },
    private val sendClose: (QuestionInfo, String) -> Boolean = { _, _ -> false },
    /** The unsent answer of a question changed, or, null, is gone: kept on the phone. */
    private val keep: (QuestionKey, KeptAnswer?) -> Unit = { _, _ -> },
    private val commitAnswer: (KeptAnswer) -> Boolean = { true },
) {
    val closed = mutableStateMapOf<QuestionKey, Boolean>()
    val closing = mutableStateMapOf<QuestionKey, String>()
    private val closeRequests = mutableMapOf<String, QuestionInfo>()

    fun offersClose(question: QuestionInfo): Boolean = question.state == QuestionState.Expired && question.approval == null && closeSupported(question.host)

    fun closeUnavailable(question: QuestionInfo): String? = when {
        !offersClose(question) -> "This host cannot close this request."
        questions[question.key] != question -> "This request changed. Open its latest version."
        !connected(question.host) -> "Connect to ${question.host} to close this request."
        fresh[question.host] != true -> "Waiting for the host to sync…"
        question.key in closing -> "Closing…"
        else -> null
    }

    fun close(question: QuestionInfo): Boolean {
        if (questions[question.key] != question || !offersClose(question) || !connected(question.host) || fresh[question.host] != true || question.key in closing || closed[question.key] == true) return false
        val id = UUID.randomUUID().toString()
        closeRequests[id] = question; closing[question.key] = id
        if (!sendClose(question, id)) {
            closeRequests.remove(id); closing.remove(question.key)
            errors[question.key] = "The request was not closed. Reconnect and try again."
            return false
        }
        later(30_000) {
            if (closeRequests.remove(id) != null) {
                closing.remove(question.key)
                errors[question.key] = "Closing was not confirmed. The request may still appear until the next sync."
            }
        }
        return true
    }
    val questions = mutableStateMapOf<QuestionKey, QuestionInfo>()
    val pending = mutableStateMapOf<QuestionKey, QuestionRequest>()
    val errors = mutableStateMapOf<QuestionKey, String>()
    val uncertain = mutableStateMapOf<QuestionKey, Boolean>()
    val receipts = mutableStateMapOf<QuestionKey, String>()
    private val requests = mutableMapOf<String, QuestionRequest>()
    private val fresh = mutableStateMapOf<String, Boolean>()
    private val syncing = mutableMapOf<String, MutableSet<QuestionKey>>()

    /**
     * By question: what the person picked or typed and has not sent, or whose outcome is not
     * known. It outlives the card that shows it: closing the Needs you sheet or leaving the
     * conversation keeps it. Gone once the question is settled, or its conversation or host is
     * forgotten.
     */
    private val drafts = mutableStateMapOf<QuestionKey, Draft>()

    /** [tried] once a send was tried with this very answer; [restored] when that was before the app was closed. */
    private data class Draft(val conversation: String, val selection: QuestionSelection, val tried: Boolean = false, val restored: Boolean = false)

    private fun setDraft(key: QuestionKey, draft: Draft?) {
        if (draft == null) drafts.remove(key) else drafts[key] = draft
        keep(key, draft?.let { KeptAnswer(key, it.conversation, it.selection, it.tried) })
    }

    /** Gives back what was typed or picked before the app was closed, for a question still pending. Sends nothing. */
    fun bringBack(kept: KeptAnswer) {
        val question = questions[kept.key]
        if (question == null || !offersAnswer(question) || kept.selection.indices.any { it !in question.choices.indices }) return keep(kept.key, null)
        if (kept.key !in drafts) setDraft(kept.key, Draft(kept.conversation, kept.selection, kept.tried, restored = kept.tried))
    }

    /** Whether [question]'s answer was sent before the app was closed, and never confirmed. */
    fun mayNotHaveArrived(question: QuestionInfo): Boolean = drafts[question.key]?.restored == true

    /** What [question]'s card shows picked and typed; nothing at first. */
    fun draftFor(question: QuestionInfo): QuestionSelection = drafts[question.key]?.selection ?: QuestionSelection()

    /** The person changed [question]'s answer to [selection]; kept only while it can still be answered. Sends nothing. */
    fun edit(question: QuestionInfo, selection: QuestionSelection) {
        if (questions[question.key]?.let(::offersAnswer) != true) return
        setDraft(question.key, if (selection == QuestionSelection()) null else Draft(question.conversation, selection))
    }

    fun current(conversation: Conversation, id: String?): QuestionInfo? = id?.let { questions[QuestionKey(conversation.host, it)] }?.takeIf { it.belongsTo(conversation) }

    fun offersAnswer(question: QuestionInfo): Boolean = question.state == QuestionState.Pending

    fun unavailable(question: QuestionInfo): String? = when {
        !offersAnswer(question) -> "This question is ${question.state.wire}."
        uncertain[question.key] == true && checking(question.host) -> "Checking the outcome with ${question.host}…"
        uncertain[question.key] == true -> "The outcome is unconfirmed. Check again before answering again."
        question.key in pending -> "Waiting for the agent to confirm…"
        !connected(question.host) -> "Connect to ${question.host} to answer."
        fresh[question.host] != true -> "Waiting for the host to sync…"
        else -> null
    }

    fun merge(incoming: QuestionInfo, cached: Boolean = false): Boolean {
        if (!accepts(incoming)) {
            dropped("question ${incoming.id} from ${incoming.host}: no kept conversation of a paired host")
            return false
        }
        runCatching { incoming.validate() }.exceptionOrNull()?.let {
            dropped("question ${incoming.id} from ${incoming.host}: ${it.message}")
            return false
        }
        if (!cached) syncing[incoming.host]?.add(incoming.key)
        val current = questions[incoming.key]
        val selected = newestQuestion(current, incoming.normalized())
        if (selected != current) {
            questions[incoming.key] = selected
            if (!offersAnswer(selected)) setDraft(selected.key, null)
            if (!cached) changed(selected)
        }
        return true
    }

    fun submit(opening: QuestionInfo, answer: QuestionAnswer): String? {
        val current = questions[opening.key] ?: return null
        if (current != opening || unavailable(current) != null || runCatching { current.validateAnswer(answer) }.isFailure) return null
        val request = QuestionRequest(UUID.randomUUID().toString(), current, answer.normalized())
        if (answer is QuestionAnswer.Text && current.key !in drafts) {
            edit(current, QuestionSelection(other = current.choices.isNotEmpty(), text = answer.text))
        }
        val sending = drafts[current.key]?.takeIf { it.selection.answer(current)?.normalized() == request.answer }
        if (answer is QuestionAnswer.Text && sending == null) return null
        requests[request.id] = request
        pending[current.key] = request
        errors.remove(current.key)
        if ((sending != null && !commitAnswer(KeptAnswer(current.key, sending.conversation, sending.selection, tried = true))) ||
            !send(request)) {
            finish(request)
            if (sending != null) setDraft(current.key, sending)
            errors[current.key] = "The answer was not sent. Reconnect and check the question."
            return null
        }
        if (sending != null) setDraft(current.key, sending.copy(tried = true, restored = false))
        later(30_000) {
            if (requests[request.id] == request) {
                uncertain[current.key] = true
                errors[current.key] = "The agent has not confirmed the outcome. The answer was not resent. Check again to see it."
            }
        }
        return request.id
    }

    fun result(host: String, of: String, incoming: QuestionInfo): Boolean {
        val request = requests[of] ?: return false
        if (!request.matches(host, of, incoming) || !merge(incoming)) return false
        if (questions[incoming.key] != incoming.normalized()) return false
        if (!request.confirms(incoming)) return false
        finish(request)
        uncertain.remove(incoming.key)
        errors.remove(incoming.key)
        receipts[incoming.key] = request.id
        return true
    }

    fun failure(host: String, of: String, reason: String, code: String = ""): Boolean {
        closeRequests[of]?.takeIf { it.host == host }?.let {
            closeRequests.remove(of); closing.remove(it.key); errors[it.key] = oneLine(reason, 300).ifBlank { "Could not dismiss this reminder. Try again." }
            return true
        }
        val request = requests[of]?.takeIf { it.question.host == host } ?: return false
        finish(request)
        if (code !in REFUSED_BEFORE_SENDING) {
            // `unconfirmed`: the bridge can time out before our timer, after native
            // resolution has already happened. Its error is not proof that retrying is
            // safe; nor is a code this app does not know.
            uncertain[request.question.key] = true
            errors[request.question.key] = reason.ifBlank { "The agent has not confirmed the outcome." } +
                " The answer was not resent. Check again to see the outcome."
        } else {
            uncertain.remove(request.question.key)
            // Certain: nothing was taken, so it is only unsent.
            drafts[request.question.key]?.let { setDraft(request.question.key, it.copy(tried = false)) }
            errors[request.question.key] = reason.ifBlank { "The agent could not accept this answer. Check the current question." }
        }
        return true
    }

    fun received(host: String, message: JSONObject): Boolean = when (message.optString("type")) {
        "question.closed" -> {
            val id = message.optString("of")
            closeRequests[id]?.takeIf { it.host == host && it.id == message.optString("question") }?.let {
                closeRequests.remove(id); closing.remove(it.key); closed[it.key] = true; errors.remove(it.key)
            }
            true
        }
        "question" -> { parsed(host, message)?.let { merge(it) }; true }
        "question.result" -> { parsed(host, message)?.let { result(host, message.optString("of"), it) }; true }
        "error" -> failure(host, message.optString("of"), message.optString("message"), message.optString("code"))
        else -> false
    }

    private fun parsed(host: String, message: JSONObject): QuestionInfo? =
        runCatching { QuestionInfo.from(host, message.getJSONObject("question")) }
            .onFailure { dropped("${message.optString("type")} from $host could not be read: ${it.javaClass.simpleName}") }
            .getOrNull()

    fun authenticated(host: String) { fresh[host] = false; syncing[host] = mutableSetOf() }

    /** Whether a sync of [host]'s is still running over a live connection. */
    private fun checking(host: String): Boolean = connected(host) && fresh[host] != true && host in syncing

    /** Whether [question]'s unconfirmed outcome can be checked now, with [checkAgain]. */
    fun canCheckAgain(question: QuestionInfo): Boolean = offersAnswer(question) &&
        uncertain[question.key] == true && connected(question.host) && fresh[question.host] == true

    /**
     * Asks the host for a fresh `sync` over the open connection, so an unconfirmed outcome is
     * settled without reconnecting: a sync sends every pending question again, and [synced]
     * then clears the doubt of each one it sent. As at a reconnect, the sync now judges the
     * outcome, not a late receipt. Nothing is resent to the agent.
     */
    fun checkAgain(question: QuestionInfo): Boolean {
        if (!canCheckAgain(question)) return false
        fresh[question.host] = false
        syncing[question.host] = mutableSetOf()
        if (resync(question.host)) {
            pending[question.key]?.let(::finish)
            return true
        }
        fresh[question.host] = true
        syncing.remove(question.host)
        return false
    }

    fun synced(host: String) {
        fresh[host] = true
        syncing.remove(host)?.forEach { key -> uncertain.remove(key); if (key !in pending) errors.remove(key) }
    }

    fun ended(host: String) {
        closeRequests.entries.filter { it.value.host == host }.toList().forEach { (id, q) ->
            closeRequests.remove(id); closing.remove(q.key)
            errors[q.key] = "The connection ended before closing was confirmed. Check after reconnecting."
        }
        fresh[host] = false
        syncing.remove(host)
        pending.values.filter { it.question.host == host }.toList().forEach {
            finish(it)
            uncertain[it.question.key] = true
            errors[it.question.key] = "The connection ended before confirmation. Reconnect to check the outcome."
        }
    }

    fun forgetConversation(host: String, conversation: String) {
        val keys = questions.values.filter { it.host == host && it.conversation == conversation }.map { it.key }
        keys.forEach { key ->
            closed.remove(key); closing.remove(key)
            closeRequests.entries.removeAll { it.value.key == key }
            pending[key]?.let(::finish)
            questions.remove(key); errors.remove(key); uncertain.remove(key); receipts.remove(key); setDraft(key, null)
            syncing[host]?.remove(key)
        }
    }

    fun forget(host: String) {
        ended(host)
        questions.keys.filter { it.host == host }.forEach { key -> questions.remove(key); errors.remove(key); uncertain.remove(key); receipts.remove(key) }
        fresh.remove(host)
        closed.keys.filter { it.host == host }.forEach { closed.remove(it) }
        drafts.keys.filter { it.host == host }.forEach { setDraft(it, null) }
    }

    private companion object {
        /**
         * Codes with which the bridge refuses an answer before writing it to the agent
         * (enclos `docs/protocol.md`, Errors): nothing was sent, and answering again is safe.
         */
        val REFUSED_BEFORE_SENDING = setOf("agent_unavailable", "bad_message", "conflict", "not_found", "unsupported", "not_allowed")
    }

    private fun finish(request: QuestionRequest) {
        requests.remove(request.id)
        if (pending[request.question.key] == request) pending.remove(request.question.key)
    }
}
