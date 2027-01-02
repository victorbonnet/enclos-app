package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h720dp")
class AgentUsageDisclosureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun tasks_stay_available_while_usage_details_open_and_close() {
        val model = fixtureModel()
        val agent = Agent("host", "lab/worker", "hermes", listOf("tasks"))
        val task = AgentTask(agent.host, "t-1", "Check build", agent.name, null, "home", TaskState.Running, 1, null)
        try {
            model.agents.add(agent)
            model.tasks.load(listOf(task))
            val bridge = FakeBridge()
            bridge.attach(model, agent.host, files = false)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[agent.host] =
                setOf("usage", "usage.cost", "usage.series")
            fun chartRequests() = bridge.ofType("usage.get").count { it.optString("agent") == agent.agent }
            compose.setContent {
                EnclosTheme(dark = false) { AgentScreen(model, agent.address, {}, {}, {}, {}, {}) }
            }
            val usage = compose.onNodeWithText("Usage")
            val day = compose.onNodeWithText("Usage · last 24 hours", ignoreCase = true)
            val chart = compose.onNodeWithText("Cost and tokens", ignoreCase = true)
            compose.onNodeWithText(task.title).performScrollTo()
            day.assertDoesNotExist()
            chart.assertDoesNotExist()
            assertEquals(0, chartRequests())
            usage.performScrollTo().performClick()
            day.assertExists()
            assertEquals(1, chartRequests())
            chart.performScrollTo()
            usage.performScrollTo().performClick()
            day.assertDoesNotExist()
            chart.assertDoesNotExist()
            compose.onNodeWithText(task.title).performScrollTo()
        } finally {
            model.endFixture()
        }
    }
}
