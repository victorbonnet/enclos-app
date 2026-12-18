package io.github.victorbonnet.enclos

import org.json.JSONArray
import org.json.JSONObject

/*
 * Held tasks (enclos ADR 0066, `docs/protocol.md`, Held tasks; docs/spec.md, Held tasks):
 * background work an agent's runtime started that has stopped and waits for a person
 * before it runs again. The runtime keeps the task; the bridge keeps a card for it in the
 * Home of the agent that started it and sends it to the host's person alone. The app
 * shows the card and offers Resume when the runtime permits it and, where the bridge
 * takes one (`held_task.answer`, enclos ADR 0073), the person's answer to the agent.
 */

/** enclos-protocol's `held_task` bounds, in characters, as the bridge cuts a card. */
internal const val MAX_HELD_TITLE_CHARS = 200
internal const val MAX_HELD_REASON_CHARS = 1_000
internal const val MAX_HELD_ERROR_CHARS = 2_000
internal const val MAX_HELD_RESUME_CHARS = 200
internal const val MAX_HELD_ASSIGNEE_CHARS = 64
private const val MAX_HELD_AGENT_BYTES = 512

/** enclos-protocol's bounds of an agent's ask and of the person's answer (enclos ADR 0073). */
internal const val MAX_HELD_DECISION_CHARS = 120
internal const val MAX_HELD_BLOCKED_CHARS = 400
internal const val MAX_HELD_CHOICES = 4
internal const val MAX_HELD_CHOICE_CHARS = 80
internal const val MAX_HELD_ANSWER_CHARS = 200
internal const val MAX_HELD_ANSWER_TEXT_CHARS = 2_000

/** Held file limits and stored metadata format at bridge intake (enclos ADR 0094). */
private const val MAX_HELD_ATTACHMENTS = 4
private const val MAX_HELD_ATTACHMENT_BYTES = 25L * 1024 * 1024
private const val MAX_HELD_ATTACHMENT_NAME_CHARS = 120
private const val MAX_HELD_ATTACHMENT_MIME_BYTES = 255
private val heldAttachmentId = Regex("held-[A-Za-z0-9_-]+")
private val heldAttachmentMime = Regex("[a-z0-9.+-]+/[a-z0-9/.+-]+")

/** The bridge's capability for a person's answer to a held card (enclos ADR 0073). */
internal const val HELD_TASK_ANSWER = "held_task.answer"

/**
 * The bridge's complete held-card snapshot transaction (`held_tasks.sync.begin`, `.item`, `.end`)
 * for the authenticated host person, in `authenticated` only when this device named it in `auth`.
 * The app does not advertise this in [DEVICE_CAPABILITIES].
 */
internal const val HELD_TASKS_SYNC_V1 = "held_tasks.sync.v1"

/** `held_tasks.sync.v1`'s one scope version: `held` and `answered` cards, exactly. */
internal const val HELD_TASKS_SYNC_SCOPE_VERSION = 1L
internal val HELD_TASKS_SYNC_STATES = setOf("held", "answered")

/** enclos-protocol's most cards in one complete transaction; more ends it here, unapplied. */
internal const val MAX_HELD_TASKS_SYNC_ITEMS = 1_024

/** The most bytes of item frames one transaction stages, the bridge's own bound; more ends it unapplied. */
internal const val MAX_HELD_TASKS_SYNC_BYTES = 4L * 1024 * 1024

/** What a card says when the runtime gave no reason (enclos-protocol's `NO_REASON`). */
internal const val HELD_NO_REASON = "Waiting for a person."

/**
 * A card's identity: the bridge keeps one per task of each agent, and a task id is the
 * runtime's, so it is scoped by the host and the agent that started the work.
 */
data class HeldTaskKey(val host: String, val agent: String, val task: String)

/**
 * Where a card is. `held` is the only state with a Resume or an answer, and the only one under
 * Needs you. `answered` is still held by the runtime, but waits on the agent, not the person.
 * A state this app does not know has no action.
 */
enum class HeldTaskState(val wire: String) {
    Held("held"), Answered("answered"), Resumed("resumed"), Released("released"), Expired("expired"), Unknown("");

    companion object {
        fun of(wire: String): HeldTaskState = entries.firstOrNull { it != Unknown && it.wire == wire } ?: Unknown
    }
}

/**
 * What the agent that started a task wrote for the person when it handed the hold to them
 * (enclos ADR 0073): [decision], one question; [blocked], what is stopped and why; [choices],
 * up to four answers, each saying what happens, or none for a free answer; [recommended], the
 * index of the choice the agent recommends. A choice is answered by its index, the bridge's,
 * so the app never drops or reorders one: it only changes the order they are shown in.
 * [attachments] holds the bridge's file metadata in the order received.
 */
data class HeldTaskAsk(
    val decision: String,
    val blocked: String,
    val choices: List<String> = emptyList(),
    val recommended: Int? = null,
    val attachments: List<Attachment> = emptyList(),
) {
    /** The ask as the bridge writes it, for the cache. */
    fun json(): JSONObject = JSONObject().put("decision", decision).put("blocked", blocked)
        .apply { if (choices.isNotEmpty()) put("choices", JSONArray(choices)) }
        .apply { recommended?.let { put("recommended", it) } }
        .apply {
            if (attachments.isNotEmpty()) put("attachments", JSONArray(attachments.map {
                JSONObject().put("id", it.id).put("mime", it.mime).put("name", it.name).put("size", it.size)
            }))
        }

    /** The choices in the order the card shows them, each with its index: the recommended one first. */
    fun shown(): List<Pair<Int, String>> {
        val all = choices.mapIndexed { i, label -> i to label }
        return all.filter { it.first == recommended } + all.filter { it.first != recommended }
    }

    companion object {
        /**
         * Reads an `ask` object, cut again here as the bridge cuts it: a field of the wrong type
         * refuses the card (IllegalArgumentException). An ask the bridge would not have sent (a
         * blank decision, more than four choices, a blank choice) reads as none, so the card is
         * one no agent wrote, rather than offering a choice whose index the bridge reads
         * otherwise. A `recommended` that names no choice is dropped.
         */
        internal fun from(json: JSONObject): HeldTaskAsk? {
            val decision = (json.opt("decision") as? String) ?: throw IllegalArgumentException("Invalid ask decision")
            val blocked = if (!json.has("blocked") || json.isNull("blocked")) "" else
                (json.get("blocked") as? String) ?: throw IllegalArgumentException("Invalid ask blocked")
            val choices = if (!json.has("choices") || json.isNull("choices")) emptyList() else {
                val array = json.get("choices") as? JSONArray ?: throw IllegalArgumentException("Invalid ask choices")
                (0 until array.length()).map { (array.get(it) as? String) ?: throw IllegalArgumentException("Invalid ask choice") }
            }
            val recommended = if (!json.has("recommended") || json.isNull("recommended")) null else
                when (val v = json.get("recommended")) {
                    is Int -> v
                    // Beyond any choice's index: dropped below.
                    is Long -> -1
                    else -> throw IllegalArgumentException("Invalid ask recommended")
                }
            val attachments = readAttachments(json)
            val shownDecision = heldCut(heldOneLine(decision), MAX_HELD_DECISION_CHARS)
            val shownChoices = choices.map { heldCut(heldOneLine(it), MAX_HELD_CHOICE_CHARS) }
            if (shownDecision.isEmpty() || shownChoices.size > MAX_HELD_CHOICES || shownChoices.any { it.isEmpty() }) return null
            return HeldTaskAsk(
                decision = shownDecision,
                blocked = heldCut(Visible.stripped(blocked, lines = true), MAX_HELD_BLOCKED_CHARS),
                choices = shownChoices,
                recommended = recommended?.takeIf { it in shownChoices.indices },
                attachments = attachments,
            )
        }

        private fun readAttachments(ask: JSONObject): List<Attachment> {
            if (!ask.has("attachments")) return emptyList()
            val array = ask.opt("attachments") as? JSONArray
                ?: throw IllegalArgumentException("Invalid ask attachments")
            require(array.length() <= MAX_HELD_ATTACHMENTS) { "Too many ask attachments" }
            val ids = mutableSetOf<String>()
            return List(array.length()) { index ->
                val entry = array.optJSONObject(index) ?: throw IllegalArgumentException("Invalid ask attachment")
                val id = entry.opt("id") as? String ?: throw IllegalArgumentException("Invalid ask attachment id")
                val mime = entry.opt("mime") as? String ?: throw IllegalArgumentException("Invalid ask attachment MIME type")
                val name = entry.opt("name") as? String ?: throw IllegalArgumentException("Invalid ask attachment name")
                val size = when (val value = entry.opt("size")) {
                    is Int -> value.toLong()
                    is Long -> value
                    else -> throw IllegalArgumentException("Invalid ask attachment size")
                }
                require(id.length <= 128 && heldAttachmentId.matches(id) && ids.add(id)) { "Invalid ask attachment id" }
                require(mime.length <= MAX_HELD_ATTACHMENT_MIME_BYTES && heldAttachmentMime.matches(mime)) {
                    "Invalid ask attachment MIME type"
                }
                require(name.isNotEmpty() && name.codePointCount(0, name.length) <= MAX_HELD_ATTACHMENT_NAME_CHARS &&
                    '/' !in name && '\\' !in name && !Visible.hasHidden(name) &&
                    name.codePoints().noneMatch { it in 0xD800..0xDFFF }) { "Invalid ask attachment name" }
                require(size in 0L..MAX_HELD_ATTACHMENT_BYTES) { "Invalid ask attachment size" }
                Attachment(id, mime, name, size)
            }
        }
    }
}

/** A person's answer to a held card: `held_task.answer`'s `answer` (enclos ADR 0073). */
sealed interface HeldTaskAnswer {
    /** One of the card's ask choices, by its zero-based index. */
    data class Choice(val index: Int) : HeldTaskAnswer

    /** A typed answer, as [heldAnswerText] reads it. */
    data class Text(val text: String) : HeldTaskAnswer

    /** Ask the agent to look into the task and say what it needs. */
    data object Agent : HeldTaskAnswer

    fun json(): JSONObject = when (this) {
        is Choice -> JSONObject().put("kind", "choice").put("index", index)
        is Text -> JSONObject().put("kind", "text").put("text", text)
        Agent -> JSONObject().put("kind", "agent")
    }
}

/**
 * [typed] as a typed answer the bridge takes (enclos `held_task.answer`): trimmed, nonblank, at
 * most 2,000 characters, with no hidden character other than a newline; null otherwise.
 */
internal fun heldAnswerText(typed: String): String? {
    val text = typed.trim()
    if (text.isEmpty() || text.codePointCount(0, text.length) > MAX_HELD_ANSWER_TEXT_CHARS) return null
    return text.takeUnless { Visible.hasHidden(it, lines = true) }
}

/**
 * [text] on one line, as enclos-protocol's `held_task::one_line`: each run of white space one
 * space, hidden characters dropped. No regex: Android's engine refuses the inline Unicode-class
 * flag the JVM accepts, which threw on every card with an ask or an answer, so phones never
 * showed those cards.
 */
internal fun heldOneLine(text: String): String {
    val line = StringBuilder()
    var gap = false
    text.codePoints().forEach { c ->
        if (isUnicodeWhiteSpace(c)) gap = true
        else {
            if (gap && line.isNotEmpty()) line.append(' ')
            gap = false
            line.appendCodePoint(c)
        }
    }
    return Visible.stripped(line.toString())
}

/** Unicode's White_Space property, as Rust's `char::is_whitespace`. */
internal fun isUnicodeWhiteSpace(c: Int): Boolean =
    c in 0x09..0x0D || c == 0x20 || c == 0x85 || c == 0xA0 || c == 0x1680 || c in 0x2000..0x200A ||
        c == 0x2028 || c == 0x2029 || c == 0x202F || c == 0x205F || c == 0x3000

/** [text] trimmed and cut to [max] characters (code points), as `held_task::cut` does. */
private fun heldCut(text: String, max: Int): String {
    val trimmed = text.trim()
    val points = trimmed.codePointCount(0, trimmed.length)
    if (points <= max) return trimmed
    return trimmed.substring(0, trimmed.offsetByCodePoints(0, max)).trimEnd()
}

/** A held task's card as the bridge sent it (`held_task`), on [host]. */
data class HeldTask(
    val host: String,
    /** The agent that started the work, `sandbox/agent`. */
    val agent: String,
    /** That agent's Home. */
    val conversation: String,
    /** The runtime's id for the task. */
    val task: String,
    val title: String,
    /** The agent doing the work, when it is not the one that started it. */
    val assignee: String? = null,
    val reason: String,
    val lastError: String? = null,
    /** Since when it is held, in seconds since the Unix epoch. */
    val since: Long,
    /** What resuming does for this runtime, one line; may be empty. */
    val resume: String,
    /** The state as the bridge wrote it, kept so a newer bridge's state survives the cache. */
    val stateWire: String,
    /** The bridge's revision of the card, advanced on every change; a resume names it. */
    val revision: Long,
    /** Whether the runtime permits Resume from the app; legacy cards default to true. */
    val resumable: Boolean = true,
    /** What the agent wrote for the person (enclos ADR 0073); null on a card no agent wrote. */
    val ask: HeldTaskAsk? = null,
    /** On an `answered` card, what the person answered, on one line. */
    val answer: String? = null,
) {
    val key: HeldTaskKey get() = HeldTaskKey(host, agent, task)
    val state: HeldTaskState get() = HeldTaskState.of(stateWire)

    /** A card shows in its agent's Home alone, never in a group or another conversation. */
    fun belongsTo(c: Conversation): Boolean =
        host == c.host && conversation == c.id && agent == c.agent && c.home && !c.group

    /** The card as the bridge writes it, for the cache. */
    fun json(): JSONObject = JSONObject()
        .put("agent", agent).put("conversation", conversation).put("task", task).put("title", title)
        .apply { assignee?.let { put("assignee", it) } }
        .put("reason", reason)
        .apply { lastError?.let { put("last_error", it) } }
        .put("resumable", resumable).put("since", since).put("resume", resume).put("state", stateWire).put("revision", revision)
        .apply { ask?.let { put("ask", it.json()) } }
        .apply { answer?.let { put("answer", it) } }

    companion object {
        /**
         * Reads a `held_task` object. A field missing or of the wrong type, an id that is not
         * one or a negative revision is refused (IllegalArgumentException); the texts are read
         * as the bridge cuts them (`HeldTask::normalized`), again here rather than trusted: hidden
         * characters dropped, each cut to its bound. A state this app does not know is kept and
         * read as one with no Resume.
         */
        fun from(host: String, json: JSONObject): HeldTask {
            fun string(key: String): String = (json.opt(key) as? String) ?: throw IllegalArgumentException("Invalid $key")
            fun optional(key: String): String? =
                if (!json.has(key) || json.isNull(key)) null else (json.get(key) as? String) ?: throw IllegalArgumentException("Invalid $key")
            fun integer(key: String): Long = when (val v = json.opt(key)) {
                is Int -> v.toLong()
                is Long -> v
                else -> throw IllegalArgumentException("Invalid $key")
            }
            val agent = string("agent")
            require(agentAddressValid(agent)) { "Invalid agent" }
            val conversation = string("conversation")
            require(heldIdValid(conversation)) { "Invalid conversation" }
            val task = string("task")
            require(heldIdValid(task) && !Visible.hasHidden(task)) { "Invalid task" }
            val state = string("state")
            require(heldIdValid(state)) { "Invalid state" }
            val revision = integer("revision")
            require(revision >= 0) { "Invalid revision" }
            val title = heldCut(Visible.stripped(string("title")), MAX_HELD_TITLE_CHARS)
            val reason = heldCut(Visible.stripped(string("reason"), lines = true), MAX_HELD_REASON_CHARS)
            return HeldTask(
                host = host,
                agent = agent,
                conversation = conversation,
                task = task,
                title = title.ifEmpty { task },
                assignee = optional("assignee")?.let { heldCut(Visible.stripped(it), MAX_HELD_ASSIGNEE_CHARS) }?.ifEmpty { null },
                reason = reason.ifEmpty { HELD_NO_REASON },
                lastError = optional("last_error")?.let { heldCut(Visible.stripped(it, lines = true), MAX_HELD_ERROR_CHARS) }?.ifEmpty { null },
                since = integer("since"),
                resume = heldCut(Visible.stripped(string("resume")), MAX_HELD_RESUME_CHARS),
                stateWire = state,
                revision = revision,
                resumable = if (!json.has("resumable")) true else
                    (json.opt("resumable") as? Boolean) ?: throw IllegalArgumentException("Invalid resumable"),
                ask = if (!json.has("ask") || json.isNull("ask")) null else
                    HeldTaskAsk.from(json.get("ask") as? JSONObject ?: throw IllegalArgumentException("Invalid ask")),
                answer = optional("answer")?.let { heldCut(heldOneLine(it), MAX_HELD_ANSWER_CHARS) }?.ifEmpty { null },
            )
        }

        /** `ids::check`: nonempty, at most 128 bytes, no control character, no lone surrogate. */
        private fun heldIdValid(value: String): Boolean = value.isNotEmpty() && value.toByteArray(Charsets.UTF_8).size <= 128 &&
            value.codePoints().noneMatch { Character.isISOControl(it) || it in 0xD800..0xDFFF }

        /** `sandbox/agent`: two parts, each an id. */
        private fun agentAddressValid(value: String): Boolean {
            val parts = value.split('/')
            return value.toByteArray(Charsets.UTF_8).size <= MAX_HELD_AGENT_BYTES && parts.size == 2 && parts.all(::heldIdValid)
        }
    }
}

/** A card kept on the phone, as the cache holds it. */
data class HeldTaskRow(val host: String, val agent: String, val task: String, val info: String)

/**
 * The cached cards to keep: valid, under the key they were stored with, and of a Home still
 * kept. The keys of the others, which the cache drops.
 */
fun keptHeldTasks(
    rows: List<HeldTaskRow>,
    conversations: List<Conversation>,
): Pair<List<HeldTask>, List<HeldTaskKey>> {
    val kept = mutableListOf<HeldTask>()
    val stale = mutableListOf<HeldTaskKey>()
    for (row in rows) {
        val card = runCatching { HeldTask.from(row.host, JSONObject(row.info)) }.getOrNull()
        if (card != null && card.key == HeldTaskKey(row.host, row.agent, row.task) && conversations.any(card::belongsTo)) kept += card
        else stale += HeldTaskKey(row.host, row.agent, row.task)
    }
    return kept to stale
}

/**
 * Keep the higher bridge revision, or the current card on a tie. Negotiating attachments
 * can restore metadata to an exact text-only projection of the same revision (ADR 0094).
 */
fun newestHeldTask(current: HeldTask?, incoming: HeldTask): HeldTask {
    if (current == null || current.key != incoming.key || incoming.revision > current.revision) return incoming
    if (incoming.revision != current.revision) return current
    val legacy = incoming.ask?.legacyAttachmentProjection() ?: return current
    return if (incoming.copy(ask = legacy) == current) incoming else current
}

private fun HeldTaskAsk.legacyAttachmentProjection(): HeldTaskAsk? {
    if (attachments.isEmpty()) return null
    val warning = "Files cannot be shown with this question."
    val context = blocked.lineSequence().filter { it.trim() != warning }.joinToString("\n")
    val kept = heldCut(context, MAX_HELD_BLOCKED_CHARS - warning.length - 1)
    val projected = if (kept.isEmpty()) warning else "$warning\n$kept"
    return copy(blocked = Visible.stripped(projected, lines = true), attachments = emptyList())
}

/**
 * A card key's fence, kept on the phone with the card in one transaction: the highest bridge
 * revision kept for the key and a digest of that card's content ([heldTaskDigest]), never its
 * text. A card below it is stale; one at it with another digest is a conflict. It stays when its
 * card row is dropped (a Home not kept, a row that no longer reads), so an older card cannot come
 * back; it goes with the conversation, the host or the cache. App-local: no bridge sends one.
 */
data class HeldTaskFence(val revision: Long, val digest: String)

/** What keeping a card made of it, against its key's [HeldTaskFence]. */
enum class HeldTaskOutcome {
    /** Above the fence, or none: kept, the card and its new fence together. */
    Kept,

    /** The card the fence holds: nothing new to keep. */
    Same,

    /** Below the fence: not kept, so an older card never comes back. */
    Stale,

    /** At the fence's revision with other content: the kept card stays, nothing is written or retired. */
    Conflict,

    /** Not kept at all: its conversation was deleted. */
    Refused,
}

/** [incoming] against [fence], the key's: see [HeldTaskOutcome]. */
fun heldTaskOutcome(fence: HeldTaskFence?, incoming: HeldTask): HeldTaskOutcome = when {
    fence == null || incoming.revision > fence.revision -> HeldTaskOutcome.Kept
    incoming.revision < fence.revision -> HeldTaskOutcome.Stale
    fence.digest == heldTaskDigest(incoming) -> HeldTaskOutcome.Same
    incoming.ask?.legacyAttachmentProjection()?.let { fence.digest == heldTaskDigest(incoming.copy(ask = it)) } == true ->
        HeldTaskOutcome.Kept
    else -> HeldTaskOutcome.Conflict
}

/** [card]'s fence, were it kept. */
fun heldTaskFence(card: HeldTask): HeldTaskFence = HeldTaskFence(card.revision, heldTaskDigest(card))

/**
 * A digest of every field of [card] but its host (part of the key): SHA-256 over each field,
 * length-prefixed, so equal cards, and only those, digest the same, whatever JSON library wrote
 * them. Its prefix names this encoding.
 */
internal fun heldTaskDigest(card: HeldTask): String {
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    fun field(value: Any?) {
        if (value == null) {
            digest.update(0)
            return
        }
        val bytes = value.toString().toByteArray(Charsets.UTF_8)
        digest.update(1)
        digest.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
        digest.update(bytes)
    }
    listOf(
        card.agent, card.conversation, card.task, card.title, card.assignee, card.reason, card.lastError, card.since,
        card.resume, card.stateWire, card.revision, card.resumable, card.answer,
    ).forEach(::field)
    val ask = card.ask
    field(ask?.let { "ask" })
    if (ask != null) {
        field(ask.decision); field(ask.blocked); field(ask.choices.size); ask.choices.forEach(::field); field(ask.recommended)
        if (ask.attachments.isNotEmpty()) {
            field(ask.attachments.size)
            ask.attachments.forEach { field(it.id); field(it.mime); field(it.name); field(it.size) }
        }
    }
    return "h1:" + digest.digest().joinToString("") { "%02x".format(it) }
}

/**
 * For each task, the newest message of [lines] that introduced its card (`notify`, from the
 * agent, linked by `held_task`): the card is drawn there, once, and an earlier introduction of
 * the same task (one held again) keeps its readable text.
 */
fun heldTaskIntroductions(lines: List<Line>): Map<String, Long> = buildMap {
    for (line in lines) {
        val task = line.heldTask ?: continue
        if (line.from == "agent" && line.kind == "notify") put(task, line.seq)
    }
}

private const val SNAPSHOT_HELD_INTRODUCTION = "A task is held. Open its card for details."

internal fun Line.isSoleHeldTaskIntroduction(card: HeldTask, snapshot: Boolean): Boolean =
    from == "agent" && kind == "notify" && heldTask == card.task &&
        agent == null && question == null && attachments.isEmpty() && suggestedReplies.isEmpty() &&
        taskEvent == null && steps.isEmpty() && usage == null && card.ask == null && card.answer == null &&
        time >= card.since && (if (snapshot) text == SNAPSHOT_HELD_INTRODUCTION
        else text != SNAPSHOT_HELD_INTRODUCTION && card.matchesIntroductionText(text))

/**
 * The bridge's generated fallback text (`held_task_store::held_text`).
 * An older introduction whose card details have since changed stays readable.
 */
internal fun HeldTask.matchesIntroductionText(text: String): Boolean {
    if (text == SNAPSHOT_HELD_INTRODUCTION) return true
    val question = ask
    if (question != null) return text == buildString {
        append(question.decision)
        if (question.blocked.isNotEmpty()) append("\n${question.blocked}")
        question.choices.forEachIndexed { index, choice ->
            append("\n${index + 1}. $choice")
            if (index == question.recommended) append(" (recommended)")
        }
        append("\nHeld task: $title")
    }
    val introduction = buildString {
        append("Held task: ${title}\n${reason}")
        assignee?.let { append("\nAssigned to $it.") }
        lastError?.let { append("\nLast error: $it") }
        if (!resumable) {
            append("\n").append(resume.ifEmpty { "This task cannot be resumed from the app." })
        } else if (resume.isNotEmpty()) {
            append("\nResume: ${resume}")
        }
    }
    return text == introduction
}

/** Legacy index rows can explicitly report team ownership without snapshot availability. */
internal fun NeedsYou.currentTeamHold(card: HeldTask): OpenItem? {
    if (freshHosts[card.host] != true || card.state != HeldTaskState.Held) return null
    return items[heldItemKey(card)]?.takeIf { row ->
        row.host == card.host && row.kind == "held_task" && row.agent == card.agent &&
            row.id == card.task && row.conversation == card.conversation && !row.expired &&
            row.waitsOn == WaitsOn.Team && !row.ownershipUnknown && row.version == "held:${card.revision}" &&
            row.since == card.since && (row.availability == null || row.availability == "current")
    }
}

/**
 * What a card says of its state. [here] when this phone holds the runtime's confirmation of its
 * own resume (kept in memory only: after a restart, or a lost answer, the card cannot tell which
 * device resumed it, so it says "from the app"). [gone] when the host answered a resume
 * `not_found` and no newer card came since.
 */
internal fun heldTaskStatus(card: HeldTask, here: Boolean = false, gone: Boolean = false): String = when {
    gone && card.state == HeldTaskState.Held -> "Not known on the host · the host (or its runtime) has no such held task"
    else -> heldStateLine(card, here)
}

private fun heldStateLine(card: HeldTask, here: Boolean): String = when (card.state) {
    HeldTaskState.Held -> "Held · waiting for you"
    HeldTaskState.Answered -> answeredLine(card)
    HeldTaskState.Resumed -> if (here) "Resumed from this phone" else "Resumed from the app"
    HeldTaskState.Released -> "No longer held · it runs again, finished or went away"
    HeldTaskState.Expired -> "No longer tracked · the agent's channel stopped reporting held tasks"
    HeldTaskState.Unknown -> "A state this app does not know (${Visible.stripped(card.stateWire)}) · update the app to act on it"
}

/**
 * The bridge's own `answer` texts (enclos-protocol's `ANSWERED_IN_CONVERSATION`, for an ask the
 * agent settled, and `ASKED_THE_AGENT`, for an `agent` answer): each reads as a whole line.
 */
internal val HELD_ANSWER_SENTENCES = setOf("Answered in the conversation.", "Asked the agent to look into it.")

/** What an `answered` card says: the person's answer, as the bridge kept it. */
internal fun answeredLine(card: HeldTask): String = when (val answer = card.answer) {
    null -> "Answered · waiting on the agent"
    in HELD_ANSWER_SENTENCES -> answer
    else -> "Answered: $answer"
}

/** A last error longer than this many characters, or lines, is folded until the person opens it. */
internal const val FOLDED_ERROR_CHARS = 280
internal const val FOLDED_ERROR_LINES = 4

internal fun foldsError(text: String): Boolean = text.length > FOLDED_ERROR_CHARS || text.lines().size > FOLDED_ERROR_LINES

/**
 * [items] without expired or team-waiting held tasks, or held tasks this phone knows are
 * answered at the row's revision or a newer one.
 */
fun withoutAnswered(items: List<OpenItem>, cards: Map<HeldTaskKey, HeldTask>): List<OpenItem> = items.filterNot { item ->
    if (item.kind != "held_task" || item.agent == null) return@filterNot false
    if (item.waitsOnTeam || item.expired) return@filterNot true
    val card = cards[HeldTaskKey(item.host, item.agent, item.id)]
    if (card?.state != HeldTaskState.Answered) return@filterNot false
    // A newer or unversioned index entry wins over a cached answer.
    val revision = item.version.removePrefix("held:").toLongOrNull()
    revision != null && revision <= card.revision
}

/**
 * A held task its runtime says waits on the team is not the person's: the team's
 * own schedule resolves it, so it never enters Needs you, while its card stays in
 * its conversation as today.
 */
fun withoutTeamWaits(items: List<OpenItem>): List<OpenItem> =
    items.filterNot { it.kind == "held_task" && it.waitsOnTeam }
