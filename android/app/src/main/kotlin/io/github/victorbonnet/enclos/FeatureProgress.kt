package io.github.victorbonnet.enclos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import io.github.victorbonnet.enclos.ui.*
import org.json.JSONArray
import org.json.JSONObject

/**
 * Feature progress (enclos ADR 0080; `docs/protocol.md`, Reported feature progress): what an
 * agent's runtime explicitly reports of the features it works on, each with its stages in the
 * reported order. The app shows only what is reported: it derives no association, order, gate,
 * readiness or merge state, and a stage's status is the runtime's own words.
 */
data class FeatureStage(val label: String, val owner: String?, val status: String?, val wait: String?, val reason: String?)

data class Feature(val id: String, val label: String, val stages: List<FeatureStage>)

data class FeatureSnapshot(val revision: Long, val observedAt: Long, val features: List<Feature>)

/** A `feature_progress` reply: how current the host's report is, and the report when it has one. */
data class FeatureReport(val availability: String, val snapshot: FeatureSnapshot?, val unreadable: Boolean = false)

private val WAITS = setOf("person", "team", "scheduled", "failure", "unknown")

/** [text] on one line without hidden characters, cut to [max]; null when nothing is left. */
private fun featureLine(text: String, max: Int): String? =
    Visible.stripped(text.replace(Regex("\\s+"), " ")).trim().take(max).trim().ifEmpty { null }

/**
 * A snapshot as the bridge bounds it: at most eight features, unique ids, at most eight stages,
 * nonblank labels. Anything else makes the whole snapshot unreadable rather than half shown.
 */
internal fun featureSnapshotOf(json: JSONObject): FeatureSnapshot? = runCatching {
    val revision = epochOf(json, "revision")?.takeIf { it > 0 } ?: return null
    val observed = epochOf(json, "observed_at")?.takeIf { it > 0 } ?: return null
    val list = json.opt("features") as? JSONArray ?: return null
    if (list.length() > 8) return null
    val ids = mutableSetOf<String>()
    val features = (0 until list.length()).map { i ->
        val f = list.get(i) as? JSONObject ?: return null
        val id = f.opt("id") as? String ?: return null
        if (id.isEmpty() || id.toByteArray().size > 128 || Visible.hasHidden(id) || !ids.add(id)) return null
        val label = featureLine(f.opt("label") as? String ?: return null, 120) ?: return null
        val stages = f.opt("stages") as? JSONArray ?: return null
        if (stages.length() > 8) return null
        Feature(id, label, (0 until stages.length()).map { j ->
            val s = stages.get(j) as? JSONObject ?: return null
            fun optional(key: String, max: Int): String? = (s.opt(key) as? String)?.let { featureLine(it, max) }
            FeatureStage(
                label = featureLine(s.opt("label") as? String ?: return null, 120) ?: return null,
                owner = optional("owner", 80),
                status = optional("status", 80),
                // An unrecognized wait is unknown; an absent one is not reported.
                wait = if (!s.has("wait") || s.isNull("wait")) null else (s.opt("wait") as? String)?.takeIf { it in WAITS } ?: "unknown",
                reason = optional("reason", 200),
            )
        })
    }
    FeatureSnapshot(revision, observed, features)
}.getOrNull()

/** How a stage's wait reads, in the person's words. */
internal fun waitLabel(wait: String): String = when (wait) {
    "person" -> "Waiting on you"
    "team" -> "Team wait"
    "scheduled" -> "Scheduled wait"
    "failure" -> "Failure"
    else -> "Wait not reported"
}

/** The mark beside a stage: chosen from its reported status words only, `?` when none was reported. */
internal enum class StageMark { Done, Active, Waiting, NotReported, Other }

internal fun stageMark(status: String?): StageMark {
    val s = status?.lowercase() ?: return StageMark.NotReported
    return when (s) {
        "completed", "complete", "done", "passed" -> StageMark.Done
        "active", "in progress", "running" -> StageMark.Active
        "waiting", "queued", "pending" -> StageMark.Waiting
        else -> StageMark.Other
    }
}

/**
 * Feature progress per agent, asked for with `feature_progress.get` while its page shows, on a
 * live connection to a host that advertises it. Within one connection the newest revision wins,
 * so an older reply never reverses a newer one. Revisions are compared only within a connection:
 * the host orders them during its bridge run, and a reconnect may reach a restarted bridge whose
 * revisions start again, so the first report of a new connection replaces what an earlier one
 * left. What is kept stays in memory only, shown as last known when offline.
 */
class FeatureProgressClient(
    private val send: (String, JSONObject) -> Boolean,
    private val connected: (String) -> Boolean,
    private val supported: (String) -> Boolean,
) {
    val reports = mutableStateMapOf<AgentKey, FeatureReport>()
    val asking = mutableStateMapOf<AgentKey, Boolean>()
    val errors = mutableStateMapOf<AgentKey, String>()
    private val requests = mutableMapOf<String, AgentKey>()
    /** The highest revision read on the current connection, per agent; cleared with that connection. */
    private val newest = mutableMapOf<AgentKey, Long>()

    fun offered(host: String): Boolean = supported(host)

    fun refresh(host: String, agent: String): Boolean {
        val key = AgentKey(host, agent)
        if (!supported(host) || !connected(host) || asking[key] == true) return false
        val request = message("feature_progress.get", "agent" to agent)
        val id = request.getString("id")
        requests[id] = key
        asking[key] = true
        errors.remove(key)
        if (!send(host, request)) {
            requests.remove(id)
            asking.remove(key)
            errors[key] = "The request could not be sent. Reconnect and try again."
            return false
        }
        return true
    }

    fun received(host: String, m: JSONObject): Boolean {
        val of = m.optString("of")
        val key = requests[of]?.takeIf { it.host == host } ?: return false
        requests.remove(of)
        asking.remove(key)
        when (m.optString("type")) {
            "feature_progress" -> {
                if (m.opt("agent") != key.name) return true
                val availability = availabilityOf(m) ?: "unknown"
                val raw = m.optJSONObject("snapshot")
                val snapshot = raw?.let(::featureSnapshotOf)
                val kept = reports[key]?.snapshot
                // On this connection an older revision never replaces a newer one (D3); an equal
                // one is the same report. One from an earlier connection never holds back a new one.
                if (snapshot != null) {
                    val top = newest[key]
                    if (top != null && snapshot.revision < top) return true
                    newest[key] = snapshot.revision
                }
                reports[key] = FeatureReport(availability, snapshot ?: kept?.takeIf { raw == null && availability == "stale" }, unreadable = raw != null && snapshot == null)
            }
            "error" -> errors[key] = when (m.optString("code")) {
                "not_found" -> "${key.host} does not report this agent's progress to this phone."
                else -> "${key.host} could not report progress now. Try again later."
            }
            else -> return false
        }
        return true
    }

    /**
     * A new connection to [host] (or its end): replies to the old one are dropped, and its
     * revisions no longer order anything. Reports stay, shown as last known until a new one comes.
     */
    fun authenticated(host: String) {
        requests.entries.removeAll { it.value.host == host }
        asking.keys.filter { it.host == host }.forEach(asking::remove)
        newest.keys.removeAll { it.host == host }
    }

    fun ended(host: String) = authenticated(host)

    fun forget(host: String) {
        authenticated(host)
        reports.keys.filter { it.host == host }.forEach(reports::remove)
        errors.keys.filter { it.host == host }.forEach(errors::remove)
    }
}

/** An agent's feature progress, as its runtime reports it (approved design, #392, frames 22–23). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeatureProgressScreen(model: AppModel, address: String, back: () -> Unit, now: Long = System.currentTimeMillis() / 1000) {
    val p = palette
    val key = AgentKey.of(address)
    val online = model.connected(key.host)
    LaunchedEffect(address, online) { if (online) model.featureProgress.refresh(key.host, key.name) }
    val report = model.featureProgress.reports[key]
    val live = online && report?.availability == "current"
    GlassScaffold(
        insets = WindowInsets.navigationBars,
        top = {
            AppBar {
                IconButton(Glyphs.back, "Back", back)
                Column(Modifier.weight(1f)) {
                    Text("Feature progress", style = Type.heading, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${key.host} · ${if (live) "live" else if (online) "connected" else "offline"}", style = Type.meta, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(Modifier.clip(Shapes.pill).background(p.surface).padding(6.dp)) {
                    ConnectionDot(online)
                }
                Spacer(Modifier.width(8.dp))
            }
        },
    ) { room ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room).padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val snapshot = report?.snapshot
            val freshness = when {
                !online -> "offline · last known"
                report?.availability == "current" -> "live"
                report?.availability == "stale" -> "last known"
                else -> "not current"
            }
            when {
                model.featureProgress.asking[key] == true && report == null -> Text("Asking ${key.host}…", style = Type.small, color = p.textMuted)
                report == null -> Unit
                report.unreadable -> RequestNotice("Progress could not be read", "${key.host} sent a report this app cannot read. Update the app.")
                report.availability == "unsupported" -> RequestNotice("Not reported", "This agent's runtime does not report feature progress.")
                snapshot == null -> RequestNotice("Not reported", "${key.host} has no current progress report for this agent.")
                snapshot.features.isEmpty() -> RequestNotice("No features reported", "The runtime reported no feature in progress · updated ${Times.ago(snapshot.observedAt, now)}.")
            }
            if (!online) RequestNotice("Offline", "Showing what ${key.host} last reported. Progress refreshes when it reconnects.")
            model.featureProgress.errors[key]?.let { Text(it, style = Type.small, color = p.textMuted) }
            snapshot?.let { reported -> reported.features.forEach { feature ->
                Text(feature.label, style = Type.titleLarge, color = p.text, modifier = Modifier.semantics { heading() })
                Text("${key.host} · $freshness · updated ${Times.ago(reported.observedAt, now)}", style = Type.small, color = p.textMuted)
                // Each reported wait appears with its stage owner.
                feature.stages.filter { it.wait != null }.forEach { stage ->
                    Column(
                        Modifier.fillMaxWidth().clip(Shapes.control).background(p.surface)
                            .border(1.dp, p.lineStrong, Shapes.control).padding(12.dp)
                            .semantics(mergeDescendants = true) {},
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                            Text("CURRENT WAIT", style = Type.meta.copy(letterSpacing = 0.08.em), color = p.textFaint)
                            StatusTag(waitLabel(stage.wait!!), emphasized = stage.wait == "person")
                        }
                        Text("Stage owner: ${stage.owner ?: "Not reported"}", style = Type.label, color = p.text)
                        Text(listOfNotNull(stage.label, stage.reason).joinToString(" · "), style = Type.small, color = p.textMuted)
                    }
                }
                Text("STAGES", style = Type.meta.copy(letterSpacing = 0.08.em), color = p.textFaint, modifier = Modifier.padding(top = 4.dp).semantics { heading() })
                if (feature.stages.isEmpty()) {
                    RequestNotice("Stages not reported", "The runtime reported this feature without stages.")
                } else {
                    Column(Modifier.fillMaxWidth().clip(Shapes.control).border(1.dp, p.lineStrong, Shapes.control)) {
                        feature.stages.forEachIndexed { index, stage ->
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp).semantics(mergeDescendants = true) {},
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(Modifier.padding(top = 2.dp)) { StageMarkGlyph(stageMark(stage.status)) }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                                        Text(stage.label, style = Type.name, color = p.text)
                                        StatusTag(stage.status ?: "Not reported", emphasized = stageMark(stage.status) == StageMark.Active)
                                    }
                                    Text("Owner: ${stage.owner ?: "Not reported"}", style = Type.small, color = p.textMuted)
                                    stage.reason?.let { Text(it, style = Type.small, color = p.textMuted) }
                                }
                            }
                            if (index < feature.stages.lastIndex) Hairline()
                        }
                    }
                }
                Gap(8.dp)
            } }
        }
    }
}

/** A static mark (no animation), cleared from semantics: the tag beside it says the status. */
@Composable
private fun StageMarkGlyph(mark: StageMark) {
    val p = palette
    Box(Modifier.size(16.dp).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        when (mark) {
            StageMark.Done -> Glyph(Glyphs.check, p.accent, size = 14.dp)
            StageMark.Active -> Box(Modifier.size(8.dp).background(p.accent))
            StageMark.Waiting -> Box(Modifier.size(8.dp).border(1.5.dp, p.textMuted))
            StageMark.NotReported -> Text("?", style = Type.meta.copy(fontWeight = FontWeight.SemiBold), color = p.textMuted)
            StageMark.Other -> Text("–", style = Type.label, color = p.textMuted)
        }
    }
}
