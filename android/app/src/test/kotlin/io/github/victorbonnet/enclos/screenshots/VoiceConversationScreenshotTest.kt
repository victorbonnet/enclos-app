package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.Attachment
import io.github.victorbonnet.enclos.Line
import io.github.victorbonnet.enclos.VoiceConversationLine
import io.github.victorbonnet.enclos.VoiceRef
import io.github.victorbonnet.enclos.VoiceTranscript
import io.github.victorbonnet.enclos.ui.Bubble
import io.github.victorbonnet.enclos.voiceTalks
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A voice conversation as one line of its chat, and all of it on its own screen (`just screenshots`). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class VoiceConversationScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val start = 1_763_164_800L
    private fun said(seq: Long, heard: String) = Line(seq, "person", "", "message", start + seq * 60,
        attachments = listOf(Attachment("a$seq", "audio/wav", "turn.wav", 9_000)), spoken = true, heard = heard, voice = VoiceRef("v"))
    private fun answer(seq: Long, text: String) = Line(seq, "agent", text, "reply", start + seq * 60, spoken = true, voice = VoiceRef("v"))
    private val lines = listOf(
        answer(1, "Nothing needs a decision. The reconnect fix is in review."),
        said(2, "Good. What about the release?"),
        answer(4, "It waits for the last check on a phone. I can prepare the notes meanwhile."),
        said(6, "Yes, prepare them, and tell me when the check is done."),
        answer(7, "Will do."),
    )
    private val summary = Line(8, "agent", "The reconnect fix is in review and needs nothing from you. The release waits for a check on a phone. I am preparing its notes and will tell you when the check is done.",
        "reply", start + 500, voice = VoiceRef("v", summary = true))

    private fun draw(name: String, look: Look) { compose.drawn("voice-conversation-$name", look) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Bubble("How is the fix going?", "09:58", outgoing = true)
            VoiceConversationLine(voiceTalks(lines + summary).getValue("v"), coming = false) {}
            VoiceConversationLine(voiceTalks(lines).getValue("v"), coming = true) {}
            VoiceConversationLine(voiceTalks(lines).getValue("v"), coming = false) {}
            Bubble("The check is done: it passed.", "10:40", outgoing = false)
        }
    } }

    @Test fun in_its_chat() = draw("lines", Look(Phone.Large, dark = false))
    @Test fun in_its_chat_small_and_dark() = draw("lines-dark", Look(Phone.Small, dark = true))
    @Test fun all_of_it() { compose.drawn("voice-conversation-transcript", Look(Phone.Large, dark = false)) {
        VoiceTranscript("Director", "Hermes", voiceTalks(lines + summary).getValue("v"), back = {})
    } }
}
