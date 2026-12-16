package io.github.victorbonnet.enclos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.TaskEventLine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/** A task line (enclos ADR 0071), in Compose on Robolectric: quiet history read as one, and Open task only when the phone keeps the task. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measurement, so a long title wraps as on a phone
class TaskEventLineTest {
    @get:Rule
    val compose = createComposeRule()

    private val event = TaskEvent("t_a09759c7", "S2a", "lab/reviewer", TaskEventKind.Triage, TaskState.Queued)

    private val clickable = SemanticsMatcher.keyIsDefined(SemanticsActions.OnClick)

    /** enclos's task event fixture, as the conversation receives it. */
    private val received = lineIn(JSONObject(javaClass.getResource("/protocol/to_device_message_task_event.json")!!.readText()))

    private val kept = AgentTask("mac", "t_a09759c7", "S2a", "lab/reviewer", "lab/main", "home.lab.main", TaskState.Queued, 1000, null)

    @Test
    fun the_line_says_the_task_who_and_what_happened_and_open_task_opens_it() {
        var opened = 0
        compose.setContent {
            TaskEventLine(taskEventSubject(event), taskEventWhat(event, "Reviewer"), "14:02") { opened++ }
        }
        // One node for the line, read as one, named by the task's title alone, then Open task.
        compose.onNodeWithText("S2a", substring = true).assertExists()
        compose.onNodeWithText("Reviewer · sent to triage · 14:02", substring = true).assertExists()
        compose.onNodeWithText("t_a09759c7", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Open task").assertHasClickAction().performClick()
        assertEquals(1, opened)
        // Open task is the line's only action.
        assertEquals(1, compose.onAllNodes(clickable).fetchSemanticsNodes().size)
    }

    @Test
    fun without_the_task_on_the_phone_the_line_offers_nothing() {
        compose.setContent {
            TaskEventLine(taskEventSubject(event), taskEventWhat(event, null), "14:02", open = null)
        }
        compose.onNodeWithText("sent to triage · 14:02", substring = true).assertExists()
        compose.onNodeWithText("Open task").assertDoesNotExist()
        assertEquals(0, compose.onAllNodes(clickable).fetchSemanticsNodes().size)
    }

    @Test
    fun a_conversations_task_line_names_its_assignee_and_opens_the_task_the_phone_keeps() {
        val event = received.taskEvent!!
        var named: String? = null
        var opened: TaskKey? = null
        compose.setContent {
            TaskLineItem("mac", received, event, { named = it; "Reviewer" }, { if (it == kept.key) kept else null }, { opened = it }) { Text("the files") }
        }
        // The assignee by its shown name, asked with its host.
        assertEquals("mac/lab/reviewer", named)
        compose.onNodeWithText("Reviewer · sent to triage · ${Times.clock(received.time)}", substring = true).assertExists()
        // The task by its title, never its id.
        compose.onNodeWithText("S2a", substring = true).assertExists()
        compose.onNodeWithText("t_a09759c7", substring = true).assertDoesNotExist()
        compose.onNodeWithText("the files").assertDoesNotExist()
        compose.onNodeWithText("Open task").performClick()
        assertEquals(kept.key, opened)
    }

    @Test
    fun a_conversations_task_line_shows_its_files_and_without_the_task_kept_no_open_task() {
        val line = received.copy(attachments = listOf(Attachment("f-1", "text/plain", "notes.txt", 3)))
        var opened: TaskKey? = null
        compose.setContent {
            TaskLineItem("mac", line, line.taskEvent!!, { "Reviewer" }, { null }, { opened = it }) { Text("the files") }
        }
        compose.onNodeWithText("the files").assertExists()
        compose.onNodeWithText("Open task").assertDoesNotExist()
        assertNull(opened)
    }

    private val longTitle = "Update the runtime compatibility notes for every supported host and its sandboxes"
    private val longWhat = "Reviewer · sent to triage · 14:02"

    /** A task line with [longTitle], in [width] at [fontScale]; counts Open task's clicks in [opened]. */
    private fun drawLong(width: Int, fontScale: Float, opened: IntArray) {
        val long = event.copy(task = "t_3f9a12bc", title = longTitle)
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                Box(Modifier.width(width.dp)) {
                    TaskEventLine(taskEventSubject(long), taskEventWhat(long, "Reviewer"), "14:02") { opened[0]++ }
                }
            }
        }
    }

    /** The line reads in full as one node, without the id, and Open task is shown whole inside [width], a button, and the one action. */
    private fun assertReadInFullAndOpenTaskWhole(width: Int, opened: IntArray) {
        val line = compose.onNodeWithText(longTitle, substring = true)
        line.assertExists()
        val read = line.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertEquals(listOf(longTitle, longWhat), read)
        compose.onNodeWithText("t_3f9a12bc", substring = true).assertDoesNotExist()
        val link = compose.onNodeWithText("Open task")
        link.assertIsDisplayed().assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(44.dp)
        val box = link.fetchSemanticsNode().boundsInRoot
        val px = with(compose.density) { width.dp.toPx() }
        assertTrue("$box in $px", box.left >= 0f && box.right <= px && box.width > 0f)
        assertEquals(1, compose.onAllNodes(clickable).fetchSemanticsNodes().size)
        link.performClick()
        assertEquals(1, opened[0])
    }

    /** The text layout drawn for the unmerged text node [text]. */
    private fun layoutOf(text: String): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(SemanticsActions.GetTextLayoutResult) { assertTrue(it(results)) }
        return results.single()
    }

    @Test
    fun a_long_title_on_a_narrow_phone_with_large_text_keeps_open_task_whole_and_its_name_readable() {
        val opened = intArrayOf(0)
        drawLong(280, 2f, opened)
        // The title gives way on screen, but the line still reads in full; Open task stays on its own line.
        assertReadInFullAndOpenTaskWhole(280, opened)
    }

    @Test
    fun a_long_title_at_360_dp_and_1_3_text_takes_two_centred_lines_above_its_whole_metadata() {
        val opened = intArrayOf(0)
        drawLong(360, 1.3f, opened)
        // The title: two centred lines, then cut short.
        val title = layoutOf(longTitle)
        assertEquals(2, title.lineCount)
        assertTrue("the title is cut short after two lines", title.isLineEllipsized(1))
        assertEquals(TextAlign.Center, title.layoutInput.style.textAlign)
        // Its assignee, what happened and the time below it, whole on one line, with no leading separator.
        val what = layoutOf(longWhat)
        assertEquals(1, what.lineCount)
        assertTrue("the time is shown whole: ${what.size}", !what.isLineEllipsized(0))
        val titleBox = compose.onNodeWithText(longTitle, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val whatBox = compose.onNodeWithText(longWhat, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue("$whatBox under $titleBox", whatBox.top >= titleBox.bottom)
        assertReadInFullAndOpenTaskWhole(360, opened)
    }
}
