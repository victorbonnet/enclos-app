package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject

/** Requests keep their original controls and authority; this is only their inbox index. */
data class OpenItem(
    val host: String, val id: String, val kind: String, val agent: String?,
    val conversation: String?, val summary: String, val since: Long, val expired: Boolean,
    val version: String = "",
    /** A held task its runtime says waits on the team. */
    val waitsOnTeam: Boolean = false,
    /**
     * A held decision from a snapshot source (enclos ADR 0080): how current the host's last
     * observation is (`current`, `stale`, `unsupported`, `unknown`). Null from an older bridge and
     * on a legacy card, which keep their existing paths.
     */
    val availability: String? = null,
    /** When the source last observed it, in seconds since the Unix epoch, when the host says. */
    val observedAt: Long? = null,
    /** The source's episode; null leaves it unverified, and no conditional answer is offered. */
    val episode: HoldEpisode? = null,
    /** A held task whose source has not established who can act: stays listed, uncertain. */
    val ownershipUnknown: Boolean = false,
) {
    val key get() = "$host/$kind/${agent.orEmpty()}/$id"
    /** Who a held task waits on, as the host's index says; the person for every other kind. */
    val waitsOn: WaitsOn get() = when {
        waitsOnTeam -> WaitsOn.Team
        ownershipUnknown -> WaitsOn.Unknown
        else -> WaitsOn.Person
    }
    fun json() = JSONObject().put("id", id).put("kind", kind).put("agent", agent)
        .put("conversation", conversation).put("summary", summary).put("since", since).put("expired", expired).put("version", version)
        .apply {
            if (kind == "held_task") put("waits_on", waitsOn.wire)
            availability?.let { put("availability", it) }
            observedAt?.let { put("observed_at", it) }
            episode?.let { put("episode", it.json()) }
        }
    companion object {
        fun from(host: String, value: JSONObject): OpenItem {
            val id = value.getString("id")
            val kind = value.getString("kind")
            require(value.isNull("agent") || value.get("agent") is String)
            require(value.isNull("conversation") || value.get("conversation") is String)
            val agent = (value.opt("agent") as? String)?.takeIf { it.isNotBlank() }
            val conversation = (value.opt("conversation") as? String)?.takeIf { it.isNotBlank() }
            val summary = value.getString("summary")
            require(id.isNotBlank() && id.toByteArray().size <= 128 && !Visible.hasHidden(id))
            require(kind in setOf("question", "runtime_approval", "held_task", "policy_request"))
            require(agent == null || (agent.toByteArray().size <= 512 && !Visible.hasHidden(agent)))
            require(conversation == null || (conversation.toByteArray().size <= 128 && !Visible.hasHidden(conversation)))
            require(summary.toByteArray().size <= 1200 && !Visible.hasHidden(summary))
            val version = if (value.has("version")) value.getString("version") else ""
            require(version.toByteArray().size <= 512 && !Visible.hasHidden(version))
            // Snapshot fields ride on held decisions only; a garbled one is unknown, never a refused row.
            val availability = if (kind == "held_task") availabilityOf(value) else null
            val waitsOn = if (kind == "held_task") WaitsOn.of(value.opt("waits_on"), snapshot = availability != null) else WaitsOn.Person
            val rawSince = value.get("since")
            require(rawSince is Long || rawSince is Int)
            require(value.get("expired") is Boolean)
            require(kind == "policy_request" || (agent != null && conversation != null))
            return OpenItem(
                host, id, kind, agent, conversation, summary, (rawSince as Number).toLong().also { require(it >= 0) }, value.getBoolean("expired"), version,
                waitsOnTeam = waitsOn == WaitsOn.Team,
                availability = availability,
                observedAt = if (availability != null) epochOf(value, "observed_at") else null,
                episode = if (availability != null) HoldEpisode.from(value.opt("episode")) else null,
                ownershipUnknown = waitsOn == WaitsOn.Unknown,
            )
        }
    }
}

/** A complete newer snapshot replaces one host atomically, never another host's rows. */
class NeedsYou(
    private val policies: () -> Collection<PolicyRequest> = { emptyList() },
    private val dropped: (String) -> Unit = {},
    private val changed: (String, List<OpenItem>) -> Unit = { _, _ -> },
) {
    val items = mutableStateMapOf<String, OpenItem>()
    val staleHosts = mutableStateMapOf<String, Boolean>()
    val indexedHosts = mutableStateMapOf<String, Boolean>()
    val freshHosts = mutableStateMapOf<String, Boolean>()
    val coveredPolicies = mutableStateMapOf<String, String>()
    private val forgottenConversations = mutableSetOf<ConversationKey>()
    private data class Incoming(val revision: Long, val items: MutableMap<String, OpenItem>, var received: Int = 0)
    private val incoming = mutableMapOf<String, Incoming>()
    private val revisions = mutableMapOf<String, Long>()
    fun restore(rows: List<OpenItem>, hosts: Set<String> = emptySet(), coverage: Map<String, Map<String, String>> = emptyMap(), deleted: Set<ConversationKey> = emptySet()) {
        forgottenConversations.addAll(deleted)
        coverage.forEach { (host, versions) -> versions.forEach { (id, version) -> coveredPolicies["$host/$id"] = version } }
        rows.filterNot { ConversationKey(it.host, it.conversation.orEmpty()) in forgottenConversations }.forEach { items[it.key] = it }
        (hosts + rows.map { it.host }).forEach { indexedHosts[it] = true }
    }
    fun policyCoverage(host: String): Map<String, String> = coveredPolicies.filterKeys { it.startsWith("$host/") }.mapKeys { it.key.removePrefix("$host/") }

    fun dismissed(item: OpenItem) {
        if (items[item.key]?.version == item.version) {
            items.remove(item.key)
            if (item.kind == "policy_request") coveredPolicies["${item.host}/${item.id}"] = item.version
            changed(item.host, items.values.filter { it.host == item.host })
        }
    }
    fun authenticated(host: String, supportsProjection: Boolean = true) {
        revisions.remove(host); incoming.remove(host); freshHosts.remove(host)
        if (!supportsProjection) { indexedHosts.remove(host); staleHosts.remove(host) }
    }
    fun ended(host: String) { incoming.remove(host); freshHosts.remove(host) }
    fun forgetConversation(host: String, conversation: String) {
        forgottenConversations += ConversationKey(host, conversation)
        items.entries.removeAll { it.value.host == host && it.value.conversation == conversation }
        incoming[host]?.items?.entries?.removeAll { it.value.conversation == conversation }
        changed(host, items.values.filter { it.host == host })
    }
    fun forget(host: String) {
        ended(host); revisions.remove(host); staleHosts.remove(host); indexedHosts.remove(host)
        items.entries.removeAll { it.value.host == host }
        coveredPolicies.keys.filter { it.startsWith("$host/") }.forEach(coveredPolicies::remove)
        forgottenConversations.removeAll { it.host == host }
    }
    fun received(host: String, frame: JSONObject): Boolean = try {
        receive(host, frame)
    } catch (error: Exception) {
        dropped("Request snapshot rejected (${error.javaClass.simpleName})")
        incoming.remove(host)
        staleHosts[host] = true
        freshHosts.remove(host)
        false
    }

    private fun receive(host: String, frame: JSONObject): Boolean {
        val rawRevision = frame.get("revision")
        require(rawRevision is Long || rawRevision is Int)
        val revision = (rawRevision as Number).toLong().also { require(it >= 0) }
        require(frame.get("reset") is Boolean && frame.get("complete") is Boolean)
        if (revision <= (revisions[host] ?: -1)) return false
        require(!frame.has("unavailable") || frame.get("unavailable") is Boolean)
        if (frame.optBoolean("unavailable", false)) {
            staleHosts[host] = true; freshHosts.remove(host); incoming.remove(host); revisions[host] = revision
            return false
        }
        val partial = incoming[host]
        if (partial != null && revision < partial.revision) return false
        val snapshot = if (frame.getBoolean("reset")) Incoming(revision, mutableMapOf()).also { incoming[host] = it }
            else partial?.takeIf { it.revision == revision } ?: return false
        val values = frame.getJSONArray("items")
        require(values.length() <= 24)
        snapshot.received += values.length()
        require(snapshot.received <= 8192)
        for (i in 0 until values.length()) {
            val item = try { OpenItem.from(host, values.getJSONObject(i)) } catch (error: Exception) {
                dropped("Request item omitted (${error.javaClass.simpleName})")
                continue
            }
            if (ConversationKey(host, item.conversation.orEmpty()) !in forgottenConversations) snapshot.items[item.key] = item
        }
        if (!frame.getBoolean("complete")) return false
        val complete = snapshot.items.values.toList()
        items.entries.removeAll { it.value.host == host }
        items.putAll(snapshot.items)
        revisions[host] = revision
        staleHosts.remove(host)
        indexedHosts[host] = true; freshHosts[host] = true
        coveredPolicies.keys.filter { it.startsWith("$host/") }.forEach(coveredPolicies::remove)
        policies().filter { it.host == host }.forEach { coveredPolicies[it.key] = policySourceVersion(it) }
        incoming.remove(host)
        changed(host, complete)
        return true
    }
}

/** Invalid optional metadata leaves the readable message alone. */
fun suggestedReplies(value: Any?): List<String> {
    val array = value as? JSONArray ?: return emptyList()
    if (array.length() !in 1..4) return emptyList()
    val replies = (0 until array.length()).map { array.opt(it) as? String ?: return emptyList() }
    if (replies.any { it.isBlank() || it.toByteArray().size > 256 || Visible.hasHidden(it) } || replies.map(Visible::bare).distinct().size != replies.size) return emptyList()
    return replies
}

fun offeredReplies(line: Line, history: List<Line>): List<String> = line.suggestedReplies.takeIf {
    line.from == "agent" && history.none { other -> other.seq > line.seq && other.from != "agent" && !other.status }
}.orEmpty()

/** Policy rows retain the host-resolved target, including while the discovery index catches up. */
fun policySourceVersion(policy: PolicyRequest): String = "policy:${policy.revision}:${policy.state}"

fun attentionCounts(items: Collection<OpenItem>): Map<String, Int> = items.filter { it.agent != null }
    .groupingBy { "${it.host}/${it.agent}" }.eachCount()

fun attentionItems(items: Collection<OpenItem>, policies: Collection<PolicyRequest>, indexedHosts: Set<String> = emptySet(), staleHosts: Set<String> = emptySet(), coveredPolicies: Map<String, String> = emptyMap()): List<OpenItem> {
    val canonical = policies.associateBy { it.key }
    fun policyItem(a: PolicyRequest) = OpenItem(a.host, a.id, "policy_request",
        a.agent.takeIf { it.isNotBlank() }?.let { if ('/' in it) it else "${a.sandbox}/$it" },
        a.conversation, a.title, a.time, false)
    val projected = items.mapNotNull { item ->
        if (item.kind != "policy_request") item
        else canonical["${item.host}/${item.id}"]?.let { if (it.attention) policyItem(it).copy(agent = item.agent, version = item.version) else null }
            ?: item.takeIf { "${it.host}/${it.id}" !in canonical }
    }
    // Older bridges contribute their existing requests without the optional projection.
    return (projected + policies.filter { it.attention && (it.host !in indexedHosts || it.host in staleHosts) && coveredPolicies[it.key] != policySourceVersion(it) }.map(::policyItem))
        .distinctBy { it.key }.sortedWith(compareByDescending<OpenItem> { it.since }.thenBy { it.key })
}

fun AppModel.attentionItems(): List<OpenItem> = attentionItems
