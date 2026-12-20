package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import io.github.victorbonnet.enclos.ui.EnclosTheme
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executor
import kotlinx.coroutines.asCoroutineDispatcher
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class InboxGroupSearchTest {
    @get:Rule val compose = createComposeRule()

    private val now = System.currentTimeMillis() / 1000
    private val replies = listOf(
        Line(1, "agent", "Earlier draft", "reply", now - 4 * 3600),
        Line(2, "agent", "Latest reply", "reply", now - 2 * 3600),
    )
    private val activity = listOf(
        Line(3, "agent", "Checking links", "status", now - 30 * 60),
        Line(4, "agent", "", "task_event", now - 10 * 60,
            taskEvent = TaskEvent("t1", "Publish notes", "org/pm", TaskEventKind.Done, TaskState.Done)),
    )

    @Test fun active_status_match_keeps_message_age() =
        checkSearch("links", "Checking links")

    @Test fun archived_task_match_keeps_message_age() =
        checkSearch("notes", "Publish notes · pm · done", archived = true)

    @Test fun activity_only_match_has_no_age() =
        checkSearch("links", "Checking links", activityOnly = true)

    @Test fun older_reply_match_keeps_latest_message_age() =
        checkSearch("draft", "Earlier draft")

    @Test fun status_match_keeps_current_message_age_during_and_after_refresh() {
        checkSearch("links", "Checking links") { model, group ->
            val waiting = ConcurrentLinkedQueue<Runnable>()
            compose.runOnIdle {
                model.searchContext = Executor { waiting.add(it) }.asCoroutineDispatcher()
                model.conversations[0] = group.copy(title = "Updated team", revision = group.revision + 1)
                model.lines[group.id] = replies + activity + Line(5, "agent", "Checked links", "status", now - 60)
            }
            compose.waitForIdle()
            check(waiting.isNotEmpty()) { "The refresh was never dispatched" }
            try {
                compose.onNodeWithText("Checking links").assertExists()
                compose.onNodeWithText("2 hours ago").assertExists()
                compose.onNodeWithText("Updated team").assertExists()
            } finally {
                while (waiting.isNotEmpty()) waiting.remove().run()
            }
            // Only the refreshed pass can show the new matching status.
            compose.waitUntil(5_000L) {
                compose.onAllNodesWithText("Checked links").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithText("2 hours ago").assertExists()
            compose.onNodeWithText("Updated team").assertExists()
        }
    }

    private fun checkSearch(
        query: String,
        preview: String,
        archived: Boolean = false,
        activityOnly: Boolean = false,
        afterSearch: (AppModel, Conversation) -> Unit = { _, _ -> },
    ) {
        val model = fixtureModel()
        try {
            val host = "enclos-org"
            model.paired.add(fixtureHost(host))
            val group = Conversation(host, "org", "group1", title = "Team", members = listOf("org/pm", "org/dev"), archived = archived)
            model.conversations.add(group)
            model.lines[group.id] = if (activityOnly) activity else replies + activity
            compose.setContent {
                EnclosTheme(dark = false) {
                    InboxScreen(
                        model = model, query = query, unreadOnly = false, archivedOnly = archived,
                        open = {}, start = {}, openAgent = {}, openRoutines = {}, pair = {}, openApproval = {},
                    )
                }
            }
            compose.waitUntil(5_000L) {
                compose.onAllNodesWithText(preview).fetchSemanticsNodes().isNotEmpty()
            }
            if (activityOnly) {
                compose.onNodeWithText(" ago", substring = true).assertDoesNotExist()
            } else {
                compose.onNodeWithText("2 hours ago").assertExists()
            }
            afterSearch(model, group)
        } finally {
            model.endFixture()
        }
    }
}
