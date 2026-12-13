package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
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
}
