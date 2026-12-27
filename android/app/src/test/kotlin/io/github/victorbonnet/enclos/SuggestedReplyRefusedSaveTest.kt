package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * #291: a suggested reply the phone cannot hand to the connection shows the person one
 * refusal, with one `Not sent:` prefix and one closing mark, and leaves their own draft in
 * the field. The production [ConversationScreen] and the suggested-reply buttons over the
 * production [AppModel.sendSuggested], tapped for real, with an unrelated draft already typed.
 * JVM on Robolectric: not a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h800dp")
class SuggestedReplyRefusedSaveTest {
    @get:Rule val compose = createComposeRule()

    private val host = "fixture-host"
    private val id = "fixture-c"
    private val reply = "Yes"
    private val draft = "Unrelated draft in composer"
    private val conversation = Conversation(host, "box/agent", id)
    private val line = Line(1, "agent", "Choose an option", "reply", 1, suggestedReplies = listOf(reply))
    private lateinit var model: AppModel

    @Before
    fun setup() {
        model = fixtureModel()
        model.conversations.add(conversation)
        model.agents.add(Agent(host, conversation.agent, "hermes", emptyList()))
        model.lines[id] = listOf(line)
        model.outgoing.write(id, draft)
        // The host reads connected, but there is no connection to hand a frame to: what the
        // button meets when the link drops between drawing it and the tap. The screen shows a
        // live conversation, so no offline hint joins the notice under test.
        model.links[host] = HostLink.Connected("fixture-person")
    }

    @After
    fun end() {
        model.outgoing.clear()
        model.endFixture()
    }

    private fun show() {
        compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, id) {} } }
        compose.waitForIdle()
    }

    /** What the composer's field holds, as the person reads it. */
    private fun field(): String {
        val node = compose.onNode(hasSetTextAction()).fetchSemanticsNode()
        return node.config[SemanticsProperties.EditableText].text
    }

    /** Every "Not sent:" notice on screen, each exactly as the screen shows it. */
    private fun notices(): List<String> =
        compose.onAllNodesWithText("Not sent:", substring = true).fetchSemanticsNodes()
            .map { it.config[SemanticsProperties.Text].single().text }

    /** Shows the conversation and taps the offered reply, as the person does. */
    private fun tapReply() {
        show()
        assertEquals(draft, field())
        compose.onNodeWithText(reply).performClick()
        compose.waitForIdle()
    }

    @Test
    fun a_reply_that_cannot_be_saved_shows_one_refusal_and_keeps_the_draft() {
        tapReply()

        // One prefix, one reason and one closing period, once on the screen. On the base revision
        // the restoration handed a prefixed reason to the notice formatter, and the buttons said
        // it again: "Not sent: Not sent: not connected to fixture-host. Your message is still
        // here." above the field, and the same line once more under the buttons.
        assertEquals(
            listOf("Not sent: not connected to $host. Your message is still here."),
            notices(),
        )
        // The reply comes back before the person's own text, a blank line between (spec).
        assertEquals("$reply\n\n$draft", field())
        assertEquals("$reply\n\n$draft", model.outgoing.unsent[id])
        assertFalse(model.outgoing.waiting(id))
    }

    @Test
    fun the_text_kept_in_the_field_still_goes_once_the_host_answers() {
        tapReply()
        assertNotNull(model.outgoing.notSent[id])

        val bridge = FakeBridge()
        bridge.attach(model, host)
        val kept = model.outgoing.unsent[id]
        assertNotNull(kept)
        assertNull(compose.runOnIdle { model.send(conversation, kept!!) })

        assertEquals(listOf(kept), bridge.ofType("message.send").map { it.getString("text") })
        assertEquals(emptyList<String>(), notices())
    }

    @Test
    fun a_reply_that_goes_sends_only_its_label_and_keeps_the_draft() {
        val bridge = FakeBridge()
        bridge.attach(model, host)

        tapReply()

        assertEquals(listOf(reply), bridge.ofType("message.send").map { it.getString("text") })
        assertEquals(draft, field())
        assertNull(model.outgoing.notSent[id])
        assertEquals(emptyList<String>(), notices())
    }
}
