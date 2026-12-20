package io.github.victorbonnet.enclos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import kotlinx.coroutines.delay

/** Only link tasks already visible on this host and sandbox. Cut every edge
 * in a cycle so bad metadata cannot hide a task or trap back navigation. */
internal class TeamWork(tasks: Collection<AgentTask>) {
    private val byKey = tasks.associateBy { it.key }
    private val parents = buildMap {
        for (task in tasks) {
            val parent = task.parentId?.let { task.key.copy(id = it) } ?: continue
            if (parent in byKey) put(task.key, parent)
        }
    }.toMutableMap()
    init {
        val visited = mutableSetOf<TaskKey>()
        for (key in parents.keys.toList()) {
            val path = linkedSetOf<TaskKey>()
            var at: TaskKey? = key
            while (at != null && visited.add(at)) {
                path.add(at)
                at = parents[at]
            }
            if (at in path) path.dropWhile { it != at }.forEach { parents.remove(it) }
        }
    }
    private val children = tasks.sortedWith(compareBy<AgentTask> { it.state.ended }
        .thenByDescending { it.since }.thenBy { it.title }).groupBy { parents[it.key] }
    fun parent(key: TaskKey) = parents[key]
    fun under(key: TaskKey?) = children[key].orEmpty()
    val ongoing = buildSet {
        for (task in tasks.filterNot { it.state.ended }) {
            var next: TaskKey? = task.key
            while (next != null && add(next)) next = parents[next]
        }
    }
}

private fun TaskKey.saved() = Route.joined(host, Route.joined(sandbox, id))

@Composable
internal fun TeamWorkScreen(model: AppModel, back: () -> Unit, openAgent: (String) -> Unit) {
    val agents = roster(model.paired.map { it.name }, model.agents)
    val sources = agents.filter { "tasks" in it.capabilities }
    val reporters = sources.map { it.address }.toSet()
    val list = model.tasks.all.filter { it.assigneeAddress in reporters }
    val work = remember(list) { TeamWork(list) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val focus = selected?.let { saved -> list.firstOrNull { it.key.saved() == saved } }
    val up = { if (focus == null) back() else selected = work.parent(focus.key)?.saved() }
    BackHandler(enabled = focus != null) { up() }
    var history by rememberSaveable { mutableStateOf(false) }
    val now by produceState(System.currentTimeMillis() / 1000) {
        while (true) { delay(30_000); value = System.currentTimeMillis() / 1000 }
    }
    val requests = model.attentionItems()
    val roots = work.under(null)
    val active = roots.filter { it.key in work.ongoing }
    val recent = roots.filterNot { it.key in work.ongoing }
    val activityOnly = agents.filter { it.address !in reporters && "activity" in it.capabilities }
    val hosts = sources.map { it.host }.distinct()
    val offline = hosts.filterNot { model.connected(it) }
    val syncing = hosts.any { model.tasks.isSyncing(it) && model.connected(it) }
    val online = activityOnly.filter { model.connected(it.host) && model.activityOf(it.address) != null }
    val overview = rememberLazyListState()
    val showTask: @Composable (AgentTask) -> Unit = { task ->
        val children = work.under(task.key)
        WorkRow(model, task, children, now, if (children.isEmpty()) "Open task details" else "Show subtasks") {
            if (children.isEmpty()) model.taskDetails.show(task.key) else selected = task.key.saved()
        }
    }
    GlassScaffold(insets = WindowInsets.navigationBars, top = {
        AppBar {
            IconButton(Glyphs.back, "Back", up)
            Text("Team work", style = Type.heading, color = palette.text)
        }
    }) { room ->
        key(focus?.key) {
            val page = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize(), state = if (focus == null) overview else page, contentPadding = room) {
                if (focus != null) {
                    item { WorkRow(model, focus, work.under(focus.key), now, "Open task details") { model.taskDetails.show(focus.key) } }
                    item {
                        WorkHeading("Subtasks")
                        WorkNote("Counts include only subtasks still visible on this device.")
                    }
                } else {
                    if (requests.isNotEmpty()) item { WorkHeading("Needs you") }
                    items(requests, key = { "request:${it.key}" }) { r ->
                        val label = r.agent?.let { model.agentLabel("${r.host}/$it") } ?: "Policy request"
                        val assignee = r.agent?.takeIf { r.kind == "held_task" }?.let {
                            model.heldTasks.cards[HeldTaskKey(r.host, it, r.id)]?.assignee
                        }
                        NeedsYouRow(r, label, model.connected(r.host), r.agent?.let { PhotoKey(r.host, it) }, now, assignee) {
                            model.focusedRequest = r
                        }
                    }
                    if (reporters.isNotEmpty()) item {
                        val standalone = requests.isEmpty() && roots.isEmpty() && activityOnly.isEmpty()
                        if (!standalone) WorkHeading(if (active.isEmpty()) "Tasks" else "In progress")
                        TaskAvailability(active.isEmpty(), offline, hosts.size, syncing, standalone)
                    }
                }
                val rows = if (focus == null) active else work.under(focus.key)
                items(rows, key = { it.key.saved() }) { task -> showTask(task) }
                if (focus == null) {
                    if (recent.isNotEmpty()) item {
                        SettingRow(Modifier.clickable { history = !history }) {
                            Text(if (history) "Hide ended tasks" else "Recently ended (${recent.size})", color = palette.accent, style = Type.label)
                        }
                    }
                    if (history) items(recent, key = { it.key.saved() }) { task -> showTask(task) }
                    if (activityOnly.isNotEmpty()) item {
                        val standalone = requests.isEmpty() && reporters.isEmpty() && online.isEmpty()
                        if (!standalone) WorkHeading("Live activity")
                        when {
                            online.isNotEmpty() -> WorkNote("These agents share activity only.")
                            activityOnly.none { model.connected(it.host) } ->
                                WorkMessage("Live activity unavailable", "Waiting for a connection to these agents.", standalone)
                            else -> WorkMessage("No live activity to show", "These agents share activity only.", standalone)
                        }
                    }
                    items(online) { agent ->
                        SettingRow(Modifier.clickable { openAgent(agent.address) }) {
                            val label = model.agentLabel(agent.address)
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                AgentInitial(label, false, side = 32.dp, photo = PhotoKey(agent.host, agent.name))
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = Type.name, color = palette.text)
                                    Text(model.activityOf(agent.address)?.label.orEmpty(), style = Type.small, color = palette.textMuted)
                                }
                                Glyph(Glyphs.chevron, palette.textMuted, size = 16.dp)
                            }
                        }
                    }
                    if (agents.isEmpty()) item {
                        if (model.paired.none { model.connected(it.name) }) {
                            WorkMessage("Team work unavailable", "Waiting for a connection to a paired host.", requests.isEmpty())
                        } else {
                            WorkMessage("No agents to show", "Tasks and live activity appear here when agents share them.", requests.isEmpty())
                        }
                    } else if (reporters.isEmpty() && activityOnly.isEmpty()) item {
                        WorkMessage("Task lists unavailable", "These agents don’t share tasks or live activity.", requests.isEmpty())
                    }
                }
            }
        }
    }
}

// Only describe what this phone knows. An authenticated host, even after sync,
// cannot establish that every agent successfully reported its board.
@Composable
private fun TaskAvailability(empty: Boolean, offline: List<String>, hostCount: Int, syncing: Boolean, standalone: Boolean) {
    val disconnected = when (offline.size) {
        0 -> null
        1 -> "${offline.first()} is disconnected."
        else -> "${offline.size} hosts are disconnected."
    }
    when {
        offline.size == hostCount && empty ->
            WorkMessage("Task updates unavailable", "$disconnected No active tasks are saved on this device.", standalone)
        disconnected != null -> {
            val detail = "$disconnected Tasks may be missing or out of date."
            if (empty) WorkMessage("No active tasks to show", detail, standalone) else WorkNote(detail)
        }
        syncing && empty -> WorkMessage("Checking for tasks…", "Waiting for updates from your team.", standalone)
        syncing -> WorkNote("Updating tasks… Some reports may still be missing.")
        empty -> WorkMessage("No active tasks to show", "Only reported tasks appear here. Some may be missing.", standalone)
        else -> WorkNote("Only reported tasks appear here. Some may be missing.")
    }
}

@Composable
private fun WorkMessage(title: String, detail: String, standalone: Boolean) {
    val align = if (standalone) TextAlign.Center else TextAlign.Start
    Column(
        Modifier.fillMaxWidth().padding(horizontal = if (standalone) 36.dp else 16.dp)
            .padding(top = if (standalone) 96.dp else 12.dp, bottom = 16.dp),
        horizontalAlignment = if (standalone) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(if (standalone) 8.dp else 4.dp),
    ) {
        if (standalone) {
            val ink = palette.accent
            Canvas(Modifier.padding(bottom = 16.dp).size(64.dp, 38.dp)) {
                for (row in 0..2) for (col in 0..4) {
                    val distance = kotlin.math.abs(col - 2) + kotlin.math.abs(row - 1)
                    drawCircle(ink.copy(alpha = 1f - distance * 0.26f), 4.dp.toPx(),
                        Offset((6 + col * 13).dp.toPx(), (6 + row * 13).dp.toPx()))
                }
            }
        }
        Text(title, style = if (standalone) Type.heading else Type.name, color = palette.text, textAlign = align)
        Text(detail, style = Type.small, color = palette.textMuted, textAlign = align)
    }
}

@Composable
private fun WorkHeading(title: String) {
    Text(title, style = Type.label, color = palette.textMuted, modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 6.dp))
}

@Composable
private fun WorkNote(text: String) {
    Text(text, style = Type.small, color = palette.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
}

@Composable
private fun WorkRow(model: AppModel, task: AgentTask, children: List<AgentTask>, now: Long, action: String, open: () -> Unit) {
    val label = model.agentLabel(task.assigneeAddress)
    val live = model.connected(task.host) && !model.tasks.isSyncing(task.host)
    SettingRow(Modifier.clickable(onClickLabel = action, onClick = open)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AgentInitial(label, false, side = 32.dp, photo = PhotoKey(task.host, task.assignee))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(task.title, style = Type.name, color = palette.text)
                val status = if (live) taskStatus(task, now) else "last known · ${task.state.wire}"
                Text("$label · $status", style = Type.small, color = palette.textMuted)
                if (children.isNotEmpty()) {
                    val done = children.count { it.state == TaskState.Done }
                    Text("$done of ${children.size} subtasks done", style = Type.small, color = palette.textMuted)
                    LinearProgressIndicator(progress = { done.toFloat() / children.size }, modifier = Modifier.fillMaxWidth(), color = palette.accent, trackColor = palette.line)
                }
            }
            Glyph(Glyphs.chevron, palette.textMuted, size = 16.dp)
        }
    }
}
