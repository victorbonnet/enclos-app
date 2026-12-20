package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * [historyPlan]: which status lines each item draws, and which lines a day
 * separator heads (issue #122). Synthetic lines; a day is the UTC date, so
 * nothing here depends on the phone's zone (the screen's own test,
 * ConversationDayLabelsTest, fixes one).
 */
class HistoryPlanTest {
    private fun at(day: Int, hour: Int) = day * 86_400L + hour * 3_600L
    private val day: (Long) -> LocalDate = { LocalDate.ofEpochDay(Math.floorDiv(it, 86_400L)) }

    private fun status(seq: Long, time: Long) = Line(seq, "agent", "notice $seq", "status", time)
    private fun person(seq: Long, time: Long) = Line(seq, "person", "said $seq", "message", time)
    private fun reply(seq: Long, time: Long) = Line(seq, "agent", "reply $seq", "reply", time)
    private val file = Attachment("f1", "application/pdf", "report.pdf", 10)

    /** [cardAfter]: the time the first task card after a line (by index) was placed, null for none. */
    private fun plan(lines: List<Line>, expanded: Set<Long> = emptySet(), cardAfter: (Int) -> Long? = { null }) =
        historyPlan(lines, expanded, cardAfter, day)

    /** By index: the seqs each status item draws, and whether it has the fold control. */
    private fun HistoryPlan.drawn() = status.mapValues { (_, item) -> item.notices.map { it.seq } to item.control }

    @Test fun completions_fold_with_notices_but_requests_and_files_stay_visible() {
        val event = TaskEvent("task", "Build", null, TaskEventKind.Done, TaskState.Done)
        val done = Line(1, "agent", "ignored", TASK_EVENT, at(1, 10), taskEvent = event)
        val notice = status(2, at(2, 10))
        val last = done.copy(seq = 3, time = at(2, 11))
        val lines = listOf(done, notice, last)
        assertEquals(mapOf(2 to (listOf(3L) to true)), plan(lines).drawn())
        assertEquals(setOf(2), plan(lines).separators)
        val folded = historyItems(lines, plan(lines), emptyMap())
        assertEquals(listOf("run-1", "day-run-1"), folded.map { it.key })
        val open = plan(lines, setOf(1L))
        assertEquals(lines, open.status.getValue(2).notices)
        assertEquals(setOf(0, 1), open.separators)
        val boundaries = listOf(
            done.copy(attachments = listOf(file)), done.copy(taskEvent = event.copy(state = TaskState.Blocked)),
            notice.copy(heldTask = "held"), notice.copy(question = "q"),
            reply(2, at(2, 10)).copy(kind = "notify"),
        ) + TaskEventKind.entries.filter { it != TaskEventKind.Done }.map { done.copy(taskEvent = event.copy(event = it)) }
        for (boundary in boundaries) {
            val split = listOf(done, boundary.copy(seq = 2), last)
            val items = historyItems(split, plan(split), emptyMap())
            assertEquals(listOf(3L, 2L, 1L), items.filterIsInstance<HistoryItem.Entry>().map { split[it.line].seq })
            assertEquals(setOf(0, 2), plan(split).status.keys)
        }
    }

    @Test fun no_history_has_no_separator() {
        assertEquals(HistoryPlan(emptyMap(), emptySet()), plan(emptyList()))
    }

    @Test fun a_folded_run_across_days_shows_its_last_line_under_its_own_day_only() {
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)), status(3, at(3, 9)), status(4, at(4, 9)), reply(5, at(4, 10)))
        val plan = plan(lines)
        assertEquals(mapOf(3 to (listOf(4L) to true)), plan.drawn())
        assertEquals(StatusItem(listOf(lines[3]), members = listOf(2L, 3L, 4L), open = false), plan.status[3])
        assertEquals(2L, plan.status.getValue(3).run)
        assertEquals("run-2", plan.status.getValue(3).key)
        // Days 2 and 3 show nothing: no separator; day 4 heads the folded run.
        assertEquals(setOf(0, 3), plan.separators)
    }

    /** What an item draws, top to bottom, as text: `day 3`, `notices 2 3`, `steps 2`, `usage 3`, `card t`. */
    private fun HistoryItem.Entry.drawing() = parts.map { part ->
        when (part) {
            is RunPart.Notices -> "notices " + part.lines.joinToString(" ") { it.seq.toString() }
            is RunPart.Day -> "day ${part.line}"
            is RunPart.Steps -> "steps ${part.line}"
            is RunPart.Usage -> "usage ${part.line}"
            is RunPart.Card -> "card ${part.task.id}"
        }
    }

    @Test fun an_expanded_run_across_days_is_one_item_with_one_control_and_each_days_separator_in_it() {
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)), status(3, at(2, 11)), status(4, at(3, 9)), status(5, at(4, 9)), reply(6, at(4, 10)))
        val plan = plan(lines, expanded = setOf(5L))
        // One item, at the run's last line, keyed as the run folded: every notice, the control above the first.
        assertEquals(mapOf(4 to (listOf(2L, 3L, 4L, 5L) to true)), plan.drawn())
        assertEquals(listOf("run-2"), plan.status.values.map { it.key })
        assertEquals(4, plan.status.getValue(4).count)
        // Each day once, at its first line shown: day 2 above the run's item, days 3 and 4 in it.
        assertEquals(setOf(0, 1, 3, 4), plan.separators)
        val items = historyItems(lines, plan, emptyMap())
        assertEquals(listOf<Any>(6L, "run-2", "day-run-2", 1L, "day-1"), items.map { it.key })
        val run = items.filterIsInstance<HistoryItem.Entry>().single { it.key == "run-2" }
        assertEquals(listOf("notices 2 3", "day 3", "notices 4", "day 4", "notices 5"), run.drawing())
        // Folded, the same item draws the last line alone.
        val folded = historyItems(lines, plan(lines), emptyMap()).filterIsInstance<HistoryItem.Entry>().single { it.key == "run-2" }
        assertEquals(listOf("notices 5"), folded.drawing())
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
        // The day at its first line, above the run's item.
        assertEquals(setOf(0), plan.separators)
        assertEquals(listOf<Any>("run-1", "day-run-1"), historyItems(lines, plan, emptyMap()).map { it.key })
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
        // Expanded: one item; the first line's steps above it, with its day; the usage after its line, in it.
        val open = plan(lines, expanded = setOf(4L))
        assertEquals(mapOf(3 to (listOf(2L, 3L, 4L) to true)), open.drawn())
        assertEquals(setOf(0, 1, 2, 3), open.separators)
        val items = historyItems(lines, open, emptyMap())
        assertEquals(listOf<Any>("run-2", "steps-2", "day-run-2", 1L, "day-1"), items.map { it.key })
        assertEquals(
            listOf("notices 2", "day 2", "notices 3", "usage 2", "day 3", "notices 4"),
            items.filterIsInstance<HistoryItem.Entry>().single { it.key == "run-2" }.drawing(),
        )
        // A later line's steps, in the item, above that line.
        val later = listOf(person(1, at(1, 10)), status(2, at(2, 9)), stepped.copy(seq = 3, time = at(2, 10)))
        assertEquals(
            listOf("notices 2", "steps 2", "notices 3"),
            historyItems(later, plan(later, expanded = setOf(3L)), emptyMap()).filterIsInstance<HistoryItem.Entry>().single { it.key == "run-2" }.drawing(),
        )
    }

    @Test fun a_task_card_after_a_status_line_keeps_its_place_under_that_lines_day() {
        // A card placed after line 1 (index), all on one day: in the open run's item, after that line; one separator, above the item.
        val lines = listOf(status(1, at(1, 9)), status(2, at(1, 10)), status(3, at(1, 11)))
        val card: (Int) -> Long? = { if (it == 1) at(1, 10) else null }
        val open = plan(lines, expanded = setOf(3L), cardAfter = card)
        assertEquals(mapOf(2 to (listOf(1L, 2L, 3L) to true)), open.drawn())
        assertEquals(setOf(0), open.separators)
        val task = AgentTask("synthetic-host", "t_synthetic", "Synthetic task", "box/agent", null, "synthetic-conversation", TaskState.Running, at(1, 10), null)
        val items = historyItems(lines, open, mapOf(1 to listOf(task)))
        assertEquals(listOf<Any>("run-1", "day-run-1"), items.map { it.key })
        assertEquals(
            listOf("notices 1 2", "card t_synthetic", "notices 3"),
            items.filterIsInstance<HistoryItem.Entry>().single().drawing(),
        )
        // Folded, the card is the first thing of day 1 shown: the separator heads it, once.
        val folded = plan(lines, cardAfter = card)
        assertEquals(mapOf(2 to (listOf(3L) to true)), folded.drawn())
        assertEquals(setOf(1), folded.separators)
    }

    @Test fun a_task_card_before_the_first_line_gives_no_day() {
        // placedAfter's -1: drawn below the history's start, no line's day.
        val lines = listOf(status(1, at(1, 9)), status(2, at(2, 9)))
        assertEquals(setOf(1), plan(lines, cardAfter = { if (it == -1) at(1, 8) else null }).separators)
    }

    @Test fun a_task_card_placed_on_another_day_than_the_line_folded_away_before_it_gives_that_day_none() {
        // Day 1's notice folded away, a card placed on day 2 after it, day 3's notice shown.
        val lines = listOf(status(1, at(1, 9)), status(2, at(3, 9)))
        val card: (Int) -> Long? = { if (it == 0) at(2, 12) else null }
        val folded = plan(lines, cardAfter = card)
        assertEquals(mapOf(1 to (listOf(2L) to true)), folded.drawn())
        // Day 1 shows nothing and the card is not of day 1: only day 3's separator. The card gets no day of its own.
        assertEquals(setOf(1), folded.separators)
        // Expanded, day 1's notice shows (its own separator), the card keeps its place after it, then day 3's.
        val open = plan(lines, expanded = setOf(2L), cardAfter = card)
        assertEquals(mapOf(1 to (listOf(1L, 2L) to true)), open.drawn())
        assertEquals(setOf(0, 1), open.separators)
    }

    @Test fun days_years_apart_are_two_days_though_they_read_the_same() {
        // 4 March 2019 and 4 March 2024 are both a Monday: `mon 4 mar` both.
        fun on(year: Int, hour: Int) = LocalDate.of(year, 3, 4).atTime(hour, 0).toEpochSecond(ZoneOffset.UTC)
        val lines = listOf(person(1, on(2019, 10)), status(2, on(2019, 11)), status(3, on(2024, 9)), reply(4, on(2024, 10)))
        assertEquals(setOf(0, 2), plan(lines).separators)
        val open = plan(lines, expanded = setOf(3L))
        // Expanded, each notice under its own day, the later year's separator in the run's item.
        assertEquals(mapOf(2 to (listOf(2L, 3L) to true)), open.drawn())
        assertEquals(setOf(0, 2), open.separators)
        assertEquals(
            listOf("notices 2", "day 2", "notices 3"),
            historyItems(lines, open, emptyMap()).filterIsInstance<HistoryItem.Entry>().single { it.key == "run-2" }.drawing(),
        )
    }

    @Test fun a_status_line_arriving_in_an_open_run_keeps_it_open_and_its_items_keys() {
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)), status(3, at(3, 9)))
        // Opened by its first line alone (the screen puts every line of it there: below).
        val before = plan(lines, expanded = setOf(2L))
        assertEquals(mapOf(2 to (listOf(2L, 3L) to true)), before.drawn())
        // A line on day 3 or day 4 joins the run's one item, still keyed as the run. It stays open, one control, its count grown.
        val sameDay = plan(lines + status(4, at(3, 10)), expanded = setOf(2L))
        assertEquals(mapOf(3 to (listOf(2L, 3L, 4L) to true)), sameDay.drawn())
        assertEquals(listOf(3), sameDay.status.values.map { it.count })
        assertEquals(listOf("run-2"), sameDay.status.values.map { it.key })
        val nextDay = plan(lines + status(4, at(4, 9)), expanded = setOf(2L))
        assertEquals(mapOf(3 to (listOf(2L, 3L, 4L) to true)), nextDay.drawn())
        assertEquals(setOf(1, 2, 3), nextDay.separators - 0)
        // Folded, the run's item keeps its key as lines arrive.
        assertEquals(listOf("run-2"), plan(lines + status(4, at(3, 10))).status.values.map { it.key })
        // Opened by any of its lines (one that was its first before an older one came back): still open.
        assertEquals(setOf(true), plan(lines + status(4, at(3, 10)), expanded = setOf(3L)).status.values.map { it.open }.toSet())
    }

    /**
     * A reply a sync brings into an open run (seq 12, between 11 and 13)
     * splits it in two: opened as the screen opens it, every line of it in
     * the expanded set, both parts stay open, each with its own control.
     * Opened by its first line only, the part after the reply would fold
     * away the notice being read.
     */
    @Test fun a_reply_splitting_an_open_run_leaves_both_parts_open() {
        val lines = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(11, at(2, 10)), status(13, at(3, 9)), status(14, at(3, 10)))
        val opened = setOf(10L, 11L, 13L, 14L)
        assertEquals(mapOf(4 to (listOf(10L, 11L, 13L, 14L) to true)), plan(lines, expanded = opened).drawn())
        val filled = lines.take(3) + reply(12, at(3, 8)) + lines.drop(3)
        val split = plan(filled, expanded = opened)
        assertEquals(mapOf(2 to (listOf(10L, 11L) to true), 5 to (listOf(13L, 14L) to true)), split.drawn())
        assertEquals(setOf(true), split.status.values.map { it.open }.toSet())
        assertEquals(listOf("run-10", "run-13"), split.status.toSortedMap().values.map { it.key })
        // Day 2 above the first part's item, at its first line; day 3 the reply, its first line shown, once.
        assertEquals(setOf(0, 1, 3), split.separators)
        assertEquals(listOf<Any>("run-13", 12L, "day-12", "run-10", "day-run-10", 1L, "day-1"), historyItems(filled, split, emptyMap()).map { it.key })
        // Opened by the first line alone, the later part folds: notice 13 is no longer drawn.
        assertEquals(mapOf(2 to (listOf(10L, 11L) to true), 5 to (listOf(14L) to true)), plan(filled, expanded = setOf(10L)).drawn())
    }

    /**
     * Five messages on day 1, a run over days 2 to 4 with nothing else on
     * them, a reply on day 4: the run open adds four items (two later days,
     * each with its separator) between the reply and what is older.
     */
    private val readingLines = (1L..5L).map { person(it, at(1, it.toInt())) } +
        listOf(status(6, at(2, 9)), status(7, at(3, 9)), status(8, at(4, 9)), reply(9, at(4, 10)))

    private fun items(lines: List<Line>, expanded: Set<Long> = emptySet()) = historyItems(lines, plan(lines, expanded), emptyMap())

    @Test fun history_items_are_in_the_lists_order_newest_first_each_line_with_its_separator_above() {
        assertEquals(
            listOf<Any>(9L, "run-6", "day-run-6", 5L, 4L, 3L, 2L, 1L, "day-1"),
            items(readingLines).map { it.key },
        )
        // Open, the run is still one item, the same, its later days in it.
        assertEquals(
            listOf<Any>(9L, "run-6", "day-run-6", 5L, 4L, 3L, 2L, 1L, "day-1"),
            items(readingLines, expanded = setOf(6L, 7L, 8L)).map { it.key },
        )
        // Steps above their line, usage below it.
        val stepped = readingLines.map {
            when (it.seq) {
                9L -> it.copy(steps = listOf(Step("c1", "ls", null, done = true)), usage = UsageTotal(calls = 1))
                else -> it
            }
        }
        assertEquals(listOf<Any>("usage-9", 9L, "steps-9", "run-6"), items(stepped).map { it.key }.take(4))
    }

    /**
     * The reading position a restored screen gets (its runs folded, which
     * are open not being saved): with nothing between the run's lines, the
     * open run is the same one item as folded, so every item keeps its index
     * and offset: the run's own folds from its edge below, as the list keeps
     * it; what is below the history keeps its place.
     */
    @Test fun a_restored_place_is_the_same_item_in_the_history_folded() {
        val open = items(readingLines, expanded = setOf(6L, 7L, 8L))
        val folded = items(readingLines)
        // Two items below the history (a bridge's notice, the working bubble, say).
        val below = 2
        fun place(key: Any?, offset: Int = 17) = restoredPlace(below + open.indexOfFirst { it.key == key }.coerceAtLeast(0), offset, key, open, folded, readingLines, date = day)
        // Message 3, older than the run: the same message, at the same offset.
        assertEquals(below + 5 to 17, place(3L))
        assertEquals(3L, folded[place(3L).first - below].key)
        assertEquals(below + 8 to 17, place("day-1"))
        // The run's item: the same, at the same offset; the separator above it, and the newest: the same item.
        assertEquals(below + 1 to 17, place("run-6"))
        assertEquals(below + 2 to 17, place("day-run-6"))
        assertEquals(below to 17, place(9L))
        // Not of the history: where it was.
        assertEquals(1 to 17, restoredPlace(1, 17, "working", open, folded, readingLines))
        assertEquals(1 to 17, restoredPlace(1, 17, null, open, folded, readingLines))
    }

    /**
     * A live task card placed on day 3 after the run's day-3 notice (index
     * 6): open, the card and day 3's separator are in the run's item;
     * folded, day 3 still shows the card, under its separator, both items of
     * their own above the run's. What is older than the run keeps its item
     * and offset, two items further from the newest; the run's item keeps its
     * offset, folding from its edge below, so the folded run's last line is
     * where the open run's was, and day 3's separator and card above it.
     * The separator above the open run heads day 2, which, folded, shows
     * nothing: its place goes to the run's topmost item folded, day 3's
     * separator, not to day 4's, though that one has the same key.
     */
    @Test fun a_restored_place_around_a_run_with_a_dated_card_in_it_keeps_what_is_older_and_the_runs_edge() {
        val task = AgentTask("synthetic-host", "t_synthetic", "Synthetic task", "box/agent", null, "synthetic-conversation", TaskState.Running, at(3, 12), null)
        val cards = mapOf(6 to listOf(task))
        val card: (Int) -> Long? = { cards[it]?.firstOrNull()?.placed }
        val open = historyItems(readingLines, plan(readingLines, expanded = setOf(6L, 7L, 8L), cardAfter = card), cards)
        val folded = historyItems(readingLines, plan(readingLines, cardAfter = card), cards)
        val taskKey = folded.single { it is HistoryItem.Card }.key
        assertEquals(listOf<Any>(9L, "run-6", "day-run-6", 5L), open.map { it.key }.take(4))
        assertEquals(
            listOf("notices 6", "day 6", "notices 7", "card t_synthetic", "day 7", "notices 8"),
            open.filterIsInstance<HistoryItem.Entry>().single { it.key == "run-6" }.drawing(),
        )
        assertEquals(listOf<Any>(9L, "run-6", "day-run-6", taskKey, "day-7", 5L), folded.map { it.key }.take(6))
        val below = 2
        fun place(key: Any) = restoredPlace(below + open.indexOfFirst { it.key == key }, 17, key, open, folded, readingLines, date = day)
        assertEquals(below + 1 to 17, place("run-6"))
        assertEquals(below + 4 to 17, place("day-run-6"))
        assertEquals("day-7", folded[place("day-run-6").first - below].key)
        assertEquals(below + 5 to 17, place(5L))
        assertEquals(below to 17, place(9L))
    }

    /**
     * The separator above an open run that, folded, heads nothing: after a
     * day-1 message, a run of three notices on day 2, a card placed on day 2
     * after its first. Open, day 2's separator is above the run's item.
     * Folded, it heads the card, and the run's item, on the same day, has
     * none. The reading at the open run's separator
     * goes to the run's topmost item folded, at the same offset, so what is
     * older than it stays where it was.
     */
    @Test fun a_restored_place_at_the_separator_of_an_open_run_that_folded_heads_nothing_keeps_what_is_older() {
        val lines = listOf(person(1, at(1, 10)), status(2, at(2, 9)), status(3, at(2, 10)), status(4, at(2, 11)))
        val task = AgentTask("synthetic-host", "t_synthetic", "Synthetic task", "box/agent", null, "synthetic-conversation", TaskState.Running, at(2, 9), null)
        val cards = mapOf(1 to listOf(task))
        val card: (Int) -> Long? = { cards[it]?.firstOrNull()?.placed }
        val open = historyItems(lines, plan(lines, expanded = setOf(2L), cardAfter = card), cards)
        val folded = historyItems(lines, plan(lines, cardAfter = card), cards)
        val taskKey = folded.single { it is HistoryItem.Card }.key
        assertEquals(listOf<Any>("run-2", "day-run-2", 1L, "day-1"), open.map { it.key })
        assertEquals(listOf<Any>("run-2", taskKey, "day-2", 1L, "day-1"), folded.map { it.key })
        val below = 1
        fun place(key: Any) = restoredPlace(below + open.indexOfFirst { it.key == key }, 17, key, open, folded, lines, date = day)
        // Day 2's separator, open, heads the run; folded, the one above the card: the same place.
        assertEquals(below + 2 to 17, place("day-run-2"))
        assertEquals(below + 3 to 17, place(1L))
        assertEquals(below to 17, place("run-2"))
    }

    /**
     * The separator above an open run heads its first day, and that day,
     * folded, still shows a card placed on it after the run's first line;
     * the run's last line is on another day. Open and folded, the separator
     * heading the run has the same key (`day-run-6`), but not the same day:
     * the reading at it goes to its day's separator folded, day 2's.
     */
    @Test fun a_restored_place_at_an_open_runs_separator_keeps_its_day_not_the_separator_with_its_key() {
        val task = AgentTask("synthetic-host", "t_synthetic", "Synthetic task", "box/agent", null, "synthetic-conversation", TaskState.Running, at(2, 12), null)
        val cards = mapOf(5 to listOf(task))
        val card: (Int) -> Long? = { cards[it]?.firstOrNull()?.placed }
        val open = historyItems(readingLines, plan(readingLines, expanded = setOf(6L, 7L, 8L), cardAfter = card), cards)
        val folded = historyItems(readingLines, plan(readingLines, cardAfter = card), cards)
        val taskKey = folded.single { it is HistoryItem.Card }.key
        assertEquals(listOf<Any>(9L, "run-6", "day-run-6", 5L), open.map { it.key }.take(4))
        assertEquals(listOf<Any>(9L, "run-6", "day-run-6", taskKey, "day-6", 5L), folded.map { it.key }.take(6))
        // Open, day-run-6 is day 2's; folded, day 4's.
        assertEquals(day(at(2, 0)), day(readingLines[open.single { it.key == "day-run-6" }.line].time))
        assertEquals(day(at(4, 0)), day(readingLines[folded.single { it.key == "day-run-6" }.line].time))
        val below = 1
        val place = restoredPlace(below + 2, 17, "day-run-6", open, folded, readingLines, date = day)
        assertEquals(below + 4 to 17, place)
        assertEquals("day-6", folded[place.first - below].key)
    }

    /**
     * An open run's item, the first visible, restored (as in the test
     * above's fixture, the card on day 3 instead): the lowest of what
     * folding keeps of it on the screen stays where it was; with none on the
     * screen, the nearest comes to its edge. Each mark's edges in pixels down
     * from the bottom of the list's content, the content 500 high.
     */
    @Test fun a_restored_place_in_an_open_runs_item_keeps_the_lowest_of_what_folding_keeps_on_the_screen() {
        val task = AgentTask("synthetic-host", "t_synthetic", "Synthetic task", "box/agent", null, "synthetic-conversation", TaskState.Running, at(3, 12), null)
        val cards = mapOf(6 to listOf(task))
        val card: (Int) -> Long? = { cards[it]?.firstOrNull()?.placed }
        val open = historyItems(readingLines, plan(readingLines, expanded = setOf(6L, 7L, 8L), cardAfter = card), cards)
        val folded = historyItems(readingLines, plan(readingLines, cardAfter = card), cards)
        val taskKey = folded.single { it is HistoryItem.Card }.key
        assertEquals(listOf<Any>(9L, "run-6", "day-run-6", taskKey, "day-7", 5L), folded.map { it.key }.take(6))
        val below = 1
        fun place(offset: Int, vararg marks: MarkPlace) =
            restoredPlace(below + 1, offset, "run-6", open, folded, readingLines, marks.toList(), 500f, date = day)
        fun mark(part: RunPart, top: Float, bottom: Float) = MarkPlace(RunMark.Part(part), top, bottom)
        val control = RunMark.Control
        val last = RunMark.Last
        // Day 3's separator and the card on the screen, day 4's and the last line below it: the card, the lower, stays.
        assertEquals(
            below + 3 to -90,
            place(150, MarkPlace(control, -900f, -880f), mark(RunPart.Day(6), -480f, -460f), mark(RunPart.Card(6, task), -190f, -90f),
                mark(RunPart.Day(7), 40f, 60f), MarkPlace(last, 110f, 150f)),
        )
        // Day 4's separator on the screen too, the lowest: it stays, heading the run folded.
        assertEquals(
            below + 2 to -20,
            place(150, mark(RunPart.Card(6, task), -190f, -90f), mark(RunPart.Day(7), -40f, -20f), MarkPlace(last, 110f, 150f)),
        )
        // The last line on the screen: the run folds from its edge below, at its offset (as before #122).
        assertEquals(below + 1 to 150, place(150, mark(RunPart.Card(6, task), -300f, -200f), MarkPlace(last, -10f, 150f)))
        // The control alone: it stays, its last line under it folded.
        assertEquals(below + 1 to -420, place(1040, MarkPlace(control, -480f, -460f), mark(RunPart.Day(6), 100f, 120f), MarkPlace(last, 1000f, 1040f)))
        // None on the screen (the reading among its lines alone): the nearest, the card above, comes to the top.
        assertEquals(
            below + 3 to -400,
            place(640, MarkPlace(control, -900f, -880f), mark(RunPart.Card(6, task), -620f, -520f), mark(RunPart.Day(7), 300f, 320f), MarkPlace(last, 600f, 640f)),
        )
        // Day 2's separator heads nothing folded: not kept. No mark: the run's item, at its offset.
        assertEquals(below + 1 to 640, place(640, mark(RunPart.Day(5), -300f, -280f)))
        assertEquals(below + 1 to 640, place(640))
    }

    /**
     * The keys runs keep as lines arrive: a run's key stays with the run
     * that holds the newest line it had, so a line joining it, or an older
     * one coming back, keeps it; split, its newer part keeps it, and the
     * older part gets a key of its own.
     */
    @Test fun a_run_keeps_its_key_as_lines_join_it_and_its_newer_part_keeps_it_when_split() {
        // New runs: keyed by their first line, as a restored screen keys them.
        assertEquals(listOf("run-10", "run-20"), runKeys(listOf(listOf(10L, 11L), listOf(20L)), emptyMap()))
        val first = mapOf("run-10" to 14L)
        // A line joins it, or an older one comes back: the same key.
        assertEquals(listOf("run-10"), runKeys(listOf(listOf(10L, 11L, 13L, 14L, 15L)), first))
        assertEquals(listOf("run-10"), runKeys(listOf(listOf(9L, 10L, 11L, 13L, 14L)), first))
        // Split by a reply at 12: the newer part keeps it, the older is keyed by its first and last.
        assertEquals(listOf("run-10-11", "run-10"), runKeys(listOf(listOf(10L, 11L), listOf(13L, 14L)), first))
        // Split again (a reply at 10.5 in the older part): its newer part keeps its key; every key differs.
        val second = mapOf("run-10-11" to 11L, "run-10" to 14L)
        assertEquals(listOf("run-10-10", "run-10-11", "run-10"), runKeys(listOf(listOf(10L), listOf(11L), listOf(13L, 14L)), second))
        // Two runs joined (the line between them gone): the newer's key.
        assertEquals(listOf("run-10"), runKeys(listOf(listOf(10L, 11L, 13L, 14L)), mapOf("run-10-11" to 11L, "run-10" to 14L)))
        // A key never given twice: a new run whose keys are both taken gets a count; a key whose line is gone is not kept.
        assertEquals(
            listOf("run-5-5-2", "run-5", "run-5-5"),
            runKeys(listOf(listOf(5L), listOf(6L), listOf(7L)), mapOf("run-5" to 6L, "run-5-5" to 7L, "run-1" to 1L)),
        )
    }

    /**
     * The keys of the separators above runs, kept as lines arrive: a
     * separator keeps its key above the run that starts at the same line, so
     * when a sync splits a run of one day, the separator heading that day,
     * above the older part, keeps it, though the run's key went to the
     * newer part. A new one is `day-` and its run's key, one never given twice.
     */
    @Test fun a_separator_keeps_its_key_above_the_line_it_heads_when_its_run_splits() {
        assertEquals(listOf("day-run-10", "day-run-20"), dayKeys(listOf(listOf(10L, 11L), listOf(20L)), listOf("run-10", "run-20"), emptyMap()))
        val first = mapOf("day-run-10" to listOf(10L, 11L, 13L, 14L))
        // A line joins the run, or an older one comes back (its first line another): as its run's key.
        assertEquals(listOf("day-run-10"), dayKeys(listOf(listOf(10L, 11L, 13L, 14L, 15L)), listOf("run-10"), first))
        assertEquals(listOf("day-run-10"), dayKeys(listOf(listOf(9L, 10L, 11L, 13L, 14L)), listOf("run-10"), first))
        // Split by a reply at 12 (runKeys: the newer part keeps run-10): the older part, from line 10, keeps day-run-10.
        val split = dayKeys(listOf(listOf(10L, 11L), listOf(13L, 14L)), listOf("run-10-11", "run-10"), first)
        assertEquals("day-run-10", split[0])
        assertTrue(split.toString(), split[1] != "day-run-10" && split[1].startsWith("day-run-10"))
        // Two runs joined: the separator above the older's first line keeps its key.
        assertEquals(
            listOf("day-run-10-11"),
            dayKeys(listOf(listOf(10L, 11L, 13L, 14L)), listOf("run-10"), mapOf("day-run-10-11" to listOf(10L, 11L), "day-run-10" to listOf(13L, 14L))),
        )
        // In the screen's items, split on one day: the separator above the older part, as before the split.
        val lines = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(11, at(2, 10)), status(13, at(2, 12)), status(14, at(2, 13)))
        val opened = setOf(10L, 11L, 13L, 14L)
        assertEquals(listOf<Any>("run-10", "day-run-10", 1L, "day-1"), historyItems(lines, plan(lines, expanded = opened), emptyMap()).map { it.key })
        val filled = lines.take(3) + reply(12, at(2, 11)) + lines.drop(3)
        val keys = mapOf(10L to "run-10-11", 13L to "run-10")
        val days = dayKeys(listOf(listOf(10L, 11L), listOf(13L, 14L)), listOf("run-10-11", "run-10"), first).let { mapOf(10L to it[0], 13L to it[1]) }
        assertEquals(
            listOf<Any>("run-10", 12L, "run-10-11", "day-run-10", 1L, "day-1"),
            historyItems(filled, plan(filled, expanded = opened), emptyMap(), key = { keys.getValue(it.run) }, day = { days.getValue(it.run) }).map { it.key },
        )
    }

    /**
     * When one sync splits a run and brings an older line into its older
     * part, or takes that part's first line away, the separator keeps its
     * key above the run holding the oldest of the lines it headed that is
     * still there. The newer part keeps the run's key ([runKeys]) and gets a
     * separator key of its own. When runs join, the key goes with the run
     * whose line is oldest, in whatever order the keys were kept.
     */
    @Test fun a_separator_keeps_its_key_above_the_oldest_line_it_headed_still_there() {
        val first = mapOf("day-run-10" to listOf(10L, 11L, 13L, 14L))
        val runs = mapOf("run-10" to 14L)
        // An older notice (9) and a reply (12) in one sync: the run's key to the newer part, the separator's to the older.
        val prepended = listOf(listOf(9L, 10L, 11L), listOf(13L, 14L))
        val keys = runKeys(prepended, runs)
        assertEquals(listOf("run-9", "run-10"), keys)
        val days = dayKeys(prepended, keys, first)
        assertEquals(listOf("day-run-10", "day-run-10-2"), days)
        // Its first line gone, split: the older part, from the oldest line still there, keeps it.
        val gone = listOf(listOf(11L), listOf(13L, 14L))
        assertEquals(listOf("day-run-10", "day-run-10-2"), dayKeys(gone, runKeys(gone, runs), first))
        // Its first line gone, an older notice back, split: the same.
        val replaced = listOf(listOf(9L, 11L), listOf(13L, 14L))
        assertEquals(listOf("day-run-10", "day-run-10-2"), dayKeys(replaced, runKeys(replaced, runs), first))
        // Every line of the older part gone: the run that still holds its lines keeps it.
        assertEquals(listOf("day-run-10"), dayKeys(listOf(listOf(13L, 14L)), listOf("run-10"), first))
        // A new run before it, its first line gone: the key stays with the run holding 11, the new run gets its own.
        val before = listOf(listOf(5L, 6L), listOf(11L, 12L))
        assertEquals(listOf("day-run-5", "day-run-10"), dayKeys(before, runKeys(before, runs), first))
        // None of its lines left in a run: not kept.
        assertEquals(listOf("day-run-20"), dayKeys(listOf(listOf(20L)), listOf("run-20"), first))
        // Joined, with an older notice too, kept in either order: the key of the run whose line is oldest, given once.
        val joined = listOf(listOf(9L, 10L, 11L, 13L, 14L))
        val older = "day-run-10-11" to listOf(10L, 11L)
        val newer = "day-run-10" to listOf(13L, 14L)
        assertEquals(listOf("day-run-10-11"), dayKeys(joined, listOf("run-10"), mapOf(older, newer)))
        assertEquals(listOf("day-run-10-11"), dayKeys(joined, listOf("run-10"), mapOf(newer, older)))
        // Split again after joining: each part takes back the key of the oldest line it holds.
        val apart = listOf(listOf(10L, 11L), listOf(13L, 14L))
        assertEquals(listOf("day-run-10-11", "day-run-10"), dayKeys(apart, listOf("run-10-11", "run-10"), mapOf(newer, older)))
        // In the screen's items: the separator above the older part, now from the older notice, keyed as before the sync.
        val lines = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(11, at(2, 10)), status(13, at(2, 12)), status(14, at(2, 13)))
        val filled = lines.take(1) + status(9, at(2, 8)) + lines.subList(1, 3) + reply(12, at(2, 11)) + lines.drop(3)
        val run = mapOf(9L to keys[0], 13L to keys[1])
        val day = mapOf(9L to days[0], 13L to days[1])
        assertEquals(
            listOf<Any>("run-10", 12L, "run-9", "day-run-10", 1L, "day-1"),
            historyItems(filled, plan(filled, expanded = setOf(10L, 11L, 13L, 14L)), emptyMap(), key = { run.getValue(it.run) }, day = { day.getValue(it.run) }).map { it.key },
        )
    }

    /**
     * The keys as the screen gives them, composition after composition
     * ([runKeysOf]). A folded run over two days shows its last line, under
     * its last day's separator: when one sync brings an older notice and a
     * reply of its first day, it splits in two folded parts, and that
     * separator keeps its key above the line it showed, the newer part's,
     * not the older part's, which now has its first day's separator. Folded
     * over one day, the separator, now above the older part, keeps it; open,
     * it heads the run's first line, so the older part keeps it. Opening and
     * folding a part, and a line joining it, keep every key.
     */
    @Test fun a_folded_run_split_over_two_days_keeps_its_separator_key_above_the_line_it_showed() {
        fun keysOf(lines: List<Line>, expanded: Set<Long>, kept: RunKeys?) = runKeysOf(plan(lines, expanded), kept?.kept ?: KeysKept(), day)
        fun items(lines: List<Line>, expanded: Set<Long>, keys: RunKeys) =
            historyItems(lines, plan(lines, expanded), emptyMap(), key = { keys.runs.getValue(it.run) }, day = { keys.days.getValue(it.run) }).map { it.key }
        // Tuesday's 10 and 11, Wednesday's 13 and 14; then Tuesday's older notice 9 and reply 12 in one sync.
        val lines = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(11, at(2, 10)), status(13, at(3, 9)), status(14, at(3, 10)))
        val filled = lines.take(1) + status(9, at(2, 8)) + lines.subList(1, 3) + reply(12, at(2, 11)) + lines.drop(3)

        // Folded: Wednesday's separator above 14 is day-run-10; after the sync, still above 14, Tuesday's above 11 a new key.
        val folded = keysOf(lines, emptySet(), null)
        assertEquals(listOf<Any>("run-10", "day-run-10", 1L, "day-1"), items(lines, emptySet(), folded))
        val split = keysOf(filled, emptySet(), folded)
        assertEquals(mapOf(9L to "day-run-9", 13L to "day-run-10"), split.days)
        assertEquals(listOf<Any>("run-10", "day-run-10", 12L, "run-9", "day-run-9", 1L, "day-1"), items(filled, emptySet(), split))
        // Opening the newer part, folding it back, then a line of Wednesday joining it: the same keys.
        val opened = keysOf(filled, setOf(13L, 14L), split)
        assertEquals(split.days, opened.days)
        assertEquals(listOf<Any>("run-10", "day-run-10", 12L, "run-9", "day-run-9", 1L, "day-1"), items(filled, setOf(13L, 14L), opened))
        val refolded = keysOf(filled, emptySet(), opened)
        assertEquals(split.days, refolded.days)
        val joined = filled + status(15, at(3, 11))
        assertEquals(mapOf(9L to "day-run-9", 13L to "day-run-10"), keysOf(joined, emptySet(), refolded).days)

        // Folded over one day (Tuesday's four): the separator, now above the older part, keeps it; the newer part has none.
        val tuesday = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(11, at(2, 10)), status(13, at(2, 12)), status(14, at(2, 13)))
        val tuesdayFilled = tuesday.take(1) + status(9, at(2, 8)) + tuesday.subList(1, 3) + reply(12, at(2, 11)) + tuesday.drop(3)
        val oneDay = keysOf(tuesday, emptySet(), null)
        assertEquals(listOf<Any>("run-10", "day-run-10", 1L, "day-1"), items(tuesday, emptySet(), oneDay))
        val oneDaySplit = keysOf(tuesdayFilled, emptySet(), oneDay)
        assertEquals(listOf<Any>("run-10", 12L, "run-9", "day-run-10", 1L, "day-1"), items(tuesdayFilled, emptySet(), oneDaySplit))

        // Open over two days: Tuesday's separator heads the run's first line, so the older part keeps it; Wednesday's gets one.
        val all = setOf(9L, 10L, 11L, 13L, 14L)
        val open = keysOf(lines, all, null)
        assertEquals(listOf<Any>("run-10", "day-run-10", 1L, "day-1"), items(lines, all, open))
        val openSplit = keysOf(filled, all, open)
        assertEquals(listOf<Any>("run-10", "day-run-10-2", 12L, "run-9", "day-run-10", 1L, "day-1"), items(filled, all, openSplit))
    }

    /** The keys as the screen gives them ([runKeysOf]), each composition given the last one's, days as [date] dates them. */
    private fun keysOf(lines: List<Line>, expanded: Set<Long>, kept: RunKeys?, date: (Long) -> LocalDate = day) =
        runKeysOf(historyPlan(lines, expanded, { null }, date), kept?.kept ?: KeysKept(), date)

    /** The keys of what the list draws, newest first, with [keys]. */
    private fun items(lines: List<Line>, expanded: Set<Long>, keys: RunKeys, date: (Long) -> LocalDate = day) =
        historyItems(lines, historyPlan(lines, expanded, { null }, date), emptyMap(), key = { keys.runs.getValue(it.run) }, day = { keys.days.getValue(it.run) }).map { it.key }

    /**
     * Tuesday's notice 10, then Wednesday's 11, 13 and 14, folded: it shows
     * 14 under Wednesday's separator, `day-run-10`. One sync brings a reply
     * of Wednesday (12) inside the run and Thursday's notice 15 after it: the
     * older part shows 11 under Wednesday's separator, the newer 15 under
     * Thursday's. Wednesday's keeps its key, though the line it showed is the
     * newer part's and the run's key goes there too ([runKeys]); Thursday's
     * gets one of its own. Opening the older part (its separator then heads
     * Tuesday's 10) and folding it back keep every key. The reply gone, the
     * parts join, folded under Thursday's separator, which keeps its key;
     * the reply back, it stays above Thursday's, and Wednesday's gets one.
     */
    @Test fun a_folded_run_split_with_a_later_day_keeps_its_separator_key_on_the_day_it_showed() {
        val lines = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(11, at(3, 9)), status(13, at(3, 11)), status(14, at(3, 12)))
        val filled = lines.take(3) + reply(12, at(3, 10)) + lines.drop(3) + status(15, at(4, 9))
        val folded = keysOf(lines, emptySet(), null)
        assertEquals(listOf<Any>("run-10", "day-run-10", 1L, "day-1"), items(lines, emptySet(), folded))
        assertEquals(mapOf("day-run-10" to LocalDate.ofEpochDay(3)), folded.kept.dates)

        val split = keysOf(filled, emptySet(), folded)
        assertEquals(mapOf(10L to "run-10-11", 13L to "run-10"), split.runs)
        assertEquals(mapOf(10L to "day-run-10", 13L to "day-run-10-2"), split.days)
        assertEquals(listOf<Any>("run-10", "day-run-10-2", 12L, "run-10-11", "day-run-10", 1L, "day-1"), items(filled, emptySet(), split))
        assertEquals(mapOf("day-run-10" to LocalDate.ofEpochDay(3), "day-run-10-2" to LocalDate.ofEpochDay(4)), split.kept.dates)

        // Opening the older part, then folding it back: the same keys.
        val opened = keysOf(filled, setOf(10L, 11L), split)
        assertEquals(split.days, opened.days)
        assertEquals(split.runs, opened.runs)
        val refolded = keysOf(filled, emptySet(), opened)
        assertEquals(split.days, refolded.days)
        assertEquals(split.runs, refolded.runs)

        // Joined (the reply gone): one run folded under Thursday's separator, keyed as Thursday's was.
        val joinedLines = filled.filter { it.seq != 12L }
        val joined = keysOf(joinedLines, emptySet(), refolded)
        assertEquals(listOf<Any>("run-10", "day-run-10-2", 1L, "day-1"), items(joinedLines, emptySet(), joined))
        // Split again: Thursday's separator keeps it, Wednesday's a new key, never one given twice.
        val again = keysOf(filled, emptySet(), joined)
        val again1 = items(filled, emptySet(), again)
        assertEquals(listOf<Any>("run-10", "day-run-10-2", 12L, "run-10-11", "day-run-10-11", 1L, "day-1"), again1)
        assertEquals(again1.size, again1.toSet().size)
    }

    /** The keys as the screen gives them, the separators above a line of no run with the runs' ([runKeysOf] given [lines]). */
    private fun keysWithLines(lines: List<Line>, kept: RunKeys?) =
        runKeysOf(historyPlan(lines, emptySet(), { null }, day), kept?.kept ?: KeysKept(), day, lines)

    /** The keys of what the list draws, newest first, with [keys], a line's separator as the screen keys it. */
    private fun itemsWithLines(lines: List<Line>, keys: RunKeys) =
        historyItems(
            lines, historyPlan(lines, emptySet(), { null }, day), emptyMap(),
            key = { keys.runs.getValue(it.run) }, day = { keys.days.getValue(it.run) }, lineDay = { keys.lines.getValue(it.seq) },
        ).map { it.key }

    /**
     * Tuesday's notice 10, then Wednesday's 12, 13 and 14, folded: it shows
     * 14 under Wednesday's separator, `day-run-10`. One sync brings a reply
     * of Wednesday (11) before all of Wednesday's notices and Thursday's
     * notice 15 after them: Tuesday's notice is a run of its own, under
     * Tuesday's separator; Wednesday's now heads the reply, a line of no run;
     * Wednesday's notices fold with Thursday's under Thursday's separator.
     * Wednesday's keeps its key, above the reply, rather than leaving it to
     * Thursday's, though that run holds the lines it headed; the next
     * composition keeps every key. Back the other way: a separator above a
     * reply (Wednesday's 12, `day-12`) that a notice of that day (11) brings
     * a run before keeps its key above that run, Tuesday's notice 10 joining
     * it folded away, rather than the run's separator key, Tuesday's.
     */
    @Test fun a_separator_keeps_its_key_on_its_day_when_what_it_heads_changes_between_a_run_and_a_line() {
        val lines = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(12, at(3, 9)), status(13, at(3, 11)), status(14, at(3, 12)))
        val folded = keysWithLines(lines, null)
        assertEquals(listOf<Any>("run-10", "day-run-10", 1L, "day-1"), itemsWithLines(lines, folded))
        val filled = lines.take(2) + reply(11, at(3, 8)) + lines.drop(2) + status(15, at(4, 9))
        val split = keysWithLines(filled, folded)
        assertEquals(mapOf(1L to "day-1", 11L to "day-run-10"), split.lines)
        assertEquals(mapOf(10L to "day-run-10-10", 12L to "day-run-10-2"), split.days)
        val after = itemsWithLines(filled, split)
        assertEquals(listOf<Any>("run-10", "day-run-10-2", 11L, "day-run-10", "run-10-10", "day-run-10-10", 1L, "day-1"), after)
        assertEquals(after.size, after.toSet().size)
        // The next composition, nothing changed: the same keys.
        val again = keysWithLines(filled, split)
        assertEquals(split.lines, again.lines)
        assertEquals(split.days, again.days)

        // Back: Wednesday's separator above the reply, then a notice of Wednesday before it, joining Tuesday's run.
        val replied = listOf(person(1, at(1, 10)), status(10, at(2, 9)), reply(12, at(3, 9)), status(13, at(4, 9)))
        val first = keysWithLines(replied, null)
        assertEquals(listOf<Any>("run-13", "day-run-13", 12L, "day-12", "run-10", "day-run-10", 1L, "day-1"), itemsWithLines(replied, first))
        val joined = replied.take(2) + status(11, at(3, 8)) + replied.drop(2)
        val run = keysWithLines(joined, first)
        assertEquals(mapOf(1L to "day-1"), run.lines)
        assertEquals(mapOf(10L to "day-12", 13L to "day-run-13"), run.days)
        assertEquals(listOf<Any>("run-13", "day-run-13", 12L, "run-10", "day-12", 1L, "day-1"), itemsWithLines(joined, run))
    }

    /**
     * As above, but what one sync brings before Wednesday's notices is a
     * notice of Wednesday (21), a live task card placed on Wednesday after
     * it, and Thursday's notice 25: the run stays one, folded under
     * Thursday's separator; 21, folded away, shows the card, so Wednesday's
     * separator heads it, above a status line no run's item draws. It keeps
     * its key there rather than leaving it to Thursday's; every key once,
     * and the next composition keeps them.
     */
    @Test fun a_separator_keeps_its_key_on_its_day_above_a_card_after_a_status_line_folded_away() {
        val lines = listOf(person(1, at(1, 10)), status(20, at(2, 9)), status(22, at(3, 9)), status(23, at(3, 11)), status(24, at(3, 12)))
        val folded = keysWithLines(lines, null)
        assertEquals(listOf<Any>("run-20", "day-run-20", 1L, "day-1"), itemsWithLines(lines, folded))
        val filled = lines.take(2) + status(21, at(3, 8)) + lines.drop(2) + status(25, at(4, 9))
        val task = AgentTask("synthetic-host", "t_synthetic", "Synthetic task", "box/agent", null, "synthetic-conversation", TaskState.Running, at(3, 8) + 1_800, null)
        val cards = mapOf(2 to listOf(task))
        val plan = historyPlan(filled, emptySet(), { cards[it]?.firstOrNull()?.placed }, day)
        assertEquals(setOf(0, 2, 6), plan.separators)
        val split = runKeysOf(plan, folded.kept, day, filled)
        assertEquals(mapOf(1L to "day-1", 21L to "day-run-20"), split.lines)
        assertEquals(mapOf(20L to "day-run-20-2"), split.days)
        val items = historyItems(
            filled, plan, cards,
            key = { split.runs.getValue(it.run) }, day = { split.days.getValue(it.run) }, lineDay = { split.lines.getValue(it.seq) },
        ).map { it.key }
        assertEquals(listOf<Any>("run-20", "day-run-20-2", HistoryItem.Card(2, task).key, "day-run-20", 1L, "day-1"), items)
        assertEquals(items.size, items.toSet().size)
        val again = runKeysOf(plan, split.kept, day, filled)
        assertEquals(split.lines, again.lines)
        assertEquals(split.days, again.days)
    }

    /**
     * One day's run (Tuesday's 10, 11, 13 and 14) split by a reply (12),
     * open and folded: the separator heads the older part, the newer has
     * none. The reply gone, the parts join, under the same separator, with
     * the same key; the reply back, it heads the older part again, keyed as
     * at first, the newer under none.
     */
    @Test fun a_run_of_one_day_split_joined_and_split_again_keeps_its_separator_key_above_the_older_part() {
        val split = listOf(person(1, at(1, 10)), status(10, at(2, 9)), status(11, at(2, 10)), reply(12, at(2, 11)), status(13, at(2, 12)), status(14, at(2, 13)))
        val joinedLines = split.filter { it.seq != 12L }
        for (expanded in listOf(emptySet(), setOf(10L, 11L, 13L, 14L))) {
            val first = keysOf(split, expanded, null)
            assertEquals(expanded.toString(), listOf<Any>("run-13", 12L, "run-10", "day-run-10", 1L, "day-1"), items(split, expanded, first))
            val joined = keysOf(joinedLines, expanded, first)
            assertEquals(expanded.toString(), listOf<Any>("run-13", "day-run-10", 1L, "day-1"), items(joinedLines, expanded, joined))
            val again = keysOf(split, expanded, joined)
            assertEquals(expanded.toString(), listOf<Any>("run-13", 12L, "run-10", "day-run-10", 1L, "day-1"), items(split, expanded, again))
        }
    }

    /**
     * Days are the phone's dates in its zone. Tuesday's notice 10, then 11,
     * 13 and 14 around midnight UTC, folded, then a reply (12) inside and a
     * notice (15) the next morning: in UTC, 13 and 14 are Wednesday's, so
     * the run showed 14 under Wednesday's separator, and after the split the
     * newer part, showing 15 on Wednesday too, keeps its key. Three hours
     * behind UTC, 11 to 14 are all Tuesday's: the older part, showing 11 on
     * Tuesday, keeps it. A change of zone alone keeps every key; one with the
     * split in the same composition gives the key to the separator showing
     * the date it showed.
     */
    @Test fun a_separator_key_follows_the_date_it_shows_in_the_phones_zone() {
        fun zoned(hours: Int): (Long) -> LocalDate = { java.time.Instant.ofEpochSecond(it).atOffset(ZoneOffset.ofHours(hours)).toLocalDate() }
        val utc = zoned(0)
        val behind = zoned(-3)
        val lines = listOf(person(1, at(1, 10)), status(10, at(2, 12)), status(11, at(2, 23)), status(13, at(3, 0)), status(14, at(3, 1)))
        val filled = lines.take(3) + reply(12, at(2, 23) + 1_800) + lines.drop(3) + status(15, at(3, 10))

        // In UTC: the newer part, its separator Wednesday's, keeps day-run-10.
        val inUtc = keysOf(lines, emptySet(), null, utc)
        assertEquals(listOf<Any>("run-10", "day-run-10", 1L, "day-1"), items(lines, emptySet(), inUtc, utc))
        assertEquals(mapOf(10L to "day-run-10-11", 13L to "day-run-10"), keysOf(filled, emptySet(), inUtc, utc).days)

        // Three hours behind: the older part, its separator Tuesday's, keeps it.
        val inBehind = keysOf(lines, emptySet(), null, behind)
        assertEquals(mapOf("day-run-10" to LocalDate.ofEpochDay(2)), inBehind.kept.dates)
        val splitBehind = keysOf(filled, emptySet(), inBehind, behind)
        assertEquals(mapOf(10L to "day-run-10", 13L to "day-run-10-2"), splitBehind.days)
        assertEquals(listOf<Any>("run-10", "day-run-10-2", 12L, "run-10-11", "day-run-10", 1L, "day-1"), items(filled, emptySet(), splitBehind, behind))

        // The zone changed alone: the same keys, the dates now shown kept; then the split as in that zone.
        val moved = keysOf(lines, emptySet(), inUtc, behind)
        assertEquals(inUtc.days, moved.days)
        assertEquals(inBehind.kept.dates, moved.kept.dates)
        assertEquals(splitBehind.days, keysOf(filled, emptySet(), moved, behind).days)
        // The zone changed with the split: the key to the separator showing Wednesday, the date it showed.
        assertEquals(mapOf(10L to "day-run-10-11", 13L to "day-run-10"), keysOf(filled, emptySet(), inUtc, behind).days)
    }

    @Test fun a_run_expanded_by_another_key_stays_folded() {
        val lines = listOf(status(1, at(1, 9)), status(2, at(2, 9)), person(3, at(2, 10)), status(4, at(3, 9)), status(5, at(3, 10)))
        val plan = plan(lines, expanded = setOf(5L))
        assertEquals(mapOf(1 to (listOf(2L) to true), 4 to (listOf(4L, 5L) to true)), plan.drawn())
        // Day 3 at the open run's first line, above its item.
        assertEquals(setOf(1, 3), plan.separators)
    }
}
