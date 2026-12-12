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
        assertNotNull(goal.taskWarning(task.copy(state = TaskState.Blocked), 300))
        assertNotNull(goal.taskWarning(task.copy(state = TaskState.Failed), 300))
        assertEquals("Task done · verify the goal", goal.taskWarning(task.copy(state = TaskState.Done), 300))
        assertEquals("Task no longer reported", goal.taskWarning(null, 300))
    }
}
