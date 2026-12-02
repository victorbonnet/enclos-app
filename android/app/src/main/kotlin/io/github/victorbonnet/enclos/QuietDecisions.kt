package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject

/**
 * Quiet held decisions (enclos ADR 0080, accepted; `docs/protocol.md`, Negotiated decision
 * snapshots). The device opts in by naming [HELD_TASK_DECISIONS] in its `auth`; a host that
 * supports them names it in `authenticated` (to its person only). On such a host the runtime's
 * snapshot source reports ownership and freshness. Conversation-message answers use a separate
 * bridge capability. The host schedules reminders, and the app displays the reported facts.
 */
internal const val HELD_TASK_DECISIONS = "held_task_decisions"

/** The host answers `feature_progress.get` (the host's person only). */
internal const val FEATURE_PROGRESS_GET = "feature_progress.get"

/** The key of [card]'s Needs you row ([OpenItem.key]). */
internal fun heldItemKey(card: HeldTask): String = "${card.host}/held_task/${card.agent}/${card.task}"

private val AVAILABILITIES = setOf("current", "stale", "unsupported", "unknown")

/**
 * An `availability` as the protocol reads it: one of the four words, an unrecognized value as
 * `unknown`; null when the field is absent (an older bridge, or a legacy card).
 */
internal fun availabilityOf(json: JSONObject, key: String = "availability"): String? {
    if (!json.has(key) || json.isNull(key)) return null
    val value = json.opt(key) as? String ?: return "unknown"
    return value.takeIf { it in AVAILABILITIES } ?: "unknown"
}

/** A nonnegative integer field, or null when absent or of another type. */
internal fun epochOf(json: JSONObject, key: String): Long? = when (val v = json.opt(key)) {
    is Int -> v.toLong().takeIf { it >= 0 }
    is Long -> v.takeIf { it >= 0 }
    else -> null
}

/**
 * A hold's source episode: its stable opaque id and trusted start. Read leniently, as the host
 * does: one that is not a valid object is no episode (unverified), never a refused item.
 */
data class HoldEpisode(val id: String, val startedAt: Long, val reminderEligible: Boolean = false) {
    fun json(): JSONObject = JSONObject().put("id", id).put("started_at", startedAt).put("reminder_eligible", reminderEligible)

    companion object {
        fun from(value: Any?): HoldEpisode? {
            val json = value as? JSONObject ?: return null
            val id = json.opt("id") as? String ?: return null
            if (id.isEmpty() || id.toByteArray().size > 128 || Visible.hasHidden(id) || id.any(Char::isISOControl)) return null
            val started = epochOf(json, "started_at")?.takeIf { it >= 1 } ?: return null
            val eligible = json.opt("reminder_eligible")
            if (eligible != null && eligible !is Boolean) return null
            return HoldEpisode(id, started, eligible == true)
        }
    }
}

/** Who a held item waits on, as the host's index says. */
enum class WaitsOn(val wire: String) {
    Person("person"), Team("team"), Unknown("unknown");

    companion object {
        /**
         * A `held_task` item's `waits_on`. From a snapshot source (the item carries
         * `availability`), anything but `person` or `team` is unknown: an absent or garbled field
         * never claims the person. From an older bridge (no `availability`), only `team` reads as
         * team and the rest as the person, as before.
         */
        fun of(value: Any?, snapshot: Boolean): WaitsOn = when (value) {
            "team" -> Team
            "person" -> Person
            "unknown" -> Unknown
            else -> if (snapshot) Unknown else Person
        }
    }
}

/** What `held_tasks.status` said of one agent's held decisions on its host. */
data class HoldStatus(
    val availability: String,
    val observedAt: Long? = null,
    val truncated: Boolean = false,
    val episodes: Boolean = false,
    val reminders: Boolean = false,
    /** Resume of snapshot cards; absent (an older bridge) reads as unavailable. */
    val resume: Boolean = false,
) {
    companion object {
        /** The status a `held_tasks.status` carries; null when it cannot be read. */
        fun from(m: JSONObject): HoldStatus? {
            val availability = availabilityOf(m) ?: return null
            // ADR 0081: source-advertised answer_forms do not enable device actions.
            return HoldStatus(
                availability = availability,
                observedAt = epochOf(m, "observed_at"),
                truncated = m.opt("truncated") == true,
                episodes = m.opt("episodes") == true,
                reminders = m.opt("reminders") == true,
                resume = m.opt("resume") == true,
            )
        }
    }
}

/**
 * Whether a snapshot card may offer the existing conversation answer and Resume. [why] explains
 * a snapshot that does not currently establish a person-directed hold. A legacy card has no gate.
 */
data class QuietGate(val answer: Boolean, val resume: Boolean, val why: String?)

/**
 * The per-agent `held_tasks.status` of quiet hosts, and the gate of their held cards. A status is
 * asked for only on a live connection to a host that advertises [HELD_TASK_DECISIONS], on the
 * person's request (a sheet opened, Refresh) or when a sync ends; it is never asked again on its own.
 */
class QuietDecisions(
    private val send: (String, JSONObject) -> Boolean,
    private val connected: (String) -> Boolean,
    /** Whether [host]'s last `authenticated` listed [HELD_TASK_DECISIONS]. */
    private val supported: (String) -> Boolean,
) {
    val statuses = mutableStateMapOf<AgentKey, HoldStatus>()
    /** Agents a status request is out for. */
    val asking = mutableStateMapOf<AgentKey, Boolean>()
    private val requests = mutableMapOf<String, AgentKey>()

    /** Whether [host] projects quiet decisions to this phone. */
    fun quiet(host: String): Boolean = supported(host)

    /** Asks [host] for [agent]'s status; false when it was not sent (no live quiet connection, or one already out). */
    fun refresh(host: String, agent: String): Boolean {
        val key = AgentKey(host, agent)
        if (!supported(host) || !connected(host) || asking[key] == true) return false
        val request = message("held_tasks.status", "agent" to agent)
        val id = request.getString("id")
        requests[id] = key
        asking[key] = true
        if (!send(host, request)) {
            requests.remove(id)
            asking.remove(key)
            return false
        }
        return true
    }

    /** A `held_tasks.status`, or an `error` answering one, from [host]; whether it was one of this client's. */
    fun received(host: String, m: JSONObject): Boolean {
        val of = m.optString("of")
        val key = requests[of]?.takeIf { it.host == host } ?: return false
        when (m.optString("type")) {
            "held_tasks.status" -> {
                requests.remove(of)
                asking.remove(key)
                // The reply names the agent asked about; another agent's never fills this one.
                if (m.opt("agent") != key.name) return true
                val status = HoldStatus.from(m)
                if (status == null) statuses.remove(key) else statuses[key] = status
            }
            "error" -> {
                requests.remove(of)
                asking.remove(key)
                // Not found, or not allowed: nothing is known, so nothing is enabled.
                statuses[key] = HoldStatus("unknown")
            }
            else -> return false
        }
        return true
    }

    /** A new connection to [host]: what an earlier one said is rechecked, never carried over. */
    fun authenticated(host: String) = clear(host)

    /** [host]'s connection ended: no status is current without it. */
    fun ended(host: String) = clear(host)

    fun forget(host: String) = clear(host)

    private fun clear(host: String) {
        requests.entries.removeAll { it.value.host == host }
        asking.keys.filter { it.host == host }.forEach(asking::remove)
        statuses.keys.filter { it.host == host }.forEach(statuses::remove)
    }

    /**
     * The gate of [card], whose Needs you row is [item] (null when there is none: a team wait, a
     * dismissed reminder, or a card read from its conversation). Null for a legacy card, which keeps
     * its existing answer and Resume paths: a host that is not quiet, or an item without
     * `availability` (the host keeps it as a legacy report), or an agent whose status says the
     * source is `unsupported`.
     */
    fun gate(card: HeldTask, item: OpenItem?, indexFresh: Boolean): QuietGate? {
        if (!supported(card.host)) return null
        val status = statuses[AgentKey(card.host, card.agent)]
        if (item != null && item.availability == null) return null
        if (item == null && status?.availability == "unsupported") return null
        return quietGate(card, item, status, indexFresh)
    }
}

/**
 * Snapshot freshness and ownership constrain the existing conversation answer. An episode
 * belongs to reminder scheduling. Resume also needs an explicit grant in the agent's status.
 */
internal fun quietGate(card: HeldTask, item: OpenItem?, status: HoldStatus?, indexFresh: Boolean): QuietGate {
    val host = card.host
    val why = when {
        item == null -> "$host did not report this hold as waiting on you."
        item.waitsOn == WaitsOn.Unknown -> "$host did not report who this hold is waiting on. Refresh to check the current state."
        item.waitsOn != WaitsOn.Person -> "$host reports this hold as the team's."
        status == null -> "Checking this hold with $host…"
        status.availability == "unsupported" -> "This agent's runtime does not report held decisions."
        !indexFresh || item.version != "held:${card.revision}" ||
            item.availability != "current" || status.availability != "current" ->
            "Last known state. Refresh to check it with $host."
        else -> null
    }
    return QuietGate(answer = why == null, resume = why == null && status?.resume == true, why = why)
}
