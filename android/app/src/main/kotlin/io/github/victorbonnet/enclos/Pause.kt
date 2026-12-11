package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal const val PAUSE_CAPABILITY = "pause"
internal const val PAUSE_SUBSET_CAPABILITY = "pause.subset"

/** Closed set of `why` values accepted in `pause.state` sandbox rows. */
internal val PAUSE_WHY_WORDS = setOf(
    "not_covered",
    "released",
    "nothing_to_pause",
    "would_not_stop",
    "would_not_start",
)

/** Closed set of `outcome` values accepted in `pause.result` sandbox rows. */
internal val PAUSE_OUTCOMES = setOf(
    "paused",
    "resumed",
    "nothing_to_pause",
    "nothing_to_resume",
    "left_as_it_was",
    "would_not_stop",
    "would_not_start",
)

/** The two live pause actions this device may send for a single sandbox. */
internal enum class PauseAction { Pause, Resume }

/** One sandbox row inside a host's `pause.state`. */
internal data class SandboxPauseRow(
    val sandbox: String,
    val paused: Boolean,
    val state: String,
    val why: String? = null,
    val unreadable: Boolean = false,
)

/** Latest canonical `pause.state` for one host, kept in memory only. */
internal data class HostPauseState(
    val paused: Boolean,
    val partly: Boolean,
    val waiting: Boolean?,
    val since: String?,
    val by: String?,
    val revision: Long,
    val sandboxes: Map<String, SandboxPauseRow>,
    val unreadable: Boolean = false,
    /**
     * What the host's answer to this device's request says, over the last
     * `pause.state`, until the host's own state follows it: no request goes
     * meanwhile, as its revision may no longer be the host's.
     */
    val settling: Boolean = false,
) {
    fun row(sandbox: String): SandboxPauseRow? = sandboxes[sandbox]

    /** Number of other sandboxes currently paused in this snapshot. */
    fun otherPausedCount(sandbox: String): Int =
        sandboxes.values.count { it.sandbox != sandbox && !it.unreadable && it.paused }
}

/** One sandbox outcome inside a correlated `pause.result`. */
internal data class PauseResultRow(val sandbox: String, val outcome: String)

/** Parsed `pause.result`; any unknown outcome makes it unreadable, never success. */
internal data class PauseResult(
    val of: String,
    val paused: Boolean,
    val partly: Boolean,
    val revision: Long,
    val sandboxes: List<PauseResultRow>,
    val unreadable: Boolean = false,
)

/**
 * The single live pause/resume request currently in flight for a host. It stays
 * in flight until the bridge answers it or the connection ends; [slow] once it
 * has outlasted the bridge's documented waits ([PauseClient.PAUSE_SLOW_MS]).
 */
internal data class PauseInFlight(
    val requestId: String,
    val host: String,
    val sandbox: String,
    val action: PauseAction,
    val slow: Boolean = false,
)

/** Request-correlated notice or failure for a sandbox's pause block. */
internal sealed interface PauseNotice {
    data object ResumedByThisDevice : PauseNotice
    data object WouldNotStop : PauseNotice
    data object WouldNotStart : PauseNotice
    /** A `conflict`: the device's revision was stale; held until the host's state is read again. */
    data object Conflict : PauseNotice
    data object NotFound : PauseNotice
    /**
     * The request may have acted, and its answer does not say how: a result
     * the phone cannot read or that has no row for the sandbox, or an
     * `internal` error (which the bridge also sends when the work ran but the
     * state lock could not be taken after it). Ends with a state the phone
     * can read.
     */
    data class Uncertain(val action: PauseAction) : PauseNotice
    data class Disconnected(val action: PauseAction) : PauseNotice
}

/**
 * Whether [row] already reads as the host leaves a sandbox after [outcome]
 * (enclos `src/engine/pause.rs` `pause_sandboxes` / `resume_sandboxes`,
 * `src/engine/pause_state.rs` `derive_sandbox`).
 */
private fun agrees(row: SandboxPauseRow?, outcome: String): Boolean {
    if (row == null || row.unreadable) return false
    return when (outcome) {
        "paused" -> row.paused
        "resumed" -> !row.paused && row.why != "would_not_start" && row.state == "running"
        "nothing_to_resume" -> !row.paused && row.why != "would_not_start"
        // Nothing of its runtime was running to stop, or it had stopped meanwhile.
        "nothing_to_pause", "left_as_it_was" -> !row.paused && row.state != "running"
        else -> false
    }
}

/** The sandbox's row as the host leaves it after [outcome]; [old] when it already reads so. */
private fun rowAfter(sandbox: String, outcome: String, old: SandboxPauseRow?): SandboxPauseRow {
    if (old != null && agrees(old, outcome)) return old
    return when (outcome) {
        // A pause holds only a running sandbox's runtime (`derive_sandbox`).
        "paused" -> SandboxPauseRow(sandbox, paused = true, state = "running")
        "resumed" -> SandboxPauseRow(sandbox, paused = false, state = "running")
        // No runtime service of it was installed to stop (`NoServices`).
        "nothing_to_pause" -> SandboxPauseRow(sandbox, paused = false, state = "stopped", why = "nothing_to_pause")
        // It had stopped meanwhile: left stopped, and no longer held by the pause.
        "left_as_it_was" -> SandboxPauseRow(sandbox, paused = false, state = "stopped", why = "released")
        // `nothing_to_resume`: not held by the pause; its lifecycle is as it was.
        else -> SandboxPauseRow(
            sandbox,
            paused = false,
            state = old?.state?.takeUnless { old.unreadable } ?: "running",
            why = if (old?.paused == true) "released" else old?.why?.takeUnless { it == "would_not_start" || old.unreadable },
        )
    }
}

/** Builds a single-sandbox `pause` request; omits `revision` when none has been seen. */
internal fun pauseRequest(sandbox: String, revision: Long?): JSONObject =
    message("pause", "revision" to revision, "sandboxes" to listOf(sandbox))

/** Builds a single-sandbox `resume` request; omits `revision` when none has been seen. */
internal fun resumeRequest(sandbox: String, revision: Long?): JSONObject =
    message("resume", "revision" to revision, "sandboxes" to listOf(sandbox))

private fun wholeLong(value: Any?): Long? = when (value) {
    is Int -> value.toLong()
    is Long -> value
    else -> null
}

private fun unreadableHostState() = HostPauseState(
    paused = false,
    partly = false,
    waiting = null,
    since = null,
    by = null,
    revision = 0L,
    sandboxes = emptyMap(),
    unreadable = true,
)

/** Parses a `pause.state` message; an unknown `why` marks that row unreadable. */
internal fun parsePauseState(m: JSONObject): HostPauseState {
    val paused = m.opt("paused") as? Boolean ?: return unreadableHostState()
    val partly = m.opt("partly") as? Boolean ?: return unreadableHostState()
    val revision = wholeLong(m.opt("revision")) ?: return unreadableHostState()
    val waiting = when {
        !m.has("waiting") || m.isNull("waiting") -> null
        m.opt("waiting") is Boolean -> m.getBoolean("waiting")
        else -> return unreadableHostState()
    }
    val since = if (m.has("since") && !m.isNull("since")) m.opt("since") as? String else null
    val by = if (m.has("by") && !m.isNull("by")) m.opt("by") as? String else null
    val list = m.opt("sandboxes") as? JSONArray ?: return unreadableHostState()
    val rows = linkedMapOf<String, SandboxPauseRow>()
    for (i in 0 until list.length()) {
        val item = list.opt(i) as? JSONObject ?: return unreadableHostState()
        val name = (item.opt("sandbox") as? String)?.takeIf { it.isNotBlank() } ?: return unreadableHostState()
        val rowPaused = item.opt("paused") as? Boolean
        val rowState = (item.opt("state") as? String)?.takeIf { it.isNotBlank() }
        val rawWhy = if (!item.has("why") || item.isNull("why")) null else item.opt("why")
        val whyValid = rawWhy == null || (rawWhy is String && rawWhy in PAUSE_WHY_WORDS)
        rows[name] = if (rowPaused == null || rowState == null || !whyValid) {
            SandboxPauseRow(sandbox = name, paused = false, state = "unreadable", why = null, unreadable = true)
        } else {
            SandboxPauseRow(sandbox = name, paused = rowPaused, state = rowState, why = rawWhy as? String)
        }
    }
    return HostPauseState(
        paused = paused,
        partly = partly,
        waiting = waiting,
        since = since,
        by = by,
        revision = revision,
        sandboxes = rows,
    )
}

/** Parses a `pause.result` message; any unknown `outcome` marks the result unreadable. */
internal fun parsePauseResult(m: JSONObject): PauseResult {
    val of = (m.opt("of") as? String)?.takeIf { it.isNotBlank() } ?: ""
    val paused = m.opt("paused") as? Boolean
    val partly = m.opt("partly") as? Boolean
    val revision = wholeLong(m.opt("revision"))
    val list = m.opt("sandboxes") as? JSONArray
    if (of.isBlank() || paused == null || partly == null || revision == null || list == null) {
        return PauseResult(of = of, paused = false, partly = false, revision = 0L, sandboxes = emptyList(), unreadable = true)
    }
    val rows = mutableListOf<PauseResultRow>()
    for (i in 0 until list.length()) {
        val item = list.opt(i) as? JSONObject
        val name = (item?.opt("sandbox") as? String)?.takeIf { it.isNotBlank() }
        val outcome = item?.opt("outcome") as? String
        if (name == null || outcome == null || outcome !in PAUSE_OUTCOMES) {
            return PauseResult(of = of, paused = paused, partly = partly, revision = revision, sandboxes = emptyList(), unreadable = true)
        }
        rows += PauseResultRow(sandbox = name, outcome = outcome)
    }
    return PauseResult(of = of, paused = paused, partly = partly, revision = revision, sandboxes = rows)
}

/**
 * In-memory per-host pause state and single-sandbox pause/resume request tracking.
 * Dropped on disconnect, host removal, or when capabilities change.
 */
internal class PauseClient(
    private val connected: (String) -> Boolean,
    private val send: (String, JSONObject) -> Boolean,
    private val refreshSandboxes: (String) -> Unit = {},
    private val later: (Long, () -> Unit) -> Unit = { _, _ -> },
    /**
     * Asks [host]'s bridge for a `sync`. A connected bridge sends `pause.state`
     * only at a sync and after an operation that succeeded, never after an
     * `error` (enclos `src/bridge/server.rs`, begin_pause and `Sync`).
     */
    private val resync: (String) -> Unit = {},
) {
    val states = mutableStateMapOf<String, HostPauseState>()
    private val hostCapabilities = mutableStateMapOf<String, Set<String>>()
    val inFlight = mutableStateMapOf<String, PauseInFlight>()
    val notices = mutableStateMapOf<String, PauseNotice>()
    val notAllowed = mutableStateMapOf<String, Boolean>()

    /** Hosts whose state this client asked for again and has not received yet (observed by the block). */
    private val refreshing = mutableStateMapOf<String, Unit>()

    /**
     * Requests whose connection ended before their answer, by request id. The
     * bridge answers the device rather than the connection, so their
     * `pause.result` or `error` can arrive on the next connection.
     */
    private val unanswered = mutableMapOf<String, PauseInFlight>()

    /**
     * The host's revision when a resume did not start, by `host/sandbox`: a
     * paused row at another revision is newer than the failure, and ends it.
     */
    private val failedAt = mutableMapOf<String, Long?>()

    /**
     * The request that paused or resumed a sandbox, by host, while the state
     * held shows its answer ahead of the host's own (`settling`): should the
     * sync asked for then bring no state, it may have acted, never "Nothing
     * was changed".
     */
    private val settlingAfter = mutableMapOf<String, PauseInFlight>()

    fun hasBothCapabilities(host: String): Boolean {
        val caps = hostCapabilities[host].orEmpty()
        return PAUSE_CAPABILITY in caps && PAUSE_SUBSET_CAPABILITY in caps
    }

    fun canControl(host: String): Boolean =
        connected(host) && hasBothCapabilities(host) && notAllowed[host] != true

    fun isPaused(host: String, sandbox: String): Boolean {
        val state = states[host] ?: return false
        if (state.unreadable) return false
        val row = state.row(sandbox) ?: return false
        return !row.unreadable && row.paused
    }

    fun isUnreadable(host: String, sandbox: String): Boolean {
        val state = states[host] ?: return false
        return state.unreadable || state.row(sandbox)?.unreadable == true
    }

    /** Whether this client asked [host] for its state again and is still waiting for it. */
    fun isRefreshing(host: String): Boolean = refreshing.containsKey(host)

    fun authenticated(host: String, capabilities: Set<String>) {
        // A connection that replaced another without ending it: its request
        // may still be answered here, like one whose connection ended.
        inFlight.remove(host)?.let { unanswered[it.requestId] = it }
        states.remove(host)
        notAllowed.remove(host)
        refreshing.remove(host)
        settlingAfter.remove(host)
        hostCapabilities[host] = capabilities
        if (PAUSE_CAPABILITY !in capabilities) {
            clearNotices(host)
            dropUnanswered(host)
        }
    }

    fun ended(host: String) {
        hostCapabilities.remove(host)
        states.remove(host)
        notAllowed.remove(host)
        refreshing.remove(host)
        settlingAfter.remove(host)
        val pending = inFlight.remove(host)
        clearNotices(host)
        if (pending != null) {
            unanswered[pending.requestId] = pending
            notices["${pending.host}/${pending.sandbox}"] = PauseNotice.Disconnected(pending.action)
        }
    }

    fun forget(host: String) {
        hostCapabilities.remove(host)
        states.remove(host)
        inFlight.remove(host)
        notAllowed.remove(host)
        refreshing.remove(host)
        settlingAfter.remove(host)
        dropUnanswered(host)
        clearNotices(host)
    }

    fun pause(host: String, sandbox: String): Boolean = submit(host, sandbox, PauseAction.Pause)

    fun resume(host: String, sandbox: String): Boolean = submit(host, sandbox, PauseAction.Resume)

    /**
     * Sends one request. None goes out while another is in flight on the host
     * (the bridge runs one at a time and would answer `conflict`), nor while
     * the host's state is being read again: the revision held is not the
     * host's.
     */
    private fun submit(host: String, sandbox: String, action: PauseAction): Boolean {
        if (!canControl(host)) return false
        if (inFlight[host] != null) return false
        if (isRefreshing(host)) return false
        val current = states[host]
        if (current != null && (current.unreadable || current.settling || current.row(sandbox)?.unreadable == true)) return false
        val revision = current?.revision
        val request = if (action == PauseAction.Pause) pauseRequest(sandbox, revision) else resumeRequest(sandbox, revision)
        val id = request.getString("id")
        val key = "$host/$sandbox"
        notices.remove(key)
        val pending = PauseInFlight(requestId = id, host = host, sandbox = sandbox, action = action)
        inFlight[host] = pending
        if (!send(host, request)) {
            inFlight.remove(host)
            notices[key] = PauseNotice.Disconnected(action)
            return false
        }
        // Never given up while connected: past the bridge's documented waits it
        // may have acted, so the host's state is read again and the request
        // stays this host's one operation until its answer or the connection's end.
        later(PAUSE_SLOW_MS) {
            val still = inFlight[host]
            if (still != null && still.requestId == id && !still.slow) {
                inFlight[host] = still.copy(slow = true)
                refresh(host)
            }
        }
        return true
    }

    /** Consumes `pause.state`, `pause.result`, and correlated `error` frames. */
    fun received(host: String, m: JSONObject): Boolean = when (m.optString("type")) {
        "pause.state" -> {
            val parsed = parsePauseState(m)
            states[host] = parsed
            refreshing.remove(host)
            settlingAfter.remove(host)
            val prefix = "$host/"
            notices.entries.filter { it.key.startsWith(prefix) }.toList().forEach { (key, notice) ->
                val sandbox = key.removePrefix(prefix)
                val row = parsed.row(sandbox)?.takeUnless { parsed.unreadable || it.unreadable }
                val readable = !parsed.unreadable && parsed.row(sandbox)?.unreadable != true
                val clear = when (notice) {
                    // The revision is the host's again: a retry may go.
                    is PauseNotice.Conflict -> true
                    // Settled by a state the phone can read; an unreadable one settles nothing.
                    is PauseNotice.Disconnected,
                    is PauseNotice.Uncertain,
                    -> readable
                    is PauseNotice.ResumedByThisDevice -> row?.paused == true
                    is PauseNotice.WouldNotStop -> row != null && (row.paused || row.state != "running")
                    // `why: would_not_start` sits on a row that is not paused,
                    // often in the `running` lifecycle state (enclos
                    // `derive_sandbox`): only another reason ends it, or a
                    // paused row at a revision newer than the failure.
                    is PauseNotice.WouldNotStart -> row != null &&
                        if (row.paused) parsed.revision != failedAt[key] else row.why != "would_not_start"
                    is PauseNotice.NotFound -> false
                }
                if (clear) notices.remove(key)
            }
            true
        }
        "pause.result" -> {
            val of = m.optString("of")
            val late = inFlight[host]?.requestId != of
            val pending = answered(host, of)
            if (pending != null) {
                val parsed = parsePauseResult(m)
                val key = "$host/${pending.sandbox}"
                val row = parsed.sandboxes.firstOrNull { it.sandbox == pending.sandbox }
                when (val outcome = if (parsed.unreadable) null else row?.outcome) {
                    "would_not_stop" -> notices[key] = PauseNotice.WouldNotStop
                    "would_not_start" -> if (!(late && readSince(host, pending.sandbox, parsed.revision))) {
                        notices[key] = PauseNotice.WouldNotStart
                        failedAt[key] = parsed.revision
                    }
                    "resumed", "paused", "nothing_to_pause", "nothing_to_resume", "left_as_it_was" -> {
                        if (outcome == "resumed") notices[key] = PauseNotice.ResumedByThisDevice else notices.remove(key)
                        acted(host, pending, parsed, outcome, late)
                    }
                    // It ran, and its answer does not say what it did.
                    else -> uncertain(host, key, pending.action)
                }
            }
            // A result for no request of this device's is still a pause frame.
            true
        }
        "error" -> {
            val of = m.optString("of")
            val late = inFlight[host]?.requestId != of
            val pending = answered(host, of)
            if (pending == null) {
                false
            } else {
                val key = "$host/${pending.sandbox}"
                when (m.optString("code")) {
                    "conflict" -> {
                        notices[key] = PauseNotice.Conflict
                        refresh(host)
                    }
                    "not_found" -> {
                        notices[key] = PauseNotice.NotFound
                        refreshSandboxes(host)
                    }
                    "not_allowed" -> {
                        notAllowed[host] = true
                        notices.remove(key)
                    }
                    "operation_failed" -> {
                        if (pending.action == PauseAction.Pause) {
                            notices[key] = PauseNotice.WouldNotStop
                        } else if (!(late && readSince(host, pending.sandbox, revision = null))) {
                            // An `error` carries no revision: a late one cannot be
                            // ordered against the state read since.
                            failedAt[key] = states[host]?.takeUnless { it.unreadable }?.revision
                            notices[key] = PauseNotice.WouldNotStart
                        }
                        // Also sent when the work ran and the lock could not be
                        // taken after it: the host's state says which.
                        refresh(host)
                    }
                    else -> uncertain(host, key, pending.action)
                }
                true
            }
        }
        else -> false
    }

    /**
     * [host]'s sync ended. When the sync this client asked for brought no
     * `pause.state` (the host could not read its state, or it did not fit one
     * message), nothing is refreshing any more and the notices stop saying
     * so; the state held is no longer the host's, so it reads unreadable and
     * no request goes at its revision until the host sends its state again.
     * A pause or resume whose answer that state was showing may have acted.
     */
    fun synced(host: String) {
        val acting = settlingAfter.remove(host)
        if (refreshing.remove(host) != null) {
            states[host] = unreadableHostState()
            if (acting != null) notices["$host/${acting.sandbox}"] = PauseNotice.Uncertain(acting.action)
        }
        val prefix = "$host/"
        notices.entries.filter { it.key.startsWith(prefix) }.toList().forEach { (key, notice) ->
            when (notice) {
                is PauseNotice.Conflict -> notices.remove(key)
                // Reconnected, and the sync brought no state to settle it.
                is PauseNotice.Disconnected -> if (connected(host)) notices[key] = PauseNotice.Uncertain(notice.action)
                else -> Unit
            }
        }
    }

    /** The request [of] answers on [host], no longer waiting for its answer; null for none of this device's. */
    private fun answered(host: String, of: String): PauseInFlight? {
        if (of.isBlank()) return null
        val pending = inFlight[host]
        if (pending != null && pending.requestId == of) {
            inFlight.remove(host)
            return pending
        }
        val late = unanswered[of]?.takeIf { it.host == host } ?: return null
        unanswered.remove(of)
        return late
    }

    /**
     * The host answered [pending] with an [outcome] that ran. Its `pause.state`
     * follows (never after an `error`), but may not come (the host could not
     * read its state, or the broadcast's read failed or did not fit): until it
     * does, the state held shows what the answer says, from the host-wide
     * `paused`, `partly` and the sandbox's row, and holds every request back,
     * never showing the state from before it. It also asks for the host's
     * state ([refresh], once at a time), so the hold ends whether or not the
     * broadcast comes: on the next `pause.state`, or, when the sync brings
     * none, in [synced]'s unreadable state.
     *
     * The state held is left as it is only on proof that it already follows
     * the answer: read at the answer's revision, or at a later one, with the
     * sandbox's row reading as the outcome leaves it. Revision 0 proves
     * nothing: it is both a host with no pause record and the host's answer
     * when it could not read its state after the work (enclos
     * `src/bridge/pausing.rs` `map_host_pause_read`), after which no
     * `pause.state` comes.
     */
    private fun acted(host: String, pending: PauseInFlight, result: PauseResult, outcome: String, late: Boolean) {
        val key = "$host/${pending.sandbox}"
        val cached = states[host]
        if (cached?.unreadable == true) {
            // Nothing held to update; it acted, so never "Nothing was changed".
            if (outcome == "paused" || outcome == "resumed") uncertain(host, key, pending.action)
            return
        }
        val held = cached?.row(pending.sandbox)
        val agreed = agrees(held, outcome)
        val ordered = result.revision != 0L
        if (cached != null && ordered) {
            // A state read since the work, newer than the answer.
            if (cached.revision > result.revision) return
            // Already the host's state after it.
            if (cached.revision == result.revision && agreed) return
        }
        if (cached != null && !ordered && late && !agreed) {
            // An answer from an earlier connection that cannot be ordered
            // against the state read since: neither is shown as settled.
            uncertain(host, key, pending.action)
            return
        }
        val base = cached ?: HostPauseState(
            paused = result.paused,
            partly = result.partly,
            waiting = null,
            since = null,
            by = null,
            revision = result.revision,
            sandboxes = emptyMap(),
        )
        states[host] = base.copy(
            paused = result.paused,
            partly = result.partly,
            revision = result.revision,
            sandboxes = base.sandboxes + (pending.sandbox to rowAfter(pending.sandbox, outcome, held)),
            settling = true,
        )
        if (outcome == "paused" || outcome == "resumed") settlingAfter[host] = pending else settlingAfter.remove(host)
        refresh(host)
    }

    /**
     * Whether a late failed start of [sandbox] (the answer to a request from an
     * earlier connection, at [revision]; null for an `error`, which carries
     * none) is overtaken by the state read since on [host]: that state is
     * readable, newer than the answer or not orderable against it (revision
     * 0, or none), and its row does not read as a failed start (a paused row,
     * or one with another `why`). That row is shown, not the failure.
     */
    private fun readSince(host: String, sandbox: String, revision: Long?): Boolean {
        val held = states[host]?.takeUnless { it.unreadable } ?: return false
        val row = held.row(sandbox)?.takeUnless { it.unreadable } ?: return false
        val older = revision == null || revision == 0L || held.revision > revision
        return older && (row.paused || row.why != "would_not_start")
    }

    private fun uncertain(host: String, key: String, action: PauseAction) {
        notices[key] = PauseNotice.Uncertain(action)
        refresh(host)
    }

    /** Asks for the host's state again, once at a time. */
    private fun refresh(host: String) {
        if (isRefreshing(host)) return
        refreshing[host] = Unit
        resync(host)
    }

    private fun dropUnanswered(host: String) {
        unanswered.entries.removeAll { it.value.host == host }
    }

    private fun clearNotices(host: String) {
        val prefix = "$host/"
        notices.keys.filter { it.startsWith(prefix) }.forEach { notices.remove(it) }
        failedAt.keys.removeAll { it.startsWith(prefix) }
    }

    companion object {
        /**
         * When a request has outlasted the bridge's documented waits: up to
         * 10 s for the state lock, then about a minute to take it again after
         * the work, about two in all on a resume (enclos `docs/protocol.md`,
         * "Partial failures"; `src/state/mod.rs` `Wait::Command`), plus the
         * work itself.
         */
        internal const val PAUSE_SLOW_MS = 180_000L
    }
}

/** Button spec for the sandbox pause block. */
internal data class PauseBlockButton(
    val label: String,
    val enabled: Boolean,
    val action: PauseAction,
)

/** Pure view-model for the sandbox page's pause block. Null means render nothing new. */
internal data class SandboxPauseBlockState(
    val heading: String,
    val headingDescription: String,
    val stateLine: String,
    val button: PauseBlockButton? = null,
    val notice: String? = null,
)

/**
 * Pure projection of the sandbox pause block for every state in the approved table.
 */
internal fun sandboxPauseBlock(
    host: String,
    sandbox: String,
    connected: Boolean,
    hasBothCapabilities: Boolean,
    notAllowed: Boolean,
    hostState: HostPauseState?,
    listedState: String?,
    hasRuntime: Boolean,
    inFlight: PauseInFlight?,
    notice: PauseNotice?,
    refreshing: Boolean = false,
): SandboxPauseBlockState? {
    val heading = "PAUSE ${sandbox.uppercase(Locale.ROOT)}"
    val headingDescription = "Pause $sandbox"
    val canControl = connected && hasBothCapabilities && !notAllowed
    val row = hostState?.row(sandbox)
    val thisInFlight = inFlight?.takeIf { it.sandbox == sandbox }
    val otherInFlight = inFlight != null && inFlight.sandbox != sandbox
    // No request goes while another runs on the host, its state is read
    // again, or the host's answer is shown ahead of its state.
    val canSend = !otherInFlight && !refreshing && hostState?.settling != true

    fun mayHaveReached(action: PauseAction, refreshingNow: Boolean): String =
        "The ${if (action == PauseAction.Pause) "pause" else "resume"} may have reached $host." +
            if (refreshingNow) " Refreshing…" else ""

    // This device's request in flight, whatever the host's state says meanwhile.
    val pendingButton: PauseBlockButton? = thisInFlight?.takeIf { canControl }?.let {
        PauseBlockButton(if (it.action == PauseAction.Pause) "Pausing…" else "Resuming…", enabled = false, action = it.action)
    }

    // A request of this device's that may have acted without saying how.
    val unsettled: PauseAction? = when (notice) {
        is PauseNotice.Uncertain -> notice.action
        is PauseNotice.Disconnected -> notice.action
        else -> null
    }

    if (!connected) {
        return SandboxPauseBlockState(
            heading = heading,
            headingDescription = headingDescription,
            stateLine = "Connect to $host to see whether $sandbox is paused.",
            button = null,
            notice = (notice as? PauseNotice.Disconnected)?.let { mayHaveReached(it.action, refreshingNow = true) },
        )
    }

    if (hostState?.unreadable == true || row?.unreadable == true) {
        // During or after a request that may have acted, never claim nothing
        // changed; one in flight keeps its disabled `Pausing…` / `Resuming…`.
        return SandboxPauseBlockState(
            heading = heading,
            headingDescription = headingDescription,
            stateLine = if (unsettled != null || thisInFlight != null) {
                "$host could not tell whether $sandbox is paused."
            } else {
                "$host could not tell whether $sandbox is paused. Nothing was changed."
            },
            button = pendingButton,
            notice = when {
                thisInFlight?.slow == true -> mayHaveReached(thisInFlight.action, refreshing)
                thisInFlight != null -> null
                else -> unsettled?.let { mayHaveReached(it, refreshing) }
            },
        )
    }

    /** A notice about this device's last request, over the block's own. */
    val requestNotice: String? = when {
        thisInFlight?.slow == true -> mayHaveReached(thisInFlight.action, refreshing)
        thisInFlight != null -> null
        notice is PauseNotice.Conflict -> "$host's state changed since you looked. Refreshing…"
        notice is PauseNotice.NotFound -> "$sandbox is no longer listed on $host."
        unsettled != null -> mayHaveReached(unsettled, refreshing || notice is PauseNotice.Disconnected)
        else -> null
    }

    val isPaused = row?.paused ?: (listedState == "paused")

    if (!hasBothCapabilities && !notAllowed) {
        return if (isPaused) {
            SandboxPauseBlockState(
                heading = heading,
                headingDescription = headingDescription,
                stateLine = "$sandbox is paused. Its runtime is stopped.",
                button = null,
                notice = null,
            )
        } else {
            null
        }
    }

    val effectiveState = row?.state ?: listedState
    val isStopped = !isPaused && (!hasRuntime || (effectiveState != null && effectiveState != "running"))

    if (thisInFlight == null && (notice is PauseNotice.WouldNotStop || (!isPaused && row?.why == "would_not_stop"))) {
        return SandboxPauseBlockState(
            heading = heading,
            headingDescription = headingDescription,
            stateLine = "Still running · $sandbox could not be paused.",
            button = if (canControl) PauseBlockButton("Pause every agent in $sandbox", enabled = canSend, action = PauseAction.Pause) else null,
            notice = requestNotice ?: "$host could not stop $sandbox. Pausing again tries it. The rest of $host is unaffected.",
        )
    }

    // `why: would_not_start` is only ever on a row that is not paused, whatever
    // its lifecycle word (enclos `derive_sandbox`, protocol.md): the host's
    // own durable reason, after a reconnect or on another device too.
    if (thisInFlight == null && (notice is PauseNotice.WouldNotStart || (!isPaused && row?.why == "would_not_start"))) {
        return SandboxPauseBlockState(
            heading = heading,
            headingDescription = headingDescription,
            stateLine = "Still stopped · $sandbox did not start.",
            button = if (canControl) PauseBlockButton("Resume every agent in $sandbox", enabled = canSend, action = PauseAction.Resume) else null,
            notice = requestNotice ?: "Resuming again tries it. The rest of $host stays paused.",
        )
    }

    if (isPaused) {
        val button = if (!canControl) {
            null
        } else {
            when (thisInFlight?.action) {
                PauseAction.Resume -> PauseBlockButton("Resuming…", enabled = false, action = PauseAction.Resume)
                PauseAction.Pause -> PauseBlockButton("Pausing…", enabled = false, action = PauseAction.Pause)
                null -> PauseBlockButton("Resume every agent in $sandbox", enabled = canSend, action = PauseAction.Resume)
            }
        }
        val noticeText = when {
            requestNotice != null -> requestNotice
            thisInFlight != null -> null
            hostState?.paused == true -> "The rest of $host stays paused; the host's page resumes all of it."
            hostState?.partly == true -> "The rest of $host keeps running either way."
            else -> null
        }
        return SandboxPauseBlockState(
            heading = heading,
            headingDescription = headingDescription,
            stateLine = "$sandbox is paused. Its runtime is stopped.",
            button = button,
            notice = noticeText,
        )
    }

    if (isStopped) {
        return SandboxPauseBlockState(
            heading = heading,
            headingDescription = headingDescription,
            stateLine = "$sandbox is stopped. There is nothing running to pause.",
            // Stopping is what a pause does first: the request in flight stays shown.
            button = pendingButton,
            notice = if (thisInFlight != null) requestNotice else requestNotice ?: "The rest of $host is unaffected.",
        )
    }

    val button = if (!canControl) {
        null
    } else {
        when (thisInFlight?.action) {
            PauseAction.Pause -> PauseBlockButton("Pausing…", enabled = false, action = PauseAction.Pause)
            PauseAction.Resume -> PauseBlockButton("Resuming…", enabled = false, action = PauseAction.Resume)
            null -> PauseBlockButton("Pause every agent in $sandbox", enabled = canSend, action = PauseAction.Pause)
        }
    }
    val noticeText = if (requestNotice != null || thisInFlight != null) {
        requestNotice
    } else {
        when (notice) {
            is PauseNotice.ResumedByThisDevice -> {
                val others = hostState?.otherPausedCount(sandbox) ?: 0
                if (others > 0) {
                    val suffix = if (others == 1) "1 sandbox stays paused." else "$others sandboxes stay paused."
                    "Resumed · $sandbox runs again, $suffix"
                } else {
                    null
                }
            }
            else -> null
        }
    }
    return SandboxPauseBlockState(
        heading = heading,
        headingDescription = headingDescription,
        stateLine = "Running · nothing of $sandbox is paused.",
        button = button,
        notice = noticeText,
    )
}

/** Formats a sandbox's last-day usage for the pause confirmation dialog; null when none or zero. */
internal fun sandboxLastDayUsageText(recent: RecentUsage?, sandbox: String): String? {
    if (recent == null) return null
    val prefix = "$sandbox/"
    val rows = recent.agents.filterKeys { it.startsWith(prefix) }.values
    if (rows.isEmpty()) return null
    val sum = rows.fold(UsageTotal()) { acc, row -> acc + row.total }
    return when {
        sum.tokens.counted && sum.tokens.total > 0L -> "${tokensText(sum.tokens.total)} tokens"
        sum.calls > 0L -> if (sum.calls == 1L) "1 call" else "${sum.calls} calls"
        else -> null
    }
}

/**
 * Builds the paragraphs of the pause confirmation dialog in the approved order.
 * [answeringNow] are the labels of the sandbox's agents answering now: the
 * approved paragraph (board B frame 14) names exactly one, so with none or
 * several it is left out and the first paragraph's "including any answer being
 * written" stands alone. The waiting line's singular form (frame 14) is drawn
 * for one question only; every other mix keeps the plural line.
 */
internal fun pauseConfirmParagraphs(
    host: String,
    sandbox: String,
    agentCount: Int,
    lastDayUsage: String?,
    waitingQuestions: Int,
    waitingHeldTasks: Int,
    answeringNow: List<String> = emptyList(),
): List<String> {
    val agentsClause = if (agentCount == 1) "1 agent runs" else "$agentCount agents run"
    val usageClause = if (lastDayUsage != null) ", and they used $lastDayUsage in the last 24 hours" else ""
    val paragraphs = mutableListOf(
        "$agentsClause in $sandbox$usageClause. Pausing stops the runtime of $sandbox now, including any answer being written. The rest of $host keeps running and keeps spending.",
        "Its files stay on $host: a pause does not write into any sandbox home. A question an agent is waiting on stops with it.",
        "Until the next update, $host can still start $sandbox again.",
    )
    answeringNow.singleOrNull()?.let { agent ->
        paragraphs += "$agent is answering now. Pausing stops that answer."
    }
    val waitingParts = listOfNotNull(
        waitingQuestions.takeIf { it > 0 }?.let { if (it == 1) "1 question" else "$it questions" },
        waitingHeldTasks.takeIf { it > 0 }?.let { if (it == 1) "1 held task" else "$it held tasks" },
    )
    if (waitingParts.isNotEmpty()) {
        val consequence = if (waitingQuestions == 1 && waitingHeldTasks == 0) {
            "Pausing does not answer it, and it stops with $sandbox."
        } else {
            "Pausing does not answer them."
        }
        paragraphs += "Waiting for you in $sandbox: ${waitingParts.joinToString(" and ")}. $consequence"
    }
    return paragraphs
}

/**
 * Sandbox-level status override for an agent row in the Agents list and
 * sandbox page. `not known` where the host cannot tell: the phone is away from
 * it, or its state is unreadable (board D panels 9 and 10); never a stale word
 * or a current activity the phone cannot hear.
 */
internal fun sandboxAgentRowStatus(
    hostState: HostPauseState?,
    listedState: String?,
    sandbox: String,
    connected: Boolean = true,
): String? {
    if (!connected) return "not known"
    if (hostState?.unreadable == true) return "not known"
    val row = hostState?.row(sandbox)
    if (row != null) {
        return when {
            row.unreadable -> "not known"
            row.paused -> "paused"
            // Its runtime's services are not installed again: never reads running.
            row.why == "would_not_start" -> "stopped"
            row.state != "running" -> "stopped"
            else -> null
        }
    }
    return when {
        listedState == "paused" -> "paused"
        listedState != null && listedState != "running" -> "stopped"
        else -> null
    }
}

/**
 * The State row of a sandbox's page: `paused` when the host's `pause.state`
 * says so, `stopped` for a resume that did not start (the lifecycle word may
 * still be `running`), `not known` when the phone is away from the host or
 * the host cannot read its state (board D panels 9 and 10), otherwise the
 * lifecycle word of the host's pause row, as the pause block reads it, or
 * the host's listed word when it has no row.
 */
internal fun sandboxStateWord(hostState: HostPauseState?, listedState: String?, sandbox: String, connected: Boolean = true): String? {
    if (!connected) return "not known"
    if (hostState?.unreadable == true || hostState?.row(sandbox)?.unreadable == true) return "not known"
    val row = hostState?.row(sandbox)
    return when {
        row?.paused == true -> "paused"
        row?.why == "would_not_start" -> "stopped"
        else -> row?.state ?: listedState
    }
}

/** Sandbox heading's note in the Agents list: `paused · <runtime version>` when paused. */
internal fun sandboxHeadingNote(sandbox: Sandbox, paused: Boolean): String {
    val runtime = runtimeLine(sandbox)
        ?.let { if (sandbox.update != null) "$it · update available" else it }
    return when {
        paused && runtime != null -> "paused · $runtime"
        paused -> "paused"
        else -> runtime ?: "No runtime installed"
    }
}

/** Notice shown on an agent's page when its sandbox is paused. */
internal fun agentPausedNotice(sandbox: String): String =
    "$sandbox is paused. Its runtime is stopped."

/**
 * What an agent's page shows of its sandbox's pause (v3
 * render-agent-page-subset): the notice under its name, `State` in Runs on,
 * and whether its activity line, wave and working ring show.
 */
internal data class AgentPagePause(val notice: String?, val state: String?, val showsWork: Boolean)

/**
 * A paused sandbox runs nothing: an activity the phone still holds from before
 * the pause is not shown as work. Paused only as the sandbox page's State row
 * says it ([sandboxStateWord]): never from a word cached while away from the host.
 */
internal fun agentPagePause(hostState: HostPauseState?, listedState: String?, sandbox: String, connected: Boolean): AgentPagePause =
    if (sandboxStateWord(hostState, listedState, sandbox, connected) == "paused") {
        AgentPagePause(notice = agentPausedNotice(sandbox), state = "paused", showsWork = false)
    } else {
        AgentPagePause(notice = null, state = null, showsWork = true)
    }
