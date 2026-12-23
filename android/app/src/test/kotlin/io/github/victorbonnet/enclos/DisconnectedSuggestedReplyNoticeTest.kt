package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #291: joins production [AppModel.sendSuggested] with the production [ConversationScreen]
 * composer while a pre-existing unrelated draft is in the field.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class DisconnectedSuggestedReplyNoticeTest {
    @get:Rule val compose = createComposeRule()

    private val host = "fixture-host"
    private val reply = "Yes"
    private val draft = "Unrelated draft in composer"

    private val conversation = Conversation(host, "box/agent", "fixture-c")
    private val line = Line(1, "agent", "Choose an option", "reply", 1, suggestedReplies = listOf(reply))
    private lateinit var model: AppModel

    @Before
    fun setupConversation() {
        model = fixtureModel()
        model.conversations.add(conversation)
        model.agents.add(Agent(host, conversation.agent, "hermes", emptyList()))
        model.lines[conversation.id] = listOf(line)
        model.outgoing.write(conversation.id, draft)
    }

    @After
    fun tearDown() {
        model.endFixture()
    }

    private fun assertDraft(expected: String) {
        assertEquals(expected, model.outgoing.unsent[conversation.id])
        val field = compose.onNode(hasSetTextAction()).fetchSemanticsNode()
        assertEquals(expected, field.config[SemanticsProperties.EditableText].text)
    }

    private fun sendSuggested(): String? {
        compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, conversation.id) {} } }
        assertDraft(draft)
        return compose.runOnIdle { model.sendSuggested(conversation, line, reply) }
    }

    private fun notices() = compose.onAllNodesWithText("Not sent:", substring = true)
        .fetchSemanticsNodes().map { it.config[SemanticsProperties.Text].single().text }

    @Test
    fun disconnected_reply_has_one_prefix_and_final_period_and_keeps_draft() {
        model.links[host] = HostLink.Ended("fixture disconnect")

        val error = sendSuggested()

        assertNotNull(error)
        assertDraft("$reply\n\n$draft")
        // The composer appends its separate offline hint to the same Text node.
        val hint = "Not connected to $host: send once it's back."
        val expected = "Not sent: not connected to $host. Your message is still here."
        assertEquals(listOf("$expected $hint"), notices())
    }

    @Test
    fun connected_reply_sends_only_the_label_and_keeps_draft_without_a_notice() {
        val bridge = FakeBridge()
        bridge.attach(model, host)

        assertNull(sendSuggested())

        assertEquals(listOf(reply), bridge.ofType("message.send").map { it.getString("text") })
        assertDraft(draft)
        assertNull(model.outgoing.notSent[conversation.id])
        assertEquals(emptyList<String>(), notices())
    }
}
