package io.github.victorbonnet.enclos

import androidx.activity.compose.BackHandler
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
    val reporters = agents.filter { "tasks" in it.capabilities }.map { it.address }.toSet()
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
    val activityOnly = agents.filter { it.address !in reporters }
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
                        WorkHeading("In progress")
                        if (active.isEmpty()) WorkNote("No active tasks reported.")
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
                        WorkHeading("Live activity")
                        WorkNote("For agents without task lists." + if (online.isEmpty()) " No live activity reported." else "")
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
                    if (agents.isEmpty()) item { WorkNote("No agents available.") }
                }
            }
        }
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
    val live = model.connected(task.host)
    SettingRow(Modifier.clickable(onClickLabel = action, onClick = open)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            AgentInitial(label, false, side = 32.dp, photo = PhotoKey(task.host, task.assignee))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(task.title, style = Type.name, color = palette.text)
                val status = taskStatus(task, now) + if (live) "" else " · last known"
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
