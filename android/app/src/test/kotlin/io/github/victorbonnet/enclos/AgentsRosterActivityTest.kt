package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.click
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1000dp")
class AgentsRosterActivityTest {
    @get:Rule val compose = createComposeRule()

    private data class ListedAgent(val host: String, val name: String, val label: String)

    private val labLead = ListedAgent("fixture-east", "lab/lead", "East Lab Lead")
    private val labHelper = ListedAgent("fixture-east", "lab/helper", "East Lab Helper")
    private val workLead = ListedAgent("fixture-east", "work/lead", "East Work Lead")
    private val otherLead = ListedAgent("fixture-west", "lab/lead", "West Lab Lead")
    private val roster = listOf(labLead, labHelper, workLead, otherLead)

    // The pager can keep the neighbouring list composed. Scope merged semantics
    // to the vertical list at the settled page's left edge.
    private val onAgentsPage = hasAnyAncestor(
        hasScrollToIndexAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
            SemanticsMatcher("settled page") {
                val bounds = it.boundsInRoot
                bounds.left in -1f..1f && bounds.width > 0f
            },
    )

    private fun workingOnly() = compose.onNode(
        onAgentsPage and hasText("Working only") and
            SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch),
    )

    private fun assertRoster(total: String, vararg visible: ListedAgent) {
        compose.onNode(onAgentsPage and hasContentDescription(total)).assertExists()
        roster.forEach { agent ->
            val row = SemanticsMatcher("agent row opening ${agent.host}/${agent.name}") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open ${agent.label}"
            }
            compose.onAllNodes(onAgentsPage and row and hasText(agent.label))
                .assertCountEquals(if (agent in visible) 1 else 0)
        }
    }

    private fun AppModel.deliver(host: String, frame: JSONObject) {
        compose.runOnIdle { receive(host, frame) }
        compose.waitForIdle()
    }

    private fun AppModel.listAgents(host: String, vararg agents: ListedAgent) {
        val entries = JSONArray()
        agents.forEach { agent ->
            entries.put(JSONObject().put("agent", agent.name).put("display_name", agent.label))
        }
        deliver(host, JSONObject().put("type", "agents.list").put("agents", entries))
    }

    private fun AppModel.reportActivity(agent: ListedAgent, vararg doing: JSONObject) {
        deliver(
            agent.host,
            JSONObject().put("type", "agent.activity").put("agent", agent.name)
                .put("doing", JSONArray(doing.toList())).put("since", 1_700_000_000L),
        )
    }

    @Test
    fun agents_tab_tracks_roster_and_working_activity_through_bridge_frames() {
        val model = fixtureModel()
        try {
            listOf(labLead.host, otherLead.host).forEach { host ->
                model.paired.add(fixtureHost(host))
                FakeBridge().attach(model, host, files = false)
            }
            compose.setContent { EnclosTheme(dark = false) { Screens(model) { _, _ -> } } }
            compose.onNodeWithContentDescription("Agents").performClick()
            compose.waitForIdle()
            compose.onNodeWithContentDescription("Search sandboxes and agents").assertExists()

            model.listAgents(otherLead.host)
            assertRoster("0 agents total")
            model.listAgents(otherLead.host, otherLead)
            assertRoster("1 agent total", otherLead)
            model.listAgents(otherLead.host)
            assertRoster("0 agents total")
            model.listAgents(otherLead.host, otherLead)
            assertRoster("1 agent total", otherLead)
            model.listAgents(labLead.host, labHelper, workLead, labLead)
            assertRoster("4 agents total", labLead, labHelper, workLead, otherLead)

            val task = JSONObject().put("kind", "task").put("task", "fixture-task")
            val routine = JSONObject().put("kind", "routine").put("routine", "fixture-routine")
            model.reportActivity(labLead, task)
            model.reportActivity(workLead, routine)
            workingOnly().assertIsOff().performClick()
            workingOnly().assertIsOn()
            assertRoster("4 agents total", labLead, workLead)

            model.reportActivity(labLead)
            assertRoster("4 agents total", workLead)
            model.reportActivity(labLead, task)
            assertRoster("4 agents total", labLead, workLead)

            // Lab Lead stays listed, so its disappearance tests activity reset.
            model.listAgents(labLead.host, labLead, labHelper)
            assertRoster("3 agents total")
            compose.onNode(onAgentsPage and hasText("No agents working")).assertExists()

            model.reportActivity(workLead, routine)
            assertRoster("3 agents total")
            model.reportActivity(labLead, task)
            workingOnly().assertIsOn()
            assertRoster("3 agents total", labLead)
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun current_tasks_require_live_activity_capability_and_exact_ongoing_retained_tasks() {
        val model = fixtureModel()
        try {
            val agent = Agent(labLead.host, labLead.name, "hermes", listOf("tasks"))
            FakeBridge().attach(model, agent.host)
            val queued = AgentTask(agent.host, "queued", "Queue the build", agent.name, null, null, TaskState.Queued, 1, null)
            val running = queued.copy(id = "running", state = TaskState.Running)
            val blocked = queued.copy(id = "blocked", state = TaskState.Blocked)
            val retained = listOf(
                queued, running, blocked,
                queued.copy(id = "done", state = TaskState.Done),
                queued.copy(id = "wrong-host", host = otherLead.host),
                queued.copy(id = "wrong-sandbox", assignee = workLead.name),
                queued.copy(id = "wrong-agent", assignee = labHelper.name),
            )
            retained.forEach(model.tasks::received)

            fun task(id: String) = JSONObject().put("kind", "task").put("task", id)
            model.reportActivity(labLead, JSONObject().put("kind", "future-kind").put("task", queued.id))
            assertEquals(emptyList<AgentTask>(), model.currentTasks(agent))
            model.reportActivity(labLead, task("unretained"), task("done"), task("wrong-host"), task("wrong-sandbox"), task("wrong-agent"))
            assertEquals(emptyList<AgentTask>(), model.currentTasks(agent))
            model.reportActivity(labLead, task("running"), task("blocked"), task("running"), task("queued"), task("unretained"))
            assertEquals(listOf(running, blocked, queued), model.currentTasks(agent))
            assertEquals(emptyList<AgentTask>(), model.currentTasks(agent.copy(capabilities = emptyList())))
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun current_task_and_agent_taps_are_distinct_and_ending_or_offline_collapses() {
        val model = fixtureModel()
        try {
            val agent = Agent(labLead.host, labLead.name, "hermes", listOf("tasks"), displayName = labLead.label)
            val task = AgentTask(agent.host, "t-1", "Check the build", agent.name, null, null, TaskState.Running, 1, null)
            val bridge = FakeBridge()
            bridge.attach(model, agent.host)
            model.paired.add(fixtureHost(agent.host))
            model.agents.add(agent)
            model.tasks.received(task)
            val report = JSONObject().put("kind", "task").put("task", task.id)
            val show = "Show current tasks for ${agent.label}"
            val hide = "Hide current tasks for ${agent.label}"
            var openedAgent: String? = null
            compose.setContent {
                EnclosTheme(dark = false) {
                    AgentsScreen(model, "", { openedAgent = it }, {}, {}, {}, {})
                }
            }

            compose.onNodeWithContentDescription(show).assertDoesNotExist()
            model.reportActivity(labLead, JSONObject().put("kind", "task").put("task", "unknown"))
            compose.onNodeWithContentDescription(show).assertDoesNotExist()
            model.reportActivity(labLead, report)
            val button = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
            compose.onNodeWithContentDescription(show)
                .assert(button)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
                .assertWidthIsAtLeast(48.dp)
                .assertHeightIsAtLeast(48.dp)
                .performTouchInput { click() }
            compose.onNodeWithContentDescription(hide)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
            compose.onNodeWithText(task.title).assert(button).performTouchInput { click() }
            compose.runOnIdle {
                assertEquals(task.key, model.taskDetails.open)
                assertNull(openedAgent)
                model.taskDetails.close()
            }
            // Touch the row's title, outside the disclosure target.
            compose.onNodeWithText(agent.label, useUnmergedTree = true)
                .performTouchInput { click(Offset(4f, center.y)) }
            compose.runOnIdle {
                assertEquals(agent.address, openedAgent)
                assertNull(model.taskDetails.open)
                model.tasks.received(task.copy(state = TaskState.Done))
            }
            compose.onNodeWithText(task.title).assertDoesNotExist()
            compose.onNodeWithContentDescription(hide).assertDoesNotExist()
            compose.onNodeWithContentDescription(show).assertDoesNotExist()

            compose.runOnIdle { model.tasks.received(task) }
            compose.onNodeWithContentDescription(show).performClick()
            compose.onNodeWithText(task.title).assertExists()
            // Simulate an offline link even if activity and the retained task are still present.
            compose.runOnIdle { model.links[agent.host] = HostLink.Ended("fixture offline") }
            compose.onNodeWithText(task.title).assertDoesNotExist()
            compose.onNodeWithContentDescription(hide).assertDoesNotExist()
            compose.onNodeWithContentDescription(show).assertDoesNotExist()
            compose.runOnIdle {
                model.activities.ended(agent.host)
                bridge.attach(model, agent.host)
            }
            compose.onNodeWithContentDescription(show).assertDoesNotExist()
            model.reportActivity(labLead, report)
            compose.onNodeWithContentDescription(show).assertExists()
            compose.onNodeWithText(task.title).assertDoesNotExist()
        } finally {
            model.endFixture()
        }
    }

}
