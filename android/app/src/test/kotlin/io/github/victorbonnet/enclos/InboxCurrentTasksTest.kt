package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Inbox stays ordered by communication while an agent reports a current task. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w400dp-h1200dp")
class InboxCurrentTasksTest {
    @get:Rule val compose = createComposeRule()

    private val host = "enclos-org"

    private fun activityMessage(agent: String, vararg tasks: String) = JSONObject()
        .put("agent", agent)
        .put("since", 1_000L)
        .put("doing", JSONArray(tasks.map { JSONObject().put("kind", "task").put("task", it) }))

    private fun task(
        id: String,
        assignee: String = "org/pm",
        title: String = "Check Lyon forecast",
        conversation: String? = "c-weather",
        state: TaskState = TaskState.Running,
        since: Long = System.currentTimeMillis() / 1000 - 12 * 60,
    ) = AgentTask(
        host = host,
        id = id,
        title = title,
        assignee = assignee,
        askedBy = null,
        conversation = conversation,
        state = state,
        since = since,
        summary = null,
    )

    private fun baseModel(now: Long): AppModel {
        val model = fixtureModel()
        FakeBridge().attach(model, host)
        model.paired.add(fixtureHost(host))
        model.agents.addAll(
            listOf(
                Agent(host, "org/pm", "hermes", listOf("tasks"), displayName = "PM"),
                Agent(host, "org/designer", "hermes", listOf("tasks"), displayName = "Designer"),
                Agent(host, "org/engineer", "hermes", listOf("tasks"), displayName = "Engineer"),
            ),
        )
        fun addConv(c: Conversation, time: Long, text: String, unreadCount: Int = 0) {
            model.conversations.add(c)
            val lines = if (unreadCount > 0) {
                (1..unreadCount).map { i -> Line(i.toLong(), "agent", text, "reply", time - (unreadCount - i)) }
            } else {
                listOf(Line(1L, "agent", text, "reply", time))
            }
            model.lines[c.id] = lines
            if (unreadCount == 0) model.markRead(c.id)
        }
        addConv(Conversation(host, "org/designer", "home.org.designer", title = "Home", home = true), now - 30 * 60, "Mocks ready.")
        addConv(Conversation(host, "org/pm", "home.org.pm", title = "Home", home = true), now - 2 * 3600, "PM home preview.")
        addConv(Conversation(host, "org/pm", "c-reply", title = "Reply to one message"), now - 45 * 60, "Waiting on reply.", unreadCount = 2)
        addConv(Conversation(host, "org/pm", "c-extra-1", title = "Extra 1"), now - 46 * 60, "Extra 1 line.")
        addConv(Conversation(host, "org/pm", "c-extra-2", title = "Extra 2"), now - 47 * 60, "Extra 2 line.")
        addConv(Conversation(host, "org/pm", "c-extra-3", title = "Extra 3"), now - 48 * 60, "Extra 3 line.")
        addConv(Conversation(host, "org/pm", "c-extra-4", title = "Extra 4"), now - 49 * 60, "Extra 4 line.")
        addConv(Conversation(host, "org/pm", "c-extra-5", title = "Extra 5"), now - 50 * 60, "Extra 5 line.")
        addConv(Conversation(host, "org/pm", "c-weather", title = "Weather in Lyon"), now - 26 * 3600, "Light rain tomorrow.", unreadCount = 0)
        addConv(Conversation(host, "org/engineer", "home.org.engineer", title = "Home", home = true), now - 3 * 3600, "Build green.")
        return model
    }

    private fun topOf(text: String): Float =
        compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top

    @Test
    fun live_task_overrides_stopped_only_while_the_agent_reports_it() {
        val model = baseModel(System.currentTimeMillis() / 1000)
        try {
            model.pause.states[host] = HostPauseState(
                false, false, null, null, null, 1,
                mapOf("org" to SandboxPauseRow("org", paused = false, state = "stopped")),
            )
            model.tasks.received(task("t1"))
            model.activities.received(host, activityMessage("org/pm", "t1"))
            compose.setContent { EnclosTheme(dark = false) { AgentsScreen(model, "PM", {}, {}, {}, {}, {}) } }
            compose.onNodeWithText("working on a task").assertExists()
            compose.onNodeWithContentDescription("Show current tasks for PM").performClick()
            compose.onNodeWithText("Check Lyon forecast").assertExists()

            compose.runOnIdle { model.activities.received(host, activityMessage("org/pm")) }
            compose.onNodeWithText("stopped").assertExists()
            compose.onNodeWithText("Check Lyon forecast").assertDoesNotExist()
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun current_task_neither_promotes_nor_unfolds_its_conversation_and_history_still_opens() {
        val now = System.currentTimeMillis() / 1000
        val model = baseModel(now)
        try {
            var opened by mutableStateOf<String?>(null)
            val historyTask = task("t-history", title = "Publish advisory", conversation = null, state = TaskState.Done)
            val history = TaskEvent(historyTask.id, historyTask.title, historyTask.assignee, TaskEventKind.Done, TaskState.Done)
            model.tasks.received(historyTask)
            model.lines["c-weather"] = model.lines.getValue("c-weather") +
                Line(2L, "agent", "", "task_event", now - 26 * 3600, taskEvent = history)
            compose.setContent {
                EnclosTheme(dark = false) {
                    val id = opened
                    if (id != null) {
                        ConversationScreen(model, id) { opened = null }
                    } else {
                        InboxScreen(
                            model = model,
                            query = "",
                            unreadOnly = false,
                            archivedOnly = false,
                            open = { opened = it },
                            start = {},
                            openAgent = {},
                            openRoutines = {},
                            pair = {},
                            openApproval = {},
                        )
                    }
                }
            }
            compose.waitForIdle()

            // Before any task starts, the agent rows follow message recency.
            assertTrue(topOf("Designer") < topOf("PM"))
            assertTrue(topOf("PM") < topOf("Engineer"))
            compose.onNodeWithText("2 more conversations").assertExists()
            compose.onNodeWithText("Build green.").assertExists() // ordinary no-task Home control

            // Keep the running task in PM's folded conversation.
            val running = task("t1", since = now - 12 * 60)
            model.tasks.received(running)
            model.activities.received(host, activityMessage(running.assignee, running.id))
            val engineerTask = task("t-engineer", assignee = "org/engineer", title = "Review the build", conversation = null)
            model.tasks.received(engineerTask)
            model.activities.received(host, activityMessage(engineerTask.assignee, engineerTask.id))
            model.activities.received(
                host,
                JSONObject().put("agent", "org/designer").put("since", now)
                    .put("doing", JSONArray(listOf(JSONObject().put("kind", "routine").put("routine", "daily")))),
            )
            compose.onNodeWithText("running a routine").assertDoesNotExist()
            compose.onNodeWithText("Build green.").assertExists()
            compose.onNodeWithText("working on a task").assertDoesNotExist()

            model.steps["home.org.engineer"] = listOf(Step("step-engineer", "build", null))
            model.steps["home.org.designer"] = listOf(Step("step-home", "terminal", null))
            compose.waitForIdle()

            assertEquals(engineerTask, model.activeTask("$host/org/engineer"))
            assertNull(model.activeTask("$host/org/designer"))
            compose.onNodeWithText("terminal", useUnmergedTree = true).assertDoesNotExist()
            compose.onNode(hasText("Designer") and hasText("Mocks ready.") and hasText("working")).assertExists()
            compose.onNode(hasText("Build green.") and hasText("working")).assertExists()
            compose.onNodeWithText("build", useUnmergedTree = true).assertDoesNotExist()
            assertTrue(topOf("Designer") < topOf("PM"))
            assertTrue(topOf("PM") < topOf("Engineer"))
            compose.onNodeWithText(engineerTask.title).assertDoesNotExist()
            compose.onNodeWithText(running.title).assertDoesNotExist()
            compose.onNodeWithText("Weather in Lyon").assertDoesNotExist()
            compose.onNodeWithText("2 more conversations").assertExists()
            // The same active task with an empty Home still shows the live tool as on main.
            compose.runOnIdle { model.lines.remove("home.org.engineer") }
            compose.onNodeWithText("Build green.").assertDoesNotExist()
            compose.onNode(hasText("Engineer") and hasText("working") and hasText("build")).assertExists()
            compose.runOnIdle { model.steps.remove("home.org.engineer") }
            compose.onNode(hasText("Engineer") and hasText("working") and
                hasText("Routines and the agent's notices come here.")).assertExists()
            compose.onNodeWithText("2 more conversations").performClick()
            compose.onNodeWithText("Weather in Lyon").performClick()
            compose.onNodeWithText("Light rain tomorrow.").assertExists()
            compose.onNodeWithText(historyTask.title).assertExists()
            compose.onNodeWithText("Open task").performClick()
            compose.runOnIdle { assertEquals(historyTask.key, model.taskDetails.open) }
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun needs_you_stays_first_and_groups_keep_recency_order() {
        val now = System.currentTimeMillis() / 1000
        val model = baseModel(now)
        try {
            // Needs you item for Designer.
            val req = JSONObject()
                .put("id", "q-1")
                .put("kind", "question")
                .put("agent", "org/designer")
                .put("conversation", "home.org.designer")
                .put("summary", "Approve the palette?")
                .put("since", now - 60)
                .put("expired", false)
            model.needsYou.received(
                host,
                JSONObject().put("revision", 1L).put("reset", true).put("complete", true).put("items", JSONArray(listOf(req))),
            )

            // Two groups: Newer group (5 min) and Team standup (1 h).
            val newerGroup = Conversation(host, "org", "g-newer", title = "Newer group", members = listOf("org/pm", "org/designer"))
            val standup = Conversation(host, "org", "g-standup", title = "Team standup", members = listOf("org/pm", "org/engineer"))
            model.conversations.addAll(listOf(newerGroup, standup))
            model.lines[newerGroup.id] = listOf(Line(1L, "agent", "Latest update.", "reply", now - 5 * 60))
            model.lines[standup.id] = listOf(Line(1L, "agent", "Standup notes.", "reply", now - 3600))
            model.markRead(newerGroup.id)
            model.markRead(standup.id)

            // PM runs a task asked in the group Team standup.
            val groupTask = task("t-g", title = "Draft agenda", conversation = standup.id, state = TaskState.Running, since = now - 60)
            model.tasks.received(groupTask)
            model.activities.received(host, activityMessage("org/pm", "t-g"))

            compose.setContent {
                EnclosTheme(dark = false) {
                    InboxScreen(
                        model = model,
                        query = "",
                        unreadOnly = false,
                        archivedOnly = false,
                        open = {},
                        start = {},
                        openAgent = {},
                        openRoutines = {},
                        pair = {},
                        openApproval = {},
                    )
                }
            }
            compose.waitForIdle()

            // Needs you above Groups above Agents.
            assertTrue(topOf("Needs you") < topOf("Groups"))
            assertTrue(topOf("Groups") < topOf("Agents"))
            // The row names the request's kind before its summary (approved design #392, image 01).
            assertTrue(topOf("enclos-org · Question · Approve the palette?") < topOf("Groups"))
            // Both sections keep message recency order.
            assertTrue(topOf("Newer group") < topOf("Team standup"))
            val agentsTop = topOf("Agents")
            val designerInAgents = compose.onAllNodesWithText("Designer").fetchSemanticsNodes()
                .single { it.boundsInRoot.top > agentsTop }.boundsInRoot.top
            assertTrue(designerInAgents < topOf("PM"))
        } finally {
            model.endFixture()
        }
    }

    @Test
    fun search_keeps_todays_order_while_a_task_is_running() {
        val now = System.currentTimeMillis() / 1000
        val model = baseModel(now)
        try {
            val running = task("t1", title = "Check Lyon forecast", conversation = "c-weather", state = TaskState.Running, since = now - 12 * 60)
            model.tasks.received(running)
            model.activities.received(host, activityMessage("org/pm", "t1"))

            compose.setContent {
                EnclosTheme(dark = false) {
                    InboxScreen(
                        model = model,
                        query = "Home",
                        unreadOnly = false,
                        archivedOnly = false,
                        open = {},
                        start = {},
                        openAgent = {},
                        openRoutines = {},
                        pair = {},
                        openApproval = {},
                    )
                }
            }
            compose.waitUntil(5_000L) {
                compose.onAllNodesWithText("Designer").fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitForIdle()

            assertTrue(topOf("Designer") < topOf("PM"))
            assertTrue(topOf("PM") < topOf("Engineer"))
            assertTrue(compose.onAllNodesWithText("Check Lyon forecast").fetchSemanticsNodes().isEmpty())
        } finally {
            model.endFixture()
        }
    }
}
