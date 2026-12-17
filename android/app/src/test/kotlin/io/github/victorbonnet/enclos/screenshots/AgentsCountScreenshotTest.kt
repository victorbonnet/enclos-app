package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.Agent
import io.github.victorbonnet.enclos.AppModel
import io.github.victorbonnet.enclos.Conversation
import io.github.victorbonnet.enclos.FakeBridge
import io.github.victorbonnet.enclos.Screens
import io.github.victorbonnet.enclos.endFixture
import io.github.victorbonnet.enclos.fixtureHost
import io.github.victorbonnet.enclos.fixtureModel
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Draft frames for task t_b2f1cd9e: the existing Agents screen with only the
 * working count changed. Fake roster data; drawn under `just screenshots`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class AgentsCountScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val host = "studio"

    private fun fixture(paired: Boolean, working: Int = 2): AppModel {
        val model = fixtureModel()
        if (!paired) return model
        FakeBridge().attach(model, host)
        model.paired.add(fixtureHost(host))
        listOf("Engineer", "Designer", "Reviewer", "Assistant").forEachIndexed { i, label ->
            val name = "lab/${label.lowercase()}"
            model.agents.add(Agent(host, name, "hermes", emptyList(), displayName = label))
            if (i < working) {
                val conversation = Conversation(host, name, "fixture-$i", home = true)
                model.conversations.add(conversation)
                model.typing[conversation.id] = true
            }
        }
        return model
    }

    private fun draw(
        frame: String,
        paired: Boolean = true,
        workingOnly: Boolean = false,
        query: String = "",
        fontScale: Float = 1f,
        dark: Boolean = false,
        phone: Phone = Phone.Small,
        working: Int = 2,
    ) {
        val folder = screenshotFolder()
        assumeTrue("run through `just screenshots`", folder != null)
        val model = fixture(paired, working)
        try {
            RuntimeEnvironment.setQualifiers("+${phone.qualifiers}")
            RuntimeEnvironment.setFontScale(fontScale)
            lateinit var focusManager: FocusManager
            compose.setContent {
                focusManager = LocalFocusManager.current
                EnclosTheme(dark = dark) { Screens(model) { _, _ -> } }
            }
            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitForIdle()
            if (workingOnly) compose.onNodeWithText("Working only").performClick()
            if (query.isNotEmpty()) compose.onNodeWithContentDescription("Search sandboxes and agents").performTextInput(query)
            compose.waitForIdle()
            // Capture an ordinary unfocused, settled state after synthetic interaction.
            compose.runOnIdle { focusManager.clearFocus(force = true) }
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            if (frame.startsWith("08-")) {
                compose.onNodeWithContentDescription("0 working, agents shown at work").assertExists().assertIsDisplayed()
                compose.onNodeWithText("Engineer").assertExists()
                compose.onNodeWithText("Designer").assertExists()
                compose.onNodeWithText("Reviewer").assertExists()
                compose.onNodeWithText("Assistant").assertExists()
            }
            val file = File(folder, "agents-count/agents-count-$frame.png")
            file.parentFile!!.mkdirs()
            compose.onRoot().captureRoboImage(file.path)
            println("drew ${file.path}")
        } finally {
            RuntimeEnvironment.setFontScale(1f)
            model.endFixture()
        }
    }

    @Test fun lightSmallFilterOff() = draw("01-light-small-off")
    @Test fun darkSmallFilterOff() = draw("02-dark-small-off", dark = true)
    @Test fun lightSmallFilterOn() = draw("03-light-small-on", workingOnly = true)
    @Test fun darkLargePhoneFilterOn() = draw("04-dark-large-phone-on", workingOnly = true, dark = true, phone = Phone.Large)
    @Test fun lightSmallLargeTextFilterOff() = draw("05-light-small-font-1_3", fontScale = 1.3f)
    @Test fun darkSmallLargeTextFilterOn() = draw("06-dark-small-font-1_3-on", workingOnly = true, fontScale = 1.3f, dark = true)
    @Test fun lightNoHostLargeText() = draw("07-light-no-host-large", paired = false, fontScale = 2f, working = 0)
    @Test fun lightZeroWorkingInRoster() = draw("08-light-zero-working", working = 0)
    @Test fun lightSearchEmptyFilterOn() = draw("09-light-search-empty-on", workingOnly = true, query = "orchid")
}
