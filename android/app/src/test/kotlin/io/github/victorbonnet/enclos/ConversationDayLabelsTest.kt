package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToKey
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
import java.time.ZonedDateTime
import java.util.Locale
import java.util.TimeZone

/**
 * Day separators in a conversation as the screen draws them (issue #122):
 * a day has a separator only when something of that day is shown, and each
 * shown item sits under its own day. A synthetic history: a person's message
 * on D1, one attachment-free runtime status run over D2, D3 and D4 (folded,
 * so only its D4 notice shows until expanded), then an agent reply on D4.
 *
 * The production [ConversationScreen] fed through the model's own `message`
 * path; Europe/Paris and en-US fixed; a window tall enough that every item
 * is composed, so no assertion depends on what is inside the viewport. Read
 * from the semantics tree in its visual top-to-bottom order (bounds), not the
 * reversed list's item order. JVM, Robolectric: not a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-rUS-w411dp-h2400dp")
class ConversationDayLabelsTest {
    @get:Rule val compose = createComposeRule()

    private val host = "fixture-host"
    private val agent = Agent(host, "box/agent", "hermes", listOf("typing"))
    private val id = "synthetic-conversation"
    private val zone = ZoneId.of("Europe/Paris")
    private lateinit var savedZone: TimeZone
    private lateinit var savedLocale: Locale

    /** A history entry, and the day separator (written by hand, en-US) that should head it; [file], the name of a file it carries. */
    private data class Entry(val seq: Long, val from: String, val kind: String, val text: String, val time: Long, val day: String, val file: String? = null)

    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2025, 3, day, hour, minute, 0, 0, zone).toEpochSecond()

    private val history by lazy {
        listOf(
            Entry(1, "person", "message", "Synthetic hello", at(3, 10), "mon 3 mar"),
            Entry(2, "agent", "status", "synthetic notice A", at(4, 9), "tue 4 mar"),
            Entry(3, "agent", "status", "synthetic notice B", at(5, 9), "wed 5 mar"),
            Entry(4, "agent", "status", "synthetic notice C", at(6, 9), "thu 6 mar"),
            Entry(5, "agent", "reply", "Synthetic reply", at(6, 9, 30), "thu 6 mar"),
        )
    }

    /** The entries [token] knows: those of the history shown, and any that arrived since. */
    private var known: List<Entry> = emptyList()

    private val fold = "3 runtime updates"
    private val foldLabel = Regex("^\\d+ runtime updates$")
    private val dateLabel = Regex("^(today|yesterday|[a-z]{3} \\d{1,2} [a-z]{3})$")

    @Before fun fixZoneAndLocale() {
        savedZone = TimeZone.getDefault()
        savedLocale = Locale.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone(zone))
        Locale.setDefault(Locale.US)
    }

    @After fun restoreZoneAndLocale() {
        TimeZone.setDefault(savedZone)
        Locale.setDefault(savedLocale)
    }

    /** Folded: the run's earlier days show nothing, so they get no separator; D4 heads what is shown of it. */
    @Test fun a_folded_cross_day_status_run_leaves_no_day_separator_without_content() {
        shown(expand = false) { order ->
            assertEquals(
                listOf(
                    "date: mon 3 mar",
                    "message: Synthetic hello",
                    "date: thu 6 mar",
                    "fold: $fold",
                    "status: synthetic notice C",
                    "reply: Synthetic reply",
                ),
                order,
            )
        }
    }

    /** Expanded: every notice is there once, in order, each under its own day, and no separator stands alone. */
    @Test fun an_expanded_cross_day_status_run_keeps_every_notice_under_its_own_day() {
        shown(expand = true) { order ->
            assertEquals(order.toString(), 1, order.count { it == "fold: $fold" })
            val items = history.map { "${it.kind}: ${it.text}" }
            for (item in items) assertEquals("$item exactly once in $order", 1, order.count { it == item })
            assertEquals("chronology kept", items, order.filter { it in items })
            val labels = order.filter { it.startsWith("date: ") }
            assertEquals("one separator per day in $order", labels.distinct(), labels)
            order.forEachIndexed { i, token ->
                if (token.startsWith("date: ")) {
                    assertTrue("$token heads nothing in $order", i + 1 < order.size && !order[i + 1].startsWith("date: "))
                }
            }
            for (entry in history) {
                val at = order.indexOf("${entry.kind}: ${entry.text}")
                val heading = order.subList(0, at).lastOrNull { it.startsWith("date: ") }
                assertEquals("${entry.text}'s separator in $order", "date: ${entry.day}", heading)
            }
        }
    }

    /** Expanded, the run's one control stays above its first notice, under that notice's day, as the run's top. */
    @Test fun an_expanded_cross_day_status_run_reads_in_order_with_its_one_control_on_top() {
        shown(expand = true) { order ->
            assertEquals(
                listOf(
                    "date: mon 3 mar",
                    "message: Synthetic hello",
                    "date: tue 4 mar",
                    "fold: $fold",
                    "status: synthetic notice A",
                    "date: wed 5 mar",
                    "status: synthetic notice B",
                    "date: thu 6 mar",
                    "status: synthetic notice C",
                    "reply: Synthetic reply",
                ),
                order,
            )
        }
    }

    /** Folding the run again gives back the folded reading, nothing lost or doubled. */
    @Test fun folding_an_expanded_run_again_restores_the_folded_reading() {
        shown(expand = true, after = {
            compose.onNodeWithText(fold).performClick()
            compose.waitForIdle()
        }) { order ->
            assertEquals(
                listOf("date: mon 3 mar", "message: Synthetic hello", "date: thu 6 mar", "fold: $fold", "status: synthetic notice C", "reply: Synthetic reply"),
                order,
            )
        }
    }

    /** No history: no separator anywhere on the screen. */
    @Test fun expanding_a_mixed_run_draws_the_task_title_instead_of_the_runtime_payload() {
        shown(false, after = { model ->
            compose.runOnIdle {
                model.lines[id] = model.lines.getValue(id).map { line ->
                    if (line.seq != 3L) line else line.copy(kind = TASK_EVENT,
                        taskEvent = TaskEvent("t", "Build complete", null, TaskEventKind.Done, TaskState.Done))
                }
            }
            compose.onNodeWithText("Build complete", substring = true).assertDoesNotExist()
            compose.onNodeWithText(fold).performClick()
            compose.onNodeWithText("Build complete", substring = true).assertExists()
            compose.onNodeWithText("synthetic notice B", substring = true).assertDoesNotExist()
            compose.onNodeWithText(fold).performClick()
            compose.onNodeWithText("Build complete", substring = true).assertDoesNotExist()
        }) {}
    }

    @Test fun an_empty_conversation_shows_no_day_separator() {
        shown(expand = false, entries = emptyList()) { order -> assertEquals(emptyList<String>(), order) }
        val everything = mutableListOf<String>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.let { text -> everything += text.joinToString("") { it.text } }
            node.children.forEach(::walk)
        }
        walk(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode())
        assertEquals(emptyList<String>(), everything.filter { dateLabel.matches(it) })
    }

    /** Folded lines before, between and after messages of the same day: one separator, messages unchanged. */
    @Test fun folded_lines_on_a_day_with_messages_add_no_separator() {
        val day = listOf(
            Entry(1, "agent", "status", "synthetic early one", at(3, 8), "mon 3 mar"),
            Entry(2, "agent", "status", "synthetic early two", at(3, 9), "mon 3 mar"),
            Entry(3, "person", "message", "Synthetic question", at(3, 10), "mon 3 mar"),
            Entry(4, "agent", "reply", "Synthetic answer", at(3, 11), "mon 3 mar"),
            Entry(5, "agent", "status", "synthetic late one", at(3, 12), "mon 3 mar"),
            Entry(6, "agent", "status", "synthetic late two", at(3, 13), "mon 3 mar"),
        )
        shown(expand = false, entries = day) { order ->
            assertEquals(
                listOf(
                    "date: mon 3 mar",
                    "fold: 2 runtime updates",
                    "status: synthetic early two",
                    "message: Synthetic question",
                    "reply: Synthetic answer",
                    "fold: 2 runtime updates",
                    "status: synthetic late two",
                ),
                order,
            )
        }
    }

    /** A status line with a file is a message, under its own day; so is a message with a file and no words. */
    @Test fun files_keep_their_message_and_its_day() {
        val files = listOf(
            Entry(1, "person", "message", "Synthetic hello", at(3, 10), "mon 3 mar"),
            Entry(2, "agent", "status", "synthetic notice with a file", at(4, 9), "tue 4 mar", file = "synthetic-status.pdf"),
            Entry(3, "agent", "reply", "", at(5, 9), "wed 5 mar", file = "synthetic-reply.pdf"),
        )
        shown(expand = false, entries = files) { order ->
            assertEquals(
                listOf(
                    "date: mon 3 mar",
                    "message: Synthetic hello",
                    "date: tue 4 mar",
                    // A bubble draws its files first, then its words.
                    "file: synthetic-status.pdf",
                    "status: synthetic notice with a file",
                    "date: wed 5 mar",
                    "file: synthetic-reply.pdf",
                ),
                order,
            )
        }
    }

    /**
     * 4 March 2019 and 4 March 2024 are both a Monday, so both read `mon 4 mar`:
     * still two days, each with its separator (the label is the same, the date
     * is not); a run over both splits between them when expanded.
     */
    private val yearsApart by lazy {
        fun on(year: Int, hour: Int) = ZonedDateTime.of(year, 3, 4, hour, 0, 0, 0, zone).toEpochSecond()
        listOf(
            Entry(1, "person", "message", "Synthetic old hello", on(2019, 10), "mon 4 mar"),
            Entry(2, "agent", "status", "synthetic old notice", on(2019, 11), "mon 4 mar"),
            Entry(3, "agent", "status", "synthetic new notice", on(2024, 9), "mon 4 mar"),
            Entry(4, "agent", "reply", "Synthetic new reply", on(2024, 10), "mon 4 mar"),
        )
    }

    @Test fun days_years_apart_that_read_the_same_each_have_their_separator() {
        shown(expand = false, entries = yearsApart) { order ->
            assertEquals(
                listOf(
                    "date: mon 4 mar", "message: Synthetic old hello",
                    "date: mon 4 mar", "fold: 2 runtime updates", "status: synthetic new notice", "reply: Synthetic new reply",
                ),
                order,
            )
        }
    }

    @Test fun an_expanded_run_over_days_years_apart_that_read_the_same_splits_between_them() {
        shown(expand = false, entries = yearsApart, after = {
            compose.onNodeWithText("2 runtime updates").performClick()
            compose.waitForIdle()
        }) { order ->
            assertEquals(
                listOf(
                    "date: mon 4 mar", "message: Synthetic old hello", "fold: 2 runtime updates", "status: synthetic old notice",
                    "date: mon 4 mar", "status: synthetic new notice", "reply: Synthetic new reply",
                ),
                order,
            )
        }
    }

    /** What arrives later is placed by what is shown: a new folded run over midnight takes only its shown day. */
    @Test fun lines_that_arrive_are_dated_by_what_is_shown() {
        val later = listOf(
            Entry(6, "agent", "status", "synthetic notice D", at(6, 23, 50), "thu 6 mar"),
            Entry(7, "agent", "status", "synthetic notice E", at(7, 0, 10), "fri 7 mar"),
        )
        shown(expand = false, after = { model ->
            known = known + later
            later.forEach { receive(model, it) }
            compose.waitForIdle()
        }) { order ->
            assertEquals(
                listOf(
                    "date: mon 3 mar",
                    "message: Synthetic hello",
                    "date: thu 6 mar",
                    "fold: $fold",
                    "status: synthetic notice C",
                    "reply: Synthetic reply",
                    "date: fri 7 mar",
                    "fold: 2 runtime updates",
                    "status: synthetic notice E",
                ),
                order,
            )
        }
    }

    /**
     * In a short window, reading back to the start and returning to the newest
     * shows the same thing at the newest, and no day of folded lines anywhere.
     */
    @Test
    @Config(qualifiers = "en-rUS-w411dp-h360dp")
    fun scrolling_away_and_back_changes_no_separator() {
        shown(expand = false, after = { _ ->
            val atNewest = readingOrder().mapNotNull(::token)
            val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true)
            list.performScrollToKey(1L)
            compose.waitForIdle()
            val atStart = readingOrder().mapNotNull(::token)
            assertTrue(atStart.toString(), "message: Synthetic hello" in atStart)
            assertEquals(atStart.toString(), "date: mon 3 mar", atStart.getOrNull(atStart.indexOf("message: Synthetic hello") - 1))
            for (empty in listOf("date: tue 4 mar", "date: wed 5 mar")) assertTrue("$empty in $atStart", empty !in atStart)
            list.performScrollToIndex(0)
            compose.waitForIdle()
            assertEquals(atNewest, readingOrder().mapNotNull(::token))
        }) { order ->
            for (empty in listOf("date: tue 4 mar", "date: wed 5 mar")) assertTrue("$empty in $order", empty !in order)
        }
    }

    private fun receive(model: AppModel, e: Entry) {
        val attachments = e.file?.let { name ->
            listOf(JSONObject().put("id", "synthetic-file-${e.seq}").put("mime", "application/pdf").put("name", name).put("size", 10))
        }
        model.receive(host, message("message", "conversation" to id, "agent" to agent.name, "seq" to e.seq,
            "from" to e.from, "kind" to e.kind, "text" to e.text, "time" to e.time, "attachments" to attachments))
    }

    /**
     * Renders the synthetic history ([entries]) in [ConversationScreen],
     * expanding the status run when [expand], then does [after], and gives
     * [check] what is shown in reading order: day separators, the fold
     * control and the fixture's own entries and files, nothing else (times,
     * the bar and the composer are left out).
     */
    private fun shown(expand: Boolean, entries: List<Entry> = history, after: (AppModel) -> Unit = {}, check: (List<String>) -> Unit) {
        val model = fixtureModel()
        val bridge = FakeBridge()
        known = entries
        try {
            model.agents.add(agent)
            bridge.attach(model, host)
            model.receive(host, message("conversation", "conversation" to id, "agent" to agent.name))
            for (e in entries) receive(model, e)
            assertEquals(entries.map { it.seq }, model.lines[id].orEmpty().map { it.seq })
            compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
            compose.waitForIdle()
            if (expand) {
                compose.onNodeWithText(fold).performClick()
                compose.waitForIdle()
            }
            after(model)
            check(readingOrder().mapNotNull(::token))
        } finally {
            model.outgoing.clear()
            model.endFixture()
        }
    }

    private fun token(text: String): String? = when {
        dateLabel.matches(text) -> "date: $text"
        foldLabel.matches(text) -> "fold: $text"
        else -> known.firstOrNull { it.file != null && text == it.file }?.let { "file: ${it.file}" }
            ?: known.firstOrNull { it.text.isNotEmpty() && it.text in text }?.let { "${it.kind}: ${it.text}" }
    }

    /** Every text in the conversation's list, top to bottom as drawn (then left to right). */
    private fun readingOrder(): List<String> {
        val list = compose.onNode(hasScrollToIndexAction(), useUnmergedTree = true).fetchSemanticsNode()
        val texts = mutableListOf<Triple<Float, Float, String>>()
        fun walk(node: SemanticsNode) {
            node.config.getOrNull(SemanticsProperties.Text)?.let { text ->
                texts += Triple(node.boundsInRoot.top, node.boundsInRoot.left, text.joinToString("") { it.text })
            }
            node.children.forEach(::walk)
        }
        walk(list)
        return texts.sortedWith(compareBy({ it.first }, { it.second })).map { it.third }
    }
}
