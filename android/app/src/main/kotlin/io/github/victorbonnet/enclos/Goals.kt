package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject

internal enum class GoalSignal(val review: Boolean) {
    Attention(false), Overdue(true), Calls(true),
    Offline(false), Unsupported(false), Missing(false),
    Blocked(true), Failed(true), Cancelled(true), Done(true), Unchanged(true),
}

internal val goalUsageWindow = UsageWindow.Day

internal fun reviewRoster(paired: List<String>, agents: List<Agent>, query: String, signals: (Agent) -> List<GoalSignal>): List<Agent> {
    val words = searchWords(query)
    return roster(paired, agents).filter { agentFound(it, words) && signals(it).any(GoalSignal::review) }
}

/** A person's checkpoint on this phone. Only the person can move the review clock. */
internal data class Goal(
    val objective: String,
    val doneWhen: String,
    val hours: Int,
    val checked: Long,
    val calls: Long? = null,
    val progress: String = "",
    val complete: Boolean = false,
    val watched: WatchedTask? = null,
) {
    init {
        require(objective.isNotBlank() && objective.length <= 240)
        require(doneWhen.isNotBlank() && doneWhen.length <= 500 && progress.length <= 500)
        require(hours in 1..720 && checked in 0..(Long.MAX_VALUE - 720 * 3600))
        require(calls == null || calls > 0)
        require(!complete || progress.isNotBlank())
    }

    val due get() = checked + hours * 3600L

    fun signals(now: Long, used: Long?, attention: Int): List<GoalSignal> = buildList {
        if (complete) return@buildList
        if (attention > 0) add(GoalSignal.Attention)
        if (now >= due) add(GoalSignal.Overdue)
        if (calls != null && used != null && used >= calls) add(GoalSignal.Calls)
    }

    fun assignment() = listOf(
        "Work toward this goal within your existing permissions: $objective",
        "Done when: $doneWhen",
        "Record evidence of progress and the next step at least every $hours hours while working. Tell me if you cannot schedule a checkpoint.",
        "If blocked, explain the decision, options, recommendation and impact. Wait for my answer before the blocked step. Continue independent work.",
        "After my answer, acknowledge what you understood and report whether work resumed. Confirm completion with evidence.",
    ).joinToString("\n\n")

    fun encode(): String = JSONObject().put("objective", objective).put("done", doneWhen)
        .put("hours", hours).put("checked", checked).put("calls", calls)
        .put("progress", progress).put("complete", complete)
        .put("task", watched?.id).put("placed", watched?.placed).toString()

    companion object {
        fun decode(raw: String): Goal? = runCatching {
            val obj = JSONObject(raw)
            Goal(obj.getString("objective"), obj.getString("done"), obj.getInt("hours"),
                obj.getLong("checked"), if (obj.has("calls")) obj.getLong("calls") else null,
                obj.getString("progress"), obj.getBoolean("complete"),
                if (obj.has("task")) WatchedTask(obj.getString("task"), obj.getLong("placed")) else null)
        }.getOrNull()
    }
}

internal class Goals(private val save: (String, String?) -> Unit) {
    private val entries = mutableStateMapOf<String, Goal>()
    operator fun get(address: String) = entries[address]
    fun restore(data: Map<String, *>) {
        data.forEach { (key, value) ->
            if (value is String) Goal.decode(value)?.let { entries.putIfAbsent(key, it) }
        }
    }
    fun set(address: String, goal: Goal?) {
        if (goal == null) entries.remove(address) else entries[address] = goal
        save(address, goal?.encode())
    }
    fun forget(host: String) = entries.keys.filter { AgentKey.of(it).host == host }.forEach { set(it, null) }
    fun clear() = entries.keys.toList().forEach { set(it, null) }
}

internal data class WatchedTask(val id: String, val placed: Long) {
    fun matches(agent: Agent, task: AgentTask) =
        task.assigneeAddress == agent.address && task.id == id && task.placed == placed
}

/** State age is a reason to check, never proof the agent stopped working. */
internal fun Goal.taskWarning(
    task: AgentTask?, now: Long, connected: Boolean = true, supported: Boolean = true, paused: Boolean = false,
): GoalSignal? {
    if (complete || watched == null) return null
    if (!connected) return GoalSignal.Offline
    if (!supported) return GoalSignal.Unsupported
    if (paused) return null
    if (task == null) return GoalSignal.Missing
    val overdue = task.since > 0 && task.since <= now && now - task.since >= hours * 3600L && now >= due
    return when (task.state) {
        TaskState.Blocked -> if (overdue) GoalSignal.Blocked else null
        TaskState.Failed -> GoalSignal.Failed
        TaskState.Cancelled -> GoalSignal.Cancelled
        TaskState.Done -> GoalSignal.Done
        TaskState.Running, TaskState.Queued -> if (overdue) GoalSignal.Unchanged else null
    }
}
