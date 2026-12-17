package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.CanFrost
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.Glass
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone

/**
 * Day separators around what is not an ordinary bubble (issue #122): linked
 * question, runtime approval and held-task cards, the readable fallback of a
 * card the phone does not have, a task line with a file, live task cards
 * among the messages and a held card no message introduces, below the
 * history; then what arrives at the newest or while reading older, a
 * reconnection, a history read back from the phone, a restored screen and a
 * change of time zone.
 *
 * The production [ConversationScreen], fed through the model's own `message`,
 * `task` and client paths with synthetic data only; Europe/Paris and en-US
 * fixed. Read from the semantics tree in visual top-to-bottom order (bounds),
 * not the reversed list's item order. JVM, Robolectric: not a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS-w411dp-h2400dp")
class ConversationDayCardsTest {
    @get:Rule val compose = createComposeRule()

    private val host = "fixture-host"
    private val agent = Agent(host, "box/agent", "hermes", listOf("typing", "tasks"))
    private val id = "synthetic-conversation"
    private val zone = ZoneId.of("Europe/Paris")
    private val bridge = FakeBridge()
    private val models = mutableListOf<AppModel>()
    private lateinit var savedZone: TimeZone
    private lateinit var savedLocale: Locale

    /** A history entry; [file], the name of a file it carries; [question] and [held], the card it links; [event], its `task_event`. */
    private data class Entry(
        val seq: Long,
        val from: String,
        val kind: String,
        val text: String,
        val time: Long,
        val file: String? = null,
        val question: String? = null,
        val held: String? = null,
        val event: JSONObject? = null,
    )

    /** The entries [token] knows. */
    private var known: List<Entry> = emptyList()

    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2025, 3, day, hour, minute, 0, 0, zone).toEpochSecond()

    private val asked by lazy {
        QuestionInfo(host, "q-synthetic", "Synthetic card question", listOf("Synthetic yes", "Synthetic no"), false, id, agent.name, QuestionState.Pending, 0)
    }
    private val approval by lazy {
        QuestionInfo(
            host, "q-approval", "Synthetic approval request", emptyList(), false, id, agent.name, QuestionState.Pending, 0,
            approval = RuntimeApprovalDefinition("synthetic-command --dry-run", "Synthetic approval reason", listOf(RuntimeApprovalAction.Once, RuntimeApprovalAction.Deny)),
        )
    }

    private fun held(task: String, title: String, since: Long) = HeldTask(
        host = host, agent = agent.name, conversation = id, task = task, title = title, reason = "Synthetic hold reason",
        since = since, resume = "", stateWire = "held", revision = 1,
    )

    /** A cross-day history: a person's message on D1, a status run over D2 to D4, a reply on D4. */
    private val history by lazy {
        listOf(
            Entry(1, "person", "message", "Synthetic hello", at(3, 10)),
            Entry(2, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(3, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(4, "agent", "status", "synthetic notice C", at(6, 9)),
            Entry(5, "agent", "reply", "Synthetic reply", at(6, 9, 30)),
        )
    }
    private val historyFolded = listOf(
        "date: mon 3 mar", "message: Synthetic hello",
        "date: thu 6 mar", "fold: 3 runtime updates", "status: synthetic notice C", "reply: Synthetic reply",
    )
    private val historyExpanded = listOf(
        "date: mon 3 mar", "message: Synthetic hello",
        "date: tue 4 mar", "fold: 3 runtime updates", "status: synthetic notice A",
        "date: wed 5 mar", "status: synthetic notice B",
        "date: thu 6 mar", "status: synthetic notice C", "reply: Synthetic reply",
    )

    @Before fun fixZoneAndLocale() {
        savedZone = TimeZone.getDefault()
        savedLocale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        Locale.setDefault(Locale.US)
    }

    @After fun endModels() {
        try {
            models.toList().forEach(::end)
        } finally {
            TimeZone.setDefault(savedZone)
            Locale.setDefault(savedLocale)
        }
    }

    // ---------- Cards and fallbacks ----------

    /**
     * A question card and a runtime approval card (its message with no words)
     * keep their day and their controls; a question whose card the phone does
     * not have shows its readable text under its own day; the status run's
     * earlier day, folded away, has no separator.
     */
    @Test fun linked_question_and_approval_cards_keep_their_day_and_controls_and_a_missing_card_its_fallback() {
        prepare(questionHistory, before = ::askBoth).also(::render)
        assertEquals(questionCards(expanded = false), order())
        compose.onNodeWithText("Skip question").assertIsEnabled()
        compose.onNodeWithText("Deny").assertIsEnabled()
        compose.onNodeWithText("2 runtime updates").assertHasClickAction()
    }

    /** Expanded, the run's notice of D2 brings D2's separator, and the cards stay as they were. */
    @Test fun expanding_a_run_before_cards_dates_each_notice_and_leaves_the_cards_in_place() {
        prepare(questionHistory, before = ::askBoth).also(::render)
        compose.onNodeWithText("2 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(questionCards(expanded = true), order())
        compose.onNodeWithText("2 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(questionCards(expanded = false), order())
    }

    private val questionHistory by lazy {
        listOf(
            Entry(1, "person", "message", "Synthetic start", at(3, 10)),
            Entry(2, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(3, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(4, "agent", "question", "Synthetic question fallback", at(5, 10), question = "q-synthetic"),
            // A card only: no words of its own.
            Entry(5, "agent", "runtime_approval", "", at(6, 9), question = "q-approval"),
            // Its card never came: the readable text stays.
            Entry(6, "agent", "question", "Synthetic missing fallback", at(7, 9), question = "q-absent"),
        )
    }

    private fun askBoth(model: AppModel) {
        assertTrue(model.questions.merge(asked))
        assertTrue(model.questions.merge(approval))
    }

    private fun questionCards(expanded: Boolean) = listOf("date: mon 3 mar", "message: Synthetic start") +
        (if (expanded) listOf("date: tue 4 mar", "fold: 2 runtime updates", "status: synthetic notice A", "date: wed 5 mar", "status: synthetic notice B")
        else listOf("date: wed 5 mar", "fold: 2 runtime updates", "status: synthetic notice B")) +
        listOf(
            // The card in place of the fallback, which is not shown.
            "asks card", "asks: Synthetic card question", "choice: Synthetic yes", "choice: Synthetic no",
            "control: Send answer", "control: Skip question",
            "date: thu 6 mar", "approval card", "approval: Synthetic approval request", "control: Allow once", "control: Deny",
            "date: fri 7 mar", "question: Synthetic missing fallback",
        )

    /**
     * A held card linked to a message with no words heads its day; one whose
     * card is missing shows its text; a task line with a file shows both,
     * under its day. Nothing is drawn below the history: both held tasks are
     * introduced by a message.
     */
    @Test fun a_linked_held_card_a_missing_one_and_a_task_line_with_a_file_keep_their_days() {
        val event = JSONObject().put("task", "t_synthetic").put("title", "Synthetic event title").put("assignee", agent.name)
            .put("event", "triage").put("state", "queued")
        val entries = listOf(
            Entry(1, "person", "message", "Synthetic start", at(3, 10)),
            Entry(2, "agent", "notify", "", at(4, 9), held = "t-held"),
            Entry(3, "agent", "status", "synthetic notice A", at(5, 9)),
            Entry(4, "agent", "status", "synthetic notice B", at(6, 9)),
            Entry(5, "agent", "notify", "Synthetic held fallback", at(6, 10), held = "t-absent"),
            Entry(6, "agent", "task_event", "Synthetic event text", at(7, 9), file = "synthetic-event.pdf", event = event),
        )
        prepare(entries, home = true, before = { assertTrue(it.heldTasks.merge(held("t-held", "Synthetic held title", at(4, 8)))) }).also(::render)
        assertEquals(
            listOf(
                "date: mon 3 mar", "message: Synthetic start",
                "date: tue 4 mar", "held card", "held: Synthetic held title", "control: Resume task", "control: View task",
                "date: thu 6 mar", "fold: 2 runtime updates", "status: synthetic notice B", "notify: Synthetic held fallback",
                "date: fri 7 mar", "task line: Synthetic event title", "file: synthetic-event.pdf",
            ),
            order(),
        )
        compose.onNodeWithText("Resume task").assertHasClickAction()
    }

    /**
     * Live task cards keep the place they have always had: one placed before
     * the first line above every separator, without a day; one after a line
     * folded away under that line's day, which it is the only thing shown of;
     * one among the messages between them. A held card no message introduces
     * stays below the history, without a separator of its own. Folded and
     * expanded.
     */
    @Test fun live_and_unlinked_cards_keep_their_places_and_controls_around_a_day_folded_away() {
        val entries = listOf(
            Entry(1, "agent", "status", "synthetic notice A", at(3, 9)),
            Entry(2, "agent", "status", "synthetic notice B", at(4, 9)),
            Entry(3, "person", "message", "Synthetic ask", at(5, 10)),
            Entry(4, "agent", "reply", "Synthetic reply", at(5, 11)),
        )
        prepare(entries, home = true, before = { model ->
            task(model, "t_early", "Synthetic early task", "done", at(3, 8))
            task(model, "t_hidden", "Synthetic hidden-day task", "done", at(3, 12))
            task(model, "t_live", "Synthetic live task", "running", at(5, 10, 30))
            assertTrue(model.heldTasks.merge(held("t-unlinked", "Synthetic unlinked title", at(4, 12))))
        }).also { model ->
            assertEquals(3, model.taskCards(model.conversations.single { it.id == id }).size)
            render(model)
        }
        val after = listOf(
            "date: wed 5 mar", "message: Synthetic ask", "task card: Synthetic live task", "reply: Synthetic reply",
            "held card", "held: Synthetic unlinked title", "control: Resume task", "control: View task",
        )
        assertEquals(
            listOf(
                "task card: Synthetic early task",
                "date: mon 3 mar", "task card: Synthetic hidden-day task",
                "date: tue 4 mar", "fold: 2 runtime updates", "status: synthetic notice B",
            ) + after,
            order(),
        )
        compose.onNode(hasContentDescription("Synthetic live task", substring = true), useUnmergedTree = true).assertHasClickAction()
        compose.onNodeWithText("Resume task").assertHasClickAction()
        compose.onNodeWithText("2 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf(
                "task card: Synthetic early task",
                "date: mon 3 mar", "fold: 2 runtime updates", "status: synthetic notice A", "task card: Synthetic hidden-day task",
                "date: tue 4 mar", "status: synthetic notice B",
            ) + after,
            order(),
        )
    }

    /**
     * A live task card placed on a day between the two lines of one folded
     * run: Monday's notice folded away, the card placed on Tuesday after it,
     * Wednesday's notice shown. Monday shows nothing, so it has no separator,
     * and the card, not of Monday, takes none of Monday's and gets no day of
     * its own; it keeps its place, after Monday's line and before Wednesday.
     * Expanded, Monday's notice heads its day and the card stays right after it.
     */
    @Test fun a_task_card_placed_on_another_day_than_the_line_folded_away_before_it_dates_nothing() {
        val entries = listOf(
            Entry(1, "agent", "status", "synthetic notice A", at(3, 9)),
            Entry(2, "agent", "status", "synthetic notice B", at(5, 9)),
        )
        prepare(entries, home = true, before = { model -> task(model, "t_live", "Synthetic live task", "running", at(4, 12)) }).also { model ->
            assertEquals(1, model.taskCards(model.conversations.single { it.id == id }).size)
            render(model)
        }
        assertEquals(
            listOf("task card: Synthetic live task", "date: wed 5 mar", "fold: 2 runtime updates", "status: synthetic notice B"),
            order(),
        )
        compose.onNode(hasContentDescription("Synthetic live task", substring = true), useUnmergedTree = true).assertHasClickAction()
        compose.onNodeWithText("2 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf(
                "date: mon 3 mar", "fold: 2 runtime updates", "status: synthetic notice A", "task card: Synthetic live task",
                "date: wed 5 mar", "status: synthetic notice B",
            ),
            order(),
        )
        compose.onNodeWithText("2 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf("task card: Synthetic live task", "date: wed 5 mar", "fold: 2 runtime updates", "status: synthetic notice B"),
            order(),
        )
    }

    /** No history at all: a held card no message introduces still shows, with its controls, and no separator. */
    @Test fun an_unlinked_held_card_with_no_history_shows_without_a_separator() {
        prepare(emptyList(), home = true, before = { assertTrue(it.heldTasks.merge(held("t-unlinked", "Synthetic unlinked title", at(4, 12)))) })
            .also(::render)
        assertEquals(listOf("held card", "held: Synthetic unlinked title", "control: Resume task", "control: View task"), order())
        compose.onNodeWithText("Resume task").assertHasClickAction()
    }

    /**
     * A history of status lines only, one run over two days: folded, only its
     * last notice shows, under its day; the earlier day has no separator, and
     * the held card stays below, with none of its own. A run always shows its
     * last line, so no history is ever hidden whole.
     */
    @Test fun an_unlinked_held_card_below_a_history_of_status_lines_only_keeps_its_place() {
        val entries = listOf(
            Entry(1, "agent", "status", "synthetic notice A", at(3, 9)),
            Entry(2, "agent", "status", "synthetic notice B", at(4, 9)),
        )
        prepare(entries, home = true, before = { assertTrue(it.heldTasks.merge(held("t-unlinked", "Synthetic unlinked title", at(4, 12)))) })
            .also(::render)
        val card = listOf("held card", "held: Synthetic unlinked title", "control: Resume task", "control: View task")
        assertEquals(listOf("date: tue 4 mar", "fold: 2 runtime updates", "status: synthetic notice B") + card, order())
        compose.onNodeWithText("2 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf("date: mon 3 mar", "fold: 2 runtime updates", "status: synthetic notice A", "date: tue 4 mar", "status: synthetic notice B") + card,
            order(),
        )
    }

    // ---------- Updates ----------

    /**
     * A message a sync brings into a gap, on a day that only had a line
     * folded away: the run splits, the day gets its one separator, nothing
     * moves or doubles.
     */
    @Test fun a_message_filling_a_gap_on_a_day_folded_away_brings_its_separator_once() {
        val entries = listOf(
            Entry(1, "person", "message", "Synthetic hello", at(3, 10)),
            Entry(2, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(4, "agent", "status", "synthetic notice C", at(5, 9)),
            Entry(5, "agent", "reply", "Synthetic reply", at(5, 10)),
        )
        val model = prepare(entries).also(::render)
        assertEquals(
            listOf("date: mon 3 mar", "message: Synthetic hello", "date: wed 5 mar", "fold: 2 runtime updates", "status: synthetic notice C", "reply: Synthetic reply"),
            order(),
        )
        val gap = Entry(3, "person", "message", "Synthetic gap message", at(4, 10))
        known = known + gap
        receive(model, gap)
        compose.waitForIdle()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), model.lines[id].orEmpty().map { it.seq })
        assertEquals(
            listOf(
                "date: mon 3 mar", "message: Synthetic hello",
                "date: tue 4 mar", "status: synthetic notice A", "message: Synthetic gap message",
                "date: wed 5 mar", "status: synthetic notice C", "reply: Synthetic reply",
            ),
            order(),
        )
    }

    /**
     * Reading an open run, a reply a sync brings into a gap within it (seq
     * 12, between Tuesday's notices 10 and 11 and Wednesday's 13 and 14)
     * splits it in two: both parts stay open, each with its own control (a
     * run of its own), every notice still shown, Wednesday's where they were,
     * the reply in order under Wednesday's separator.
     */
    @Test fun a_reply_filling_a_gap_in_an_open_run_leaves_every_notice_shown_in_place() {
        val entries = listOf(
            Entry(1, "person", "message", "Synthetic hello", at(3, 10)),
            Entry(10, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(11, "agent", "status", "synthetic notice B", at(4, 10)),
            Entry(13, "agent", "status", "synthetic notice C", at(5, 9)),
            Entry(14, "agent", "status", "synthetic notice D", at(5, 10)),
            Entry(15, "agent", "reply", "Synthetic reply", at(5, 11)),
        )
        val model = prepare(entries).also(::render)
        compose.onNodeWithText("4 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf(
                "date: mon 3 mar", "message: Synthetic hello",
                "date: tue 4 mar", "fold: 4 runtime updates", "status: synthetic notice A", "status: synthetic notice B",
                "date: wed 5 mar", "status: synthetic notice C", "status: synthetic notice D", "reply: Synthetic reply",
            ),
            order(),
        )
        val top = topOf("status: synthetic notice C")

        val gap = Entry(12, "agent", "reply", "Synthetic gap reply", at(5, 8))
        known = known + gap
        receive(model, gap)
        compose.waitForIdle()
        assertEquals(listOf(1L, 10L, 11L, 12L, 13L, 14L, 15L), model.lines[id].orEmpty().map { it.seq })
        assertEquals(
            listOf(
                "date: mon 3 mar", "message: Synthetic hello",
                "date: tue 4 mar", "fold: 2 runtime updates", "status: synthetic notice A", "status: synthetic notice B",
                "date: wed 5 mar", "reply: Synthetic gap reply",
                "fold: 2 runtime updates", "status: synthetic notice C", "status: synthetic notice D", "reply: Synthetic reply",
            ),
            order(),
        )
        assertEquals(top, topOf("status: synthetic notice C"), 1f)
    }

    /**
     * The run opened while it had only Tuesday's notices (10 and 11);
     * Wednesday's (13 and 14) arrive after it and join it, shown open. A
     * reply a later sync brings between them (12) splits the run: both parts
     * stay open, Wednesday's too, though none of its notices was there when
     * the run was tapped open.
     */
    @Test fun notices_that_joined_an_open_run_stay_open_when_a_later_sync_splits_it() {
        val entries = listOf(
            Entry(1, "person", "message", "Synthetic hello", at(3, 10)),
            Entry(10, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(11, "agent", "status", "synthetic notice B", at(4, 10)),
        )
        val model = prepare(entries).also(::render)
        compose.onNodeWithText("2 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(
            listOf("date: mon 3 mar", "message: Synthetic hello", "date: tue 4 mar", "fold: 2 runtime updates", "status: synthetic notice A", "status: synthetic notice B"),
            order(),
        )

        arrives(model, Entry(13, "agent", "status", "synthetic notice C", at(5, 9)))
        arrives(model, Entry(14, "agent", "status", "synthetic notice D", at(5, 10)))
        compose.waitForIdle()
        assertEquals(
            listOf(
                "date: mon 3 mar", "message: Synthetic hello",
                "date: tue 4 mar", "fold: 4 runtime updates", "status: synthetic notice A", "status: synthetic notice B",
                "date: wed 5 mar", "status: synthetic notice C", "status: synthetic notice D",
            ),
            order(),
        )

        arrives(model, Entry(12, "agent", "reply", "Synthetic gap reply", at(5, 8)))
        compose.waitForIdle()
        assertEquals(listOf(1L, 10L, 11L, 12L, 13L, 14L), model.lines[id].orEmpty().map { it.seq })
        assertEquals(
            listOf(
                "date: mon 3 mar", "message: Synthetic hello",
                "date: tue 4 mar", "fold: 2 runtime updates", "status: synthetic notice A", "status: synthetic notice B",
                "date: wed 5 mar", "reply: Synthetic gap reply",
                "fold: 2 runtime updates", "status: synthetic notice C", "status: synthetic notice D",
            ),
            order(),
        )
    }

    /** Offline, then connected again with the same history sent again: the reading, expanded, is the same throughout. */
    @Test fun a_reconnection_and_its_sync_change_no_separator_or_order() {
        val model = prepare(history).also(::render)
        assertEquals(historyFolded, order())
        compose.onNodeWithText("3 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(historyExpanded, order())
        // The link as the model's own end of a connection leaves it (AppModel.ended, which also
        // schedules a new attempt, is not called): the list says why, the history stays as it was.
        model.links[host] = HostLink.Ended("Synthetic connection ended")
        compose.waitForIdle()
        assertTrue(drawn().second.any { it.second == "Synthetic connection ended" })
        assertEquals(historyExpanded, order())
        // Connected again, the sync sends the conversation and its messages again.
        bridge.attach(model, host)
        model.receive(host, message("conversation", "conversation" to id, "agent" to agent.name))
        history.forEach { receive(model, it) }
        model.receive(host, message("synced"))
        compose.waitForIdle()
        assertEquals(history.map { it.seq }, model.lines[id].orEmpty().map { it.seq })
        assertEquals(historyExpanded, order())
    }

    /** The history the phone kept, read back by a new model (the app started again, offline): the same reading, folded and expanded. */
    @Test fun a_history_read_back_from_the_phone_reads_the_same() {
        val first = fixture()
        first.agents.add(agent)
        bridge.attach(first, host)
        first.receive(host, message("conversation", "conversation" to id, "agent" to agent.name))
        history.forEach { receive(first, it) }
        end(first)
        val next = fixture()
        known = history
        assertEquals(history.map { it.seq }, next.lines[id].orEmpty().map { it.seq })
        render(next)
        assertEquals(historyFolded, order())
        compose.onNodeWithText("3 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(historyExpanded, order())
    }

    /**
     * A screen restored (its saved state, as after the process was ended):
     * the run's expanded state is not saved (as before #122), so it reads
     * folded again, with no separator left from the expanded reading.
     */
    @Test fun a_restored_screen_reads_folded_with_no_separator_left_over() {
        val model = prepare(history)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
        compose.onNodeWithText("3 runtime updates").performClick()
        compose.waitForIdle()
        assertEquals(historyExpanded, order())
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(historyFolded, order())
    }

    /**
     * A screen restored while reading older than a run that was open, in a
     * short window: the run reads folded again (which runs are open is not
     * saved), and the reading is where it was, the same messages at the same
     * place, not four items further into the history (the run's two later
     * days, each with its separator, that folded away).
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_restored_screen_keeps_the_reading_older_than_a_run_that_was_open() {
        // Monday's fourteen messages; the run over Tuesday to Thursday, nothing else on Tuesday or Wednesday; a reply on Thursday.
        val entries = long + listOf(
            Entry(15, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(16, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(17, "agent", "status", "synthetic notice C", at(6, 9)),
            Entry(18, "agent", "reply", "Synthetic reply", at(6, 10)),
        )
        val model = prepare(entries)
        val restoration = StateRestorationTester(compose)
        restoration.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
        compose.onNodeWithText("3 runtime updates").performClick()
        compose.waitForIdle()
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey(8L)
        compose.waitForIdle()
        // A drag, as the person scrolls up to read.
        list.performTouchInput { swipeDown(startY = centerY - 60f, endY = centerY + 60f) }
        compose.waitForIdle()
        val before = visible()
        // Older than the run: none of it on screen.
        assertTrue(before.toString(), before.isNotEmpty() && before.none { it.startsWith("status: ") || it.startsWith("fold: ") })
        val anchor = before.last { it.startsWith("message: ") || it.startsWith("reply: ") }
        val top = topOf(anchor)

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertEquals(before, visible())
        assertEquals(top, topOf(anchor), 1f)
        // The run, folded: its control and its last notice.
        list.performScrollToKey("run-15")
        compose.waitForIdle()
        val run = visible()
        assertTrue(run.toString(), "fold: 3 runtime updates" in run && "status: synthetic notice C" in run)
        assertTrue(run.toString(), "status: synthetic notice A" !in order() && "status: synthetic notice B" !in order())
    }

    /**
     * A screen restored while reading an open run over Tuesday to Thursday,
     * a live task card placed on Wednesday after Wednesday's notice: open,
     * the run is one item, Wednesday's separator, the card and Thursday's
     * separator in it, in order. Read in that item (its last notice just
     * below the screen), then restored: the run folds from its edge below,
     * as the list keeps any item that shrinks (as before #122), so its last
     * notice is where it was. Wednesday still shows its card, so its
     * separator stays, once, above the card; Tuesday shows nothing and has
     * none.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h480dp")
    fun a_restored_screen_folds_a_run_read_open_from_its_edge_and_a_dated_card_keeps_its_day() {
        val entries = long + listOf(
            Entry(15, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(16, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(17, "agent", "status", "synthetic notice C", at(6, 9)),
            Entry(18, "agent", "reply", "Synthetic reply", at(6, 10)),
        )
        val model = prepare(entries, home = true, before = { task(it, "t_live", "Synthetic live task", "running", at(5, 12)) })
        val restoration = StateRestorationTester(compose)
        restoration.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
        val reply = topOf("reply: Synthetic reply")
        compose.onNodeWithText("3 runtime updates").performClick()
        compose.waitForIdle()
        // Opened at the newest: it grows upward, the reply where it was, the run's last notice above it.
        assertEquals(reply, topOf("reply: Synthetic reply"), 1f)
        assertEquals(listOf("date: thu 6 mar", "status: synthetic notice C", "reply: Synthetic reply"), reading().takeLast(3))
        val open = order()
        assertEquals(
            open.toString(),
            listOf(
                "status: synthetic notice A", "date: wed 5 mar", "status: synthetic notice B", "task card: Synthetic live task",
                "date: thu 6 mar", "status: synthetic notice C", "reply: Synthetic reply",
            ),
            open.dropWhile { it != "status: synthetic notice A" },
        )
        // The run's item the first visible, then a drag: its last notice partly below the screen.
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("run-15")
        compose.waitForIdle()
        list.performTouchInput { swipeDown(startY = centerY - 15f, endY = centerY + 15f) }
        compose.waitForIdle()
        assertTrue(reading().toString(), "reply: Synthetic reply" !in visible())
        val last = topOf("status: synthetic notice C")

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        // Folded from its edge: its last notice where it was, under the fold and Thursday's separator, the card and Wednesday's above.
        assertEquals(last, topOf("status: synthetic notice C"), 1f)
        val after = reading()
        assertEquals(
            after.toString(),
            listOf("date: wed 5 mar", "task card: Synthetic live task", "date: thu 6 mar", "fold: 3 runtime updates", "status: synthetic notice C"),
            after.takeLast(5),
        )
        assertEquals(after.toString(), 1, after.count { it == "date: wed 5 mar" })
        assertTrue(after.toString(), after.none { it == "date: tue 4 mar" || it == "status: synthetic notice A" || it == "status: synthetic notice B" })
        // At the newest, the run folded under Thursday's separator.
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(
            listOf("date: thu 6 mar", "fold: 3 runtime updates", "status: synthetic notice C", "reply: Synthetic reply"),
            reading().takeLast(4),
        )
    }

    /**
     * A screen restored while reading inside an open run, away from its
     * edge: Wednesday's separator and a live task card placed on Wednesday in
     * view, twelve more of Wednesday's notices below them, the run's last
     * notice (Thursday's) and the reply below the screen. Folded, Wednesday
     * still shows the card, under its separator: the card stays where it
     * was, Wednesday's separator above it, rather than the run's folded item
     * keeping the open item's offset, far below, and the screen showing
     * what is older.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_restored_screen_read_inside_an_open_run_keeps_a_card_that_survives_folding_in_place() {
        val entries = long + listOf(
            Entry(15, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(16, "agent", "status", "synthetic notice B", at(5, 9)),
        ) + (17L..28L).map { n -> Entry(n, "agent", "status", "synthetic notice %02d".format(n), at(5, 10, n.toInt())) } + listOf(
            Entry(29, "agent", "status", "synthetic notice Z", at(6, 9)),
            Entry(30, "agent", "reply", "Synthetic reply", at(6, 10)),
        )
        val model = prepare(entries, home = true, before = { task(it, "t_live", "Synthetic live task", "running", at(5, 9, 30)) })
        val restoration = StateRestorationTester(compose)
        restoration.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
        compose.onNodeWithText("15 runtime updates").performClick()
        compose.waitForIdle()
        // Up to Wednesday's separator, in the run's one item: the card under it, Wednesday's later notices below.
        compose.onNodeWithText("wed 5 mar").scrollClearOfGlass()
        compose.waitForIdle()
        val card = "task card: Synthetic live task"
        val before = reading()
        assertTrue(before.toString(), "date: wed 5 mar" in before && card in before && "status: synthetic notice 17" in before)
        // The run's edge below the screen: its item is the list's first visible.
        assertTrue(before.toString(), before.none { it == "status: synthetic notice Z" || it == "reply: Synthetic reply" || it.startsWith("message: ") })
        val top = topOf(card)

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        // The card where it was, under Wednesday's separator, once; Tuesday's and Wednesday's notices folded away.
        assertTrue(reading().toString(), card in reading())
        assertEquals(top, topOf(card), 1f)
        val after = reading()
        assertEquals(after.toString(), listOf("date: wed 5 mar", card), after.dropWhile { it != "date: wed 5 mar" }.take(2))
        assertEquals(after.toString(), 1, after.count { it == "date: wed 5 mar" })
        assertTrue(after.toString(), after.none { it == "date: tue 4 mar" || it == "status: synthetic notice A" || it == "status: synthetic notice B" || it == "status: synthetic notice 17" })
        // At the newest, the run folded; Thursday's separator above it, under the card.
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(listOf("fold: 15 runtime updates", "status: synthetic notice Z", "reply: Synthetic reply"), reading().takeLast(3))
        list.performScrollToKey("day-run-15")
        compose.waitForIdle()
        assertEquals(listOf(card, "date: thu 6 mar"), reading().takeLast(2))
    }

    /**
     * A screen restored at the separator above an open run (Tuesday's, the
     * run's first day), the list's first visible item. Tuesday still shows a
     * live task card folded, and the run's last notice is Thursday's: folded,
     * Thursday's separator heads the run. The reading stays at Tuesday's
     * separator, where it was, not at Thursday's, though both are the
     * separator heading the run, open and folded.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_restored_screen_at_the_separator_of_an_open_run_keeps_its_day() {
        val entries = long + listOf(
            Entry(15, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(16, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(17, "agent", "status", "synthetic notice C", at(6, 9)),
            Entry(18, "agent", "reply", "Synthetic reply", at(6, 10)),
        )
        val model = prepare(entries, home = true, before = { task(it, "t_live", "Synthetic live task", "running", at(4, 9, 30)) })
        val restoration = StateRestorationTester(compose)
        restoration.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
        compose.onNodeWithText("3 runtime updates").performClick()
        compose.waitForIdle()
        // Open, in the run's one item (placed: Tuesday's separator, above it, opening pushed off the screen).
        assertEquals(
            listOf(
                "fold: 3 runtime updates", "status: synthetic notice A", "task card: Synthetic live task",
                "date: wed 5 mar", "status: synthetic notice B", "date: thu 6 mar", "status: synthetic notice C", "reply: Synthetic reply",
            ),
            tokens(drawn(placedOnly = true).second).dropWhile { it != "fold: 3 runtime updates" },
        )
        // Tuesday's separator, above the open run's item, the first visible: at the bottom of the reading. Keyed as
        // it was folded, above the card after notice A folded away (day-15): opening the run keeps its key.
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToKey("day-15")
        compose.waitForIdle()
        val before = reading()
        assertEquals(before.toString(), "date: tue 4 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") || it.startsWith("task card: ") })
        val top = topOf("date: tue 4 mar")

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        // Tuesday's separator where it was, what is older above it as it was; not Thursday's.
        assertEquals(before, reading())
        assertEquals(top, topOf("date: tue 4 mar"), 1f)
        assertTrue(reading().toString(), "date: thu 6 mar" !in reading())
    }

    /**
     * Reading the newer part of a long open run in a short window (Tuesday's
     * ten notices, then Wednesday's twenty, the run at the newest), scrolled
     * up by a drag, its last notice below the screen. A reply a sync brings
     * between Tuesday's and Wednesday's splits the run, both parts open: the
     * notices being read stay where they were, not the list's reading moved
     * to the older part (Tuesday's).
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_reply_splitting_an_open_run_keeps_the_newer_part_being_read_in_place() {
        val entries = listOf(Entry(1, "person", "message", "Synthetic hello", at(3, 10))) +
            (10L..19L).map { n -> Entry(n, "agent", "status", "synthetic notice %02d".format(n), at(4, 9, n.toInt())) } +
            (31L..50L).map { n -> Entry(n, "agent", "status", "synthetic notice %02d".format(n), at(5, 9, n.toInt())) }
        val model = prepare(entries).also(::render)
        compose.onNodeWithText("30 runtime updates").performClick()
        compose.waitForIdle()
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        // A drag, as the person scrolls up to read.
        list.performTouchInput { swipeDown(startY = centerY - 80f, endY = centerY + 80f) }
        compose.waitForIdle()
        val before = reading()
        // Wednesday's notices only, the run's last below the screen.
        assertTrue(before.toString(), before.isNotEmpty() && before.all { it.startsWith("status: synthetic notice ") && it.substringAfterLast(' ').toInt() in 31..49 })
        val read = before.last()
        val top = topOf(read)

        arrives(model, Entry(30, "agent", "reply", "Synthetic gap reply", at(5, 8)))
        compose.waitForIdle()
        assertEquals((listOf(1L) + (10L..19L) + 30L + (31L..50L)).toList(), model.lines[id].orEmpty().map { it.seq })
        assertEquals(before, reading())
        assertEquals(top, topOf(read), 1f)
        // Both parts open, each with its control, the reply between them under Wednesday's separator.
        list.performScrollToKey(30L)
        compose.waitForIdle()
        val placed = tokens(drawn(placedOnly = true).second)
        assertEquals(
            placed.toString(),
            listOf("status: synthetic notice 18", "status: synthetic notice 19", "date: wed 5 mar", "reply: Synthetic gap reply", "fold: 20 runtime updates"),
            placed.dropWhile { it != "status: synthetic notice 18" }.take(5),
        )
        compose.onNodeWithText("10 runtime updates").scrollClearOfGlass()
        compose.waitForIdle()
        val older = reading()
        assertEquals(
            older.toString(),
            listOf("fold: 10 runtime updates", "status: synthetic notice 10", "status: synthetic notice 11"),
            older.dropWhile { it != "fold: 10 runtime updates" }.take(3),
        )
    }

    /**
     * Reading at the separator above an open run of one day (Tuesday's four
     * notices), the list's first visible item, Monday's messages above it.
     * A reply a sync brings between its second and third notices, the same
     * day, splits the run, both parts open: the separator still heads
     * Tuesday, now above the older part, and stays where it was, to the
     * pixel, what is older above it as it was, rather than the list's
     * reading moving to what took its place (the reply).
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_reply_splitting_an_open_run_of_one_day_keeps_its_separator_being_read_in_place() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(21, "agent", "status", "synthetic notice B", at(4, 10)),
            Entry(23, "agent", "status", "synthetic notice C", at(4, 12)),
            Entry(24, "agent", "status", "synthetic notice D", at(4, 13)),
        )
        val model = prepare(entries).also(::render)
        compose.onNodeWithText("4 runtime updates").performClick()
        compose.waitForIdle()
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        // Tuesday's separator at the bottom of the reading, the open run below the screen.
        val before = reading()
        assertEquals(before.toString(), "date: tue 4 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") })
        val top = topOf("date: tue 4 mar")

        arrives(model, Entry(22, "agent", "reply", "Synthetic gap reply", at(4, 11)))
        compose.waitForIdle()
        assertEquals((1L..14L) + listOf(20L, 21L, 22L, 23L, 24L), model.lines[id].orEmpty().map { it.seq })
        assertEquals(before, reading())
        assertEquals(top, topOf("date: tue 4 mar"), 1f)
        // Just below it, the older part, open, under its control; each part with its own; Tuesday's separator once.
        compose.onNodeWithText("synthetic notice A", substring = true).scrollClearOfGlass()
        compose.waitForIdle()
        assertEquals(
            reading().toString(),
            listOf("date: tue 4 mar", "fold: 2 runtime updates", "status: synthetic notice A"),
            reading().takeLast(3),
        )
        assertEquals(order().toString(), 1, order().count { it == "date: tue 4 mar" })
        // At the newest, the reply, then the newer part, open, under its own control.
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(
            reading().toString(),
            listOf("reply: Synthetic gap reply", "fold: 2 runtime updates", "status: synthetic notice C", "status: synthetic notice D"),
            reading().takeLast(4),
        )
    }

    /**
     * As above, but one sync brings two lines at once: an older notice of the
     * same day, before the run's first, and a reply inside the run. The run
     * splits, its older part now starting at the older notice: Tuesday's
     * separator still heads the same day, now above that notice, and stays
     * where it was, to the pixel, what is older above it as it was, rather
     * than the list's reading moving to what took its place (the reply).
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun an_older_notice_and_a_reply_in_one_sync_keep_the_separator_of_a_split_run_being_read_in_place() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(21, "agent", "status", "synthetic notice B", at(4, 10)),
            Entry(23, "agent", "status", "synthetic notice C", at(4, 12)),
            Entry(24, "agent", "status", "synthetic notice D", at(4, 13)),
        )
        val model = prepare(entries).also(::render)
        compose.onNodeWithText("4 runtime updates").performClick()
        compose.waitForIdle()
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        // Tuesday's separator at the bottom of the reading, the open run below the screen.
        val before = reading()
        assertEquals(before.toString(), "date: tue 4 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") || it.startsWith("reply: Synthetic gap") })
        val top = topOf("date: tue 4 mar")

        // One sync: both lines received before the next frame, composed together.
        arrives(model, Entry(19, "agent", "status", "synthetic notice O", at(4, 8)))
        arrives(model, Entry(22, "agent", "reply", "Synthetic gap reply", at(4, 11)))
        compose.waitForIdle()
        assertEquals((1L..14L) + listOf(19L, 20L, 21L, 22L, 23L, 24L), model.lines[id].orEmpty().map { it.seq })
        assertEquals(before, reading())
        assertEquals(top, topOf("date: tue 4 mar"), 1f)
        // Just below it, the older part, open, from the older notice, under its control; Tuesday's separator once.
        compose.onNodeWithText("synthetic notice O", substring = true).scrollClearOfGlass()
        compose.waitForIdle()
        assertEquals(
            reading().toString(),
            listOf("date: tue 4 mar", "fold: 3 runtime updates", "status: synthetic notice O"),
            reading().takeLast(3),
        )
        assertEquals(order().toString(), 1, order().count { it == "date: tue 4 mar" })
        // At the newest, the reply, then the newer part, open, under its own control.
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(
            reading().toString(),
            listOf("reply: Synthetic gap reply", "fold: 2 runtime updates", "status: synthetic notice C", "status: synthetic notice D"),
            reading().takeLast(4),
        )
    }

    /**
     * Reading at Wednesday's separator above a folded run over two days
     * (Tuesday's two notices, then Wednesday's two; folded, it shows
     * Wednesday's last under Wednesday's separator), the list's first visible
     * item, Monday's messages above it. One sync brings an older notice and
     * a reply of Tuesday inside the run: it splits in two folded parts, the
     * older showing Tuesday's last notice under a separator of its own.
     * Wednesday's separator still heads the same notice and stays where it
     * was, to the pixel, Tuesday's above it, rather than the list's reading
     * moving to Tuesday's separator.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun an_older_notice_and_a_reply_in_one_sync_keep_the_later_day_of_a_folded_run_being_read_in_place() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(21, "agent", "status", "synthetic notice B", at(4, 10)),
            Entry(23, "agent", "status", "synthetic notice C", at(5, 9)),
            Entry(24, "agent", "status", "synthetic notice D", at(5, 10)),
        )
        val model = prepare(entries).also(::render)
        // Folded at the newest: Wednesday's separator above its last notice; Tuesday shows nothing.
        assertEquals(listOf("date: wed 5 mar", "fold: 4 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        assertTrue(order().toString(), "date: tue 4 mar" !in order())
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        // Wednesday's separator at the bottom of the reading, the folded run below the screen.
        val before = reading()
        assertEquals(before.toString(), "date: wed 5 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") || it.startsWith("reply: Synthetic gap") })
        val top = topOf("date: wed 5 mar")

        // One sync: both lines received before the next frame, composed together.
        arrives(model, Entry(19, "agent", "status", "synthetic notice O", at(4, 8)))
        arrives(model, Entry(22, "agent", "reply", "Synthetic gap reply", at(4, 11)))
        compose.waitForIdle()
        assertEquals((1L..14L) + listOf(19L, 20L, 21L, 22L, 23L, 24L), model.lines[id].orEmpty().map { it.seq })
        // Wednesday's separator where it was, still the bottom of the reading; Tuesday's reply now just above it.
        val after = reading()
        assertEquals(after.toString(), listOf("reply: Synthetic gap reply", "date: wed 5 mar"), after.takeLast(2))
        assertEquals(top, topOf("date: wed 5 mar"), 1f)
        assertTrue(after.toString(), after.none { it == "status: synthetic notice D" || it == "fold: 2 runtime updates" })
        // Each day's separator once; above the reply, the older part folded under Tuesday's.
        assertEquals(order().toString(), 1, order().count { it == "date: wed 5 mar" })
        list.performScrollToKey(22L)
        compose.waitForIdle()
        val older = tokens(drawn(placedOnly = true).second)
        assertEquals(
            older.toString(),
            listOf("date: tue 4 mar", "fold: 3 runtime updates", "status: synthetic notice B", "reply: Synthetic gap reply"),
            older.dropWhile { it != "date: tue 4 mar" }.take(4),
        )
        assertEquals(order().toString(), 1, order().count { it == "date: tue 4 mar" })
        assertTrue(order().toString(), order().none { it == "status: synthetic notice O" || it == "status: synthetic notice A" || it == "status: synthetic notice C" })
        // At the newest, the newer part folded under Wednesday's separator, its last notice at the bottom.
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(reading().toString(), listOf("date: wed 5 mar", "fold: 2 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
    }

    /**
     * Control for the case above, at the newest: the same sync leaves the
     * newer part's last notice where it was at the bottom, the list
     * following the newest edge, Wednesday's separator and the fold above it.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun an_older_notice_and_a_reply_in_one_sync_leave_a_folded_run_read_at_the_newest_in_place() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(21, "agent", "status", "synthetic notice B", at(4, 10)),
            Entry(23, "agent", "status", "synthetic notice C", at(5, 9)),
            Entry(24, "agent", "status", "synthetic notice D", at(5, 10)),
        )
        val model = prepare(entries).also(::render)
        assertEquals(listOf("date: wed 5 mar", "fold: 4 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        val last = topOf("status: synthetic notice D")

        arrives(model, Entry(19, "agent", "status", "synthetic notice O", at(4, 8)))
        arrives(model, Entry(22, "agent", "reply", "Synthetic gap reply", at(4, 11)))
        compose.waitForIdle()
        assertEquals(reading().toString(), listOf("date: wed 5 mar", "fold: 2 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        assertEquals(last, topOf("status: synthetic notice D"), 1f)
        assertEquals(order().toString(), listOf("reply: Synthetic gap reply", "date: wed 5 mar"), order().dropWhile { !it.startsWith("reply: Synthetic gap") }.take(2))
    }

    /**
     * Tuesday's notice, then Wednesday's three, folded: it shows Wednesday's
     * last under Wednesday's separator. Reading at that separator, the list's
     * first visible item, Monday's messages above it, one sync brings a reply
     * of Wednesday inside the run and a notice of Thursday after it: the run
     * splits in two folded parts, the older showing Wednesday's first notice,
     * the newer Thursday's, each under its day's separator. Wednesday's is
     * the separator being read: it keeps its node and stays where it was, to
     * the pixel, what is older above it as it was, rather than the list's
     * reading moving to Thursday's separator.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_reply_and_a_later_day_in_one_sync_keep_the_folded_runs_separator_being_read_on_its_day() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(21, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(23, "agent", "status", "synthetic notice C", at(5, 11)),
            Entry(24, "agent", "status", "synthetic notice D", at(5, 12)),
        )
        val model = prepare(entries).also(::render)
        // Folded at the newest: Wednesday's separator above its last notice; Tuesday shows nothing.
        assertEquals(listOf("date: wed 5 mar", "fold: 4 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        assertTrue(order().toString(), "date: tue 4 mar" !in order())
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        // Wednesday's separator at the bottom of the reading, the folded run below the screen.
        val before = reading()
        assertEquals(before.toString(), "date: wed 5 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") || it.startsWith("date: thu") })
        val top = topOf("date: wed 5 mar")
        val node = compose.onNodeWithText("wed 5 mar").fetchSemanticsNode().id

        // One sync: both lines received before the next frame, composed together.
        arrives(model, Entry(22, "agent", "reply", "Synthetic gap reply", at(5, 10)))
        arrives(model, Entry(25, "agent", "status", "synthetic notice E", at(6, 9)))
        compose.waitForIdle()
        assertEquals((1L..14L) + listOf(20L, 21L, 22L, 23L, 24L, 25L), model.lines[id].orEmpty().map { it.seq })
        // Wednesday's separator where it was, the same node, still the bottom of the reading; nothing of Thursday read.
        val after = reading()
        assertEquals(before, after)
        assertEquals(top, topOf("date: wed 5 mar"), 1f)
        assertEquals(node, compose.onNodeWithText("wed 5 mar").fetchSemanticsNode().id)
        // Each day's separator once; below Wednesday's, the older part folded, its notice B, then the reply and Thursday's.
        assertEquals(order().toString(), 1, order().count { it == "date: wed 5 mar" })
        assertEquals(order().toString(), 1, order().count { it == "date: thu 6 mar" })
        assertTrue(order().toString(), "date: tue 4 mar" !in order())
        list.performScrollToKey(22L)
        compose.waitForIdle()
        val older = tokens(drawn(placedOnly = true).second)
        assertEquals(
            older.toString(),
            listOf("date: wed 5 mar", "fold: 2 runtime updates", "status: synthetic notice B", "reply: Synthetic gap reply"),
            older.dropWhile { it != "date: wed 5 mar" }.take(4),
        )
        // At the newest, the newer part folded under Thursday's separator, its last notice at the bottom.
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(reading().toString(), listOf("date: thu 6 mar", "fold: 3 runtime updates", "status: synthetic notice E"), reading().takeLast(3))
    }

    /**
     * Control for the case above, at the newest: the same sync is followed,
     * Thursday's notice, the newer part's last, at the bottom where the last
     * notice was, under Thursday's separator and the fold, the reply above.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_reply_and_a_later_day_in_one_sync_are_followed_at_the_newest() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(21, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(23, "agent", "status", "synthetic notice C", at(5, 11)),
            Entry(24, "agent", "status", "synthetic notice D", at(5, 12)),
        )
        val model = prepare(entries).also(::render)
        assertEquals(listOf("date: wed 5 mar", "fold: 4 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        val last = topOf("status: synthetic notice D")

        arrives(model, Entry(22, "agent", "reply", "Synthetic gap reply", at(5, 10)))
        arrives(model, Entry(25, "agent", "status", "synthetic notice E", at(6, 9)))
        compose.waitForIdle()
        assertEquals(reading().toString(), listOf("date: thu 6 mar", "fold: 3 runtime updates", "status: synthetic notice E"), reading().takeLast(3))
        // The newest line where the last was, at the bottom.
        assertEquals(last, topOf("status: synthetic notice E"), 1f)
        assertEquals(order().toString(), listOf("reply: Synthetic gap reply", "date: thu 6 mar"), order().dropWhile { !it.startsWith("reply: Synthetic gap") }.take(2))
    }

    /**
     * Control for the case above, the run of one day (Tuesday's four
     * notices, folded): its separator, above the last notice, is read. After
     * the same sync, the newer part is under no separator (the reply before
     * it is Tuesday's too), and Tuesday's separator heads the older part,
     * where it was, to the pixel, what is older above it as it was.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun an_older_notice_and_a_reply_in_one_sync_keep_the_separator_of_a_folded_run_of_one_day_being_read_in_place() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(21, "agent", "status", "synthetic notice B", at(4, 10)),
            Entry(23, "agent", "status", "synthetic notice C", at(4, 12)),
            Entry(24, "agent", "status", "synthetic notice D", at(4, 13)),
        )
        val model = prepare(entries).also(::render)
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        val before = reading()
        assertEquals(before.toString(), "date: tue 4 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") || it.startsWith("reply: Synthetic gap") })
        val top = topOf("date: tue 4 mar")

        arrives(model, Entry(19, "agent", "status", "synthetic notice O", at(4, 8)))
        arrives(model, Entry(22, "agent", "reply", "Synthetic gap reply", at(4, 11)))
        compose.waitForIdle()
        assertEquals(before, reading())
        assertEquals(top, topOf("date: tue 4 mar"), 1f)
        assertEquals(order().toString(), 1, order().count { it == "date: tue 4 mar" })
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(reading().toString(), listOf("reply: Synthetic gap reply", "fold: 2 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        // Above the reply, the older part folded under Tuesday's separator.
        list.performScrollToKey(22L)
        compose.waitForIdle()
        val older = tokens(drawn(placedOnly = true).second)
        assertEquals(
            older.toString(),
            listOf("date: tue 4 mar", "fold: 3 runtime updates", "status: synthetic notice B", "reply: Synthetic gap reply", "fold: 2 runtime updates"),
            older.dropWhile { it != "date: tue 4 mar" }.take(5),
        )
    }

    /**
     * Tuesday's notice, then Wednesday's three, folded: it shows Wednesday's
     * last under Wednesday's separator; Tuesday shows nothing. Reading at
     * that separator, the list's first visible item, Monday's messages above
     * it, one sync brings a reply of Wednesday before every one of
     * Wednesday's notices and a notice of Thursday after them: Tuesday's
     * notice is a run of its own, shown under Tuesday's separator;
     * Wednesday's separator now heads the reply, an ordinary row, no run's;
     * Wednesday's notices fold with Thursday's under Thursday's separator.
     * Wednesday's is the separator being read: it keeps its node and stays
     * where it was, to the pixel, Tuesday's notice now just above it, rather
     * than the list's reading moving to Thursday's separator, the one above
     * the run whose lines it headed.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_reply_before_the_days_notices_and_a_later_day_in_one_sync_keep_the_separator_being_read_on_its_day() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(22, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(23, "agent", "status", "synthetic notice C", at(5, 11)),
            Entry(24, "agent", "status", "synthetic notice D", at(5, 12)),
        )
        val model = prepare(entries).also(::render)
        // Folded at the newest: Wednesday's separator above its last notice; Tuesday shows nothing.
        assertEquals(listOf("date: wed 5 mar", "fold: 4 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        assertTrue(order().toString(), "date: tue 4 mar" !in order())
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        // Wednesday's separator at the bottom of the reading, the folded run below the screen.
        val before = reading()
        assertEquals(before.toString(), "date: wed 5 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") || it.startsWith("date: tue") || it.startsWith("date: thu") })
        val top = topOf("date: wed 5 mar")
        val node = compose.onNodeWithText("wed 5 mar").fetchSemanticsNode().id

        // One sync: both lines received before the next frame, composed together.
        arrives(model, Entry(21, "agent", "reply", "Synthetic gap reply", at(5, 8)))
        arrives(model, Entry(25, "agent", "status", "synthetic notice E", at(6, 9)))
        compose.waitForIdle()
        assertEquals((1L..14L) + (20L..25L), model.lines[id].orEmpty().map { it.seq })
        // Wednesday's separator where it was, the same node, still the bottom of the reading; Tuesday's notice now just above it.
        val after = reading()
        assertEquals(after.toString(), listOf("date: tue 4 mar", "status: synthetic notice A", "date: wed 5 mar"), after.takeLast(3))
        assertEquals(top, topOf("date: wed 5 mar"), 1f)
        assertEquals(node, compose.onNodeWithText("wed 5 mar").fetchSemanticsNode().id)
        // Nothing below Wednesday's separator read: not the reply it heads now, not Thursday's.
        assertTrue(after.toString(), after.none { it == "reply: Synthetic gap reply" || it.startsWith("fold: ") || it.startsWith("date: thu") })
        // Each day's separator once.
        assertEquals(order().toString(), 1, order().count { it == "date: tue 4 mar" })
        assertEquals(order().toString(), 1, order().count { it == "date: wed 5 mar" })
        // The reply at the bottom: Wednesday's separator above it, Tuesday's notice under its separator above that.
        list.performScrollToKey(21L)
        compose.waitForIdle()
        val older = tokens(drawn(placedOnly = true).second)
        assertEquals(
            older.toString(),
            listOf("date: tue 4 mar", "status: synthetic notice A", "date: wed 5 mar", "reply: Synthetic gap reply"),
            older.dropWhile { it != "date: tue 4 mar" }.take(4),
        )
        // At the newest, Wednesday's notices and Thursday's folded under Thursday's separator, its last notice at the bottom.
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(reading().toString(), listOf("date: thu 6 mar", "fold: 4 runtime updates", "status: synthetic notice E"), reading().takeLast(3))
        assertEquals(order().toString(), 1, order().count { it == "date: thu 6 mar" })
        assertEquals(order().toString(), listOf("reply: Synthetic gap reply", "date: thu 6 mar"), order().dropWhile { !it.startsWith("reply: Synthetic gap") }.take(2))
    }

    /**
     * As above, but what arrives before Wednesday's notices is a notice of
     * Wednesday, with a live task card placed on Wednesday after it: the run
     * stays one, folded under Thursday's separator, and the new notice,
     * folded away, shows only the card. Wednesday's separator now heads that
     * card, above a status line folded away, no run's item. It is the
     * separator being read: it keeps its node and stays where it was, to the
     * pixel, what is older above it as it was, rather than its key following
     * the run to Thursday's separator. Each key is given once.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_card_after_a_notice_folded_away_before_the_days_notices_keeps_the_separator_being_read_on_its_day() {
        val entries = long + listOf(
            Entry(20, "agent", "status", "synthetic notice A", at(4, 9)),
            Entry(22, "agent", "status", "synthetic notice B", at(5, 9)),
            Entry(23, "agent", "status", "synthetic notice C", at(5, 11)),
            Entry(24, "agent", "status", "synthetic notice D", at(5, 12)),
        )
        val model = prepare(entries, home = true).also(::render)
        // Folded at the newest: Wednesday's separator above its last notice; Tuesday shows nothing.
        assertEquals(listOf("date: wed 5 mar", "fold: 4 runtime updates", "status: synthetic notice D"), reading().takeLast(3))
        assertTrue(order().toString(), "date: tue 4 mar" !in order())
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        // Wednesday's separator at the bottom of the reading, the folded run below the screen.
        val before = reading()
        assertEquals(before.toString(), "date: wed 5 mar", before.last())
        assertTrue(before.toString(), before.none { it.startsWith("status: ") || it.startsWith("fold: ") || it.startsWith("date: tue") || it.startsWith("date: thu") })
        val top = topOf("date: wed 5 mar")
        val node = compose.onNodeWithText("wed 5 mar").fetchSemanticsNode().id

        // One sync: a notice of Wednesday before the day's others, a card placed after it on Wednesday, and Thursday's notice.
        arrives(model, Entry(21, "agent", "status", "synthetic notice W", at(5, 8)))
        task(model, "t_live", "Synthetic live task", "running", at(5, 8, 30))
        arrives(model, Entry(25, "agent", "status", "synthetic notice E", at(6, 9)))
        compose.waitForIdle()
        assertEquals((1L..14L) + (20L..25L), model.lines[id].orEmpty().map { it.seq })
        assertEquals(1, model.taskCards(model.conversations.single { it.id == id }).size)
        // Wednesday's separator where it was, the same node, still the bottom of the reading; nothing below it read.
        val after = reading()
        assertEquals(before, after)
        assertEquals(top, topOf("date: wed 5 mar"), 1f)
        assertEquals(node, compose.onNodeWithText("wed 5 mar").fetchSemanticsNode().id)
        // Each day's separator once; Tuesday's and Wednesday's notices folded away.
        assertEquals(order().toString(), 1, order().count { it == "date: wed 5 mar" })
        assertEquals(order().toString(), 1, order().count { it == "date: thu 6 mar" })
        assertTrue(order().toString(), "date: tue 4 mar" !in order())
        // At the newest: the card, then the run folded under Thursday's separator.
        list.performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(
            reading().toString(),
            listOf("task card: Synthetic live task", "date: thu 6 mar", "fold: 6 runtime updates", "status: synthetic notice E"),
            reading().takeLast(4),
        )
        compose.onNode(hasContentDescription("Synthetic live task", substring = true), useUnmergedTree = true).assertHasClickAction()
        // The separator's key still Wednesday's, the card just below it.
        list.performScrollToKey("day-run-20")
        compose.waitForIdle()
        assertEquals(reading().toString(), "date: wed 5 mar", reading().last())
        val placed = tokens(drawn(placedOnly = true).second)
        assertEquals(placed.toString(), listOf("date: wed 5 mar", "task card: Synthetic live task"), placed.dropWhile { it != "date: wed 5 mar" }.take(2))
    }

    /**
     * Two messages an hour apart around midnight UTC: one day in Paris, two
     * in UTC. A change of the phone's zone moves the separators at the next
     * composition (here, the agent starting to type), as the label itself does.
     */
    @Test fun a_change_of_time_zone_moves_the_separators_at_the_next_composition() {
        fun utc(day: Int, hour: Int, minute: Int) = ZonedDateTime.of(2025, 3, day, hour, minute, 0, 0, ZoneOffset.UTC).toEpochSecond()
        val entries = listOf(
            Entry(1, "person", "message", "Synthetic before midnight", utc(5, 23, 30)),
            Entry(2, "agent", "reply", "Synthetic after midnight", utc(6, 0, 30)),
        )
        val model = prepare(entries).also(::render)
        assertEquals(listOf("date: thu 6 mar", "message: Synthetic before midnight", "reply: Synthetic after midnight"), order())
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        model.typing[id] = true
        compose.waitForIdle()
        assertEquals(
            listOf("date: wed 5 mar", "message: Synthetic before midnight", "date: thu 6 mar", "reply: Synthetic after midnight"),
            order(),
        )
    }

    // ---------- Arrivals, in a short window ----------

    private val long by lazy {
        (1L..14L).map { n ->
            val person = n % 2 == 1L
            Entry(n, if (person) "person" else "agent", if (person) "message" else "reply", "Synthetic message %02d".format(n), at(3, 8, n.toInt() * 2))
        }
    }

    private fun arrive(model: AppModel, seq: Long) {
        val e = Entry(seq, "agent", "reply", "Synthetic message %02d".format(seq), at(3, 9, seq.toInt()))
        known = known + e
        receive(model, e)
    }

    /** At the newest, what arrives is followed: it shows at the bottom, under the one before. */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun at_the_newest_what_arrives_is_followed() {
        val model = prepare(long).also(::render)
        assertEquals("reply: Synthetic message 14", visible().last())
        arrive(model, 15)
        compose.waitForIdle()
        assertEquals(listOf("reply: Synthetic message 14", "reply: Synthetic message 15"), visible().takeLast(2))
    }

    /**
     * Reading older (scrolled up by a drag), what arrives leaves the reading
     * in place; back at the newest, it is there, once, after the one before.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun reading_older_what_arrives_keeps_the_reading_in_place() {
        val model = prepare(long).also(::render)
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        list.performScrollToKey(4L)
        compose.waitForIdle()
        // A drag, as the person scrolls: what tells the screen they left the newest.
        list.performTouchInput { swipeDown(startY = centerY - 60f, endY = centerY + 60f) }
        compose.waitForIdle()
        val before = visible()
        assertTrue(before.toString(), before.isNotEmpty())
        assertTrue(before.toString(), "reply: Synthetic message 14" !in before)
        arrive(model, 15)
        compose.waitForIdle()
        assertEquals(before, visible())
        list.performScrollToIndex(0)
        compose.waitForIdle()
        val newest = visible()
        assertEquals(listOf("reply: Synthetic message 14", "reply: Synthetic message 15"), newest.takeLast(2))
        assertEquals(newest.toString(), 1, newest.count { it == "reply: Synthetic message 15" })
    }

    /**
     * A run of 22 notices at the newest, over three days (Tuesday's one,
     * Wednesday's twenty, Thursday's one), after Monday's message: its
     * control's item is keyed by its first line's seq, `run-2`.
     */
    private val crossDayRun by lazy {
        listOf(
            Entry(1, "person", "message", "Synthetic hello", at(3, 10)),
            Entry(2, "agent", "status", "synthetic notice A", at(4, 9)),
        ) + (3L..22L).map { n -> Entry(n, "agent", "status", "synthetic notice %02d".format(n), at(5, 8, n.toInt())) } +
            Entry(23, "agent", "status", "synthetic notice Z", at(6, 9))
    }

    /** A reply on Thursday after the run, which ends it: the run keeps its key and its control. */
    private fun replyAfterRun(model: AppModel) = arrives(model, Entry(24, "agent", "reply", "Synthetic late reply", at(6, 10)))

    /** A status line on Thursday after the run's last: it joins the run, 23 lines now. */
    private fun statusInRun(model: AppModel) = arrives(model, Entry(24, "agent", "status", "synthetic later notice", at(6, 9, 30)))

    private fun arrives(model: AppModel, e: Entry) {
        known = known + e
        receive(model, e)
    }

    /** Where what reads as [token] (one of [visible]'s) is drawn: the top of its bounds. */
    private fun topOf(token: String) = drawn(placedOnly = true).second.first { token(it.second, it.third) == token }.first.top

    /** The semantics node of the fold control reading [label]: the same id is the same node, where a screen reader's focus stays. */
    private fun control(label: String) = compose.onNodeWithText(label).fetchSemanticsNode().id

    /**
     * Scrolls up to the fold control reading [label] (the list scrolls by
     * what it takes to show it), then checks the run reads from it: its
     * first notice under it, the only control.
     */
    private fun scrollToControl(label: String, first: String) {
        compose.onNodeWithText(label).scrollClearOfGlass()
        compose.waitForIdle()
        val shown = visible()
        val at = shown.indexOf("fold: $label")
        assertTrue(shown.toString(), at >= 0)
        assertEquals(shown.toString(), first, shown.getOrNull(at + 1))
        assertEquals(1, order().count { it.startsWith("fold: ") })
    }

    /**
     * A run at the newest, over three days, with enough of the middle day to
     * fill a short window: opened, it grows upward from where it was (as
     * before #122): its last notice stays where it was, at the newest, under
     * Thursday's separator, and its control goes up off the screen, still the
     * same node (what a screen reader's focus is on). Scrolled up to it, the
     * run's first notice reads under it; folded from there, the one control
     * folds the run, and at the newest the screen is the one before.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_cross_day_run_opened_at_the_newest_grows_upward_and_folds_from_its_one_control() {
        prepare(crossDayRun).also(::render)
        val fold = "22 runtime updates"
        compose.onNodeWithText(fold).assertIsDisplayed()
        val control = control(fold)
        val before = visible()
        assertEquals(before.toString(), listOf("fold: $fold", "status: synthetic notice Z"), before.takeLast(2))
        val last = topOf("status: synthetic notice Z")

        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        val open = visible()
        assertEquals(open.toString(), listOf("date: thu 6 mar", "status: synthetic notice Z"), open.takeLast(2))
        assertEquals(last, topOf("status: synthetic notice Z"), 1f)
        assertTrue(open.toString(), "fold: $fold" !in open)
        assertEquals("the control is the node that was tapped", control, control(fold))

        scrollToControl(fold, "status: synthetic notice A")
        compose.onNodeWithText(fold).assertIsDisplayed().performClick()
        compose.waitForIdle()
        assertEquals("the control is the node that was tapped", control, control(fold))
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(before, visible())
    }

    /**
     * Opened at the newest, the run leaves the newest in view, so what
     * arrives is followed (as before #122): a reply shows at the bottom,
     * once, after the run's last notice. Scrolled up to, the one control,
     * the same node, folds the run; at the newest, the reply is after it,
     * under Thursday's separator.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_run_opened_at_the_newest_follows_what_arrives() {
        val model = prepare(crossDayRun).also(::render)
        val fold = "22 runtime updates"
        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        val control = control(fold)

        replyAfterRun(model)
        compose.waitForIdle()
        val followed = visible()
        assertEquals(followed.toString(), listOf("status: synthetic notice Z", "reply: Synthetic late reply"), followed.takeLast(2))
        assertEquals(followed.toString(), 1, followed.count { it == "reply: Synthetic late reply" })

        scrollToControl(fold, "status: synthetic notice A")
        assertEquals("the control is the node that was tapped", control, control(fold))
        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToIndex(0)
        compose.waitForIdle()
        val newest = visible()
        assertEquals(
            newest.toString(),
            listOf("date: thu 6 mar", "fold: $fold", "status: synthetic notice Z", "reply: Synthetic late reply"),
            newest.takeLast(4),
        )
        assertEquals(1, order().count { it.startsWith("fold: ") })
    }

    /**
     * The run opened, then the person scrolled up to read (a drag): a reply
     * that arrives leaves the reading in place. Back at the newest, it is
     * there, once, after the run's last notice, and what arrives next is
     * followed again.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun with_a_run_open_reading_older_keeps_the_reading_and_back_at_the_newest_what_arrives_is_followed() {
        val model = prepare(crossDayRun).also(::render)
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        compose.onNodeWithText("22 runtime updates").performClick()
        compose.waitForIdle()
        list.performTouchInput { swipeDown(startY = centerY - 60f, endY = centerY + 60f) }
        compose.waitForIdle()
        val before = visible()
        assertTrue(before.toString(), before.isNotEmpty() && "status: synthetic notice Z" !in before)

        replyAfterRun(model)
        compose.waitForIdle()
        assertEquals(before, visible())

        list.performScrollToIndex(0)
        compose.waitForIdle()
        val newest = visible()
        assertEquals(newest.toString(), listOf("status: synthetic notice Z", "reply: Synthetic late reply"), newest.takeLast(2))
        assertEquals(newest.toString(), 1, newest.count { it == "reply: Synthetic late reply" })
        arrives(model, Entry(25, "agent", "reply", "Synthetic newer reply", at(6, 11)))
        compose.waitForIdle()
        assertEquals(listOf("reply: Synthetic late reply", "reply: Synthetic newer reply"), visible().takeLast(2))
    }

    /**
     * Opened at the newest, a status line that arrives in the run (Thursday,
     * after its last) joins it, still open, its count grown, and is followed:
     * it shows at the bottom after the run's last notice, under Thursday's
     * one separator, and the one control is the same node. Folded from it,
     * at the newest the folded run shows the line that arrived.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun at_the_newest_a_status_line_arriving_in_an_opened_run_is_followed_and_keeps_it_open() {
        val model = prepare(crossDayRun).also(::render)
        val fold = "22 runtime updates"
        val grown = "23 runtime updates"
        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        val control = control(fold)

        statusInRun(model)
        compose.waitForIdle()
        val followed = visible()
        assertEquals(
            followed.toString(),
            listOf("date: thu 6 mar", "status: synthetic notice Z", "status: synthetic later notice"),
            followed.takeLast(3),
        )
        assertEquals(followed.toString(), 1, followed.count { it == "date: thu 6 mar" })
        assertEquals("the control is the node that was tapped", control, control(grown))

        scrollToControl(grown, "status: synthetic notice A")
        compose.onNodeWithText(grown).performClick()
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToIndex(0)
        compose.waitForIdle()
        val newest = visible()
        assertEquals(newest.toString(), listOf("date: thu 6 mar", "fold: $grown", "status: synthetic later notice"), newest.takeLast(3))
        assertEquals(1, order().count { it.startsWith("fold: ") })
    }

    /**
     * A run with a newer reply below it, at the newest, in a short window:
     * opened, it grows upward from where it was (as before #122): the reply
     * stays where it was, in view, the run's last notice above it, and the
     * control goes up off the screen, the same node. What arrives then is
     * followed. Scrolled up to, the one control folds the run; at the
     * newest, both replies are there, once each.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun with_newer_lines_below_a_run_opening_it_keeps_them_in_place_and_what_arrives_is_followed() {
        val model = prepare(crossDayRun + Entry(24, "agent", "reply", "Synthetic late reply", at(6, 10))).also(::render)
        val fold = "22 runtime updates"
        val before = visible()
        assertEquals(
            before.toString(),
            listOf("date: thu 6 mar", "fold: $fold", "status: synthetic notice Z", "reply: Synthetic late reply"),
            before.takeLast(4),
        )
        compose.onNodeWithText(fold).assertIsDisplayed()
        val control = control(fold)
        val reply = topOf("reply: Synthetic late reply")

        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        val open = visible()
        assertEquals(open.toString(), listOf("status: synthetic notice Z", "reply: Synthetic late reply"), open.takeLast(2))
        assertEquals(reply, topOf("reply: Synthetic late reply"), 1f)
        assertTrue(open.toString(), "fold: $fold" !in open)
        assertEquals("the control is the node that was tapped", control, control(fold))

        arrives(model, Entry(25, "agent", "reply", "Synthetic newer reply", at(6, 11)))
        compose.waitForIdle()
        val followed = visible()
        assertEquals(followed.toString(), listOf("reply: Synthetic late reply", "reply: Synthetic newer reply"), followed.takeLast(2))

        scrollToControl(fold, "status: synthetic notice A")
        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToIndex(0)
        compose.waitForIdle()
        val newest = visible()
        // The run folded again (its last notice alone above the replies), its control just above the short window.
        assertEquals(
            newest.toString(),
            listOf("status: synthetic notice Z", "reply: Synthetic late reply", "reply: Synthetic newer reply"),
            newest.takeLast(3),
        )
        assertEquals(1, order().count { it.startsWith("fold: ") })
        assertTrue(order().toString(), order().none { it == "status: synthetic notice A" })
    }

    /**
     * A run of one notice a day for 600 days, a reply after it, in a short
     * window: opened from the newest, it grows upward from where it was, the
     * reply where it was and the run's last notice above it, under its own
     * day. Its control, hundreds of screens up, is reached by scrolling, the
     * run's first notice under it; folded from there, at the newest the
     * screen is the one before.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun a_run_far_longer_than_the_window_grows_upward_from_the_newest_and_folds_from_its_control() {
        val days = 600
        // Monday 1 January 2024, 09:00 in Paris.
        val first = ZonedDateTime.of(2024, 1, 1, 9, 0, 0, 0, zone)
        val entries = listOf(Entry(1, "person", "message", "Synthetic hello", first.minusDays(1).toEpochSecond())) +
            (0 until days).map { n -> Entry(2L + n, "agent", "status", "synthetic notice %03d".format(n), first.plusDays(n.toLong()).toEpochSecond()) } +
            Entry(2L + days, "agent", "reply", "Synthetic late reply", first.plusDays(days - 1L).plusHours(1).toEpochSecond())
        prepare(entries).also(::render)
        val fold = "$days runtime updates"
        val before = visible()
        assertEquals(before.toString(), listOf("fold: $fold", "status: synthetic notice 599", "reply: Synthetic late reply"), before.takeLast(3))
        val control = control(fold)
        val reply = topOf("reply: Synthetic late reply")

        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        val open = visible()
        assertEquals(open.toString(), listOf("status: synthetic notice 599", "reply: Synthetic late reply"), open.takeLast(2))
        assertTrue(open.toString(), open.getOrNull(open.size - 3)?.startsWith("date: ") == true)
        assertEquals(reply, topOf("reply: Synthetic late reply"), 1f)
        assertTrue(open.toString(), "fold: $fold" !in open)
        assertEquals("the control is the node that was tapped", control, control(fold))

        scrollToControl(fold, "status: synthetic notice 000")
        compose.onNodeWithText(fold).performClick()
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).performScrollToIndex(0)
        compose.waitForIdle()
        assertEquals(before, visible())
    }

    // ---------- Fixture ----------

    private fun fixture(): AppModel = fixtureModel().also { models += it }

    private fun end(model: AppModel) {
        models -= model
        model.outgoing.clear()
        model.endFixture()
    }

    /**
     * A connected model with [entries] received in the conversation (its
     * agent's Home when [home]); [before] runs before the messages come, to
     * give it the cards they link and the tasks asked in it.
     */
    private fun prepare(entries: List<Entry>, home: Boolean = false, before: (AppModel) -> Unit = {}): AppModel {
        val model = fixture()
        known = entries
        model.paired.add(fixtureHost(host))
        model.agents.add(agent)
        bridge.attach(model, host)
        model.questions.authenticated(host)
        model.heldTasks.authenticated(host)
        model.receive(host, message("conversation", "conversation" to id, "agent" to agent.name, "home" to home))
        before(model)
        entries.forEach { receive(model, it) }
        model.questions.synced(host)
        model.heldTasks.synced(host)
        // Held cards are shown once written.
        model.flushSaving()
        assertEquals(entries.map { it.seq }, model.lines[id].orEmpty().map { it.seq })
        return model
    }

    private fun render(model: AppModel) {
        compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
    }

    private fun receive(model: AppModel, e: Entry) {
        val attachments = e.file?.let { name ->
            listOf(JSONObject().put("id", "synthetic-file-${e.seq}").put("mime", "application/pdf").put("name", name).put("size", 10))
        }
        model.receive(host, message("message", "conversation" to id, "agent" to agent.name, "seq" to e.seq,
            "from" to e.from, "kind" to e.kind, "text" to e.text, "time" to e.time, "attachments" to attachments,
            "question" to e.question, "held_task" to e.held, "task_event" to e.event))
    }

    private fun task(model: AppModel, task: String, title: String, state: String, since: Long) {
        model.receive(host, message("task", "task" to JSONObject().put("id", task).put("title", title).put("assignee", agent.name)
            .put("conversation", id).put("state", state).put("since", since)))
    }

    private val dateLabel = Regex("^(today|yesterday|[a-z]{3} \\d{1,2} [a-z]{3})$")
    private val foldLabel = Regex("^\\d+ runtime updates$")

    /** The cards' own words and controls, as drawn. */
    private val exact = mapOf(
        QUESTION_FRAME to "asks card",
        "Synthetic card question" to "asks: Synthetic card question",
        "Synthetic yes" to "choice: Synthetic yes",
        "Synthetic no" to "choice: Synthetic no",
        "Send answer" to "control: Send answer",
        "Skip question" to "control: Skip question",
        RUNTIME_APPROVAL_FRAME to "approval card",
        "Synthetic approval request" to "approval: Synthetic approval request",
        "Allow once" to "control: Allow once",
        "Deny" to "control: Deny",
        HELD_TASK_FRAME to "held card",
        "Synthetic held title" to "held: Synthetic held title",
        "Synthetic unlinked title" to "held: Synthetic unlinked title",
        "Resume task" to "control: Resume task",
        "View task" to "control: View task",
        // A task line is named by its title alone, never its id.
        "Synthetic event title" to "task line: Synthetic event title",
    )
    /** The cards' texts that come from the sandbox, drawn as markdown or selectable: matched within what is drawn. */
    private val bodies = listOf("Synthetic card question", "Synthetic approval request", "Synthetic held title", "Synthetic unlinked title")
    private val taskTitles = listOf("Synthetic early task", "Synthetic hidden-day task", "Synthetic live task")

    /** What a text or a description of the list is: a separator, the fold, a card's part, a file, an entry; null for anything else. */
    private fun token(text: String, described: Boolean): String? = when {
        described -> if (text.startsWith("Task: ")) taskTitles.firstOrNull { it in text }?.let { "task card: $it" } else null
        dateLabel.matches(text) -> "date: $text"
        foldLabel.matches(text) -> "fold: $text"
        text in exact -> exact.getValue(text)
        else -> bodies.firstOrNull { it in text }?.let { exact.getValue(it) }
            ?: known.firstOrNull { it.file != null && text == it.file }?.let { "file: ${it.file}" }
            ?: known.firstOrNull { it.text.isNotEmpty() && it.text in text }?.let { "${it.kind}: ${it.text}" }
    }

    /**
     * Every text and description in the conversation's list, with its bounds;
     * [described] for a description. With [placedOnly], only what the list
     * placed in its last layout: an item it keeps composed off screen (one a
     * run's opening moved out of view, say) keeps its last bounds in the
     * semantics tree, where it is no longer drawn.
     */
    private fun drawn(placedOnly: Boolean = false): Pair<Rect, List<Triple<Rect, String, Boolean>>> {
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).fetchSemanticsNode()
        val found = mutableListOf<Triple<Rect, String, Boolean>>()
        fun walk(node: SemanticsNode) {
            if (placedOnly && !generateSequence(node.layoutInfo) { it.parentInfo }.all { it.isPlaced }) return
            node.config.getOrNull(SemanticsProperties.Text)?.let { text -> found += Triple(node.boundsInRoot, text.joinToString("") { it.text }, false) }
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { said -> found += Triple(node.boundsInRoot, said.joinToString(" "), true) }
            node.children.forEach(::walk)
        }
        walk(list)
        return list.boundsInRoot to found
    }

    /** The part of the list clear of the two glass bars and their fades. */
    private fun clearFrame(list: Rect): Rect {
        fun bar(index: Float) = compose.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.TraversalIndex, index),
            useUnmergedTree = true,
        ).fetchSemanticsNode().boundsInRoot
        val fade = if (CanFrost) 0f else with(compose.density) { Glass.fade.roundToPx().toFloat() }
        return Rect(list.left, bar(-1f).bottom + fade, list.right, bar(1f).top - fade)
    }

    /** Compose scrolls to the full list viewport, which extends behind the bars. */
    private fun SemanticsNodeInteraction.scrollClearOfGlass() {
        performScrollTo()
        compose.waitForIdle()
        val node = fetchSemanticsNode()
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
        val frame = clearFrame(list.fetchSemanticsNode().boundsInRoot)
        val top = node.positionInRoot.y
        val bottom = top + node.size.height
        val distance = when {
            top < frame.top -> frame.top - top
            bottom > frame.bottom -> frame.bottom - bottom
            else -> return
        }
        list.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, distance) }
        compose.waitForIdle()
    }

    private fun tokens(found: List<Triple<Rect, String, Boolean>>): List<String> =
        found.sortedWith(compareBy({ it.first.top }, { it.first.left })).mapNotNull { token(it.second, it.third) }

    /** What the list composed, top to bottom as drawn (then left to right). */
    private fun order(): List<String> = tokens(drawn().second)

    /** What is placed and drawn between the bars, top to bottom. */
    private fun visible(): List<String> {
        val (list, found) = drawn(placedOnly = true)
        val frame = clearFrame(list)
        return tokens(found.filter { (bounds) -> bounds.height > 0f && bounds.top < frame.bottom && bounds.bottom > frame.top })
    }

    /**
     * What the person reads of the list, top to bottom: [visible], less what
     * shows only in its content padding (8dp at the top, 12dp at the bottom,
     * the list's own). Scrolled to an item, the list puts it at the bottom of
     * its content, and the next newer item, below it, shows in the padding
     * as a sliver of a few pixels: drawn, but not read (in a 360dp window, a
     * notice drawn at 284..286 under a separator ending at 272, the list's
     * frame ending at 286).
     */
    private fun reading(): List<String> {
        val (list, found) = drawn(placedOnly = true)
        val frame = clearFrame(list)
        val top = frame.top + with(compose.density) { 8.dp.toPx() }
        val bottom = frame.bottom - with(compose.density) { 12.dp.toPx() }
        return tokens(found.filter { (bounds) -> bounds.height > 0f && bounds.top < bottom && bounds.bottom > top })
    }
}
