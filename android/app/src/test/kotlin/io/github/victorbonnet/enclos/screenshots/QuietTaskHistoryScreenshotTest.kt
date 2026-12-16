package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.AgentTask
import io.github.victorbonnet.enclos.AppModel
import io.github.victorbonnet.enclos.Attachment
import io.github.victorbonnet.enclos.Conversation
import io.github.victorbonnet.enclos.ConversationScreen
import io.github.victorbonnet.enclos.FakeBridge
import io.github.victorbonnet.enclos.Line
import io.github.victorbonnet.enclos.TaskEvent
import io.github.victorbonnet.enclos.TaskEventKind
import io.github.victorbonnet.enclos.TaskState
import io.github.victorbonnet.enclos.endFixture
import io.github.victorbonnet.enclos.fixtureHost
import io.github.victorbonnet.enclos.fixtureModel
import io.github.victorbonnet.enclos.lineIn
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A finished task's quiet history in its conversation: the agent's message
 * with its file, the runtime's task line named by the task's title (never its
 * id) with **Open task**, and the agent's later question as its own message.
 * When the event's details cannot be read the runtime's text stays a message
 * and no task line is drawn. Synthetic fixtures: no host, runtime or person.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class QuietTaskHistoryScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private enum class Details { Readable, Unreadable }

    private val now = 1_734_000_000L
    private val id = "t_211"
    private val title = "Update the runtime compatibility notes"
    private val task = AgentTask(
        host = "studio", id = id, title = title, assignee = "lab/writer", askedBy = "lab/lead",
        conversation = "home.lab.lead", state = TaskState.Queued, since = now - 7_300,
        summary = null, placed = now - 10_000,
    )
    private val event = TaskEvent(id, title, "lab/writer", TaskEventKind.Changed, TaskState.Queued)
    private val mixed = "Held task: $title\nThe task was waiting for review.\nAssigned to Writer.\nI also sent the release notes."
    private val question = "Should I include the older runtime guide too?"
    private val runtimeText = "Kanban $id moved back to the queue"

    private fun fixture(details: Details, done: Boolean = false) = fixtureModel().also { model ->
        model.paired.add(fixtureHost("studio"))
        FakeBridge().attach(model, "studio")
        model.conversations.add(Conversation("studio", "lab/lead", "home.lab.lead", home = true))
        val history = mutableListOf(
            Line(1, "person", "How is the runtime guide going?", "reply", now - 7_400),
            Line(2, "agent", mixed, "notify", now - 7_300, attachments = listOf(Attachment("file", "text/plain", "release-notes.txt", 192))),
        )
        if (details == Details.Readable) {
            val happened = if (done) event.copy(event = TaskEventKind.Done, state = TaskState.Done) else event
            history.add(Line(3, "agent", runtimeText, "task_event", now - 6_800, taskEvent = happened))
            model.tasks.received(if (done) task.copy(state = TaskState.Done, summary = "Notes updated.") else task)
        } else {
            // The runtime's event without a title the app can read: as the bridge sends it, read as the app reads it.
            val unreadable = JSONObject()
                .put("v", 1).put("id", "m-3").put("type", "message").put("conversation", "home.lab.lead")
                .put("agent", "lab/lead").put("from", "agent").put("text", runtimeText).put("kind", "task_event")
                .put("time", now - 6_800).put("seq", 3)
                .put("task_event", JSONObject().put("task", id).put("event", "changed").put("state", "queued").put("assignee", "lab/writer"))
            history.add(lineIn(unreadable).also { check(it.kind == "notify" && it.taskEvent == null) })
        }
        history.add(Line(history.size + 1L, "agent", question, "reply", now - 3_900))
        model.lines["home.lab.lead"] = history
    }

    private fun draw(name: String, details: Details, look: Look, done: Boolean = false) {
        val model = fixture(details, done)
        try {
            compose.drawn("quiet-task-history-$name", look) {
                Box(Modifier.fillMaxSize().background(palette.bg)) { ConversationScreen(model, "home.lab.lead") {} }
            }
        } finally { model.endFixture() }
    }

    private fun shown(details: Details, check: (AppModel) -> Unit) {
        val model = fixture(details)
        try {
            compose.setContent { EnclosTheme(dark = false) { Box(Modifier.fillMaxSize()) { ConversationScreen(model, "home.lab.lead") {} } } }
            check(model)
        } finally { model.endFixture() }
    }

    @Test fun changedLightSmall() = draw("changed", Details.Readable, Look(Phone.Small, false))
    @Test fun changedDarkSmall() = draw("changed", Details.Readable, Look(Phone.Small, true))
    @Test fun changedLightLarge() = draw("changed", Details.Readable, Look(Phone.Large, false))
    @Test fun changedDarkLarge() = draw("changed", Details.Readable, Look(Phone.Large, true))
    @Test fun changedLightSmallLargeText() = draw("changed", Details.Readable, Look(Phone.Small, false, 1.3f))
    @Test fun changedDarkSmallLargeText() = draw("changed", Details.Readable, Look(Phone.Small, true, 1.3f))
    @Test fun doneLightSmall() = draw("done", Details.Readable, Look(Phone.Small, false), done = true)
    @Test fun doneDarkSmall() = draw("done", Details.Readable, Look(Phone.Small, true), done = true)
    @Test fun unreadableLightSmallLargeText() = draw("unreadable", Details.Unreadable, Look(Phone.Small, false, 1.3f))
    @Test fun unreadableDarkSmallLargeText() = draw("unreadable", Details.Unreadable, Look(Phone.Small, true, 1.3f))

    @Test fun the_task_line_names_the_task_by_its_title_and_never_its_id() = shown(Details.Readable) {
        // One node read as one: the title, then the rest of the line.
        compose.onNode(hasText(title) and hasText(" · writer · changed → queued", substring = true)).assertExists()
        compose.onNodeWithText(id, substring = true).assertDoesNotExist()
        compose.onNodeWithText(runtimeText, substring = true).assertDoesNotExist()
    }

    @Test fun open_task_opens_the_task_the_phone_keeps() = shown(Details.Readable) { model ->
        compose.onNodeWithText("Open task").assertExists().performClick()
        compose.runOnIdle { assertEquals(task.key, model.taskDetails.open) }
    }

    @Test fun the_message_its_file_and_the_agents_question_stay_their_own() = shown(Details.Readable) {
        compose.onNodeWithText("The task was waiting for review.", substring = true).assertExists()
        compose.onNodeWithText("I also sent the release notes.", substring = true).assertExists()
        compose.onNodeWithText("release-notes.txt", substring = true).assertExists()
        compose.onNodeWithText(question).assertExists()
    }

    @Test fun without_details_it_can_read_no_task_line_and_the_message_stays_whole() = shown(Details.Unreadable) {
        // The runtime's own text, as a message: the app names no task and offers no action.
        compose.onNodeWithText(runtimeText, substring = true).assertExists()
        compose.onNodeWithText("The task was waiting for review.", substring = true).assertExists()
        compose.onNodeWithText("I also sent the release notes.", substring = true).assertExists()
        compose.onNodeWithText("release-notes.txt", substring = true).assertExists()
        compose.onNodeWithText(question).assertExists()
        compose.onNodeWithText("changed → queued", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Open task").assertDoesNotExist()
    }
}
