package io.github.victorbonnet.enclos

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import io.github.victorbonnet.enclos.ui.Glyph
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.TextLink
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/**
 * When each host's requests were last known to be current, kept across starts, and since when a
 * host does not answer, kept for the life of this model (not across process death). Times are in
 * seconds since the Unix epoch.
 */
internal class HostChecks(
    private val prefs: SharedPreferences,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    val checked = mutableStateMapOf<String, Long>().apply {
        prefs.all.forEach { (host, at) -> (at as? Long)?.let { put(host, it) } }
    }
    val lost = mutableStateMapOf<String, Long>()

    /**
     * [host] said something over its authenticated connection. While its list of requests is
     * [current] it pushes every change, so whatever it says also shows the list is up to date.
     * Kept to the minute, as it is shown: not written at every message.
     */
    fun heard(host: String, current: Boolean) {
        lost.remove(host)
        val now = clock()
        if (!current || checked[host]?.let { it / 60 == now / 60 } == true) return
        checked[host] = now
        prefs.edit { putLong(host, now) }
    }

    /** [host]'s connection ended, or could not be made, with the app on the screen. */
    fun lost(host: String) {
        if (host !in lost) lost[host] = clock()
    }

    /** Leaving the screen does not change whether a host was already unreachable. */
    fun left() = Unit

    fun forget(host: String) {
        lost.remove(host)
        checked.remove(host)
        prefs.edit { remove(host) }
    }
}

/** What the Inbox's status line reads of one paired host. */
internal data class InboxHost(
    val name: String,
    val connected: Boolean,
    /** Its list of requests came whole over this connection. */
    val current: Boolean,
    val lostAt: Long? = null,
    val checkedAt: Long? = null,
    /** Every sandbox of it is paused. */
    val paused: Boolean = false,
    /** Its list cannot be verified or may be out of date. */
    val incomplete: Boolean = false,
    /** Why it is not connected, when the person can do something about it. */
    val problem: ConnectionProblem? = null,
)

internal enum class InboxState { Unreachable, Connecting, Incomplete, Waiting, Paused, Clear }

/** The Inbox's status line; [reconnect] are the hosts its action tries again. */
internal data class InboxStatus(val state: InboxState, val text: String, val reconnect: List<String> = emptyList())

/** `09:14` today, else the day too. */
private fun moment(seconds: Long): String =
    if (Times.localDate(seconds) == java.time.LocalDate.now()) Times.clock(seconds) else "${Times.inList(seconds)} ${Times.clock(seconds)}"

/**
 * Whether an empty "Needs you" can be trusted: only when every paired host is connected and its
 * list came whole does it say that nothing needs the person. Null with no host paired: the
 * Inbox's own "No host yet." says so.
 */
internal fun inboxStatus(hosts: List<InboxHost>, waiting: Int): InboxStatus? {
    if (hosts.isEmpty()) return null
    fun names(of: List<InboxHost>) = of.joinToString { it.name }
    // The oldest check among them; none while one of them was never checked.
    fun last(of: List<InboxHost>, word: String): String =
        if (of.any { it.checkedAt == null }) "" else of.mapNotNull { it.checkedAt }.minOrNull()?.let { " · $word ${moment(it)}" }.orEmpty()

    val lost = hosts.filter { !it.connected && it.lostAt != null }
    if (lost.isNotEmpty()) {
        val since = moment(lost.minOf { it.lostAt!! })
        // The same for all of them; that a host does not answer is said already.
        val todo = lost.map { it.problem }.distinct().singleOrNull()?.takeIf { it != ConnectionProblem.NotAnswering }?.let { " · ${it.title}" }.orEmpty()
        return InboxStatus(
            InboxState.Unreachable,
            "${names(lost)} unreachable since $since, requests may be missing${last(lost, "last checked")}$todo",
            lost.map { it.name },
        )
    }
    val opening = hosts.filter { !it.connected || (!it.current && !it.incomplete) }
    if (opening.isNotEmpty()) {
        val doing = if (opening.any { !it.connected }) "Connecting to" else "Checking"
        return InboxStatus(InboxState.Connecting, "$doing ${names(opening)}…${last(opening, "last checked")}")
    }
    val need = when (waiting) {
        0 -> null
        1 -> "1 request needs you"
        else -> "$waiting requests need you"
    }
    val incomplete = hosts.filter { it.incomplete }
    val paused = hosts.filter { it.paused }
    if (incomplete.isNotEmpty()) {
        return InboxStatus(
            InboxState.Incomplete,
            listOfNotNull(
                need,
                "Requests on ${names(incomplete)} may be incomplete",
                paused.takeIf { it.isNotEmpty() }?.let { "${names(it)} paused" },
            ).joinToString(" · ") + last(incomplete, "last checked"),
        )
    }
    val text = listOfNotNull(
        need ?: "Nothing needs you",
        "${hosts.size} ${if (hosts.size == 1) "host" else "hosts"} connected",
        paused.takeIf { it.isNotEmpty() }?.let { "${names(it)} paused" },
    ).joinToString(" · ") + last(hosts, "checked")
    val state = when {
        need != null -> InboxState.Waiting
        paused.isNotEmpty() -> InboxState.Paused
        else -> InboxState.Clear
    }
    return InboxStatus(state, text)
}

/** The status line of [this] model's Inbox. */
internal fun AppModel.inboxStatus(): InboxStatus? = inboxStatus(
    paired.map { host ->
        val name = host.name
        val current = requestsCurrent(name)
        val unverified = connected(name) && !current && !hostSupports(name, "open_items")
        InboxHost(
            name = name,
            connected = connected(name),
            current = current,
            lostAt = hostChecks.lost[name],
            checkedAt = hostChecks.checked[name],
            paused = pause.states[name]?.let { it.paused && !it.partly && !it.unreadable } == true,
            incomplete = unverified || needsYou.staleHosts[name] == true || quietDecisions.statuses.any { (agent, status) ->
                agent.host == name && (status.truncated || status.availability == "stale" || status.availability == "unknown")
            },
            problem = links[name].problem,
        )
    },
    attentionItems.size,
)

/** Whether [host]'s list of requests came whole over its open connection. */
internal fun AppModel.requestsCurrent(host: String): Boolean =
    connected(host) && needsYou.freshHosts[host] == true

/** One line at the top of the Inbox: words and a glyph, never colour alone, read by TalkBack as one label. */
@Composable
internal fun InboxStatusLine(status: InboxStatus, modifier: Modifier = Modifier, reconnect: (List<String>) -> Unit) {
    val p = palette
    val strong = status.state == InboxState.Unreachable || status.state == InboxState.Incomplete
    Row(
        modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.weight(1f).padding(vertical = 8.dp).semantics(mergeDescendants = true) {
                contentDescription = "Inbox status: ${status.text.replace(" · ", ", ")}"
                // Said as it happens; the other states change too often to interrupt.
                if (status.state == InboxState.Unreachable) liveRegion = LiveRegionMode.Polite
            },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val icon = when (status.state) {
                InboxState.Unreachable, InboxState.Incomplete -> Glyphs.alert
                InboxState.Connecting -> Glyphs.clock
                InboxState.Waiting -> Glyphs.inbox
                InboxState.Paused -> Glyphs.pause
                InboxState.Clear -> Glyphs.check
            }
            Glyph(icon, if (strong) p.text else p.textMuted, size = 16.dp)
            Text(status.text, style = Type.small, color = if (strong) p.text else p.textMuted, modifier = Modifier.weight(1f))
        }
        if (status.reconnect.isNotEmpty()) {
            TextLink(if (status.reconnect.size == 1) "Reconnect" else "Reconnect all") { reconnect(status.reconnect) }
        }
    }
}
