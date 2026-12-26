package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Fake-data fixture for the collapsed disclosure only. It mounts production AgentScreen, which
 * calls the private AgentTasks and AgentUsageSection composables plus the production theme,
 * SettingRow, section headings and disclosure semantics. No product component is copied.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h720dp")
class CollapsedUsageDisclosureFixtureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun collapsed_usage_shows_real_agent_tasks_and_summary_but_not_daily_heading() {
        val model = fixtureModel()
        val agent = Agent("host", "lab/worker", "hermes", listOf("tasks"))
        val task = AgentTask(
            agent.host, "t-fixture", "Review the nightly build", agent.name, null, "home",
            TaskState.Running, System.currentTimeMillis() / 1000 - 12 * 60, null,
        )
        try {
            model.agents.add(agent)
            model.tasks.load(listOf(task))
            val bridge = FakeBridge()
            bridge.attach(model, agent.host, files = false)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[agent.host] =
                setOf("usage", "usage.cost", "usage.series")
            model.recentUsage[agent.host] = RecentUsage().loading("fixture", 1_000).received(
                "fixture",
                JSONObject()
                    .put("type", "usage.report")
                    .put("of", "fixture")
                    .put("since", 0)
                    .put("outside", true)
                    .put("agents", JSONArray().put(
                        JSONObject()
                            .put("agent", agent.name)
                            .put("outside", true)
                            .put("total", JSONObject()
                                .put("calls", 26)
                                .put("tokens", JSONObject()
                                    .put("input", 845_800)
                                    .put("output", 6_100)
                                    .put("cache_read", 0))),
                    )),
            )

            compose.setContent {
                EnclosTheme(dark = false) {
                    AgentScreen(model, agent.address, {}, {}, {}, {}, {})
                }
            }

            compose.onNodeWithText(task.title).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Usage").performScrollTo().assertIsDisplayed()
                .assert(hasStateDescription("Collapsed"))
            compose.onNodeWithText("851.9k tokens · 24h").assertIsDisplayed()
            compose.onNodeWithText("Usage · last 24 hours", ignoreCase = true).assertDoesNotExist()
            // The seeded report is old, so the page asks for the host's last day again. That request
            // shows the bridge records what is sent; it names no sandbox or agent.
            val requests = bridge.ofType("usage.get")
            assertEquals(1, requests.size)
            assertEquals(0, requests.count { it.has("sandbox") || it.has("agent") })
        } finally {
            model.endFixture()
        }
    }

}
