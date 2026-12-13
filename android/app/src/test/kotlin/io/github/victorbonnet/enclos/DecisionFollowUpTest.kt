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

    @Test fun onlyMatchingHomesCountTowardThePage() {
        val cards = (1..11).map { answer.copy(task = "$it") }
        val home = Conversation("host", "box/a", "home", home = true)
        val unrelated = listOf(home.copy(host = "other"), home.copy(agent = "box/b"), home.copy(home = false))
        assertEquals(0, FollowUpPage(cards, unrelated, FOLLOW_UP_PAGE).total)
        val first = FollowUpPage(cards, unrelated + home, FOLLOW_UP_PAGE)
        assertEquals(11, first.total)
        assertEquals(cards.take(10), first.visible)
        assertTrue(first.more)
        assertFalse(FollowUpPage(cards, listOf(home), 2 * FOLLOW_UP_PAGE).more)
    }

    @Test fun aDecisionHasAtMostOneLocation() {
        val row = OpenItem("host", "task", "held_task", "box/a", "home", "", 0, false, "held:2")
        for (item in listOf(row, row.copy(version = "held:3"), row.copy(version = "bad"),
            row.copy(expired = true), row.copy(waitsOnTeam = true))) {
            val location = decisionLocation(answer, item)
            assertEquals(location == DecisionLocation.Waiting, waitingOnAgents(listOf(answer), mapOf(item.key to item)).isNotEmpty())
            assertEquals(location == DecisionLocation.NeedsYou, withoutAnswered(listOf(item), mapOf(answer.key to answer)).isNotEmpty())
        }
    }
}
