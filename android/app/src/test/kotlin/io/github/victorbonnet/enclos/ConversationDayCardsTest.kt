package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import io.github.victorbonnet.enclos.ui.EnclosTheme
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
        "t_synthetic Synthetic event title" to "task line: Synthetic event title",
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

    /** Every text and description in the conversation's list, with its bounds; [described] for a description. */
    private fun drawn(): Pair<Rect, List<Triple<Rect, String, Boolean>>> {
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).fetchSemanticsNode()
        val found = mutableListOf<Triple<Rect, String, Boolean>>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.let { text -> found += Triple(node.boundsInRoot, text.joinToString("") { it.text }, false) }
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.let { said -> found += Triple(node.boundsInRoot, said.joinToString(" "), true) }
            node.children.forEach(::walk)
        }
        walk(list)
        return list.boundsInRoot to found
    }

    private fun tokens(found: List<Triple<Rect, String, Boolean>>): List<String> =
        found.sortedWith(compareBy({ it.first.top }, { it.first.left })).mapNotNull { token(it.second, it.third) }

    /** What the list composed, top to bottom as drawn (then left to right). */
    private fun order(): List<String> = tokens(drawn().second)

    /** What is on screen of the list, top to bottom: what is drawn within its bounds. */
    private fun visible(): List<String> {
        val (frame, found) = drawn()
        return tokens(found.filter { (bounds) -> bounds.height > 0f && bounds.top < frame.bottom && bounds.bottom > frame.top })
    }
}
