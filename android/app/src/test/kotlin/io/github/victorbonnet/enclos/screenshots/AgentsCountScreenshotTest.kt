package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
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
 * The agents view's working count, drawn from the app's own screens for the
 * five approved frames (design t_73840961, `v2/01`, `02`, `03`, `15`, `16`):
 * 4 agents, 2 working, on a small phone in the light theme. Drawn only under
 * `just screenshots`; what the count does is checked by AgentsWorkingCountTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class AgentsCountScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val host = "studio"

    private fun fixture(paired: Boolean): AppModel {
        val model = fixtureModel()
        if (!paired) return model
        FakeBridge().attach(model, host)
        model.paired.add(fixtureHost(host))
        listOf("Engineer", "Designer", "Reviewer", "Assistant").forEachIndexed { i, label ->
            val name = "lab/${label.lowercase()}"
            model.agents.add(Agent(host, name, "hermes", emptyList(), displayName = label))
            if (i < 2) {
                val conversation = Conversation(host, name, "fixture-$i", home = true)
                model.conversations.add(conversation)
                model.typing[conversation.id] = true
            }
        }
        return model
    }

    private fun draw(frame: String, paired: Boolean = true, open: Boolean = false, workingOnly: Boolean = false, query: String = "", fontScale: Float = 1f) {
        val folder = screenshotFolder()
        assumeTrue("run through `just screenshots`", folder != null)
        val model = fixture(paired)
        try {
            RuntimeEnvironment.setQualifiers("+${Phone.Small.qualifiers}")
            RuntimeEnvironment.setFontScale(fontScale)
            compose.setContent { EnclosTheme(dark = false) { Screens(model) { _, _ -> } } }
            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitForIdle()
            val working = if (paired) 2 else 0
            if (open) compose.onNodeWithContentDescription("$working working, agents shown at work").performClick()
            if (workingOnly) compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch)).performClick()
            if (query.isNotEmpty()) compose.onNodeWithContentDescription("Search sandboxes and agents").performTextInput(query)
            compose.waitForIdle()
            val file = File(folder, "agents-count/agents-count-$frame.png")
            file.parentFile!!.mkdirs()
            compose.onRoot().captureRoboImage(file.path)
            println("drew ${file.path}")
        } finally {
            RuntimeEnvironment.setFontScale(1f)
            model.endFixture()
        }
    }

    @Test fun collapsed() = draw("01-collapsed")
    @Test fun expanded() = draw("02-expanded", open = true)
    @Test fun filterOn() = draw("03-filter-on", workingOnly = true)
    @Test fun noHostLarge() = draw("15-no-host-large", paired = false, open = true, fontScale = 2f)
    @Test fun searchEmpty() = draw("16-search-empty", workingOnly = true, query = "orchid")
}
