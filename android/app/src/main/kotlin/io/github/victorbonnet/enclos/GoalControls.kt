package io.github.victorbonnet.enclos

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import kotlinx.coroutines.delay

internal fun GoalSignal.label(attention: Int) = when (this) {
    GoalSignal.Attention -> "Needs you ($attention)"
    GoalSignal.Overdue -> "Review overdue"
    GoalSignal.Offline -> "Host offline · check task later"
    GoalSignal.Unsupported -> "Task reports unavailable"
    GoalSignal.Missing -> "Task no longer reported · you can stop tracking it"
    GoalSignal.Blocked -> "Task blocked through the review interval"
    GoalSignal.Failed -> "Task failed"
    GoalSignal.Cancelled -> "Task cancelled"
    GoalSignal.Done -> "Task done · verify the goal"
    GoalSignal.Unchanged -> "No reported state change during the review interval"
    GoalSignal.Calls -> "Call threshold reached"
}

private fun AppModel.callsFor(agent: Agent, now: Long): Long? =
    recentUsage[agent.host]?.takeIf {
        connected(agent.host) && it.error == null && it.at?.let { time -> now - time in 0..300 } == true
    }?.of(agent.name)?.total?.calls

private fun AppModel.watchedTask(agent: Agent, watch: WatchedTask): AgentTask? =
    tasks[TaskKey(agent.host, agent.sandbox, watch.id)]?.takeIf { watch.matches(agent, it) }

internal fun AppModel.goalSignals(agent: Agent, now: Long): List<GoalSignal> {
    val goal = goals[agent.address] ?: return emptyList()
    val reviews = goal.signals(now, callsFor(agent, now), attentionCount(agent.address))
    val watch = goal.watched ?: return reviews
    if (goal.complete) return reviews
    val live = connected(agent.host)
    val signal = goal.taskWarning(watchedTask(agent, watch), now, live, offersTasks(agent.address),
        paused = !agentPagePause(pause.states[agent.host],
            sandboxesOf(agent.host).firstOrNull { it.name == agent.sandbox }?.state, agent.sandbox, live).showsWork)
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
                            Text("Reported calls in ${goalUsageWindow.label} · $count / $limit", color = palette.textMuted)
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
                                var limit by remember(address) { mutableStateOf(10) }
                                choices.take(limit).forEach { task ->
                                    TextLink("${task.title} · ${task.id}") {
                                        model.goals.set(address, goal.copy(watched = WatchedTask(task.id, task.placed)))
                                        picking = false
                                    }
                                }
                                if (choices.size > limit) TextLink("Show more tasks") { limit += 10 }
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
                        model.goalSignals(agent, now).forEach { Text(it.label(model.attentionCount(address)), color = palette.accent) }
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
    fun update(complete: Boolean, reviewed: Boolean = true) = save(Goal(objective.trim(), done.trim(), hours.toInt(),
        if (reviewed || goal == null) System.currentTimeMillis() / 1000 else goal.checked, calls.toLongOrNull(), progress.trim(), complete, goal?.watched))
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Track work you assigned in chat. Marking a review starts a new period. These reminders appear only in the app and never stop work.", color = palette.textMuted)
        OutlinedTextField(objective, { objective = it.take(240) }, label = { Text("Objective") })
        OutlinedTextField(done, { done = it.take(500) }, label = { Text("How to verify completion") })
        OutlinedTextField(progress, { progress = it.take(500) }, label = { Text("Progress or completion evidence") })
        OutlinedTextField(hours, { hours = it }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("Review interval in hours (1–720)") })
        OutlinedTextField(calls, { calls = it }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), label = { Text("Optional ${goalUsageWindow.label} call threshold") })
        if (goal != null) RequestSecondaryButton("Save edits", valid && (!goal.complete || progress.isNotBlank())) {
            update(goal.complete, reviewed = false)
        }
        val action = when {
            goal == null -> "Start tracking"
            goal.complete -> "Reopen goal"
            else -> "Mark reviewed"
        }
        RequestSecondaryButton(action, valid) { update(false) }
        RequestSecondaryButton("Mark complete with evidence", valid && progress.isNotBlank()) { update(true) }
        TextLink("Cancel", close)
        if (goal != null) TextLink(if (removing) "Confirm removal from this phone" else "Remove goal") {
            if (removing) save(null) else removing = true
        }
    }
}
