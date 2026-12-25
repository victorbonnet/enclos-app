package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The composer's "Not sent" notice ends with one closing mark (issue #298):
 * a refusal that already ends a sentence keeps its own, one that does not
 * gets a period. The production [ConversationScreen], connected through a
 * [FakeBridge] so no "Not connected" hint joins the notice. JVM, Robolectric:
 * not a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class SuggestedReplyRefusalNoticeTest {
    @get:Rule val compose = createComposeRule()

    private val host = "fixture-host"
    private val id = "fixture-c"
    private lateinit var model: AppModel

    @Before fun connect() {
        model = fixtureModel()
        model.conversations.add(Conversation(host, "box/agent", id))
        model.agents.add(Agent(host, "box/agent", "hermes", emptyList()))
        FakeBridge().attach(model, host)
        model.lines[id] = listOf(Line(1, "agent", "Choose an option", "reply", 1, suggestedReplies = listOf("Yes")))
    }

    @After fun end() {
        model.outgoing.clear()
        model.endFixture()
    }

    private fun show() {
        compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
    }

    /** The texts of every node that shows a "Not sent:" notice. */
    private fun notices(): List<String> = compose.onAllNodesWithText("Not sent:", substring = true).fetchSemanticsNodes()
        .mapNotNull { node -> node.config.getOrNull(SemanticsProperties.Text)?.joinToString("") { it.text } }

    /** A suggested reply tapped while the conversation is being deleted: the refusal shows with its one period. */
    @Test fun a_suggested_reply_refused_during_deletion_ends_with_one_period() {
        model.deletion.pending[ConversationKey(host, id)] = "deleting"
        show()
        compose.onNodeWithText("Yes").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Not sent: This conversation is being deleted."), notices())
    }

    /** Each refusal keeps its own closing mark, and one without gets exactly one period. */
    @Test fun a_refusal_keeps_its_own_closing_mark_or_gets_one_period() {
        show()
        val cases = listOf(
            "This conversation was deleted." to "This conversation was deleted.",
            "This conversation is being deleted." to "This conversation is being deleted.",
            "Message is too long." to "Message is too long.",
            "Too long to send: 64 KB, and at most about 63 KB go at once." to "Too long to send: 64 KB, and at most about 63 KB go at once.",
            "the bridge refused it." to "the bridge refused it.",
            "synthetic loss" to "synthetic loss.",
            "Is it gone?" to "Is it gone?",
            "Stop!" to "Stop!",
        )
        for ((why, expected) in cases) {
            compose.runOnIdle { model.outgoing.notSent[id] = why }
            compose.waitForIdle()
            assertEquals(why, listOf("Not sent: $expected"), notices())
        }
    }
}
