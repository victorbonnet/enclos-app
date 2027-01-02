package io.github.victorbonnet.enclos

import android.app.Application
import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.victorbonnet.enclos.ui.EnclosTheme
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #66: the first screen keeps its place under a full screen. What the person
 * scrolled and chose — each list's position (the index of its first row
 * showing and that row's pixel offset, not which row it was), the settled
 * view, the search, the inbox's filters — is where Back returns, and opening
 * conversation after conversation leaves nothing per conversation behind.
 *
 * The real `Screens`, `HomeShell`, `InboxScreen` and `ConversationScreen`
 * with their route transition and predictive back; a synthetic socket.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class ScreensReturnTest {
    @get:Rule val compose = createComposeRule()

    private val host = "fixture-host"

    /** Enough agents that the lists are several viewports long. */
    private val count = 40

    /**
     * [said], when given, is each conversation's one message. Newest first by
     * agent number, so the unfiltered Inbox lists Agent 1, 2, 3, … in turn.
     */
    private fun fixture(archived: Int = 0, said: ((Int) -> String)? = null): AppModel {
        val model = fixtureModel()
        FakeBridge().attach(model, host)
        model.paired.add(fixtureHost(host))
        val now = System.currentTimeMillis() / 1000
        (1..count).forEach { i ->
            val agent = Agent(host, "box/agent-$i", "hermes", emptyList(), displayName = "Agent $i")
            model.agents.add(agent)
            val conversation = Conversation(host, agent.name, "home.box.$i", home = true, archived = i <= archived)
            model.conversations.add(conversation)
            if (said != null) model.lines[conversation.id] = listOf(Line(1L, "agent", said(i), "reply", now - 3600 - i * 60L))
        }
        return model
    }

    /**
     * A broad search that leaves out every third conversation: two of three
     * say the word, and the ones that don't sit between them in the Inbox.
     * The word is in no agent's name or address, so only the messages match.
     */
    private val word = "deploy"
    private fun matches(i: Int) = i % 3 != 0
    private fun deployOrLunch(i: Int) = if (matches(i)) "The deploy finished." else "Lunch is at noon."

    /**
     * [shown] are the search's results, not the whole Inbox: every row on
     * screen says the word, and a conversation that does not, listed between
     * two of them when nothing is searched, is not there.
     */
    private fun assertFiltered(shown: Map<String, Rect>, what: String) {
        val numbers = shown.keys.map { it.removePrefix("Agent ").toInt() }
        assertTrue("$what: a row that does not match is showing: $numbers", numbers.all(::matches))
        val skipped = (numbers.min()..numbers.max()).filterNot(::matches)
        assertTrue("$what: no conversation was left out between the rows: $numbers", skipped.isNotEmpty())
    }

    /**
     * The search runs off the main thread, which `waitForIdle` does not wait
     * for: until its pass is done the Inbox has no row. Wait for its rows.
     */
    private fun waitForMatches() = compose.waitUntil(10_000L) {
        runCatching { rows().isNotEmpty() }.getOrDefault(false)
    }

    private fun search(field: String, text: String) {
        compose.onNodeWithContentDescription(field).performTextInput(text)
        compose.waitForIdle()
        waitForMatches()
        compose.waitForIdle()
    }

    private fun assertQuery(field: String, expected: String) {
        val node = compose.onNodeWithContentDescription(field).fetchSemanticsNode()
        assertEquals("the search is not what was typed", expected, node.config[SemanticsProperties.EditableText].text)
    }

    private fun show(model: AppModel, dispatcher: Array<OnBackPressedDispatcher?>? = null) {
        compose.setContent {
            dispatcher?.set(0, LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher)
            EnclosTheme(dark = false) { Screens(model) { _, _ -> } }
        }
        compose.waitForIdle()
    }

    /**
     * The list the person sees. The pager keeps the page beside the settled one
     * composed, off the window, so only the page at the window's left edge counts.
     */
    private fun list() = compose.onNode(
        hasScrollAction() and hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            SemanticsMatcher("the settled page") { it.boundsInRoot.left in -1f..1f },
    )

    /** The window the settled page fills, for telling its rows from the page beside it. */
    private fun page(): Rect = list().fetchSemanticsNode().boundsInRoot

    /** Every agent row on that page, by name, with its bounds in the window. */
    private fun rows(): Map<String, Rect> {
        val page = page()
        val seen = LinkedHashMap<String, Rect>()
        (1..count).forEach { i ->
            val node = compose.onAllNodesWithText("Agent $i").fetchSemanticsNodes()
                .firstOrNull {
                    it.config.getOrNull(SemanticsProperties.EditableText) == null &&
                        it.boundsInRoot.left >= page.left && it.boundsInRoot.left < page.right
                }
            if (node != null) seen["Agent $i"] = node.boundsInRoot
        }
        return seen
    }

    /**
     * Well past the first viewport, stopped between two rows, so that what is
     * kept has both a row and a pixel offset to keep. The pull is exact: the
     * rows it leaves on screen must have moved by exactly [pull] pixels.
     */
    private fun scrollTwoViewports(pull: Float = 137f): Map<String, Rect> {
        list().performScrollToIndex(18)
        compose.waitForIdle()
        val flush = rows()
        list().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, pull) }
        compose.waitForIdle()
        val pulled = rows()
        val top = page().top
        val inside = pulled.keys.intersect(flush.keys).filter {
            flush.getValue(it).top > top + 150f && pulled.getValue(it).top > top + 20f
        }
        val moved = inside.map { flush.getValue(it).top - pulled.getValue(it).top }.distinct()
        assertEquals("the rows did not move together: $moved", 1, moved.size)
        assertTrue("the pull did not move the rows: $moved", moved.first() > 20f)
        // A row cut off by the window's top edge is what a pixel offset looks like.
        val cut = pulled.values.minByOrNull { it.top }!!
        val whole = pulled.values.maxByOrNull { it.height }!!
        assertTrue("the list stands exactly on a row", cut.height < whole.height)
        return pulled
    }

    /** A row well inside the window, so that a click on it lands. */
    private fun anchor(rows: Map<String, Rect>): String =
        rows.entries.filter { it.value.top > 150f }.minByOrNull { it.value.top }?.key
            ?: throw AssertionError("no agent row well inside the window: $rows")

    private fun waitForFullScreen() = compose.waitUntil(10_000L) {
        compose.onAllNodesWithContentDescription("Agents").fetchSemanticsNodes().isEmpty()
    }

    private fun waitForFirstScreen() = compose.waitUntil(10_000L) {
        compose.onAllNodesWithContentDescription("Agents").fetchSemanticsNodes().isNotEmpty()
    }

    private fun open(label: String) {
        compose.onNode(hasText(label) and hasClickAction() and !hasSetTextAction()).performClick()
        waitForFullScreen()
        compose.waitForIdle()
    }

    private fun back() {
        compose.onNodeWithContentDescription("Back").performClick()
        waitForFirstScreen()
        compose.waitForIdle()
    }

    private fun assertSamePlace(before: Map<String, Rect>, after: Map<String, Rect>, what: String) {
        assertEquals("$what: other rows are on screen", before.keys, after.keys)
        before.forEach { (label, rect) ->
            val now = after.getValue(label)
            assertEquals("$what: $label is not where it was", rect.top, now.top, 1f)
            assertEquals("$what: $label is not as much of itself as it was", rect.height, now.height, 1f)
        }
    }

    @Test
    fun back_returns_the_inbox_to_the_row_and_offset_it_was_at() {
        val model = fixture()
        try {
            show(model)
            val before = scrollTwoViewports()
            assertFalse("the inbox never left its first row", before.containsKey("Agent 1"))

            open(anchor(before))
            back()

            assertSamePlace(before, rows(), "the inbox")
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun the_two_lists_keep_their_own_place_across_a_tab_switch() {
        val model = fixture()
        try {
            show(model)
            val inbox = scrollTwoViewports()
            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Conversations", substring = true).performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Conversations", substring = true).assertIsSelected()
            assertSamePlace(inbox, rows(), "the inbox after a tab round trip")
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun back_returns_the_agents_view_and_the_inbox_keeps_its_own_place() {
        val model = fixture()
        try {
            show(model)
            val inbox = scrollTwoViewports()

            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitUntil(10_000L) {
                compose.onAllNodesWithText("Agent 1").fetchSemanticsNodes().any { it.boundsInRoot.left >= 0f }
            }
            compose.waitForIdle()
            val agents = scrollTwoViewports()
            assertFalse("the agents view is at its first row", agents.containsKey("Agent 1"))

            open(anchor(agents))
            back()

            compose.onNodeWithContentDescription("Agents").assertIsSelected()
            assertSamePlace(agents, rows(), "the agents view")

            compose.onNodeWithContentDescription("Conversations", substring = true).performClick()
            compose.waitForIdle()
            assertSamePlace(inbox, rows(), "the inbox after the agents round trip")
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun back_under_an_active_search_returns_to_the_same_rows() {
        val model = fixture(said = ::deployOrLunch)
        try {
            show(model)
            search("Search conversations", word)
            val before = scrollTwoViewports()
            assertFalse("the search results never left their first row", before.containsKey("Agent 1"))
            assertFiltered(before, "the search's results")

            open(anchor(before))
            back()
            waitForMatches()
            compose.waitForIdle()

            assertQuery("Search conversations", word)
            val after = rows()
            assertFiltered(after, "the search's results after Back")
            assertSamePlace(before, after, "the search's results")
        } finally {
            model.endFixture()
        }
    }

    /**
     * The same search, left for the agents view and back, by the switch and
     * then by Back: the Inbox's page is dropped while the agents show, and
     * its results come back at the place they were scrolled to. No wait for
     * the search here: the last matches are meant to be there at once.
     */
    @Test
    fun a_view_round_trip_under_an_active_search_keeps_the_results_place() {
        val model = fixture(said = ::deployOrLunch)
        val dispatcher = arrayOfNulls<OnBackPressedDispatcher>(1)
        try {
            show(model, dispatcher)
            search("Search conversations", word)
            val before = scrollTwoViewports()
            assertFalse("the search results never left their first row", before.containsKey("Agent 1"))
            assertFiltered(before, "the search's results")

            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Agents").assertIsSelected()
            assertQuery("Search sandboxes and agents", word)
            compose.onNodeWithContentDescription("Conversations", substring = true).performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Conversations", substring = true).assertIsSelected()
            assertQuery("Search conversations", word)
            val switched = rows()
            assertFiltered(switched, "the search's results after the switch")
            assertSamePlace(before, switched, "the search's results after the switch")

            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Agents").assertIsSelected()
            dispatcher[0]!!.onBackPressed()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Conversations", substring = true).assertIsSelected()
            assertQuery("Search conversations", word)
            val backed = rows()
            assertFiltered(backed, "the search's results after Back from the agents")
            assertSamePlace(before, backed, "the search's results after Back from the agents")
        } finally {
            model.endFixture()
        }
    }

    /**
     * Holds every Inbox search pass sent to it until [release], so a test sees
     * what the Inbox shows while that pass is still to come.
     */
    private class HeldSearch : CoroutineDispatcher() {
        private val waiting = ArrayList<Runnable>()
        private var open = false
        private val done = AtomicInteger()

        /** How many passes have run to their end. */
        val ran get() = done.get()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            val counted = Runnable { block.run(); done.incrementAndGet() }
            val now = synchronized(this) { if (!open) waiting += counted; open }
            if (now) Dispatchers.Default.dispatch(context, counted)
        }

        fun release() {
            val held = synchronized(this) { open = true; waiting.toList().also { waiting.clear() } }
            held.forEach { Dispatchers.Default.dispatch(EmptyCoroutineContext, it) }
        }
    }

    /** What the settled page shows that holds [text], the search field aside. */
    private fun shownOnPage(text: String): List<String> {
        val page = page()
        return compose.onAllNodesWithText(text, substring = true, ignoreCase = true).fetchSemanticsNodes()
            .filter { it.boundsInRoot.left >= page.left && it.boundsInRoot.left < page.right }
            .filter { it.config.getOrNull(SemanticsProperties.EditableText) == null }
            .map { it.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString() }
    }

    /**
     * The search typed on the Inbox and its results scrolled, then the agents
     * shown, the search changed there by [edit], and the Inbox shown again,
     * every search pass from the switch on held by [held]. The results' rows.
     */
    private fun searchThenEditOnAgents(model: AppModel, held: HeldSearch, edit: () -> Unit): Map<String, Rect> {
        search("Search conversations", word)
        val before = scrollTwoViewports()
        assertFalse("the search results never left their first row", before.containsKey("Agent 1"))
        assertFiltered(before, "the search's results")
        model.searchContext = held
        compose.onNodeWithContentDescription("Agents").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Agents").assertIsSelected()
        edit()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Conversations", substring = true).performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Conversations", substring = true).assertIsSelected()
        return before
    }

    private val other = "lunch"

    /**
     * Back on the Inbox under [other], its pass held: nothing of the last
     * search shows, neither its rows nor its messages; once the pass is done,
     * [other]'s own results do.
     */
    private fun assertOnlyTheNewSearch(held: HeldSearch) {
        assertQuery("Search conversations", other)
        assertEquals("the last search's messages show under another", emptyList<String>(), shownOnPage(word))
        assertEquals("rows show before the new search's pass", emptySet<String>(), rows().keys)

        held.release()
        compose.waitUntil(10_000L) { held.ran > 0 }
        waitForMatches()
        compose.waitForIdle()
        val numbers = rows().keys.map { it.removePrefix("Agent ").toInt() }
        assertTrue("the new search found nothing: $numbers", numbers.isNotEmpty())
        assertTrue("a row of the last search shows under the new one: $numbers", numbers.none(::matches))
        // The kept place was the last search's: the new results start at their first, Agent 3.
        assertTrue("the new search's results do not start at the top: $numbers", 3 in numbers)
        assertEquals("the last search's messages show under the new one's results", emptyList<String>(), shownOnPage(word))
    }

    /**
     * The control for the cases below: the search left as it was on the
     * agents, its new pass held. Its last matches show at once, at their
     * place, before the pass is done, and stay there once it is.
     */
    @Test
    fun an_unchanged_search_shows_its_last_matches_at_their_place_while_its_pass_is_pending() {
        val model = fixture(said = ::deployOrLunch)
        val held = HeldSearch()
        try {
            show(model)
            val before = searchThenEditOnAgents(model, held) {}
            assertQuery("Search conversations", word)
            val pending = rows()
            assertFiltered(pending, "the last matches while the pass is held")
            assertSamePlace(before, pending, "the last matches while the pass is held")

            held.release()
            compose.waitUntil(10_000L) { held.ran > 0 }
            compose.waitForIdle()
            val after = rows()
            assertFiltered(after, "the search's results once its pass is done")
            assertSamePlace(before, after, "the search's results once its pass is done")
        } finally {
            held.release()
            model.endFixture()
        }
    }

    /** The search replaced on the agents: the Inbox does not show the last one's results. */
    @Test
    fun a_search_replaced_on_the_agents_does_not_bring_back_the_last_matches() {
        val model = fixture(said = ::deployOrLunch)
        val held = HeldSearch()
        try {
            show(model)
            searchThenEditOnAgents(model, held) {
                compose.onNodeWithContentDescription("Search sandboxes and agents").performTextReplacement(other)
            }
            assertOnlyTheNewSearch(held)
        } finally {
            held.release()
            model.endFixture()
        }
    }

    /**
     * The search replaced on the agents, then, back on the Inbox while that
     * replacement's pass is still held, changed back to the first one: once
     * the passes are done, the first search's own matches show. Its new pass
     * finds what the last one found, over the same messages, and that must
     * not read as the last search's results left out.
     */
    @Test
    fun a_search_changed_back_on_the_inbox_while_the_replacement_is_pending_shows_its_matches() {
        val model = fixture(said = ::deployOrLunch)
        val held = HeldSearch()
        try {
            show(model)
            searchThenEditOnAgents(model, held) {
                compose.onNodeWithContentDescription("Search sandboxes and agents").performTextReplacement(other)
            }
            assertQuery("Search conversations", other)
            assertEquals("rows show before the new search's pass", emptySet<String>(), rows().keys)

            compose.onNodeWithContentDescription("Search conversations").performTextReplacement(word)
            compose.waitForIdle()
            assertQuery("Search conversations", word)

            // The held pass for [other], cancelled, and the one for [word].
            held.release()
            compose.waitUntil(10_000L) { held.ran >= 2 }
            compose.waitForIdle()
            runCatching { waitForMatches() }
            compose.waitForIdle()
            val shown = rows()
            assertTrue("the search's pass is done and the Inbox shows no row", shown.isNotEmpty())
            assertFiltered(shown, "the search's results once changed back")
            val numbers = shown.keys.map { it.removePrefix("Agent ").toInt() }
            // The place was laid out empty under [other]: the results start at their first, Agent 1.
            assertTrue("the search's results do not start at the top: $numbers", 1 in numbers)
            assertEquals("the other search's messages show", emptyList<String>(), shownOnPage(other))
        } finally {
            held.release()
            model.endFixture()
        }
    }

    /** The search cleared on the agents, then another typed there: the same. */
    @Test
    fun a_search_cleared_then_typed_again_on_the_agents_does_not_bring_back_the_last_matches() {
        val model = fixture(said = ::deployOrLunch)
        val held = HeldSearch()
        try {
            show(model)
            searchThenEditOnAgents(model, held) {
                val field = compose.onNodeWithContentDescription("Search sandboxes and agents")
                field.performTextClearance()
                compose.waitForIdle()
                field.performTextInput(other)
            }
            assertOnlyTheNewSearch(held)
        } finally {
            held.release()
            model.endFixture()
        }
    }

    /** The search cleared on the agents: back on the Inbox, the whole Inbox, not the last results. */
    @Test
    fun a_search_cleared_on_the_agents_shows_the_whole_inbox() {
        val model = fixture(said = ::deployOrLunch)
        val held = HeldSearch()
        try {
            show(model)
            searchThenEditOnAgents(model, held) {
                compose.onNodeWithContentDescription("Search sandboxes and agents").performTextClearance()
            }
            assertQuery("Search conversations", "")
            val numbers = rows().keys.map { it.removePrefix("Agent ").toInt() }
            assertTrue("the Inbox shows no row: $numbers", numbers.isNotEmpty())
            assertTrue("the Inbox shows only the last search's results: $numbers", numbers.any { !matches(it) })
        } finally {
            held.release()
            model.endFixture()
        }
    }

    /**
     * A configuration change while a conversation covers the first screen
     * (the app holds portrait, so a text size, a language, a resized window,
     * or a large screen turning): the saved state is taken and given back to
     * a new composition with the same model (the ViewModel outlives it). The
     * conversation is still the screen showing, and Back returns to the
     * search's results at their place. This is Compose's own state
     * restoration on the JVM, not a recreated Activity: the saved values do
     * not go through a parcel, and a process death, whose model reads the
     * phone's store again, is not what this runs.
     */
    @Test
    fun a_configuration_change_under_a_conversation_keeps_the_place_back_returns_to() {
        val model = fixture(said = ::deployOrLunch)
        val restoration = StateRestorationTester(compose)
        try {
            restoration.setContent { EnclosTheme(dark = false) { Screens(model) { _, _ -> } } }
            compose.waitForIdle()
            search("Search conversations", word)
            val before = scrollTwoViewports()
            assertFalse("the search results never left their first row", before.containsKey("Agent 1"))
            assertFiltered(before, "the search's results")
            open(anchor(before))

            restoration.emulateSavedInstanceStateRestore()
            compose.waitForIdle()

            compose.onNodeWithContentDescription("Back").assertExists()
            assertTrue("the tabs show after the restore", compose.onAllNodesWithContentDescription("Agents").fetchSemanticsNodes().isEmpty())
            back()
            waitForMatches()
            compose.waitForIdle()

            assertQuery("Search conversations", word)
            val after = rows()
            assertFiltered(after, "the search's results after the restore")
            assertSamePlace(before, after, "the search's results after the restore")
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun an_agent_name_in_the_search_field_is_not_a_row_while_the_search_is_pending() {
        val model = fixture(archived = 2)
        val held = HeldSearch()
        try {
            show(model)
            compose.onNodeWithContentDescription("Conversation filters").performClick()
            compose.onNodeWithText("Archived conversations").performClick()
            compose.waitForIdle()
            model.searchContext = held
            compose.onNodeWithContentDescription("Search archived conversations").performTextInput("Agent 1")
            compose.waitForIdle()
            assertQuery("Search archived conversations", "Agent 1")
            assertEquals(emptySet<String>(), rows().keys)

            held.release()
            waitForMatches()
            compose.waitForIdle()
            assertEquals(setOf("Agent 1"), rows().keys)
        } finally {
            held.release()
            model.endFixture()
        }
    }

    @Test
    fun an_agent_name_in_the_search_field_is_not_a_row_when_no_archived_conversation_matches() {
        val model = fixture(archived = count - 1)
        try {
            show(model)
            compose.onNodeWithContentDescription("Conversation filters").performClick()
            compose.onNodeWithText("Archived conversations").performClick()
            compose.waitForIdle()
            assertTrue("the archived list is not populated", rows().size > 1)

            val field = "Search archived conversations"
            val query = "Agent $count"
            compose.onNodeWithContentDescription(field).performTextInput(query)
            // The list is also empty while the search is pending.
            compose.waitUntil(10_000L) {
                compose.onAllNodesWithText("No conversation matches.").fetchSemanticsNodes().isNotEmpty()
            }
            assertQuery(field, query)
            assertEquals(emptySet<String>(), rows().keys)
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun the_search_and_the_archived_choice_are_still_what_they_were() {
        val model = fixture(archived = 2)
        try {
            show(model)
            compose.onNodeWithContentDescription("Conversation filters").performClick()
            compose.onNodeWithText("Archived conversations").performClick()
            compose.waitForIdle()
            search("Search archived conversations", "Agent 1")

            open("Agent 1")
            back()
            waitForMatches()
            compose.waitForIdle()

            // The archived choice is most of the placeholder: losing it would rename the field.
            val field = compose.onNodeWithContentDescription("Search archived conversations").fetchSemanticsNode()
            assertEquals("the search is gone", "Agent 1", field.config[SemanticsProperties.EditableText].text)
            assertTrue("the archived conversation is gone", compose.onAllNodesWithText("Agent 2").fetchSemanticsNodes().isEmpty())
            assertEquals("more than the searched-for row is showing", 1, rows().size)
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun the_reveal_shows_the_list_in_place_and_cancelling_keeps_the_conversation() {
        val model = fixture()
        val dispatcher = arrayOfNulls<OnBackPressedDispatcher>(1)
        try {
            show(model, dispatcher)
            val before = scrollTwoViewports()
            open(anchor(before))
            compose.onNode(hasSetTextAction()).performTextInput("half written")

            dispatcher[0]!!.dispatchOnBackStarted(BackEventCompat(progress = 0f, swipeEdge = BackEventCompat.EDGE_LEFT, touchX = 0f, touchY = 0f, frameTimeMillis = 0L))
            dispatcher[0]!!.dispatchOnBackProgressed(BackEventCompat(progress = 0.6f, swipeEdge = BackEventCompat.EDGE_LEFT, touchX = 240f, touchY = 400f, frameTimeMillis = 0L))
            compose.waitForIdle()
            assertSamePlace(before, rows(), "the reveal")

            dispatcher[0]!!.dispatchOnBackCancelled()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Back").assertExists()
            compose.onNodeWithText("half written").assertExists()

            dispatcher[0]!!.onBackPressed()
            waitForFirstScreen()
            compose.waitForIdle()
            assertSamePlace(before, rows(), "after the gesture completed")
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun opening_conversations_again_and_again_comes_back_to_the_same_place() {
        val model = fixture()
        try {
            show(model)
            val before = scrollTwoViewports()
            val anchors = before.entries.filter { it.value.top > 150f }.sortedBy { it.value.top }.map { it.key }.take(3)
            assertEquals("three rows to open in turn", 3, anchors.size)

            anchors.forEach { label ->
                open(label)
                back()
                assertSamePlace(before, rows(), "after opening $label")
            }
        } finally {
            model.endFixture()
        }
    }
}
