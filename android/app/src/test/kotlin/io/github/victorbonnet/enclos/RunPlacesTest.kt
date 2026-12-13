package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.ControlledComposition
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.GlassScaffold
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.coroutines.EmptyCoroutineContext

/**
 * What the conversation screen keeps between compositions about its runs
 * (issue #122): the keys it gives them in its list ([rememberRunKeys]),
 * which only a composition that is applied changes, and where what folding
 * keeps of an open run's item is drawn ([rememberRunMarks], [MarkedBox]),
 * which is what that item draws now. Synthetic data; JVM, Robolectric.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class RunPlacesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun a_reversed_run_uses_the_glass_content_edges_when_the_bottom_inset_changes() {
        val places = RunPlaces()
        val list = LazyListState()
        var bottomInset by mutableStateOf(24.dp)
        var composerHeight by mutableStateOf(48.dp)
        compose.setContent {
            EnclosTheme(dark = false) {
                GlassScaffold(
                    insets = WindowInsets(bottom = bottomInset),
                    frost = false,
                    top = { Spacer(Modifier.height(32.dp)) },
                    bottom = { Spacer(Modifier.height(composerHeight)) },
                ) { room ->
                    LazyColumn(
                        Modifier.fillMaxSize().onPlaced { places.list = it },
                        state = list,
                        reverseLayout = true,
                        contentPadding = PaddingValues(
                            top = 8.dp + room.calculateTopPadding(),
                            bottom = 12.dp + room.calculateBottomPadding(),
                        ),
                        verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
                    ) {
                        item(key = "run-5") {
                            val marks = rememberRunMarks(places, "run-5")
                            MarkedBox(marks, RunMark.Last) { Spacer(Modifier.size(20.dp)) }
                        }
                    }
                }
            }
        }

        fun measuredHeight() = compose.runOnIdle {
            val layout = list.layoutInfo
            assertTrue(layout.beforeContentPadding > layout.afterContentPadding)
            val (marks, height) = places.marks("run-5", layout)
            assertEquals(MarkPlace(RunMark.Last, with(compose.density) { -20.dp.roundToPx().toFloat() }, 0f), marks.single())
            assertEquals(0, list.firstVisibleItemIndex)
            assertEquals(0, list.firstVisibleItemScrollOffset)
            height
        }

        val initialHeight = measuredHeight()
        compose.runOnIdle { bottomInset = 72.dp }
        val insetHeight = measuredHeight()
        assertEquals(with(compose.density) { 72.dp.roundToPx() - 24.dp.roundToPx() }.toFloat(), initialHeight - insetHeight, 0f)

        compose.runOnIdle { composerHeight = 64.dp }
        assertEquals(with(compose.density) { 64.dp.roundToPx() - 48.dp.roundToPx() }.toFloat(), insetHeight - measuredHeight(), 0f)
    }

    /** Nodes of nothing: what [rememberRunKeys] gives needs no layout. */
    private object NoNodes : AbstractApplier<Unit>(Unit) {
        override fun insertTopDown(index: Int, instance: Unit) {}
        override fun insertBottomUp(index: Int, instance: Unit) {}
        override fun remove(index: Int, count: Int) {}
        override fun move(from: Int, to: Int, count: Int) {}
        override fun onClear() {}
    }

    /** A plan of open [runs] (seqs, oldest first), each at an index of its own. */
    private fun plan(vararg runs: List<Long>) =
        HistoryPlan(runs.withIndex().associate { (i, members) -> i to StatusItem(emptyList(), members, open = true) }, emptySet())

    /**
     * The run 10, 11, 13, 14 applied (keyed `run-10`). A composition of its
     * older lines alone is discarded, never applied (Compose may drop one).
     * The next one applied has the run split by a reply at 12: its newer
     * part keeps `run-10`, as the last applied composition had it, not as
     * the discarded one would have left it.
     */
    @Test fun a_discarded_composition_leaves_the_runs_keys_as_the_last_applied_one_gave_them() {
        val recomposer = Recomposer(EmptyCoroutineContext)
        val composition = ControlledComposition(NoNodes, recomposer)
        var shown = plan(listOf(10L, 11L, 13L, 14L))
        var keys: RunKeys? = null
        try {
            composition.composeContent { keys = rememberRunKeys("synthetic-conversation", shown) }
            composition.applyChanges()
            assertEquals(mapOf(10L to "run-10"), keys?.runs)
            assertEquals(mapOf(10L to "day-run-10"), keys?.days)

            shown = plan(listOf(10L, 11L))
            composition.invalidateAll()
            composition.recompose()
            composition.abandonChanges()

            shown = plan(listOf(10L, 11L), listOf(13L, 14L))
            composition.invalidateAll()
            composition.recompose()
            composition.applyChanges()
            assertEquals(mapOf(10L to "run-10-11", 13L to "run-10"), keys?.runs)
            // The separator above the older part, from line 10, keeps its key.
            assertEquals("day-run-10", keys?.days?.get(10L))
        } finally {
            composition.dispose()
            recomposer.cancel()
        }
    }

    /**
     * An open run's item draws its control, a day's separator, a live task
     * card and its last line, each kept as a mark ([RunMarks]). As the item
     * changes in place (the task's state, the line indexes after a line
     * comes in before them, a separator gone, another line its last), the
     * marks kept are what it draws now, each where it is drawn, no older
     * task or line index left with it. The item gone, none of it is kept.
     */
    @Test fun a_runs_marks_are_what_its_item_draws_now() {
        val places = RunPlaces()
        val task = AgentTask("synthetic-host", "t_synthetic", "Synthetic task", "box/agent", null, "synthetic-conversation", TaskState.Running, 100L, null)
        val done = task.copy(title = "Synthetic task renamed", state = TaskState.Done, since = 200L)
        fun drawn(task: AgentTask, line: Int, day: Boolean = true, last: Boolean = true): List<RunMark?> = listOfNotNull(
            RunMark.Control,
            RunMark.Part(RunPart.Day(line)).takeIf { day },
            RunMark.Part(RunPart.Card(line, task)),
        ) + listOf(null, RunMark.Last.takeIf { last }, RunMark.Last.takeIf { !last })
        var item by mutableStateOf(drawn(task, 5))
        var composed by mutableStateOf(true)
        compose.setContent {
            Column(Modifier.onPlaced { places.list = it }) {
                if (composed) {
                    val marks = rememberRunMarks(places, "run-5")
                    item.forEach { mark -> MarkedBox(marks, mark) { Spacer(Modifier.size(20.dp)) } }
                }
                Spacer(Modifier.size(20.dp))
            }
        }
        fun kept(): List<RunMark> {
            compose.waitForIdle()
            return places.marks("run-5", 0f, 0f).first.map { it.mark }
        }
        assertEquals(item.filterNotNull().toSet(), kept().toSet())
        assertEquals(item.filterNotNull().size, kept().size)

        // The task done: its card, the same, drawn in place.
        item = drawn(done, 5)
        assertEquals(item.filterNotNull().toSet(), kept().toSet())
        assertEquals(item.filterNotNull().size, kept().size)

        // A line in before them: the same separator and card, at the next index.
        item = drawn(done, 6)
        assertEquals(item.filterNotNull().toSet(), kept().toSet())
        assertEquals(item.filterNotNull().size, kept().size)

        // The separator gone, and the line under the last one now the run's last.
        item = drawn(done, 6, day = false, last = false)
        assertEquals(item.filterNotNull().toSet(), kept().toSet())
        assertEquals(item.filterNotNull().size, kept().size)
        // Each where it is drawn now: the last line the lowest.
        val now = places.marks("run-5", 0f, 0f).first
        assertEquals(RunMark.Last, now.maxBy { it.bottom }.mark)

        // The run's item gone (scrolled out, or the run folded): nothing of it kept, the list still placed.
        composed = false
        assertEquals(emptyList<RunMark>(), kept())
        assertNull(places.runs["run-5"])
        assertTrue(places.list?.isAttached == true)
    }
}
