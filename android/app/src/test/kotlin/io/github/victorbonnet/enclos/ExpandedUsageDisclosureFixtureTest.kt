package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Expanded-state source fixture. Real screen/components; fixture values only. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h720dp")
class ExpandedUsageDisclosureFixtureTest {
    @get:Rule val compose = createComposeRule()

    @Test fun expanded_disclosure_shows_daily_and_scoped_usage_with_real_controls() {
        val model = fixtureModel()
        val agent = Agent("host", "lab/worker", "hermes", listOf("tasks"))
        val task = AgentTask(
            agent.host, "t-expanded", "Review the nightly build", agent.name, null, "home",
            TaskState.Running, System.currentTimeMillis() / 1000 - 12 * 60, null,
        )
        val bridge = FakeBridge()
        try {
            model.agents.add(agent)
            model.tasks.load(listOf(task))
            bridge.attach(model, agent.host, files = false)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[agent.host] =
                setOf("usage", "usage.cost", "usage.series")
            model.recentUsage[agent.host] = RecentUsage().loading("recent-fixture", 1_000).received(
                "recent-fixture", recentReport(agent.name),
            )
            // The page also asks for the host's last day, without a sandbox or agent: not counted here.
            fun scopedRequests() = bridge.ofType("usage.get")
                .filter { it.optString("sandbox") == agent.sandbox && it.optString("agent") == agent.agent }
            val started = System.currentTimeMillis() / 1000

            /** Checks that the [count]th scoped request is the last one and asks for [window], then answers it. */
            fun answerScoped(count: Int, window: UsageWindow) {
                compose.waitForIdle()
                val requests = scopedRequests()
                assertEquals(count, requests.size)
                val request = requests.last()
                assertEquals(window.bucket, request.getLong("bucket"))
                assertEquals(true, request.getBoolean("cost"))
                val asked = request.getLong("since") + window.seconds
                assertTrue("since is ${window.label} before it was asked", asked in started..System.currentTimeMillis() / 1000)
                // Until the host answers, the section loads and offers no refresh.
                compose.onNodeWithText("Loading usage…").assertExists()
                compose.onNodeWithText("Refresh").assertDoesNotExist()
                compose.runOnIdle { model.receive(agent.host, scopedReport(request, window)) }
                compose.waitForIdle()
                compose.onNodeWithText("Loading usage…").assertDoesNotExist()
            }

            /**
             * A control of the scoped section, scrolled to from the section above it: the app bar lies
             * over the top of the scrolled content, where scrolling straight up would leave the control.
             */
            fun control(text: String): SemanticsNodeInteraction {
                compose.onNodeWithText("Usage · last 24 hours", ignoreCase = true).performScrollTo()
                return compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
            }

            compose.setContent {
                EnclosTheme(dark = false) { AgentScreen(model, agent.address, {}, {}, {}, {}, {}) }
            }

            val disclosure = compose.onNodeWithText("Usage").performScrollTo().assertIsDisplayed()
            assertEquals(0, scopedRequests().size)
            disclosure.performClick()
            // Expanding asks for the section's first window, a week.
            answerScoped(1, UsageWindow.Week)

            compose.onNodeWithText("Usage · last 24 hours", ignoreCase = true)
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("851.9k tokens").performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("26 calls · 845.8k in (90% cached) · 6.1k out")
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Estimated cost: ~$0.42", substring = true).performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("All its calls: your conversations in the app, its routines and its other chats.")
                .performScrollTo().assertIsDisplayed()

            compose.onNodeWithText("Cost and tokens", ignoreCase = true).performScrollTo().assertIsDisplayed()
            control("Refresh")
            control("24 hours").assertIsNotSelected()
            control("7 days").assertIsSelected()
            control("30 days").assertIsNotSelected()
            control("Cost").assertIsSelected()
            control("Tokens").assertIsNotSelected()
            compose.onNodeWithText("~$0.42 · 851.9k tokens over the last 7 days")
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("Tap a bar to read it.").performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("Estimated cost over the last 7 days, a bar per day.", substring = true)
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("All its calls the host counts. Cost is the host's estimate from its price list: a guide, not a bill.")
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText(task.title).performScrollTo().assertIsDisplayed()

            // The measure tabs redraw the chart in tokens and ask the host nothing; the total keeps both.
            control("Tokens").performClick()
            control("Tokens").assertIsSelected()
            compose.onNodeWithContentDescription("Tokens over the last 7 days, a bar per day.", substring = true)
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithText("~$0.42 · 851.9k tokens over the last 7 days").assertExists()
            assertEquals(1, scopedRequests().size)

            // A window tab asks for its window.
            control("24 hours").performClick()
            answerScoped(2, UsageWindow.Day)
            control("24 hours").assertIsSelected()
            compose.onNodeWithText("~$0.42 · 851.9k tokens over the last 24 hours")
                .performScrollTo().assertIsDisplayed()
            compose.onNodeWithContentDescription("Tokens over the last 24 hours, a bar per hour.", substring = true)
                .performScrollTo().assertIsDisplayed()

            // Refresh asks for the window shown, again.
            control("Refresh").performClick()
            answerScoped(3, UsageWindow.Day)
            compose.onNodeWithText("~$0.42 · 851.9k tokens over the last 24 hours")
                .performScrollTo().assertIsDisplayed()
            assertEquals(3, scopedRequests().map { it.getString("id") }.distinct().size)
        } finally {
            model.endFixture()
        }
    }

    private fun recentReport(agent: String) = JSONObject()
        .put("type", "usage.report").put("of", "recent-fixture").put("since", 0).put("outside", true)
        .put("agents", JSONArray().put(
            JSONObject().put("agent", agent).put("outside", true).put("total", totalJson())
                .put("cost", costJson()),
        ))

    /**
     * The host's answer to the scoped [request] for [window]: its id, the agent as `sandbox/agent`,
     * and one point in the bucket that holds the time it was asked, which the chart ends with.
     */
    private fun scopedReport(request: JSONObject, window: UsageWindow): JSONObject {
        val since = request.getLong("since")
        val bucket = request.getLong("bucket")
        // Days start at the phone's midnight, hours at the UTC hour, as in usageBars.
        val shift = if (bucket >= 86_400) request.getLong("offset") else 0
        val at = Math.floorDiv(since + window.seconds + shift, bucket) * bucket - shift
        return JSONObject()
            .put("type", "usage.report").put("of", request.getString("id")).put("since", since).put("outside", true)
            .put("agents", JSONArray().put(
                JSONObject().put("agent", "${request.getString("sandbox")}/${request.getString("agent")}")
                    .put("outside", true).put("total", totalJson()).put("cost", costJson()),
            ))
            .put("sum", JSONArray().put(
                JSONObject().put("at", at).put("calls", 26).put("tokens", 851_900).put("cost", costJson()),
            ))
    }

    private fun totalJson() = JSONObject().put("calls", 26).put("tokens", tokenJson())
        .put("cost", costJson())

    private fun tokenJson() = JSONObject()
        .put("input", 84_580).put("output", 6_100).put("cache_read", 761_220)

    private fun costJson() = JSONObject()
        .put("usd_micros", 420_000).put("included_usd_micros", 0).put("included", 0).put("unpriced", 0)
}
