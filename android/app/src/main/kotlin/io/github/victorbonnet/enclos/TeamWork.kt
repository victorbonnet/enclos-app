package io.github.victorbonnet.enclos

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
internal fun TeamWorkLink(openWork: () -> Unit) {
    SettingRow(Modifier.clickable(onClick = openWork)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Team work", color = palette.text, style = Type.name, modifier = Modifier.weight(1f))
            Glyph(Glyphs.chevron, palette.textMuted, size = 16.dp)
        }
    }
}

private val Agent.workAddress get() = "$host/$sandbox"
private val AgentTask.workAddress get() = "$host/$sandbox"

private fun String.workLabel() = "${substringAfter('/')} · ${substringBefore('/')}"

private fun AppModel.requestScope(item: OpenItem): String? {
    val policy = if (item.kind == "policy_request") approvals["${item.host}/${item.id}"]?.sandbox else null
    val sandbox = policy ?: item.agent?.substringBefore('/', missingDelimiterValue = "")?.takeIf { it.isNotBlank() }
    return sandbox?.let { "${item.host}/$it" }
}

@Composable
private fun WorkSelector(addresses: List<String>, scope: String?, select: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Column(Modifier.clickable(role = Role.Button, onClickLabel = "Choose sandbox") { expanded = true }
            .heightIn(min = 48.dp), verticalArrangement = Arrangement.Center) {
            Text("Team work", style = Type.heading, color = palette.text, maxLines = 1)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(scope?.workLabel() ?: "All sandboxes", style = Type.label, color = palette.accent,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Glyph(Glyphs.chevron, palette.accent, Modifier.rotate(90f), size = 16.dp)
            }
        }
        DropdownMenu(expanded, { expanded = false }, modifier = Modifier.background(palette.bg)) {
            for (address in listOf(null) + addresses) {
                val picked = address == scope
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(picked, role = Role.RadioButton) {
                        expanded = false
                        if (!picked) select(address)
                    }.padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(address?.workLabel() ?: "All sandboxes", style = Type.label,
                        color = if (picked) palette.accent else palette.text, modifier = Modifier.weight(1f))
                    if (picked) Glyph(Glyphs.check, palette.accent, size = 18.dp)
                }
            }
        }
    }
}

@Composable
private fun SandboxHeading(address: String) {
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp).semantics { heading() },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Glyph(Glyphs.sandbox, palette.accent, size = 16.dp)
        Text(address.workLabel(), style = Type.label, color = palette.accent)
    }
}

private fun LazyListScope.taskRows(rows: List<AgentTask>, grouped: Boolean, show: @Composable (AgentTask) -> Unit) {
    if (!grouped) {
        items(rows, key = { it.key.saved() }) { show(it) }
        return
    }
    for ((address, tasks) in rows.groupBy { it.workAddress }.entries.sortedBy { it.key.workLabel() }) {
        item { SandboxHeading(address) }
        items(tasks, key = { it.key.saved() }) { show(it) }
    }
}

@Composable
internal fun TeamWorkScreen(model: AppModel, back: () -> Unit, openAgent: (String) -> Unit) {
    val paired = model.paired.map { it.name }
    val roster = roster(paired, model.agents)
    val attention = model.attentionItems().filter { it.host in paired }
    // A sandbox can have no agents yet, or only a pending request on an older host.
    val addresses = buildSet {
        paired.forEach { host -> model.sandboxesOf(host).mapTo(this) { it.address } }
        roster.mapTo(this) { it.workAddress }
        attention.mapNotNullTo(this) { model.requestScope(it) }
    }.sortedBy { it.workLabel() }
    val scope = model.workSandbox.value
    val agents = roster.filter { scope == null || it.workAddress == scope }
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
    val requests = attention.filter { scope == null || model.requestScope(it) == scope }
    val roots = work.under(null)
    val active = roots.filter { it.key in work.ongoing }
    val recent = roots.filterNot { it.key in work.ongoing }
    val activityOnly = agents.filter { it.address !in reporters && "activity" in it.capabilities }
    val hosts = sources.map { it.host }.distinct()
    val offline = hosts.filterNot { model.connected(it) }
    val syncing = hosts.any { model.tasks.isSyncing(it) && model.connected(it) }
    val online = activityOnly.filter { model.connected(it.host) && model.activityOf(it.address) != null }
    val overview = key(scope) { rememberLazyListState() }
    val showTask: @Composable (AgentTask) -> Unit = { task ->
        val children = work.under(task.key)
        WorkRow(model, task, children, now, if (children.isEmpty()) "Open task details" else "Show subtasks") {
            if (children.isEmpty()) model.taskDetails.show(task.key) else selected = task.key.saved()
        }
    }
    GlassScaffold(insets = WindowInsets.navigationBars, top = {
        // Let the two-line title grow at large font sizes.
        Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(Glyphs.back, "Back", up)
            WorkSelector(addresses, scope) { address ->
                selected = null
                history = false
                model.selectWorkSandbox(address)
            }
        }
    }) { room ->
        key(focus?.key) {
            val page = rememberLazyListState()
            LazyColumn(Modifier.fillMaxSize(), state = if (focus == null) overview else page, contentPadding = room) {
                if (focus != null) {
                    if (scope == null) item { SandboxHeading(focus.workAddress) }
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
                        val location = if (scope == null) model.requestScope(r)?.workLabel() else null
                        NeedsYouRow(r, label, model.connected(r.host), r.agent?.let { PhotoKey(r.host, it) },
                            now, assignee, location = location ?: r.host) {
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
                taskRows(rows, scope == null && focus == null, showTask)
                if (focus == null) {
                    if (recent.isNotEmpty()) item {
                        SettingRow(Modifier.clickable { history = !history }) {
                            Text(if (history) "Hide ended tasks" else "Recently ended (${recent.size})", color = palette.accent, style = Type.label)
                        }
                    }
                    if (history) taskRows(recent, scope == null, showTask)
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
                                    val activity = model.activityOf(agent.address)?.label.orEmpty()
                                    Text(if (scope == null) "$activity · ${agent.workAddress.workLabel()}" else activity,
                                        style = Type.small, color = palette.textMuted)
                                }
                                Glyph(Glyphs.chevron, palette.textMuted, size = 16.dp)
                            }
                        }
                    }
                    if (agents.isEmpty()) item {
                        if (scope != null && scope !in addresses) {
                            WorkMessage("Sandbox unavailable", "Choose another sandbox or All sandboxes above.", requests.isEmpty())
                        } else if (paired.none { (scope == null || scope.substringBefore('/') == it) && model.connected(it) }) {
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
    Text(title, style = Type.label, color = palette.textMuted, modifier = Modifier.semantics { heading() }.padding(start = 16.dp, top = 20.dp, bottom = 6.dp))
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
