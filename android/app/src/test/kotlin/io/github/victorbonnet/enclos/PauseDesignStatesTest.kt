package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The approved v3 pause design (t_ac366ce9) where the earlier build departed
 * from it: board D panels 9 and 10 (the State row and every agent read
 * `not known` when the phone is away from the host or the host cannot read its
 * state) and board B frame 14 (the dialog's answering-now and one-question
 * paragraphs).
 */
class PauseDesignStatesTest {
    private val s = "coder-lab"

    private val running = parsePauseState(pauseStateFrame(1L, pauseRow(s, paused = false)))
    private val paused = parsePauseState(pauseStateFrame(1L, pauseRow(s, paused = true), partly = true))
    private val unreadableRow = parsePauseState(pauseStateFrame(1L, pauseRow(s, paused = false, why = "a_later_word")))
    private val unreadableHost = parsePauseState(org.json.JSONObject().put("type", "pause.state"))

    @Test
    fun away_from_the_host_the_state_row_and_every_agent_read_not_known() {
        // Board D panel 9: no stale word, whatever the phone last listed.
        assertEquals("not known", sandboxStateWord(null, "running", s, connected = false))
        assertEquals("not known", sandboxStateWord(null, "stopped", s, connected = false))
        assertEquals("not known", sandboxStateWord(null, null, s, connected = false))
        assertEquals("not known", sandboxAgentRowStatus(null, "running", s, connected = false))
        assertEquals("not known", sandboxAgentRowStatus(null, "stopped", s, connected = false))
    }

    @Test
    fun an_unreadable_state_reads_not_known_in_the_state_row_and_every_agent() {
        // Board D panel 10.
        assertEquals("not known", sandboxStateWord(unreadableRow, "running", s))
        assertEquals("not known", sandboxStateWord(unreadableHost, "running", s))
        assertEquals("not known", sandboxAgentRowStatus(unreadableRow, "running", s))
        assertEquals("not known", sandboxAgentRowStatus(unreadableHost, "running", s))
    }

    @Test
    fun a_connected_readable_state_keeps_its_word() {
        assertEquals("running", sandboxStateWord(running, "running", s))
        assertEquals("paused", sandboxStateWord(paused, "running", s))
        assertEquals("stopped", sandboxStateWord(null, "stopped", s))
        assertEquals("paused", sandboxAgentRowStatus(paused, "running", s))
        assertEquals(null, sandboxAgentRowStatus(running, "running", s))
    }

    @Test
    fun frame_14_one_agent_answering_and_one_question_waiting() {
        val paragraphs = pauseConfirmParagraphs(
            host = "mac",
            sandbox = s,
            agentCount = 2,
            lastDayUsage = "1.2M tokens",
            waitingQuestions = 1,
            waitingHeldTasks = 0,
            answeringNow = listOf("Adrian"),
        )
        assertEquals(
            listOf(
                "2 agents run in coder-lab, and they used 1.2M tokens in the last 24 hours. Pausing stops the runtime of coder-lab now, including any answer being written. The rest of mac keeps running and keeps spending.",
                "Its files stay on mac: a pause does not write into any sandbox home. A question an agent is waiting on stops with it.",
                "Until the next update, mac can still start coder-lab again.",
                "Adrian is answering now. Pausing stops that answer.",
                "Waiting for you in coder-lab: 1 question. Pausing does not answer it, and it stops with coder-lab.",
            ),
            paragraphs,
        )
    }

    @Test
    fun no_answering_paragraph_without_exactly_one_agent_answering() {
        // None answering: nothing to say. Two or more: no approved wording, so
        // the first paragraph's "including any answer being written" stands alone.
        for (answering in listOf(emptyList(), listOf("Adrian", "Lead"))) {
            val paragraphs = pauseConfirmParagraphs("mac", s, 2, null, 0, 0, answeringNow = answering)
            assertFalse(answering.toString(), paragraphs.any { "answering now" in it })
            assertEquals(3, paragraphs.size)
        }
    }

    @Test
    fun several_waiting_items_keep_the_plural_line() {
        assertEquals(
            "Waiting for you in coder-lab: 1 question and 1 held task. Pausing does not answer them.",
            pauseConfirmParagraphs("mac", s, 2, null, 1, 1).last(),
        )
        assertEquals(
            "Waiting for you in coder-lab: 2 questions. Pausing does not answer them.",
            pauseConfirmParagraphs("mac", s, 2, null, 2, 0).last(),
        )
    }
}
