package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h720dp")
class TeamWorkTest {
    @get:Rule val compose = createComposeRule()

    private fun task(id: String, parent: String? = null) =
        AgentTask("host", id, id, "lab/builder", "lab/lead", null, TaskState.Running, 12, null, parentId = parent)

    @Test fun explicit_parent_survives_restart_but_invalid_edges_do_not() {
        val child = task("part", "root")
        val wire = JSONObject().put("task", child.json())
        assertEquals(child, AgentTask.from("host", wire))
        assertEquals(child, AgentTask.kept(child.json().toString()))
        for (invalid in listOf(null, "part", 3, " ", "x".repeat(129))) {
            wire.getJSONObject("task").put("parent_id", invalid)
            assertNull(AgentTask.from("host", wire).parentId)
        }
        assertEquals(Route.TeamWork, Route.restore(Route.TeamWork.save()))
    }

    @Test fun only_same_sandbox_and_host_can_group_work_and_cycles_stay_reachable() {
        val root = task("root").copy(assignee = "lab/lead", state = TaskState.Done)
        val child = task("part", "root")
        val nested = task("nested", "part")
        val otherHost = child.copy(host = "elsewhere")
        val otherSandbox = child.copy(assignee = "elsewhere/builder")
        val a = task("a", "b")
        val b = task("b", "a")
        val work = TeamWork(listOf(root, child, nested, otherHost, otherSandbox, a, b, task("leaf", "b")))
        assertEquals(setOf(root, otherHost, otherSandbox, a, b), work.under(null).toSet())
        assertEquals(listOf(child), work.under(root.key))
        assertEquals(child.key, work.parent(nested.key))
        assertTrue(root.key in work.ongoing)
        assertEquals("leaf", work.under(b.key).single().id)
    }

    @Test fun parent_drills_into_children_and_the_existing_task_sheet() {
        val model = fixtureModel()
        try {
            model.paired.add(fixtureHost("host"))
            model.agents.add(Agent("host", "lab/builder", "hermes", listOf("tasks")))
            model.agents.add(Agent("host", "lab/lead", "hermes", listOf("tasks")))
            val child = task("Check layout", "Release")
            model.tasks.load(listOf(task("Release").copy(assignee = "lab/lead"), child,
                task("Build", "Release").copy(state = TaskState.Done)))
            compose.setContent { EnclosTheme(dark = false) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("Check layout").assertDoesNotExist()
            compose.onNodeWithText("1 of 2 subtasks done").assertIsDisplayed()
            compose.onNodeWithText("Release").performClick()
            compose.onNodeWithText("Check layout").performClick()
            compose.runOnIdle {
                assertEquals(child.key, model.taskDetails.open)
                model.taskDetails.close()
            }
            compose.onNodeWithContentDescription("Back").performClick()
            compose.onNodeWithText("Check layout").assertDoesNotExist()
        } finally { model.endFixture() }
    }

    @Test fun activity_only_agents_never_show_cached_tasks() {
        val model = fixtureModel()
        try {
            FakeBridge().attach(model, "host")
            model.paired.add(fixtureHost("host"))
            model.agents.add(Agent("host", "lab/builder", "openclaw", listOf("activity")))
            model.tasks.load(listOf(task("Old task")))
            model.activities.received("host", JSONObject("""{"agent":"lab/builder","doing":[{"kind":"answering","conversation":"c"}]}"""))
            var opened: String? = null
            compose.setContent { EnclosTheme(dark = true) { TeamWorkScreen(model, {}, { opened = it }) } }
            compose.onNodeWithText("Old task").assertDoesNotExist()
            compose.onNodeWithText("answering").performClick()
            compose.runOnIdle { assertEquals("host/lab/builder", opened) }
        } finally { model.endFixture() }
    }
}
