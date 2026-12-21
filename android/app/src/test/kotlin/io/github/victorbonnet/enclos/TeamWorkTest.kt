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
        for (route in listOf(Route.TeamWork(), Route.TeamWork("host/lab"))) {
            assertEquals(route, Route.restore(route.save()))
            val agent = Route.AgentPage("host/lab/lead", fromWork = route)
            assertEquals(route, Route.restore(agent.save()).up)
        }
        assertEquals(Route.SandboxPage("host/lab"), Route.TeamWork("host/lab").up)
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

    @Test fun selector_scopes_identical_names_and_ids_across_hosts_and_remembers_the_choice() {
        val model = fixtureModel()
        try {
            for (host in listOf("host", "studio")) {
                model.paired.add(fixtureHost(host))
                FakeBridge().attach(model, host)
                model.agents.add(Agent(host, "lab/builder", "fixture", listOf("tasks")))
                model.tasks.received(task("a").copy(host = host, title = "Build on $host"))
            }
            model.agents.add(Agent("host", "other/lead", "fixture", listOf("tasks")))
            model.tasks.received(task("other").copy(assignee = "other/lead", state = TaskState.Done))
            val request = OpenItem("host", "q", "question", "lab/builder", "chat", "Choose a date", 12,
                expired = false, version = "1")
            model.needsYou.items[request.key] = request
            compose.setContent { EnclosTheme(dark = false) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("lab · host").assertIsDisplayed()
            compose.onNodeWithText("lab · studio").assertIsDisplayed()
            compose.onNodeWithText("All sandboxes").performClick()
            compose.onNode(hasText("lab · studio") and hasClickAction()).performClick()
            compose.onNodeWithText("Build on studio").assertIsDisplayed()
            compose.onNodeWithText("Build on host").assertDoesNotExist()
            compose.onNodeWithText("Needs you").assertDoesNotExist()
            compose.onNodeWithText("Recently ended (1)").assertDoesNotExist()
            compose.runOnIdle {
                val restored = fixtureModel()
                try { assertEquals("studio/lab", restored.workSandbox.value) } finally { restored.endFixture() }
            }
            compose.onNodeWithText("lab · studio").performClick()
            compose.onNodeWithText("All sandboxes").performClick()
            compose.onNodeWithText("Needs you").assertIsDisplayed()
            compose.onNodeWithText("Build on host").assertIsDisplayed()
            compose.runOnIdle { assertNull(model.workSandbox.value) }
        } finally { model.endFixture() }
    }

    @Test fun switching_teams_from_a_parent_resets_drill_down_and_scopes_history_and_activity() {
        val model = fixtureModel()
        try {
            model.paired.add(fixtureHost("host"))
            FakeBridge().attach(model, "host")
            model.agents.add(Agent("host", "lab/builder", "fixture", listOf("tasks")))
            model.agents.add(Agent("host", "docs/editor", "fixture", listOf("tasks")))
            model.agents.add(Agent("host", "lab/helper", "other", listOf("activity")))
            model.activities.received("host", JSONObject("""{"agent":"lab/helper","doing":[{"kind":"answering","conversation":"c"}]}"""))
            model.tasks.load(listOf(task("Parent"), task("Child", "Parent"),
                task("Old build").copy(state = TaskState.Done),
                task("Publish").copy(assignee = "docs/editor", state = TaskState.Done)))
            compose.setContent { EnclosTheme(dark = true) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("Parent").performClick()
            compose.onNodeWithText("Child").assertIsDisplayed()
            compose.onNodeWithText("All sandboxes").performClick()
            compose.onNodeWithText("docs · host").performClick()
            compose.onNodeWithText("Child").assertDoesNotExist()
            compose.onNodeWithText("Live activity").assertDoesNotExist()
            compose.onNodeWithText("Recently ended (1)").performClick()
            compose.onNodeWithText("Publish").assertIsDisplayed()
            compose.onNodeWithText("Old build").assertDoesNotExist()
            compose.onNodeWithText("docs · host").performClick()
            compose.onNodeWithText("All sandboxes").performClick()
            compose.onNodeWithText("Parent").assertIsDisplayed()
            compose.onNodeWithText("Recently ended (2)").assertIsDisplayed()
            compose.onNodeWithText("answering", substring = true).assertIsDisplayed()
        } finally { model.endFixture() }
    }

    @Test fun unavailable_selection_never_silently_displays_other_teams() {
        val model = fixtureModel()
        try {
            model.paired.add(fixtureHost("host"))
            model.agents.add(Agent("host", "lab/builder", "fixture", listOf("tasks")))
            model.tasks.received(task("Build"))
            model.selectWorkSandbox("host/gone")
            compose.setContent { EnclosTheme(dark = true) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("Sandbox unavailable").assertIsDisplayed()
            compose.onNodeWithText("Build").assertDoesNotExist()
            compose.onNodeWithText("gone · host").performClick()
            compose.onNodeWithText("All sandboxes").performClick()
            compose.onNodeWithText("Build").assertIsDisplayed()
        } finally { model.endFixture() }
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
            compose.onNodeWithText("answering", substring = true).performClick()
            compose.runOnIdle { assertEquals("host/lab/builder", opened) }
        } finally { model.endFixture() }
    }

    @Test fun rejected_initial_sync_keeps_cached_rows_stale_through_reconnect() {
        val model = fixtureModel()
        try {
            val host = fixtureHost("host")
            model.paired.add(host)
            model.agents.add(Agent("host", "lab/builder", "fixture", listOf("tasks")))
            val saved = task("Build")
            model.tasks.load(listOf(saved))
            val auth = message("authenticated", "person" to "fixture-person", "capabilities" to org.json.JSONArray())
            lateinit var bridge: FakeBridge
            model.connect(host) { bridge = FakeBridge(it).apply { rejectType = "sync" } }
            model.receive("host", auth)
            compose.setContent { EnclosTheme(dark = false) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("last known · running", substring = true).assertIsDisplayed()
            compose.runOnIdle {
                assertFalse(model.connected("host"))
                assertFalse(model.tasks.isSyncing("host"))
                assertEquals(1, bridge.closes.get())
                model.connect(host) { bridge = FakeBridge(it) }
                model.receive("host", auth)
                assertEquals(1, bridge.ofType("sync").size)
            }
            compose.onNodeWithText("last known · running", substring = true).assertIsDisplayed()
            compose.runOnIdle {
                model.tasks.received(saved)
                model.receive("host", message("synced", "seq" to 0))
            }
            compose.onNodeWithText("Build").assertIsDisplayed()
            compose.onNodeWithText("last known", substring = true).assertDoesNotExist()
        } finally { model.endFixture() }
    }

    @Test fun overlapping_decision_refreshes_mark_tasks_last_known_until_both_finish() {
        val model = fixtureModel()
        try {
            val bridge = FakeBridge()
            bridge.attach(model, "host")
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")["host"] = setOf(HELD_TASK_DECISIONS)
            model.paired.add(fixtureHost("host"))
            model.agents.add(Agent("host", "lab/builder", "fixture", listOf("tasks")))
            model.tasks.received(task("Build"))
            compose.setContent { EnclosTheme(dark = false) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("last known", substring = true).assertDoesNotExist()
            compose.runOnIdle {
                for (agent in listOf("lab/builder", "lab/lead")) {
                    model.refreshDecision(OpenItem("host", "id", "held_task", agent, "chat", "Review", 12,
                        expired = false, version = "1"))
                }
                assertEquals(2, bridge.ofType("sync").size)
            }
            compose.onNodeWithText("last known · running", substring = true).assertIsDisplayed()
            compose.runOnIdle { model.receive("host", message("synced", "seq" to 0)) }
            compose.onNodeWithText("last known · running", substring = true).assertIsDisplayed()
            compose.runOnIdle { model.receive("host", message("synced", "seq" to 0)) }
            compose.onNodeWithText("Build").assertIsDisplayed()
            compose.onNodeWithText("last known", substring = true).assertDoesNotExist()
        } finally { model.endFixture() }
    }

    @Test fun connection_and_sync_do_not_prove_a_complete_board() {
        val model = fixtureModel()
        try {
            model.paired.add(fixtureHost("host"))
            model.agents.add(Agent("host", "lab/builder", "fixture", listOf("tasks")))
            compose.setContent { EnclosTheme(dark = false) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("Task updates unavailable").assertIsDisplayed()
            compose.runOnIdle {
                FakeBridge().attach(model, "host")
                model.tasks.syncing("host")
            }
            compose.onNodeWithText("Checking for tasks…").assertIsDisplayed()
            compose.runOnIdle { model.tasks.synced("host") }
            compose.onNodeWithText("No active tasks to show").assertIsDisplayed()
            compose.onNodeWithText("Some may be missing.", substring = true).assertIsDisplayed()
            compose.runOnIdle {
                model.tasks.received(task("Build"))
                model.agents.add(Agent("host", "lab/lead", "other", listOf("tasks")))
            }
            compose.onNodeWithText("Build").assertIsDisplayed()
            compose.onNodeWithText("Some may be missing.", substring = true).assertIsDisplayed()
            compose.onNodeWithText("No active tasks to show").assertDoesNotExist()
            compose.runOnIdle { model.links["host"] = HostLink.Ended("private error") }
            compose.onNodeWithText("last known · running", substring = true).assertIsDisplayed()
            compose.onNodeWithText("private error", substring = true).assertDoesNotExist()
            compose.runOnIdle {
                val request = OpenItem("host", "q", "question", "lab/builder", "chat", "Choose a date", 12, expired = false, version = "1")
                model.needsYou.items[request.key] = request
                model.tasks.clear()
            }
            compose.onNodeWithText("Needs you").assertIsDisplayed()
            compose.onNodeWithText("Task updates unavailable").assertIsDisplayed()
        } finally { model.endFixture() }
    }

    @Test fun mixed_hosts_keep_available_work_and_separate_activity() {
        val model = fixtureModel()
        try {
            for (host in listOf("host", "studio")) {
                model.paired.add(fixtureHost(host))
                model.agents.add(Agent(host, "lab/builder", "fixture", listOf("tasks")))
            }
            FakeBridge().attach(model, "host")
            model.tasks.received(task("Build"))
            model.agents.add(Agent("studio", "lab/helper", "other", listOf("activity")))
            compose.setContent { EnclosTheme(dark = true) { TeamWorkScreen(model, {}, {}) } }
            compose.onNodeWithText("Build").assertIsDisplayed()
            compose.onNodeWithText("studio is disconnected.", substring = true).assertIsDisplayed()
            compose.onNodeWithText("Live activity unavailable").assertIsDisplayed()
            compose.runOnIdle { FakeBridge().attach(model, "studio") }
            compose.onNodeWithText("No live activity to show").assertIsDisplayed()
            compose.onNodeWithText("studio is disconnected.", substring = true).assertDoesNotExist()
        } finally { model.endFixture() }
    }
}
