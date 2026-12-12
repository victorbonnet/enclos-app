package io.github.victorbonnet.enclos

import org.junit.Assert.*
import org.junit.Test

class DecisionFollowUpTest {
    private val answer = HeldTask("host", "box/a", "home", "task", "title", reason = "why",
        since = 10, resume = "", stateWire = "answered", revision = 2)
    @Test fun anAnswerCannotHideANewerDecisionOrClaimCompletion() {
        val row = OpenItem("host", "task", "held_task", "box/a", "home", "", 0, false, "held:3")
        assertTrue(waitingOnAgents(listOf(answer), mapOf(row.key to row)).isEmpty())
        for (state in HeldTaskState.entries) {
            val result = waitingOnAgents(listOf(answer.copy(stateWire = state.wire)), emptyMap())
            assertEquals(state == HeldTaskState.Answered, result.isNotEmpty())
        }
    }

    @Test fun sameTaskAcrossHostsAndAgentsKeepsEveryAnswerInOldestHoldOrder() {
        for (size in listOf(10, 50, 100)) {
            val cards = (1..size).map { answer.copy(host = "host${it % 2}", agent = "box/a$it", since = it.toLong()) }
            val pages = waitingOnAgents(cards.reversed(), emptyMap()).chunked(FOLLOW_UP_PAGE)
            assertEquals(cards, pages.flatten())
            assertEquals(size / FOLLOW_UP_PAGE, pages.size)
        }
    }
}
