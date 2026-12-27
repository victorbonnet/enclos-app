package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * One request about a held card: `held_task.resume`, or `held_task.answer` when [answer] is set.
 * The card as it was when the person tapped, and the request's id.
 */
data class HeldTaskRequest(val id: String, val card: HeldTask, val answer: HeldTaskAnswer? = null) {
    /** Whether [incoming], from [host], is the card this request named. */
    fun matches(host: String, incoming: HeldTask): Boolean =
        host == card.host && incoming.key == card.key && incoming.conversation == card.conversation

    /** The request with the card's agent, task and bridge revision, under this request's id. */
    fun command(): JSONObject = when (answer) {
        null -> message("held_task.resume", "agent" to card.agent, "task" to card.task, "revision" to card.revision)
        else -> message("held_task.answer", "agent" to card.agent, "task" to card.task, "revision" to card.revision, "answer" to answer.json())
    }.put("id", id)
}

/**
 * A typed answer this app keeps for the Needs you sheet (docs/spec.md, Held
 * tasks): its [text], the [card] it was typed for, the host's connection [generation] then, its
 * [version], and the version a send was tried with ([attempted]), if any. [tried] when a send
 * was tried with this very text: set by the send, kept when the text moves apart as earlier text
 * and is used again, and gone with the person's next edit, a new version. [restored] when it was
 * kept from before the app was closed.
 */
data class HeldTaskDraft(val text: String, val card: HeldTask, val generation: Long, val version: Long, val attempted: Long? = null, val restored: Boolean = false) {
    val tried: Boolean get() = attempted == version
}

/** Why kept text no longer belongs to the current request. */
enum class HeldTaskEarlierReason { RequestChanged, ConnectionChanged }

/**
 * Kept text that is not in **Your answer**, and why: the person reviews it before reusing it.
 * [mayNotHaveArrived] when it was sent before the app was closed, and never confirmed.
 */
data class HeldTaskEarlier(val text: String, val why: HeldTaskEarlierReason, val mayNotHaveArrived: Boolean = false)

/**
 * Held tasks' cards and their actions: Resume and, where the bridge takes it, the person's answer
 * (docs/spec.md, Held tasks). Keeps the newest revision of each card, sends a request only on the
 * person's tap, tracks it by its id, and never queues or sends one again on its own. An outcome
 * it cannot be sure of asks the host for a sync, and the card's actions wait for it:
 * `unconfirmed`, `conflict`, `internal`, an error code this app does not know, a
 * `held_task.result` it cannot read, no answer in [ANSWER_WAIT_MS], or a connection that ended
 * before the answer.
 */
class HeldTaskClient(
    private val send: (HeldTaskRequest) -> Boolean,
    private val connected: (String) -> Boolean,
    /**
     * Whether a card may be kept: of a paired host, and not of a deleted conversation. Its Home
     * need not be known yet: [current] and [unlinked] show it once the Home is.
     */
    private val accepts: (HeldTask) -> Boolean,
    /** A card changed (not from the cache): saved. Only without [persist], which saves it first. */
    private val changed: (HeldTask) -> Unit,
    private val later: (Long, () -> Unit) -> Unit,
    /** Asks the host for a fresh `sync` over its open connection; false when it could not be sent. */
    private val resync: (String) -> Boolean = { false },
    /** Why a card was not shown (never its text), for the log. */
    private val dropped: (String) -> Unit = {},
    /**
     * The quiet-decision gate of a card ([QuietDecisions.gate]): null for a legacy card, which
     * keeps its answer and Resume paths; otherwise only what the snapshot source allows now.
     */
    private val quiet: (HeldTask) -> QuietGate? = { null },
    /** The cards a complete snapshot changed, saved together: one write, never part of them. Only without [persist]. */
    private val committed: (List<HeldTask>) -> Unit = { it.forEach(changed) },
    /**
     * Keeps cards on the phone, each with its fence, in one transaction ([Store.heldTasks]), then
     * calls back once, on this client's thread, in the order the writes were asked for: what was
     * made of each card, or null when nothing was written. An empty list writes nothing and only
     * keeps that order. Without it (tests), cards are judged against [cards] at once and saved
     * through [changed] and [committed], as before.
     */
    private val persist: ((List<HeldTask>, (List<HeldTaskOutcome>?) -> Unit) -> Unit)? = null,
    /** The texts typed for a card changed, oldest first, none when they are gone: kept on the phone. */
    private val keepText: (HeldTaskKey, List<KeptHeldText>) -> Unit = { _, _ -> },
    private val commitText: (HeldTaskKey, List<KeptHeldText>) -> Boolean = { _, _ -> true },
) {
    /** A write asked of [persist], not called back yet: the keys forgotten since are not applied. */
    private class Write(val cards: List<HeldTask>) {
        val dropped = mutableSetOf<HeldTaskKey>()
    }

    /**
     * The writes not called back yet, oldest first. State, so a card one of them would replace
     * or contradict shows its actions off at once ([awaited]).
     */
    private val writes = mutableStateListOf<Write>()

    /**
     * The cards of [key] received and still being written, not forgotten since: newest last.
     * Each is newer than what is shown, or the same, or contradicts it, until its write ends.
     */
    private fun inFlight(key: HeldTaskKey): List<HeldTask> =
        writes.flatMap { w -> w.cards.filter { it.key == key && key !in w.dropped } }

    /**
     * Whether a card received for [card]'s key, newer or with other content at its revision, is
     * still being written: what is shown may no longer be the task's state, so no action until
     * that write ends and says what it made of it.
     */
    private fun awaited(card: HeldTask): Boolean =
        inFlight(card.key).any { it.revision > card.revision || (it.revision == card.revision && it != card) }

    /**
     * By card: the revision a card came at with content other than the kept card's (the same
     * revision): an explicit conflict. The kept card stays, nothing is written, retired or sent,
     * and it is not current; the kept card received again, or a newer one, ends it.
     */
    val conflicts = mutableStateMapOf<HeldTaskKey, Long>()
    /** A validated card received on connection [generation] at [revision], as the [tick]th receipt. */
    private data class Receipt(val generation: Long, val revision: Long, val tick: Long)

    /**
     * By card: the last validated card received for it on a connection, live (`held_task`,
     * `held_task.result`) or in a committed snapshot. Only this makes a card current enough to
     * act on: a sync's end (`synced`) is history's, and says nothing of a card it did not send.
     */
    private val seen = mutableStateMapOf<HeldTaskKey, Receipt>()
    private var lastTick = 0L
    /** By doubted card: the last receipt's tick when the doubt began; only a later receipt settles it. */
    private val doubtedAt = mutableMapOf<HeldTaskKey, Long>()
    /** Doubted cards a sync ended without sending again: their outcome is still unknown. */
    private val unlisted = mutableStateMapOf<HeldTaskKey, Boolean>()

    /**
     * A `held_tasks.sync.v1` transaction being received: its cards, applied only at a valid end,
     * all received at [tick], its `begin`: a doubt that began while it was sent is not settled by it.
     */
    private class Staged(val generation: Long, val id: String, val tick: Long) {
        val cards = LinkedHashMap<HeldTaskKey, HeldTask>()
        var bytes = 0L
    }

    /** By host: whether its current connection's `authenticated` listed [HELD_TASKS_SYNC_V1]. */
    private val snapshotHosts = mutableMapOf<String, Boolean>()
    /** By host: the transaction its current connection is sending, if any. */
    private val staged = mutableMapOf<String, Staged>()
    /** By host: the sync ids its current connection began, so a replayed one is refused. */
    private val syncIds = mutableMapOf<String, MutableSet<String>>()

    /**
     * By host: whether its last `authenticated` listed `held_task.answer`. Kept when the
     * connection ends, so the answer layout stays (its controls disabled, saying why) until the
     * next connection says otherwise; forgotten with the host.
     */
    private val answerHosts = mutableStateMapOf<String, Boolean>()
    val cards = mutableStateMapOf<HeldTaskKey, HeldTask>()
    /** A [card] shown from memory because the phone could not save it, in place of the saved one [before]. */
    private data class Unsaved(val card: HeldTask, val before: HeldTask?)

    /**
     * By card: the one shown from memory only. The host sent it, but the phone could not write it
     * with its fence, so the fence has not judged it: it may be older than a card the phone kept
     * once. It is shown so the person knows the task waits, and says it is not saved; it is never
     * current ([verified]), so it can be neither answered nor resumed. The write is tried again
     * ([retryUnsaved]) and, once it is made, its outcome decides as for any other card.
     */
    private val unsaved = mutableStateMapOf<HeldTaskKey, Unsaved>()

    /** The request this phone sent for a card, until its answer or its doubt. */
    val pending = mutableStateMapOf<HeldTaskKey, HeldTaskRequest>()
    /** What the card says of the last request: its outcome, or why it did not go. */
    val notes = mutableStateMapOf<HeldTaskKey, String>()
    /** Cards whose last request may or may not have happened: no action until a sync ends. */
    val uncertain = mutableStateMapOf<HeldTaskKey, Boolean>()
    /** Cards this phone resumed, confirmed by the runtime: the request's id. */
    val receipts = mutableStateMapOf<HeldTaskKey, String>()
    /** Cards this phone answered, confirmed by the host: the request's id. */
    val answered = mutableStateMapOf<HeldTaskKey, String>()
    /**
     * Cards the host answered `not_found` for, by the revision then current: the host (or its
     * runtime) no longer knows the task, so no action, until the bridge sends a newer card.
     */
    val gone = mutableStateMapOf<HeldTaskKey, Long>()
    /**
     * Cards the host sent a newer revision of that this app could not read, by that revision: the
     * kept card is stale, so no action (an answer would only meet `conflict`) until a readable
     * card of that revision or a newer one comes.
     */
    val unreadable = mutableStateMapOf<HeldTaskKey, Long>()
    /** Certain refusals awaiting sync: whether this connection sent the refresh. */
    private val unsupported = mutableStateMapOf<HeldTaskKey, Boolean>()
    /** Cards whose last request was an answer rather than a resume: what a doubt says. */
    private val lastAnswer = mutableStateMapOf<HeldTaskKey, Boolean>()
    private val requests = mutableMapOf<String, HeldTaskRequest>()
    /** By host: whether a sync ended since the connection authenticated, or since this client asked for one. */
    private val fresh = mutableStateMapOf<String, Boolean>()

    /**
     * By card: the text in **Your answer**, kept for the card and connection it was typed for.
     * Kept on the phone too ([keepText]), where it comes back as earlier text ([bringBack]); never logged.
     */
    private val drafts = mutableStateMapOf<HeldTaskKey, HeldTaskDraft>()
    /**
     * By card: kept text whose request or connection changed since it was typed, oldest first;
     * shown one at a time, the newest, until the person uses or discards it.
     */
    private val earlierTexts = mutableStateMapOf<HeldTaskKey, List<HeldTaskDraft>>()
    /** By host: its connection's generation, advanced at each `authenticated`. */
    private val generations = mutableStateMapOf<String, Long>()
    private var lastGeneration = 0L
    /**
     * By host: advanced at each `authenticated`, connection end and forget, so a sync's end
     * applied after the writes before it ([synced]) is dropped when its connection changed.
     */
    private val links = mutableMapOf<String, Long>()
    private var lastLink = 0L
    private var lastVersion = 0L
    /** By request id: the version of the kept text that request sent. */
    private val sentDrafts = mutableMapOf<String, Long>()

    /** Tells [keepText] what is typed for [key] now. */
    private fun textChanged(key: HeldTaskKey) = keepText(key, texts(key, drafts[key]))

    private fun texts(key: HeldTaskKey, draft: HeldTaskDraft?) =
        (earlierTexts[key].orEmpty() + listOfNotNull(draft)).map { KeptHeldText(it.text, it.card, it.tried) }

    /**
     * Gives back the [texts] typed before the app was closed, for a task still held as far as the
     * phone knows: as earlier text, to be reviewed before it is used. Sends nothing.
     */
    fun bringBack(texts: List<KeptHeldText>) {
        val key = texts.firstOrNull()?.card?.key ?: return
        if (cards[key]?.state != HeldTaskState.Held) return keepText(key, emptyList())
        val restored = texts.filter { it.card.key == key }.map {
            val version = ++lastVersion
            HeldTaskDraft(it.text, it.card, 0L, version, attempted = version.takeIf { _ -> it.tried }, restored = true)
        }
        setEarlier(key, restored + earlierTexts[key].orEmpty())
        textChanged(key)
    }

    /**
     * The text in **Your answer** for [card]: kept only for this exact card (every field, as
     * [answer] compares it) on the host's current connection; else empty.
     */
    fun draftFor(card: HeldTask): String = drafts[card.key]?.takeIf { attached(it, card) }?.text.orEmpty()

    /**
     * Whether a send was tried with the text in **Your answer** for [card], as it reads now: by
     * this field, or before the text was used again from earlier text. Its outcome may not be
     * known, so it is never "not sent" until the person edits it.
     */
    fun draftAttempted(card: HeldTask): Boolean =
        drafts[card.key]?.takeIf { attached(it, card) }?.tried == true

    /**
     * The person typed [text] into **Your answer** for [card], the current card: kept for this
     * card and connection; empty text removes it. Earlier text stays apart. Sends nothing.
     */
    fun edit(card: HeldTask, text: String) {
        if (cards[card.key] != card) return
        drafts[card.key]?.takeIf { !attached(it, card) }?.let { keepEarlier(card.key, it) }
        if (text.isEmpty()) drafts.remove(card.key)
        else drafts[card.key] = HeldTaskDraft(text, card, generationOf(card.host), ++lastVersion)
        textChanged(card.key)
    }

    /** The kept text of [card]'s task that is not in **Your answer**, and why; null when none. */
    fun earlier(card: HeldTask): HeldTaskEarlier? {
        val kept = earlierTexts[card.key]?.lastOrNull() ?: return null
        val why = if (kept.card != card) HeldTaskEarlierReason.RequestChanged else HeldTaskEarlierReason.ConnectionChanged
        return HeldTaskEarlier(kept.text, why, mayNotHaveArrived = kept.restored && kept.tried)
    }

    /**
     * Puts the earlier text of [card] into its empty **Your answer**, only while [card] is the
     * current card and can be answered now; sends nothing. Whether it did. Text a send was tried
     * with stays [HeldTaskDraft.tried], under a new version: a late result of that send never
     * clears it.
     */
    fun useEarlier(card: HeldTask): Boolean {
        if (cards[card.key] != card || !canAnswer(card) || draftFor(card).isNotEmpty()) return false
        val list = earlierTexts[card.key] ?: return false
        val used = list.lastOrNull() ?: return false
        setEarlier(card.key, list.dropLast(1))
        val version = ++lastVersion
        drafts[card.key] = HeldTaskDraft(used.text, card, generationOf(card.host), version, attempted = version.takeIf { used.tried })
        textChanged(card.key)
        return true
    }

    /** Drops the earlier text of [card] shown now. */
    fun discardEarlier(card: HeldTask) {
        earlierTexts[card.key]?.let { setEarlier(card.key, it.dropLast(1)) }
        textChanged(card.key)
    }

    private fun generationOf(host: String): Long = generations[host] ?: 0L

    private fun attached(draft: HeldTaskDraft, card: HeldTask): Boolean =
        draft.card == card && cards[card.key] == card && draft.generation == generationOf(card.host)

    /**
     * Moves [draft] apart, as earlier text; the same text kept twice is kept once, still
     * [HeldTaskDraft.tried] if a send was tried with either.
     */
    private fun keepEarlier(key: HeldTaskKey, draft: HeldTaskDraft) {
        if (drafts[key] == draft) drafts.remove(key)
        val (same, others) = earlierTexts[key].orEmpty().partition { it.text == draft.text }
        val kept = if (!draft.tried && same.any { it.tried }) draft.copy(attempted = draft.version) else draft
        setEarlier(key, others + kept)
    }

    private fun setEarlier(key: HeldTaskKey, list: List<HeldTaskDraft>) {
        if (list.isEmpty()) earlierTexts.remove(key) else earlierTexts[key] = list
    }

    /** The text in **Your answer** of [key], when it no longer belongs to the current card or connection: apart, as earlier text. */
    private fun detach(key: HeldTaskKey) {
        val draft = drafts[key] ?: return
        val card = cards[key]
        if (card == null || !attached(draft, card)) {
            keepEarlier(key, draft)
            textChanged(key)
        }
    }

    /** Drops the kept text, in the field or earlier, of [key] that [version] sent. */
    private fun clearSent(key: HeldTaskKey, version: Long) {
        if (drafts[key]?.version == version) drafts.remove(key)
        earlierTexts[key]?.let { list -> setEarlier(key, list.filter { it.version != version }) }
        textChanged(key)
    }

    /** The card of [task] in [conversation], when it is that agent's Home. */
    fun current(conversation: Conversation, task: String?): HeldTask? =
        task?.let { cards[HeldTaskKey(conversation.host, conversation.agent, it)] }?.takeIf { it.belongsTo(conversation) }

    /**
     * The cards of [conversation], an agent's Home, that no message of it in [linked] (the tasks
     * whose introduction is loaded, [heldTaskIntroductions]) draws: still held or answered, or
     * with a request whose outcome is still shown. A task held before this phone kept messages'
     * links (an older app) has no linked message, and a sync sends its card, not that message
     * again. Oldest first.
     */
    fun unlinked(conversation: Conversation, linked: Set<String>): List<HeldTask> = cards.values
        .filter { it.belongsTo(conversation) && it.task !in linked }
        .filter {
            it.state == HeldTaskState.Held || it.state == HeldTaskState.Answered ||
                it.key in pending || it.key in uncertain || it.key in notes
        }
        .sortedWith(compareBy({ it.since }, { it.task }))

    /**
     * Whether the card offers Resume at all: only while held, and not after the host said it has
     * no such task. A quiet snapshot card only when its status explicitly allows it (enclos ADR 0080).
     */
    fun offersResume(card: HeldTask): Boolean =
        card.state == HeldTaskState.Held && card.resumable && card.key !in gone && quiet(card)?.resume != false

    /**
     * Whether the card offers an answer at all (enclos ADR 0073): only while held, from a bridge
     * that takes one, and not after the host said it has no such task. A quiet snapshot must
     * still report a current person-directed hold. Keep the controls visible during revalidation;
     * [answerUnavailable] still blocks sending.
     */
    fun offersAnswer(card: HeldTask): Boolean {
        if (card.state != HeldTaskState.Held || card.key in gone || !answersOn(card.host)) return false
        val gate = quiet(card) ?: return true
        return gate.answer || gate.keepAnswerVisible
    }

    /** Why a quiet snapshot card's actions are off, or null (a legacy card, or nothing off). */
    fun quietReason(card: HeldTask): String? = quiet(card)?.why

    /** Whether the sheet can describe the lack of a question as current. */
    internal fun showsNoQuestion(card: HeldTask): Boolean =
        card.state == HeldTaskState.Held && card.ask == null && card.key !in gone &&
            card.key !in unreadable && live(card.host) && fresh[card.host] == true &&
            verified(card) && quietReason(card) == null

    /** Whether the request sheet can offer a fresh index and status for a held decision. */
    fun needsDecisionRefresh(card: HeldTask): Boolean =
        card.state == HeldTaskState.Held && card.key !in gone && quiet(card)?.refreshSuggested == true

    /** Whether [host]'s bridge, as its last connection said, takes a person's answer to a held card. */
    fun answersOn(host: String): Boolean = answerHosts[host] == true

    /**
     * Whether a Needs you sheet of [key] stays open once its row left the list: this phone's
     * answer is waiting, in doubt, or taken (the bridge sends the answered card and its index
     * before `held_task.result`), so the sheet can say what was answered.
     */
    fun keepsSheet(key: HeldTaskKey): Boolean =
        key in answered || (lastAnswer[key] == true && (key in pending || key in uncertain || cards[key]?.state == HeldTaskState.Answered))

    /**
     * What the card says of its state. A held quiet snapshot card whose source did not establish
     * that it waits on the person now (unknown owner, a team wait, a stale or unverified hold) says
     * only "Held": never "waiting for you" on a claim the host did not make.
     */
    fun status(card: HeldTask): String =
        if (card.state == HeldTaskState.Held && card.key !in gone && quiet(card)?.why != null) "Held"
        else heldTaskStatus(card, here = card.key in receipts, gone = card.key in gone)

    /** Why Resume cannot be tapped now, or null when it can. */
    fun unavailable(card: HeldTask): String? = when {
        card.state == HeldTaskState.Held && !card.resumable -> "This task cannot be resumed from the app."
        card.state == HeldTaskState.Held && card.key !in gone && quiet(card)?.resume == false ->
            quiet(card)?.why ?: "${card.host} does not offer Resume for this hold."
        !offersResume(card) -> "This task is no longer held."
        else -> busy(card, "resume it")
    }

    /** Why the answer controls cannot be used now, or null when they can. */
    fun answerUnavailable(card: HeldTask): String? = when {
        card.state == HeldTaskState.Held && card.key !in gone && answersOn(card.host) && quiet(card)?.answer == false ->
            quiet(card)?.why ?: "${card.host} does not take answers from the app for this hold."
        !offersAnswer(card) -> "This task no longer waits for you."
        else -> busy(card, "answer")
    }

    /** What keeps either action from being tapped now: a request waiting, a doubt, the connection or the sync. */
    private fun busy(card: HeldTask, action: String): String? = when {
        notSaved(card) && card.key !in pending ->
            "This phone could not save this task, so you cannot $action from here yet. It tries again every minute; check the phone's free storage."
        card.key in unreadable -> "${card.host} sent a newer version of this task that this app cannot read. Update the app to $action."
        card.key in pending -> if (pending[card.key]?.answer != null) "Sending your answer…" else "Waiting for the runtime to confirm…"
        uncertain[card.key] == true && !connected(card.host) ->
            if (lastAnswer[card.key] == true) "Reconnect to ${card.host} to check whether your answer arrived."
            else "Reconnect to ${card.host} to check whether it resumed."
        uncertain[card.key] == true && unlisted[card.key] == true ->
            "${card.host} did not send this task when it synced, so the outcome is still unknown. Reconnect to check."
        uncertain[card.key] == true -> "Checking with ${card.host}…"
        card.key in unsupported && (!connected(card.host) || unsupported[card.key] != true) ->
            "Reconnect to ${card.host} to check the task."
        card.key in unsupported -> "Checking with ${card.host}…"
        awaited(card) -> "${card.host} sent a change to this task. Updating…"
        !connected(card.host) -> "Connect to ${card.host} to $action."
        fresh[card.host] != true -> "Waiting for the host to sync…"
        !verified(card) -> "${card.host} did not send this task since it connected, so its current state is unknown."
        else -> null
    }

    /** Whether [card] is shown from memory only: this phone could not save it. */
    fun notSaved(card: HeldTask): Boolean = unsaved[card.key]?.card == card

    /** Whether this very card was received on [HeldTask.host]'s current connection. */
    internal fun verified(card: HeldTask): Boolean {
        val generation = generations[card.host] ?: return false
        return cards[card.key] == card &&
            seen[card.key]?.let { it.generation == generation && it.revision == card.revision } == true
    }

    /** Whether [card] was received on the current connection after the [tick]th receipt. */
    private fun listedSince(card: HeldTask, tick: Long): Boolean = verified(card) && (seen[card.key]?.tick ?: 0L) > tick

    /** Whether [host]'s connection is up now. */
    fun live(host: String): Boolean = connected(host)

    /** Whether this phone's answer for [card] is in flight: sent, with no outcome yet. */
    fun sendingAnswer(card: HeldTask): Boolean = pending[card.key]?.answer != null

    fun canResume(card: HeldTask): Boolean = offersResume(card) && unavailable(card) == null

    fun canAnswer(card: HeldTask): Boolean = offersAnswer(card) && answerUnavailable(card) == null

    /**
     * Keeps [incoming] when it is the newest revision. [cached]: read from the phone, shown at
     * once. Otherwise a card the bridge sent on the current connection: written with its fence
     * first ([persist]), and only then shown, with the receipt that makes it current; one the
     * phone could not write is shown from memory, never current ([unsaved]). Whether it was taken to be kept (of a paired host, not of a deleted
     * conversation).
     */
    fun merge(incoming: HeldTask, cached: Boolean = false): Boolean {
        if (!accepts(incoming)) {
            refused(incoming)
            return false
        }
        if (cached) {
            keep(incoming)
            return true
        }
        val generation = generationOf(incoming.host)
        // Received now: its receipt counts from now, not from when its write ends.
        store(listOf(incoming), listOf(++lastTick), generation) { made ->
            made?.forEach { (card, outcome, tick) -> applied(card, outcome, generation, tick)?.let { if (persist == null) changed(it) } }
        }
        return true
    }

    private fun refused(card: HeldTask) =
        dropped("held task ${card.task} of ${card.agent} from ${card.host}: not of a paired host, or of a deleted conversation")

    /**
     * Writes [batch], each card received at its tick in [ticks], on the phone ([persist]), then
     * [then] applies what was made of each card, with that tick, in the order the writes were
     * asked for, so a later input never overtakes an earlier one: null when the write failed
     * (nothing is applied, memory stays as the phone kept it), and never a card forgotten since.
     * Without [persist], judged against [cards] at once. With [showing], the connection's
     * generation, the cards a failed write did not keep are shown from memory ([unsaved]).
     */
    private fun store(batch: List<HeldTask>, ticks: List<Long>, showing: Long? = null, then: (List<Triple<HeldTask, HeldTaskOutcome, Long>>?) -> Unit) {
        val write = Write(batch)
        writes += write
        val done = { outcomes: List<HeldTaskOutcome>? ->
            // Called back once; a second call is ignored.
            if (writes.remove(write)) {
                val made = outcomes?.takeIf { it.size == batch.size }?.let { batch.indices.map { i -> Triple(batch[i], it[i], ticks[i]) } }
                if (made == null && batch.isNotEmpty()) {
                    dropped("${batch.size} held task card(s) not kept on the phone: none applied")
                    // The host sent a card the phone could not keep: the kept one is not current.
                    batch.filter { it.key !in write.dropped && cards[it.key] != it && (cards[it.key]?.revision ?: -1) <= it.revision }
                        .forEach { seen.remove(it.key) }
                    if (showing != null) batch.forEachIndexed { i, card -> if (card.key !in write.dropped) showUnsaved(card, showing, ticks[i]) }
                }
                // Every card forgotten since: nothing to apply, nor a failure to tell.
                val forgotten = batch.isNotEmpty() && batch.all { it.key in write.dropped }
                then(if (forgotten) emptyList() else made?.filter { (card, _, _) -> card.key !in write.dropped })
            }
        }
        val durable = persist
        if (durable != null) durable(batch, done)
        else done(batch.map { heldTaskOutcome(cards[it.key]?.let(::heldTaskFence), it) })
    }

    /** Shows [card], which the phone could not write, when it is newer than the card shown. */
    private fun showUnsaved(card: HeldTask, generation: Long, tick: Long) {
        val key = card.key
        val current = cards[key]
        if (!accepts(card) || (current != null && current.revision >= card.revision)) return
        val shown = unsaved[key]
        unsaved[key] = Unsaved(card, if (shown != null) shown.before else current)
        cards[key] = card
        gone.remove(key)
        detach(key)
        if (key !in pending && key !in uncertain) notes.remove(key)
        later(UNSAVED_RETRY_MS) { retryUnsaved(card, generation, tick) }
    }

    /** Writes [card] again while it is still the one shown unsaved: made, it applies as if just written, its receipt as old as it is. */
    private fun retryUnsaved(card: HeldTask, generation: Long, tick: Long) {
        if (!notSaved(card)) return
        store(listOf(card), listOf(tick)) { made ->
            if (made == null) later(UNSAVED_RETRY_MS) { retryUnsaved(card, generation, tick) }
            else made.forEach { (written, outcome, at) -> applied(written, outcome, generation, at) }
        }
    }

    /**
     * The phone wrote [card], or judged it, while an [unsaved] card of its key is shown: whether
     * [card] still applies. The unsaved card stays only while it is newer than what the phone keeps;
     * refused by the fence itself, the saved card before it shows again, or none.
     */
    private fun settleUnsaved(card: HeldTask, outcome: HeldTaskOutcome): Boolean {
        val key = card.key
        val shown = unsaved[key] ?: return true
        when {
            outcome == HeldTaskOutcome.Kept && card.revision < shown.card.revision -> {
                unsaved[key] = shown.copy(before = card)
                return false
            }
            outcome == HeldTaskOutcome.Kept || (outcome == HeldTaskOutcome.Same && shown.card == card) -> unsaved.remove(key)
            shown.card == card -> {
                unsaved.remove(key)
                if (shown.before == null) cards.remove(key) else cards[key] = shown.before
                detach(key)
            }
        }
        return true
    }

    /**
     * What [outcome] makes of [card], received on connection [generation] as the [tick]th
     * receipt, once written: kept and shown when [HeldTaskOutcome.Kept], and its receipt noted.
     * The card now kept when it changed, else null.
     */
    private fun applied(card: HeldTask, outcome: HeldTaskOutcome, generation: Long, tick: Long): HeldTask? {
        if (!settleUnsaved(card, outcome)) return null
        if (outcome == HeldTaskOutcome.Refused || !accepts(card)) {
            refused(card)
            return null
        }
        val selected = if (outcome == HeldTaskOutcome.Kept) keep(card, durable = true) else null
        noteReceipt(card, generation, outcome, tick)
        return selected
    }

    /**
     * Keeps [incoming] if it is newer than the kept card, or, [durable], because the phone now
     * keeps it: the card now kept when it changed, else null.
     */
    private fun keep(incoming: HeldTask, durable: Boolean = false): HeldTask? {
        val current = cards[incoming.key]
        val selected = if (durable) incoming else newestHeldTask(current, incoming)
        if (selected == current) return null
        if (unsupported.remove(incoming.key) != null) notes.remove(incoming.key)
        cards[incoming.key] = selected
        conflicts[selected.key]?.let { if (selected.revision > it) conflicts.remove(selected.key) }
        // Text typed for the card before is not this card's answer: kept apart, as earlier text.
        detach(selected.key)
        // A newer card from the bridge replaces what `not_found` said.
        gone.remove(selected.key)
        // A card that changed state elsewhere: what the last attempt said no longer applies.
        // A newer card: what the last attempt said was about the older one. A doubt keeps
        // its note until the sync ends and says what it found.
        if (current != null && selected.key !in pending && selected.key !in uncertain) notes.remove(selected.key)
        if (current != null && selected.state != current.state && selected.key !in pending) {
            receipts.remove(selected.key)
            answered.remove(selected.key)
        }
        return selected
    }

    /**
     * [incoming] came from the bridge on [HeldTask.host]'s connection [generation]: the kept card
     * is current when the content matches. A conflicting payload at the same revision (seen here,
     * or by the phone's fence: [outcome]) is a [conflicts] entry and makes the retained card
     * unverified. An older payload says nothing about it. [tick]: when it was received, not when
     * its write ended, so a doubt that began between the two is not settled by it; the same card
     * received again keeps the later of the two.
     */
    private fun noteReceipt(incoming: HeldTask, generation: Long = generationOf(incoming.host), outcome: HeldTaskOutcome? = null, tick: Long = ++lastTick) {
        val key = incoming.key
        val kept = cards[key]
        if (outcome == HeldTaskOutcome.Conflict || (kept != incoming && kept?.revision == incoming.revision)) {
            seen.remove(key)
            conflicts[key] = incoming.revision
            return
        }
        if (kept != incoming || outcome == HeldTaskOutcome.Stale) return
        conflicts.remove(key)
        unreadable[key]?.let { if (incoming.revision >= it) unreadable.remove(key) }
        val before = seen[key]?.takeIf { it.generation == generation && it.revision == incoming.revision }?.tick ?: 0L
        seen[key] = Receipt(generation, incoming.revision, maxOf(tick, before))
    }

    /**
     * Resumes [opening], the card as the person saw it, when it is still the current one and
     * Resume is available. The request's id, or null when nothing was sent.
     */
    fun resume(opening: HeldTask): String? {
        val current = cards[opening.key] ?: return null
        if (current != opening || !canResume(current)) return null
        return dispatch(current, null)
    }

    /**
     * Sends [answer] for [opening], the card as the person saw it, when it is still the current
     * one and its answer controls are available (enclos ADR 0073): a choice its ask offers, a
     * typed text the bridge takes ([heldAnswerText], sent trimmed), or the request to the agent
     * to look into it. The request's id, or null when nothing was sent.
     */
    fun answer(opening: HeldTask, answer: HeldTaskAnswer): String? {
        val current = cards[opening.key] ?: return null
        if (current != opening || !canAnswer(current)) return null
        val checked = when (answer) {
            is HeldTaskAnswer.Choice -> answer.takeIf { current.ask?.choices?.indices?.contains(it.index) == true }
            is HeldTaskAnswer.Text -> heldAnswerText(answer.text)?.let { HeldTaskAnswer.Text(it) }
            HeldTaskAnswer.Agent -> answer
        } ?: return null
        if (checked !is HeldTaskAnswer.Text) return dispatch(current, checked)
        if (current.key !in drafts) edit(current, checked.text)
        val draft = drafts[current.key]?.takeIf { attached(it, current) && heldAnswerText(it.text) == checked.text } ?: return null
        return dispatch(current, checked, draft.copy(attempted = draft.version))
    }

    private fun dispatch(current: HeldTask, answer: HeldTaskAnswer?, sending: HeldTaskDraft? = null): String? {
        val request = HeldTaskRequest(UUID.randomUUID().toString(), current, answer)
        requests[request.id] = request
        pending[current.key] = request
        lastAnswer[current.key] = answer != null
        unsupported.remove(current.key)
        notes.remove(current.key)
        receipts.remove(current.key)
        answered.remove(current.key)
        if ((sending != null && !commitText(current.key, texts(current.key, sending))) || !send(request)) {
            finish(request)
            if (sending != null) textChanged(current.key)
            notes[current.key] = "Not sent. Reconnect and try again."
            return null
        }
        if (sending != null) {
            drafts[current.key] = sending
            sentDrafts[request.id] = sending.version
            textChanged(current.key)
        }
        // The bridge answers a resume `unconfirmed` after 25 s; this is for an answer that never comes.
        later(ANSWER_WAIT_MS) {
            if (requests[request.id] == request && pending[current.key] == request) {
                // Kept in [requests]: a late answer still settles the card.
                pending.remove(current.key)
                doubt(current.host, current.key, "No answer from ${current.host}. " + mayHave(request))
            }
        }
        return request.id
    }

    /** `held_task.result`: the runtime resumed the task, or the host took the answer, that this phone's request [of] named. */
    fun result(host: String, of: String, incoming: HeldTask): Boolean {
        val request = requests[of] ?: return false
        if (!request.matches(host, incoming)) return false
        val kept = cards[incoming.key]
        if (kept?.revision == incoming.revision && kept != incoming) {
            noteReceipt(incoming)
            return false
        }
        val sentVersion = sentDrafts[request.id]
        val key = incoming.key
        if (!accepts(incoming)) {
            refused(incoming)
            finish(request)
            confirmed(request, incoming, sentVersion)
            return true
        }
        // Answered: no wait or connection end doubts it now. The card's actions still wait for
        // it ([pending]) until its card is written: only then is the outcome shown.
        requests.remove(request.id)
        sentDrafts.remove(request.id)
        val generation = generationOf(host)
        store(listOf(incoming), listOf(++lastTick)) { made ->
            if (pending[key] == request) pending.remove(key)
            val (card, outcome, tick) = when {
                // Not written: the outcome is not shown, and the next sync brings the card again.
                made == null -> return@store doubt(host, key, mayHave(request))
                // Forgotten since.
                made.isEmpty() -> return@store
                else -> made.single()
            }
            applied(card, outcome, generation, tick)?.let { if (persist == null) changed(it) }
            // The phone kept another card at that revision: the result confirms nothing.
            if (outcome == HeldTaskOutcome.Conflict) doubt(host, key, "The task changed since this card was shown.")
            else confirmed(request, card, sentVersion)
        }
        return true
    }

    /** The host answered [request] with [incoming]: its outcome settles the card. */
    private fun confirmed(request: HeldTaskRequest, incoming: HeldTask, sentVersion: Long?) {
        settled(incoming.key)
        // The card's state line says it: "Resumed from this phone", "Answered: …".
        notes.remove(incoming.key)
        if (request.answer == null && incoming.state == HeldTaskState.Resumed) receipts[incoming.key] = request.id
        if (request.answer != null && incoming.state == HeldTaskState.Answered) answered[incoming.key] = request.id
        // The host took the typed text: that text, unless edited since, is no longer kept.
        if (request.answer is HeldTaskAnswer.Text && incoming.state == HeldTaskState.Answered && sentVersion != null) {
            clearSent(incoming.key, sentVersion)
        }
    }

    /** An `error` answering this phone's request [of]: what it means for the card (enclos docs/protocol.md, Held tasks). */
    fun failure(host: String, of: String, code: String, said: String = ""): Boolean {
        val request = requests[of]?.takeIf { it.card.host == host } ?: return false
        finish(request)
        val quoted = Visible.stripped(said.replace(Regex("\\s+"), " ")).trim().take(200)
        if (request.answer != null) answerFailure(host, request, code, quoted) else resumeFailure(host, request, code, quoted)
        return true
    }

    private fun resumeFailure(host: String, request: HeldTaskRequest, code: String, quoted: String) {
        val key = request.card.key
        when (code) {
            // Refused before anything was sent to the runtime: certain, and Resume stays.
            "agent_unavailable" -> notes[key] = "The agent is not connected, so nothing was sent. Try again once it is back."
            "not_allowed" -> notes[key] = "Only the host's person can resume held tasks."
            "unsupported" -> {
                notes[key] = "This request could not resume the task."
                fresh[host] = false
                unsupported[key] = connected(host) && resync(host)
            }
            "bad_message", "unknown_type" ->
                notes[key] = "The bridge on $host cannot resume held tasks. Update enclos there."
            // The bridge has no such card, or the runtime no such task (the plugin asked it):
            // certain, and nothing left to resume. The card says so until a newer one comes.
            "not_found" -> {
                gone[key] = request.card.revision
                notes.remove(key)
            }
            // The card changed since it was shown: its current state comes with the sync.
            "conflict" -> doubt(host, key, "The task changed since this card was shown.")
            // The task may have resumed: sync before deciding again, never resend.
            "unconfirmed" -> doubt(host, key, "The task may have resumed.")
            "internal" -> doubt(host, key, "The runtime could not confirm the resume" +
                (if (quoted.isNotEmpty()) " ($host said: $quoted)" else "") + ".")
            // A code this app does not know is no proof that nothing happened.
            else -> doubt(host, key, "$host answered ${Visible.stripped(code).take(64).ifEmpty { "an error" }}" +
                (if (quoted.isNotEmpty()) ": $quoted" else "") + ". The task may have resumed.")
        }
    }

    /**
     * An answer's refusal (enclos docs/protocol.md, Held tasks, Answer). The bridge checks who
     * asks, the card, its revision and the answer before it logs or stores anything, so those
     * refusals are certain; any other may come after the person's message was stored.
     */
    private fun answerFailure(host: String, request: HeldTaskRequest, code: String, quoted: String) {
        val key = request.card.key
        when (code) {
            "not_allowed" -> notes[key] = "Only the host's person can answer held tasks."
            "not_found" -> {
                gone[key] = request.card.revision
                notes.remove(key)
            }
            // The card changed, or was answered, since it was shown: refresh, never resend.
            "conflict" -> doubt(host, key, "The task changed since this card was shown.")
            "bad_message" -> notes[key] = "$host did not take this answer, so nothing was sent."
            "unknown_type", "unsupported" -> notes[key] = "The bridge on $host cannot take answers to held tasks. Update enclos there."
            "unconfirmed" -> doubt(host, key, "$host could not confirm the answer outcome.")
            "internal" -> doubt(host, key, "$host could not confirm the answer" +
                (if (quoted.isNotEmpty()) " ($host said: $quoted)" else "") + ". " + mayHave(request))
            // A code this app does not know is no proof that nothing happened.
            else -> doubt(host, key, "$host answered ${Visible.stripped(code).take(64).ifEmpty { "an error" }}" +
                (if (quoted.isNotEmpty()) ": $quoted" else "") + ". " + mayHave(request))
        }
    }

    fun received(host: String, message: JSONObject): Boolean = when (message.optString("type")) {
        "held_task" -> { parsed(host, message)?.let { merge(it) }; true }
        "held_task.result" -> {
            val of = message.optString("of")
            val card = parsed(host, message)
            if (card != null) {
                // A result for no request of this phone's still brings the card.
                if (!result(host, of, card)) merge(card)
            } else {
                // An answer to this phone's request that cannot be read: the outcome is not known.
                requests[of]?.takeIf { it.card.host == host }?.let { request ->
                    finish(request)
                    doubt(host, request.card.key, "The answer from $host could not be read. " + mayHave(request))
                }
            }
            true
        }
        "error" -> failure(host, message.optString("of"), message.optString("code"), message.optString("message"))
        "held_tasks.sync.begin" -> { syncBegin(host, message); true }
        "held_tasks.sync.item" -> { syncItem(host, message); true }
        "held_tasks.sync.end" -> { syncEnd(host, message); true }
        else -> false
    }

    /*
     * `held_tasks.sync.v1` (enclos `docs/protocol.md`, Held tasks): at a sync, on a connection
     * whose `authenticated` listed it, the bridge sends `begin`, one `item` per `held` or
     * `answered` card of the host's person, then `end`. The frames are staged per host and
     * connection and applied only when the whole transaction is valid: a frame out of place, a
     * card that cannot be read, a skipped unreadable message, a count that does not match, a
     * bound passed, an `end` not `complete: true`, or a connection or sync that ends first
     * leaves every kept card as it was. A valid one keeps and verifies each listed card as it
     * would a live card. A card it does not list is left as it was: absence retires
     * nothing, as the bridge's ordering of every card change against the snapshot is not proven
     * yet. Its scope is the connection's authenticated host and person; no frame names either.
     */

    private fun syncBegin(host: String, m: JSONObject) {
        if (snapshotHosts[host] != true) return dropped("held-task snapshot from $host ignored: its connection did not negotiate it")
        val open = staged.remove(host)
        val id = protocolId(m.opt("sync_id"))
        val unused = id != null && syncIds.getOrPut(host) { mutableSetOf() }.add(id)
        val why = when {
            open != null -> "it began before the last one ended"
            id == null -> "it has no sync id"
            !unused -> "it reused a sync id"
            !snapshotScope(m) -> "its scope is not one this app knows"
            else -> null
        }
        if (why != null) notApplied(host, why) else staged[host] = Staged(generationOf(host), id!!, ++lastTick)
    }

    private fun syncItem(host: String, m: JSONObject) {
        // Ignored: the transaction it belonged to, if any, was already dropped and said why.
        val open = staged[host] ?: return
        open.bytes += m.toString().toByteArray(Charsets.UTF_8).size
        val card = runCatching { HeldTask.from(host, m.getJSONObject("held_task")) }.getOrNull()
        val why = when {
            open.generation != generationOf(host) -> "it began on an earlier connection"
            m.opt("sync_id") != open.id -> "an item of another snapshot came"
            wholeNumber(m.opt("index")) != open.cards.size.toLong() -> "an item came out of order"
            open.cards.size >= MAX_HELD_TASKS_SYNC_ITEMS -> "it lists more than $MAX_HELD_TASKS_SYNC_ITEMS cards"
            open.bytes > MAX_HELD_TASKS_SYNC_BYTES -> "it is larger than $MAX_HELD_TASKS_SYNC_BYTES bytes"
            card == null -> "a card could not be read"
            card.stateWire !in HELD_TASKS_SYNC_STATES -> "a card is outside its states"
            card.key in open.cards -> "it lists a card twice"
            else -> null
        }
        if (why != null) {
            staged.remove(host)
            notApplied(host, why)
        } else {
            open.cards[card!!.key] = card
        }
    }

    private fun syncEnd(host: String, m: JSONObject) {
        val open = staged.remove(host) ?: return dropped("held-task snapshot end from $host ignored: no snapshot is open")
        val why = when {
            open.generation != generationOf(host) -> "it began on an earlier connection"
            m.opt("sync_id") != open.id -> "the end of another snapshot came"
            !snapshotScope(m) -> "its end names another scope"
            wholeNumber(m.opt("count")) != open.cards.size.toLong() -> "its count does not match its items"
            m.opt("complete") != true -> "the bridge did not send it complete"
            else -> null
        }
        if (why != null) notApplied(host, why) else commit(open)
    }

    /**
     * Writes a valid transaction's cards in one transaction, with their fences, then applies them
     * in one step: all, or, when the write fails, none; those then show from memory ([unsaved]).
     */
    private fun commit(open: Staged) {
        val listed = open.cards.values.filter { card -> accepts(card).also { if (!it) refused(card) } }
        if (listed.isEmpty()) return
        store(listed, listed.map { open.tick }, open.generation) { made ->
            val kept = made.orEmpty().mapNotNull { (card, outcome, tick) -> applied(card, outcome, open.generation, tick) }
            if (kept.isNotEmpty() && persist == null) committed(kept)
        }
    }

    /** Drops [host]'s open transaction, if any, unapplied. */
    private fun abandon(host: String, why: String) {
        if (staged.remove(host) != null) notApplied(host, why)
    }

    /** A skipped unreadable message could have been part of the open transaction. */
    internal fun skippedUnreadable(host: String) = abandon(host, "a message could not be read")

    private fun notApplied(host: String, why: String) = dropped("held-task snapshot from $host not applied: $why")

    /** `scope_version` 1 and `states` exactly `held` and `answered`, each once. */
    private fun snapshotScope(m: JSONObject): Boolean {
        if (wholeNumber(m.opt("scope_version")) != HELD_TASKS_SYNC_SCOPE_VERSION) return false
        val states = m.opt("states") as? JSONArray ?: return false
        val names = (0 until states.length()).map { states.opt(it) as? String }
        return names.size == HELD_TASKS_SYNC_STATES.size && names.toSet() == HELD_TASKS_SYNC_STATES
    }

    private fun wholeNumber(value: Any?): Long? = when (value) {
        is Int -> value.toLong()
        is Long -> value
        else -> null
    }

    /**
     * The card [message] carries, or null when it cannot be read. A card newer than every card of
     * its key known here (kept, still being written, or staged in an open snapshot) is then
     * marked [unreadable], so the stale one offers no action, even once an earlier card's write
     * ends after it; the log names the task and revision and the exception's class, never the
     * card's text.
     */
    private fun parsed(host: String, message: JSONObject): HeldTask? =
        runCatching { HeldTask.from(host, message.getJSONObject("held_task")) }
            .onFailure { why ->
                val info = message.optJSONObject("held_task")
                val agent = info?.opt("agent") as? String
                val task = info?.opt("task") as? String
                val revision = (info?.opt("revision") as? Number)?.toLong()
                dropped("${message.optString("type")} from $host for task ${task?.take(128)} at revision $revision could not be read: ${why.javaClass.simpleName}")
                if (agent != null && task != null && revision != null) {
                    val key = HeldTaskKey(host, agent, task)
                    // A snapshot is not evidence until its complete end is accepted. Its staged
                    // cards cannot suppress an unreadable live revision if the snapshot is dropped.
                    val known = listOfNotNull(cards[key]) + inFlight(key)
                    val newest = known.maxOfOrNull { it.revision }
                    if (newest != null && revision > newest && revision > (unreadable[key] ?: -1)) unreadable[key] = revision
                }
            }
            .getOrNull()

    /**
     * A connection to [host] authenticated: its cards are not current until its sync ends and
     * each is received on it. [answers] when its `authenticated` lists `held_task.answer`,
     * [snapshots] when it lists [HELD_TASKS_SYNC_V1]. A transaction an earlier connection began
     * is dropped, unapplied.
     */
    fun authenticated(host: String, answers: Boolean = false, snapshots: Boolean = false) {
        abandon(host, "its connection was replaced before it ended")
        links[host] = ++lastLink
        snapshotHosts[host] = snapshots
        syncIds.remove(host)
        fresh[host] = false
        answerHosts[host] = answers
        // A new connection: text typed over the last one is reviewed before it is reused.
        generations[host] = ++lastGeneration
        drafts.keys.filter { it.host == host }.forEach(::detach)
    }

    /**
     * [host]'s sync ended (`synced`, history's end): actions can use the cards received on this
     * connection, and no other. A doubt is settled only by its card received since the doubt; a
     * card the sync did not send stays in doubt, never "still listed". An answered card carries
     * the answer. A still-held card reports current state without settling an earlier answer's
     * outcome (enclos ADR 0081). A snapshot still open was cut short: dropped, unapplied.
     *
     * Applied after every card received before it is written ([persist]), so their receipts
     * count; then [then]. Dropped if the connection ended, or another authenticated, meanwhile.
     */
    fun synced(host: String, then: () -> Unit = {}) {
        abandon(host, "the sync ended before it did")
        val link = links[host]
        store(emptyList(), emptyList()) {
            if (links[host] == link) {
                syncEnded(host)
                then()
            }
        }
    }

    private fun syncEnded(host: String) {
        fresh[host] = true
        unsupported.keys.filter { it.host == host }.toList().forEach { key ->
            unsupported.remove(key)
            notes.remove(key)
        }
        uncertain.keys.filter { it.host == host }.forEach { key ->
            val card = cards[key]
            // A newer unreadable card leaves the outcome unknown after the sync ends.
            if (key in unreadable) {
                val outcome = if (lastAnswer[key] == true) "Your answer may have reached the agent."
                else "The task may have resumed."
                notes[key] = "$outcome $host sent a newer version of this task that this app cannot read."
                return@forEach
            }
            // Received, but not saved, so it settles nothing: never "did not send".
            if (key in unsaved) {
                notes[key] = if (lastAnswer[key] == true) "Your answer may have reached the agent." else "The task may have resumed."
                return@forEach
            }
            if (card != null && !listedSince(card, doubtedAt[key] ?: 0L)) {
                unlisted[key] = true
                notes[key] = if (lastAnswer[key] == true) "$host did not send this task when it synced, so whether your answer reached the agent is unknown."
                else "$host did not send this task when it synced. The task may have resumed."
                return@forEach
            }
            settled(key)
            card ?: return@forEach
            val note = when {
                // A card that left `held` says so in its state line.
                card.state != HeldTaskState.Held || key in gone -> null
                lastAnswer[key] == true && quiet(card) != null ->
                    "Checked: $host still lists this task as held. The earlier answer outcome is unknown."
                lastAnswer[key] == true -> "Checked: $host still lists it as waiting for you."
                offersResume(card) -> "Checked: $host still lists it as held."
                else -> null
            }
            if (note != null) notes[key] = note else notes.remove(key)
        }
    }

    /** [host]'s connection ended: a request still unanswered may have happened, and is not sent again. */
    fun ended(host: String) {
        abandon(host, "the connection ended before it did")
        links[host] = ++lastLink
        snapshotHosts.remove(host)
        syncIds.remove(host)
        fresh[host] = false
        // Asked again of the next connection: its sync may send the card.
        unlisted.keys.filter { it.host == host }.forEach { unlisted.remove(it) }
        unsupported.keys.filter { it.host == host }.forEach { unsupported[it] = false }
        requests.values.filter { it.card.host == host }.toList().forEach { request ->
            val waiting = pending[request.card.key] == request
            finish(request)
            if (waiting) {
                doubted(request.card.key)
                notes[request.card.key] = if (request.answer != null)
                    "The connection ended before $host confirmed. Your answer may have reached the agent; reconnect to check."
                else "The connection ended before the runtime confirmed. The task may have resumed; reconnect to check."
            }
        }
    }

    fun forgetConversation(host: String, conversation: String) {
        writes.forEach { w ->
            w.cards.filter { it.host == host && it.conversation == conversation }.forEach {
                w.dropped += it.key
                // Noted while only its write was under way.
                unreadable.remove(it.key)
            }
        }
        cards.values.filter { it.host == host && it.conversation == conversation }.map { it.key }.forEach(::forgetCard)
        val of = { draft: HeldTaskDraft -> draft.card.host == host && draft.card.conversation == conversation }
        val typed = drafts.filterValues(of).keys + earlierTexts.filterValues { it.any(of) }.keys
        drafts.filterValues(of).keys.forEach { drafts.remove(it) }
        earlierTexts.filterValues { it.any(of) }.keys.forEach { earlierTexts.remove(it) }
        typed.forEach(::textChanged)
    }

    /** Forgets all of [host]: its forgetting, its cache cleared, or its pairing replaced. */
    fun forget(host: String) {
        // A write under way still writes (the phone's own forget comes after it), but is not shown.
        writes.forEach { w -> w.cards.filter { it.host == host }.forEach { w.dropped += it.key } }
        links.remove(host)
        requests.values.filter { it.card.host == host }.toList().forEach(::finish)
        cards.keys.filter { it.host == host }.forEach(::forgetCard)
        // Also those noted while a card's write or snapshot was under way, before it was shown.
        unreadable.keys.filter { it.host == host }.forEach { unreadable.remove(it) }
        val typed = (drafts.keys + earlierTexts.keys).filter { it.host == host }
        typed.forEach { drafts.remove(it); earlierTexts.remove(it); textChanged(it) }
        fresh.remove(host)
        answerHosts.remove(host)
        generations.remove(host)
        staged.remove(host)
        snapshotHosts.remove(host)
        syncIds.remove(host)
    }

    private fun forgetCard(key: HeldTaskKey) {
        pending[key]?.let(::finish)
        unsupported.remove(key)
        cards.remove(key); notes.remove(key); uncertain.remove(key); receipts.remove(key); gone.remove(key); unreadable.remove(key)
        answered.remove(key); lastAnswer.remove(key); conflicts.remove(key); unsaved.remove(key)
        drafts.remove(key); earlierTexts.remove(key); textChanged(key)
        seen.remove(key); doubtedAt.remove(key); unlisted.remove(key)
    }

    /** [key]'s outcome is unknown from now: only its card received after this settles it. */
    private fun doubted(key: HeldTaskKey) {
        uncertain[key] = true
        doubtedAt[key] = lastTick
        unlisted.remove(key)
    }

    /** [key]'s doubt is settled: by its request's own result, or its card received since. */
    private fun settled(key: HeldTaskKey) {
        uncertain.remove(key)
        doubtedAt.remove(key)
        unlisted.remove(key)
    }

    /** What a doubt says may have happened: the request's own action. */
    private fun mayHave(request: HeldTaskRequest): String =
        if (request.answer != null) "Your answer may have reached the agent." else "The task may have resumed."

    /**
     * The outcome of [key]'s request is not known, [what] says why: the card's actions wait for
     * a sync of [host], asked for now over the open connection, else at the next one.
     */
    private fun doubt(host: String, key: HeldTaskKey, what: String) {
        doubted(key)
        val asked = connected(host) && run {
            fresh[host] = false
            resync(host)
        }
        notes[key] = if (asked) "$what Refreshing…" else "$what Reconnect to $host to check."
    }

    private fun finish(request: HeldTaskRequest) {
        requests.remove(request.id)
        sentDrafts.remove(request.id)
        if (pending[request.card.key] == request) pending.remove(request.card.key)
    }

    internal companion object {
        /** How long the app waits for an answer before it doubts the outcome: past the bridge's own 25 s. */
        const val ANSWER_WAIT_MS = 35_000L

        /** How long before a card the phone could not save is written again. */
        const val UNSAVED_RETRY_MS = 60_000L
    }
}

/** What a held task's card says when it is shown from memory only ([HeldTaskClient.notSaved]). */
internal const val HELD_NOT_SAVED = "Not saved on this phone."
