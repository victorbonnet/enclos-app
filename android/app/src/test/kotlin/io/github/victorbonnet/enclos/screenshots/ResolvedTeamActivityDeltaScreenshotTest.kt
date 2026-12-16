package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.activity.ComponentActivity
import org.junit.Assert.assertEquals
import io.github.victorbonnet.enclos.AgentTask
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
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Fixture-only visual delta for review; no product state or protocol is claimed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class ResolvedTeamActivityDeltaScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private enum class Classification { VerifiedTeamEpisode, Unknown }
    private enum class Resolution { ChangedQueued, Done }

    private val now = 1_734_000_000L
    private val title = "Update the runtime compatibility notes"
    private val task = AgentTask(
        host = "studio", id = "t_211", title = title, assignee = "lab/writer", askedBy = "lab/lead",
        conversation = "home.lab.lead", state = TaskState.Queued, since = now - 7_300,
        summary = null, placed = now - 10_000,
    )
    private val event = TaskEvent("t_211", title, "lab/writer", TaskEventKind.Changed, TaskState.Queued)
    private val mixed = "Held task: $title\nThe task was waiting for review.\nAssigned to Writer.\nI also sent the release notes."
    private val agentReply = "Should I include the older runtime guide too?"

    private fun fixture(classification: Classification, resolution: Resolution) = fixtureModel().also { model ->
        model.paired.add(fixtureHost("studio"))
        FakeBridge().attach(model, "studio")
        model.conversations.add(Conversation("studio", "lab/lead", "home.lab.lead", home = true))
        val intro = Line(
            2, "agent", mixed, "notify", now - 7_300,
            attachments = listOf(Attachment("file", "text/plain", "release-notes.txt", 192)),
        )
        val replySequence = if (classification == Classification.VerifiedTeamEpisode) 4L else 3L
        val history = mutableListOf(
            Line(1, "person", "How is the runtime guide going?", "reply", now - 7_400),
            intro,
            Line(replySequence, "agent", agentReply, "reply", now - 3_900),
        )
        if (classification == Classification.VerifiedTeamEpisode) {
            history.add(2, Line(3, "agent", "", "task_event", now - 6_800, taskEvent = event.copy(
                event = if (resolution == Resolution.Done) TaskEventKind.Done else TaskEventKind.Changed,
                state = if (resolution == Resolution.Done) TaskState.Done else TaskState.Queued,
            )))
            model.tasks.received(if (resolution == Resolution.Done) task.copy(state = TaskState.Done, summary = "Notes updated.") else task)
        }
        model.lines["home.lab.lead"] = history
    }

    private fun draw(name: String, classification: Classification, resolution: Resolution, look: Look) {
        val model = fixture(classification, resolution)
        try {
            compose.drawn("resolved-team-$name", look) {
                Box(Modifier.fillMaxSize().background(palette.bg)) { ConversationScreen(model, "home.lab.lead") {} }
            }
        } finally { model.endFixture() }
    }

    @Test fun verifiedChangedQueuedThreadLightSmall() = draw("thread-verified-changed-queued-light-small", Classification.VerifiedTeamEpisode, Resolution.ChangedQueued, Look(Phone.Small, false))
    @Test fun verifiedChangedQueuedThreadDarkSmall() = draw("thread-verified-changed-queued-dark-small", Classification.VerifiedTeamEpisode, Resolution.ChangedQueued, Look(Phone.Small, true))
    @Test fun verifiedChangedQueuedThreadLightLargePhone() = draw("thread-verified-changed-queued-light-large", Classification.VerifiedTeamEpisode, Resolution.ChangedQueued, Look(Phone.Large, false))
    @Test fun verifiedChangedQueuedThreadDarkLargePhone() = draw("thread-verified-changed-queued-dark-large", Classification.VerifiedTeamEpisode, Resolution.ChangedQueued, Look(Phone.Large, true))
    @Test fun verifiedChangedQueuedThreadLargeTextLight() = draw("thread-verified-changed-queued-light-small-font-1.3", Classification.VerifiedTeamEpisode, Resolution.ChangedQueued, Look(Phone.Small, false, 1.3f))
    @Test fun verifiedChangedQueuedThreadLargeTextDark() = draw("thread-verified-changed-queued-dark-small-font-1.3", Classification.VerifiedTeamEpisode, Resolution.ChangedQueued, Look(Phone.Small, true, 1.3f))
    @Test fun unknownThreadDetailsAvailable() = draw("thread-unknown-details-available-light-small", Classification.Unknown, Resolution.ChangedQueued, Look(Phone.Small, false))
    @Test fun unknownProofNarrowLargeTextLight() = draw("thread-unknown-large-text-light-small", Classification.Unknown, Resolution.ChangedQueued, Look(Phone.Small, false, 1.3f))
    @Test fun unknownProofNarrowLargeTextDark() = draw("thread-unknown-large-text-dark-small", Classification.Unknown, Resolution.ChangedQueued, Look(Phone.Small, true, 1.3f))
    @Test fun verifiedCompletedThreadLightSmall() = draw("thread-verified-done-light-small", Classification.VerifiedTeamEpisode, Resolution.Done, Look(Phone.Small, false))

    @Test fun taskLineOpensTheExistingTaskSheet() {
        val model = fixture(Classification.VerifiedTeamEpisode, Resolution.ChangedQueued)
        try {
            compose.setContent { EnclosTheme(dark = false) { Box(Modifier.fillMaxSize()) { ConversationScreen(model, "home.lab.lead") {} } } }
            compose.onNodeWithText("Open task").assertExists().performClick()
            compose.runOnIdle { assertEquals(task.key, model.taskDetails.open) }
        } finally { model.endFixture() }
    }

    @Test fun unknownProofKeepsFullMixedContentAndSeparateAgentReply() {
        val model = fixture(Classification.Unknown, Resolution.ChangedQueued)
        try {
            compose.setContent { EnclosTheme(dark = false) { Box(Modifier.fillMaxSize()) { ConversationScreen(model, "home.lab.lead") {} } } }
            compose.onNodeWithText("The task was waiting for review.", substring = true).assertExists()
            compose.onNodeWithText("I also sent the release notes.", substring = true).assertExists()
            compose.onNodeWithText("release-notes.txt", substring = true).assertExists()
            compose.onNodeWithText(agentReply).assertExists()
            compose.onNodeWithText("changed → queued").assertDoesNotExist()
            compose.onNodeWithText("Open task").assertDoesNotExist()
        } finally { model.endFixture() }
    }
}
