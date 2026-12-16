package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class AgentSurfacesAfterGoalRemovalTest {
    @get:Rule val compose = createComposeRule()

    private fun seedLegacyGoal(application: Application, host: Host, address: String, complete: Boolean = false) {
        Hosts(application).add(host)
        application.getSharedPreferences("agent-goals", android.content.Context.MODE_PRIVATE).edit()
            .putString(address, JSONObject()
                .put("objective", "Legacy objective")
                .put("done", "Legacy condition")
                .put("hours", 1)
                .put("checked", 1)
                .put("progress", if (complete) "Finished" else "")
                .put("complete", complete)
                .toString())
            .commit()
    }

    @Test fun ordinaryAgentTasksAttentionAndRoutinesRemainReachable() {
        val application = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val host = fixtureHost("mac")
        // Recreate a valid, already-due phone goal from an earlier app version.
        // On the base revision this makes the conditional goal review visible;
        // the new startup cleanup must discard it before these screens appear.
        seedLegacyGoal(application, host, "mac/lab/coder")
        val model = fixtureModel()
        val agent = Agent("mac", "lab/coder", "hermes", listOf("tasks", "routines"), canManageRoutines = true)
        val bridge = FakeBridge()
        val task = AgentTask(agent.host, "t-1", "Ordinary task", agent.name, null, "home", TaskState.Running, 1, null)
        val routes = mutableStateOf("agents")
        try {
            model.agents.add(agent)
            model.conversations.add(Conversation(agent.host, agent.name, "home", home = true))
            model.tasks.load(listOf(task))
            bridge.attach(model, agent.host, files = false)
            val question = JSONObject()
                .put("id", "q-1").put("kind", "question").put("agent", agent.name)
                .put("conversation", "home").put("summary", "Choose").put("since", 1).put("expired", false)
            model.receive(agent.host, message("open_items", "revision" to 1, "reset" to true, "complete" to true, "items" to JSONArray(listOf(question))))
            settle { model.attentionCount(agent.address) == 1 }
            compose.setContent {
                EnclosTheme(dark = false) {
                    when (routes.value) {
                        "agents" -> AgentsScreen(model, "", { routes.value = "agent" }, {}, {}, {}, {})
                        "agent" -> AgentScreen(model, agent.address, {}, {}, {}, { routes.value = "routines" }, {})
                        "routines" -> RoutinesScreen(model, agent.address, {})
                    }
                }
            }

            compose.onNodeWithText("Goals to review").assertDoesNotExist()
            compose.onNodeWithText("1 needs you", substring = true).assertExists()
            assertEquals(listOf("q-1"), model.attentionItems().map { it.id })

            // Seed a runtime-owned routine already read by the client, the case that used to show a hint.
            compose.runOnIdle {
                model.routines.lists[agent.address] = RoutineList(items = listOf(
                    RoutineSummary("r-1", "1", "Goal review", RoutineSchedule.Interval(60), true, "Existing report", "Home", true, null, null, null),
                ))
            }
            compose.onNodeWithText(agent.label).performClick()
            compose.onNodeWithText("Goal on this phone").assertDoesNotExist()
            compose.onNodeWithText("Track a goal").assertDoesNotExist()
            compose.onNodeWithText("Goal review is still enabled", substring = true).assertDoesNotExist()
            compose.onNodeWithText(task.title).performScrollTo().performClick()
            compose.runOnIdle { assertEquals(task.key, model.taskDetails.open) }
            compose.onNodeWithText("Scheduled work this agent runs on its host.").performScrollTo().performClick()

            compose.waitForIdle()
            val request = bridge.ofType("routine.request").single()
            assertEquals("list", request.getString("action"))
            val existing = JSONObject()
                .put("id", "r-1").put("revision", "1").put("name", "Goal review").put("enabled", true)
                .put("schedule", RoutineSchedule.Interval(60).json()).put("delivery_label", "Home").put("editable", true)
            compose.runOnIdle {
                model.receive(agent.host, message(
                    "routine.response", "of" to request.getString("id"), "agent" to agent.name, "result" to "list",
                    "routines" to JSONArray(listOf(existing)),
                    "options" to JSONObject().put("timezone", "UTC"),
                    "deliveries" to JSONArray(listOf(JSONObject().put("id", "home").put("label", "Home"))),
                ))
            }
            compose.onNodeWithText("Goal review").assertExists()
            compose.onNodeWithText("Edit").assertIsEnabled()
            compose.onNodeWithContentDescription("New routine").performClick()
            compose.onNodeWithText("What should it do?").assertExists()
            compose.runOnIdle {
                val cached = model.routines.lists.getValue(agent.address).items.single()
                assertEquals(RoutineSummary.from(existing), cached)
                assertEquals(listOf("list"), bridge.ofType("routine.request").map { it.getString("action") })
            }
        } finally {
            model.endFixture()
            Hosts(application).remove(host.name)
            application.deleteSharedPreferences("agent-goals")
        }
    }

    @Test fun activeLegacyGoalDoesNotOfferTheRemovedRoutineTemplate() {
        val application = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val host = fixtureHost("mac")
        seedLegacyGoal(application, host, "mac/lab/coder")
        val model = fixtureModel()
        val agent = Agent("mac", "lab/coder", "hermes", listOf("routines"), canManageRoutines = true)
        try {
            model.agents.add(agent)
            model.conversations.add(Conversation(agent.host, agent.name, "home", home = true))
            val bridge = FakeBridge()
            bridge.attach(model, agent.host, files = false)
            compose.setContent {
                EnclosTheme(dark = false) { RoutinesScreen(model, agent.address, {}) }
            }
            compose.waitForIdle()
            val request = bridge.ofType("routine.request").single()
            compose.runOnIdle {
                model.receive(agent.host, message(
                    "routine.response", "of" to request.getString("id"), "agent" to agent.name, "result" to "list",
                    "routines" to JSONArray(),
                    "options" to JSONObject().put("timezone", "UTC"),
                    "deliveries" to JSONArray(listOf(JSONObject().put("id", "home").put("label", "Home"))),
                ))
            }
            compose.waitForIdle()
            compose.onNodeWithContentDescription("New routine").performClick()
            compose.onNodeWithText("What should it do?").assertExists()
            compose.onNodeWithText("Use goal review", substring = true).assertDoesNotExist()
        } finally {
            model.endFixture()
            Hosts(application).remove(host.name)
            application.deleteSharedPreferences("agent-goals")
        }
    }

    @Test fun completedLegacyGoalDoesNotRestoreNameBasedRoutineHint() {
        val application = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val host = fixtureHost("mac")
        seedLegacyGoal(application, host, "mac/lab/coder", complete = true)
        val model = fixtureModel()
        val agent = Agent("mac", "lab/coder", "hermes", listOf("routines"), canManageRoutines = true)
        try {
            model.agents.add(agent)
            model.routines.lists[agent.address] = RoutineList(items = listOf(
                RoutineSummary("r-1", "1", "Goal review", RoutineSchedule.Interval(60), true, "Existing report", "Home", true, null, null, null),
            ))
            compose.setContent {
                EnclosTheme(dark = false) { AgentScreen(model, agent.address, {}, {}, {}, {}, {}) }
            }
            compose.onNodeWithText("Goal review is still enabled", substring = true).assertDoesNotExist()
        } finally {
            model.endFixture()
            Hosts(application).remove(host.name)
            application.deleteSharedPreferences("agent-goals")
        }
    }
}
