package io.github.victorbonnet.enclos

import org.junit.Assert.*
import org.junit.Test

class GoalTaskTest {
    private val task = AgentTask("a", "1", "test", "box/dev", null, null, TaskState.Running, 100, null)
    private val goal = Goal("ship", "green", 1, 200, watched = WatchedTask("1", 100))

    @Test fun noSilentReassignment() {
        val watch = requireNotNull(Goal.decode(goal.encode())?.watched)
        val agent = Agent("a", "box/dev", "hermes", listOf("tasks"))
        assertTrue(watch.matches(agent, task))
        assertFalse(watch.matches(agent, task.copy(host = "b")))
        assertFalse(watch.matches(agent, task.copy(assignee = "box/test")))
        assertFalse(watch.matches(agent, task.copy(placed = 200)))
    }

    @Test fun staleStateRespectsReviewAndTransitionTimes() {
        assertNull(goal.taskWarning(task, 3799))
        assertNotNull(goal.taskWarning(task, 3800))
        assertNull(goal.taskWarning(task.copy(since = 301), 3800))
        assertNull(goal.taskWarning(task.copy(state = TaskState.Blocked), 300))
        assertEquals(GoalSignal.Blocked, goal.taskWarning(task.copy(state = TaskState.Blocked), 3800))
        assertNotNull(goal.taskWarning(task.copy(state = TaskState.Failed), 300))
        assertEquals(GoalSignal.Done, goal.taskWarning(task.copy(state = TaskState.Done), 300))
        assertEquals(GoalSignal.Missing, goal.taskWarning(null, 300))
    }

    @Test fun unavailableAndPausedSourcesDoNotCauseReviews() {
        val failed = task.copy(state = TaskState.Failed)
        assertFalse(requireNotNull(goal.taskWarning(failed, 300, connected = false)).review)
        assertFalse(requireNotNull(goal.taskWarning(failed, 300, supported = false)).review)
        assertNull(goal.taskWarning(failed, 300, paused = true))
        assertFalse(requireNotNull(goal.taskWarning(null, 300)).review)
    }

    @Test fun wireUpdatesWithoutPlacementKeepTheOriginalWatchThroughRestart() {
        fun wire(value: AgentTask) = AgentTask.from("a", org.json.JSONObject()
            .put("task", value.json().apply { remove("placed") }))
        val first = TaskCache().received(wire(task))
        val restored = TaskCache()
        restored.load(listOf(requireNotNull(AgentTask.kept(first.json().toString()))))
        val updated = restored.received(wire(task.copy(since = 900, state = TaskState.Blocked)))
        assertTrue(requireNotNull(goal.watched).matches(Agent("a", "box/dev", "hermes", listOf("tasks")), updated))
    }
}
