package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [historyPlan]: which status lines each item draws, and which lines a day
 * separator heads (issue #122). Synthetic lines; a day is the UTC day number,
 * so nothing here depends on the phone's zone (the screen's own test,
 * ConversationDayLabelsTest, fixes one).
 */
class HistoryPlanTest {
    private fun at(day: Int, hour: Int) = day * 86_400L + hour * 3_600L
    private val day: (Long) -> String = { (it / 86_400).toString() }

    private fun status(seq: Long, time: Long) = Line(seq, "agent", "notice $seq", "status", time)
    private fun person(seq: Long, time: Long) = Line(seq, "person", "said $seq", "message", time)
    private fun reply(seq: Long, time: Long) = Line(seq, "agent", "reply $seq", "reply", time)
    private val file = Attachment("f1", "application/pdf", "report.pdf", 10)

    private fun plan(lines: List<Line>, expanded: Set<Long> = emptySet(), cardAfter: (Int) -> Boolean = { false }) =
        historyPlan(lines, expanded, cardAfter, day)

    /** By index: the seqs each status item draws, and whether it has the fold control. */
    private fun HistoryPlan.drawn() = status.mapValues { (_, item) -> item.notices.map { it.seq } to item.control }

    @Test fun no_history_has_no_separator() {
        assertEquals(HistoryPlan(emptyMap(), emptySet()), plan(emptyList()))
    }

    @Test fun a_folded_run_across_days_shows_its_last_line_under_its_own_day_only() {
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)), status(3, at(3, 9)), status(4, at(4, 9)), reply(5, at(4, 10)))
        val plan = plan(lines)
        assertEquals(mapOf(3 to (listOf(4L) to true)), plan.drawn())
        assertEquals(StatusItem(listOf(lines[3]), run = 4, count = 3, control = true), plan.status[3])
        // Days 2 and 3 show nothing: no separator; day 4 heads the folded run.
        assertEquals(setOf(0, 3), plan.separators)
    }

    @Test fun an_expanded_run_across_days_is_drawn_a_day_at_a_time_with_one_control() {
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)), status(3, at(2, 11)), status(4, at(3, 9)), status(5, at(4, 9)), reply(6, at(4, 10)))
        val plan = plan(lines, expanded = setOf(5L))
        // Day 2's two notices together, the control above them; one item for day 3, one for day 4.
        assertEquals(mapOf(2 to (listOf(2L, 3L) to true), 3 to (listOf(4L) to false), 4 to (listOf(5L) to false)), plan.drawn())
        assertEquals(setOf(4), plan.status.values.map { it.count }.toSet())
        assertEquals(setOf(5L), plan.status.values.map { it.run }.toSet())
        // Each day once, heading its first shown item: day 2's at the item that draws it.
        assertEquals(setOf(0, 2, 3, 4), plan.separators)
    }

    @Test fun every_status_line_is_drawn_exactly_once_when_expanded() {
        val lines = (1L..7L).map { status(it, at(it.toInt() / 3, it.toInt())) }
        val plan = plan(lines, expanded = setOf(7L))
        assertEquals(lines.map { it.seq }, plan.status.toSortedMap().values.flatMap { item -> item.notices.map { it.seq } })
        assertEquals(1, plan.status.values.count { it.control })
    }

    @Test fun a_run_on_one_day_expanded_is_one_item_as_before() {
        val lines = listOf(status(1, at(1, 9)), status(2, at(1, 10)), status(3, at(1, 11)))
        val plan = plan(lines, expanded = setOf(3L))
        assertEquals(mapOf(2 to (listOf(1L, 2L, 3L) to true)), plan.drawn())
        assertEquals(setOf(2), plan.separators)
    }

    @Test fun a_single_status_line_is_drawn_without_a_control() {
        val plan = plan(listOf(status(1, at(1, 9))))
        assertEquals(mapOf(0 to (listOf(1L) to false)), plan.drawn())
        assertEquals(setOf(0), plan.separators)
    }

    @Test fun a_folded_line_on_the_day_of_messages_adds_no_second_separator_either_way_round() {
        // Folded away first, then a person's message and a reply, then a folded run closing the day.
        val before = listOf(status(1, at(1, 8)), status(2, at(1, 9)), person(3, at(1, 10)), reply(4, at(1, 11)), status(5, at(1, 12)), status(6, at(1, 13)))
        assertEquals(setOf(1), plan(before).separators)
        // A message first, then the folded run.
        val after = listOf(person(1, at(1, 8)), status(2, at(1, 9)), status(3, at(1, 10)))
        assertEquals(setOf(0), plan(after).separators)
    }

    @Test fun a_day_with_only_folded_lines_between_shown_days_has_no_separator() {
        // Day 1's message; day 2 only the folded part of a run ending on day 3; day 3's reply.
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)), status(3, at(2, 10)), status(4, at(3, 9)), reply(5, at(3, 10)))
        assertEquals(setOf(0, 3), plan(lines).separators)
    }

    @Test fun a_status_line_with_a_file_is_a_message_and_keeps_its_day() {
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)).copy(attachments = listOf(file)), status(3, at(3, 9)), status(4, at(3, 10)))
        val plan = plan(lines)
        // The one with the file is not folded: its own item, its own day.
        assertEquals(mapOf(3 to (listOf(4L) to true)), plan.drawn())
        assertEquals(setOf(0, 1, 3), plan.separators)
    }

    @Test fun a_message_with_a_blank_body_still_heads_its_day() {
        val blank = Line(2, "agent", "", "reply", at(2, 9), attachments = listOf(file))
        val notify = Line(3, "agent", "", "notify", at(3, 9))
        assertEquals(setOf(0, 1, 2), plan(listOf(person(1, at(1, 10)), blank, notify)).separators)
    }

    @Test fun steps_or_usage_of_a_folded_line_still_show_under_its_day() {
        val stepped = status(2, at(2, 9)).copy(steps = listOf(Step("c1", "ls", null, done = true)))
        val used = status(3, at(3, 9)).copy(usage = UsageTotal(calls = 1))
        val lines = listOf(person(1, at(1, 10)), stepped, used, status(4, at(4, 9)))
        val folded = plan(lines)
        assertEquals(mapOf(3 to (listOf(4L) to true)), folded.drawn())
        assertEquals(setOf(0, 1, 2, 3), folded.separators)
        // Expanded: the steps start a new item above their line, the usage ends one after its line.
        val open = plan(lines, expanded = setOf(4L))
        assertEquals(mapOf(1 to (listOf(2L) to true), 2 to (listOf(3L) to false), 3 to (listOf(4L) to false)), open.drawn())
        assertEquals(setOf(0, 1, 2, 3), open.separators)
    }

    @Test fun a_task_card_after_a_status_line_keeps_its_place_under_that_lines_day() {
        // A card placed after line 1 (index), all on one day: the run splits around it, one separator.
        val lines = listOf(status(1, at(1, 9)), status(2, at(1, 10)), status(3, at(1, 11)))
        val open = plan(lines, expanded = setOf(3L), cardAfter = { it == 1 })
        assertEquals(mapOf(1 to (listOf(1L, 2L) to true), 2 to (listOf(3L) to false)), open.drawn())
        assertEquals(setOf(1), open.separators)
        // Folded, the card is the first thing of day 1 shown: the separator heads it, once.
        val folded = plan(lines, cardAfter = { it == 1 })
        assertEquals(mapOf(2 to (listOf(3L) to true)), folded.drawn())
        assertEquals(setOf(1), folded.separators)
    }

    @Test fun a_task_card_before_the_first_line_gives_no_day() {
        // placedAfter's -1: drawn below the history's start, no line's day.
        val lines = listOf(status(1, at(1, 9)), status(2, at(2, 9)))
        assertEquals(setOf(1), plan(lines, cardAfter = { it == -1 }).separators)
    }

    @Test fun a_run_expanded_by_another_key_stays_folded() {
        val lines = listOf(status(1, at(1, 9)), status(2, at(2, 9)), person(3, at(2, 10)), status(4, at(3, 9)), status(5, at(3, 10)))
        val plan = plan(lines, expanded = setOf(5L))
        assertEquals(mapOf(1 to (listOf(2L) to true), 4 to (listOf(4L, 5L) to true)), plan.drawn())
        assertEquals(setOf(1, 4), plan.separators)
    }
}
