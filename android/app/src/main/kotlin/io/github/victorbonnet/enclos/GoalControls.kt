package io.github.victorbonnet.enclos

import androidx.compose.foundation.layout.*
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import kotlinx.coroutines.delay

private fun AppModel.callsFor(agent: Agent, now: Long): Long? =
    recentUsage[agent.host]?.takeIf {
        connected(agent.host) && it.error == null && it.at?.let { time -> now - time in 0..300 } == true
    }?.of(agent.name)?.total?.calls

private fun AppModel.watchedTask(agent: Agent, watch: WatchedTask): AgentTask? =
    tasks[TaskKey(agent.host, agent.sandbox, watch.id)]?.takeIf { watch.matches(agent, it) }

internal fun AppModel.goalSignals(agent: Agent, now: Long): List<String> {
    val goal = goals[agent.address] ?: return emptyList()
    val reviews = goal.signals(now, callsFor(agent, now), attentionCount(agent.address))
    val watch = goal.watched ?: return reviews
    if (goal.complete) return reviews
    val signal = when {
        !connected(agent.host) -> "Host offline · check task later"
        !offersTasks(agent.address) -> "Task reports unavailable"
        !agentPagePause(pause.states[agent.host], sandboxesOf(agent.host).firstOrNull { it.name == agent.sandbox }?.state,
            agent.sandbox, true).showsWork -> null
        else -> goal.taskWarning(watchedTask(agent, watch), now)
    }
    return reviews + listOfNotNull(signal)
}

@Composable
internal fun GoalControls(model: AppModel, agent: Agent, home: Conversation?, openChat: (String) -> Unit) {
    val address = agent.address
    val goal = model.goals[address]
    var edit by remember(address, goal) { mutableStateOf(false) }
    Section("Goal on this phone") {
        SettingRow {
            if (edit) {
                GoalEditor(goal, { model.goals.set(address, it); edit = false }, { edit = false })
            } else if (goal == null) {
                TextLink("Track a goal") { edit = true }
            } else {
                val now by produceState(System.currentTimeMillis() / 1000) {
                    while (true) { delay(30_000); value = System.currentTimeMillis() / 1000 }
                }
                if (goal.calls != null && !goal.complete) RecentUsageRefresh(model, listOf(agent.host))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(goal.objective, style = Type.name, color = palette.text)
                    Text("Done when " + goal.doneWhen, style = Type.body, color = palette.text)
                    if (goal.progress.isNotBlank()) Text(goal.progress, style = Type.body, color = palette.text)
                    if (goal.complete) {
                        Text("Completed", color = palette.accent)
                    } else {
                        Text("Review every ${goal.hours} h · last review ${Times.ago(goal.checked, now)}", color = palette.textMuted)
                        goal.calls?.let { limit ->
                            val count = model.callsFor(agent, now)?.toString() ?: "unknown"
                            Text("Reported calls in 24 h · $count / $limit", color = palette.textMuted)
                        }
                        val watch = goal.watched
                        if (watch != null) {
                            val task = model.watchedTask(agent, watch)
                            Text(task?.let { "Last report · ${it.title} · ${taskStatus(it, now)}" } ?: "Task ${watch.id}", color = palette.textMuted)
                            TextLink("Stop tracking task") { model.goals.set(address, goal.copy(watched = null)) }
                        } else if (model.connected(agent.host) && model.offersTasks(address)) {
                            var picking by remember(address) { mutableStateOf(false) }
                            TextLink(if (picking) "Close task list" else "Track a task") { picking = !picking }
                            if (picking) {
                                val choices = model.tasksOf(address).filterNot { it.state.ended }
                                if (choices.isEmpty()) Text("No active tasks reported", color = palette.textMuted)
                                choices.forEach { task ->
                                    TextLink("${task.title} · ${task.id}") {
                                        model.goals.set(address, goal.copy(watched = WatchedTask(task.id, task.placed)))
                                        picking = false
                                    }
                                }
                            }
                        }
                        if (home != null) {
                            TextLink("Draft instructions in Home") {
                                if (!model.outgoing.prefill(home.id, goal.assignment())) {
                                    model.outgoing.notes[home.id] = "Kept your draft. Goal instructions were not added."
                                }
                                openChat(home.id)
                            }
                        }
                        model.goalSignals(agent, now).forEach { Text(it, color = palette.accent) }
                    }
                    TextLink(if (goal.complete) "Edit goal" else "Review goal") { edit = true }
                }
            }
        }
    }
}

@Composable
private fun GoalEditor(goal: Goal?, save: (Goal?) -> Unit, close: () -> Unit) {
    var objective by remember { mutableStateOf(goal?.objective.orEmpty()) }
    var done by remember { mutableStateOf(goal?.doneWhen.orEmpty()) }
    var progress by remember { mutableStateOf(goal?.progress.orEmpty()) }
    var hours by remember { mutableStateOf((goal?.hours ?: 24).toString()) }
    var calls by remember { mutableStateOf(goal?.calls?.toString().orEmpty()) }
    var removing by remember { mutableStateOf(false) }
    val valid = objective.isNotBlank() && done.isNotBlank() && hours.toIntOrNull() in 1..720 &&
        (calls.isEmpty() || (calls.toLongOrNull() ?: 0) > 0)
    fun update(complete: Boolean) = save(Goal(objective.trim(), done.trim(), hours.toInt(),
        System.currentTimeMillis() / 1000, calls.toLongOrNull(), progress.trim(), complete, goal?.watched))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Track work you assigned in chat. Saving starts a new review period. These reminders appear only in the app and never stop work.", color = palette.textMuted)
        OutlinedTextField(objective, { objective = it.take(240) }, label = { Text("Objective") })
        OutlinedTextField(done, { done = it.take(500) }, label = { Text("How to verify completion") })
        OutlinedTextField(progress, { progress = it.take(500) }, label = { Text("Progress or completion evidence") })
        OutlinedTextField(hours, { hours = it }, label = { Text("Review interval in hours (1–720)") })
        OutlinedTextField(calls, { calls = it }, label = { Text("Optional 24 h call threshold") })
        RequestSecondaryButton(if (goal?.complete == true) "Reopen goal" else "Save checkpoint", valid) { update(false) }
        RequestSecondaryButton("Mark complete with evidence", valid && progress.isNotBlank()) { update(true) }
        TextLink("Cancel", close)
        if (goal != null) TextLink(if (removing) "Confirm removal from this phone" else "Remove goal") {
            if (removing) save(null) else removing = true
        }
    }
}
