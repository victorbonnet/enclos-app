package io.github.victorbonnet.enclos

import org.junit.Assert.*
import org.junit.Test

class GoalRoutineTest {
    private val goal = Goal("Release", "CI passes", 12, 100, 8, "private note")
    @Test fun reviewedScheduleAndDestinationSurviveTheWireFormat() {
        val definition = goal.reviewRoutine("home")
        assertNull(definition.problem())
        assertEquals(RoutineSchedule.Interval(720L), definition.schedule)
        assertEquals("home", definition.delivery)
        assertTrue(definition.prompt.contains(goal.objective))
        assertTrue(definition.prompt.contains(goal.doneWhen))
        assertFalse(definition.prompt.contains(goal.progress))
        assertEquals(definition, RoutineDefinition.from(definition.json()))
    }
    @Test fun intervalBoundsSurviveValidation() {
        for ((hours, minutes) in listOf(1 to 60L, 720 to 43200L)) {
            val definition = goal.copy(hours = hours).reviewRoutine("home")
            assertEquals(RoutineSchedule.Interval(minutes), definition.schedule)
            assertNull(definition.problem())
            assertEquals(definition, RoutineDefinition.from(definition.json()))
        }
    }

    @Test fun noCompletedGoalOrMissingDestination() {
        assertTrue(runCatching { goal.copy(complete = true).reviewRoutine("home") }.isFailure)
        assertTrue(runCatching { goal.reviewRoutine("") }.isFailure)
    }
}
