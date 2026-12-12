package io.github.victorbonnet.enclos

import org.junit.Assert.*
import org.junit.Test

class GoalTest {
    private val goal = Goal("Release", "CI passes", 1, 100, 8)
    @Test fun assignmentLeavesPrivateNotesOnPhone() {
        val message = goal.copy(progress = "private note").assignment()
        assertTrue(message.contains(goal.objective) && message.contains(goal.doneWhen))
        assertFalse(message.contains("private note"))
    }
    @Test fun thresholdsAndUnknownUsage() {
        assertTrue(goal.signals(3699, null, 0).isEmpty())
        assertEquals(listOf(GoalSignal.Attention, GoalSignal.Overdue, GoalSignal.Calls),
            goal.signals(3700, 8, 1))
        assertTrue(goal.copy(progress = "tag", complete = true).signals(4000, 9, 1).isEmpty())
        assertTrue(runCatching { goal.copy(complete = true) }.isFailure)
    }
    @Test fun rosterKeepsIdleAgentsAndExcludesAttentionAlone() {
        val agent = Agent("lab", "team/a", "hermes", emptyList())
        fun rows(query: String, now: Long) = reviewRoster(listOf("lab"), listOf(agent), query) { goal.signals(now, null, 1) }
        assertTrue(rows("", 100).isEmpty())
        assertEquals(listOf(agent), rows("team", goal.due))
        assertTrue(rows("other", goal.due).isEmpty())
    }

    @Test fun optionalLimitAndCompletedGoalRoundTrip() {
        val done = goal.copy(calls = null, progress = "release tag", complete = true)
        assertEquals(done, Goal.decode(done.encode()))
    }

    @Test fun persistenceAndHostIsolation() {
        val records = mutableMapOf<String, String?>()
        val store = Goals { key, value -> records[key] = value }
        listOf("a", "ab").forEach { store.set("$it/lab/x", goal) }
        val restored = Goals { _, _ -> }
        restored.restore(records + ("a/lab/bad" to "{}"))
        restored.forget("a")
        assertNull(restored["a/lab/x"])
        assertEquals(goal, restored["ab/lab/x"])
        restored.clear()
        assertNull(restored["ab/lab/x"])
    }
}
