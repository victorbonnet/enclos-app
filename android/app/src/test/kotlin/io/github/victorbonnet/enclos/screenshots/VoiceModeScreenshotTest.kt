package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.victorbonnet.enclos.VoicePhase
import io.github.victorbonnet.enclos.VoiceState
import io.github.victorbonnet.enclos.VoiceView
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Voice mode's view in each of its phases, for a designer's eye (`just screenshots`). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class VoiceModeScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private fun draw(name: String, state: VoiceState, muted: Boolean = false, level: Float = 0f, look: Look = Look(Phone.Large, dark = false)) {
        // The view moves for as long as it shows: the clock is held, so that each picture is the same twice.
        compose.mainClock.autoAdvance = false
        compose.drawn("voice-$name", look) {
            VoiceView("Director", state, onTap = {}, onStop = {}, muted = muted, level = { level })
        }
    }

    @Test fun listening() = draw("listening", VoiceState())
    @Test fun hearing() = draw("hearing", VoiceState(VoicePhase.Hearing), level = 0.7f)
    @Test fun thinking() = draw("thinking", VoiceState(VoicePhase.Working, heard = "What is waiting for me today?"))
    @Test fun speaking() = draw("speaking", VoiceState(
        VoicePhase.Speaking, heard = "What is waiting for me today?",
        reply = "Nothing needs a decision. The reconnect fix is in review and should land this afternoon.",
    ))
    @Test fun muted_on_a_small_dark_phone() = draw("muted", VoiceState(), muted = true, look = Look(Phone.Small, dark = true))
}
