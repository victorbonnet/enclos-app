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

/** A task line (enclos ADR 0071), in Compose on Robolectric: one quiet line, and Open task only when the phone keeps the task. */
@RunWith(RobolectricTestRunner::class)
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

    @Test
    fun a_long_title_on_a_narrow_phone_with_large_text_keeps_open_task_whole_and_its_name_readable() {
        val title = "Update the runtime compatibility notes for every supported host and its sandboxes"
        val long = event.copy(task = "t_3f9a12bc", title = title)
        var opened = 0
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box(Modifier.width(280.dp)) {
                    TaskEventLine(taskEventSubject(long), taskEventWhat(long, "Reviewer"), "14:02") { opened++ }
                }
            }
        }
        // The title gives way on screen, but the line still reads in full as one node, without the id.
        val line = compose.onNodeWithText(title, substring = true)
        line.assertExists()
        val read = line.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString("") { it.text }
        assertTrue(read, read.startsWith(title))
        assertTrue(read, read.endsWith("Reviewer · sent to triage · 14:02"))
        compose.onNodeWithText("t_3f9a12bc", substring = true).assertDoesNotExist()
        // Open task stays on its own line: shown whole, inside the width, a button, and the one action.
        val link = compose.onNodeWithText("Open task")
        link.assertIsDisplayed().assertHasClickAction()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHeightIsAtLeast(44.dp)
        val box = link.fetchSemanticsNode().boundsInRoot
        val width = with(compose.density) { 280.dp.toPx() }
        assertTrue("$box in $width", box.left >= 0f && box.right <= width && box.width > 0f)
        assertEquals(1, compose.onAllNodes(clickable).fetchSemanticsNodes().size)
        link.performClick()
        assertEquals(1, opened)
    }
}
