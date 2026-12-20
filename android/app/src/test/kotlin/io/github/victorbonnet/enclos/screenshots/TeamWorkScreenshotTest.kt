package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.*
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w390dp-h820dp-mdpi")
class TeamWorkScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun overview_and_subtasks() {
        val folder = screenshotFolder()
        assumeTrue(folder != null)
        val model = fixtureModel()
        try {
            val now = System.currentTimeMillis() / 1000
            model.paired.add(fixtureHost("studio"))
            FakeBridge().attach(model, "studio")
            for (name in listOf("Lead", "Builder", "Reviewer", "Writer", "Researcher")) {
                val caps = if (name == "Researcher") listOf("activity") else listOf("tasks")
                model.agents.add(Agent("studio", "lab/${name.lowercase()}", "fixture", caps, displayName = name))
            }
            model.activities.received("studio", org.json.JSONObject("""{"agent":"lab/researcher","doing":[{"kind":"answering","conversation":"c"}]}"""))
            val request = OpenItem("studio", "q", "question", "lab/lead", "chat", "Choose a release window", now - 60, expired = false, version = "1")
            model.needsYou.items[request.key] = request
            fun task(id: String, title: String, agent: String, state: TaskState, minutes: Int, parent: String? = null) =
                AgentTask("studio", id, title, "lab/$agent", null, null, state, now - minutes * 60, null, parentId = parent)
            model.tasks.load(listOf(
                task("a", "Ship the mobile update", "lead", TaskState.Running, 12),
                task("b", "Check the offline flow", "reviewer", TaskState.Running, 4, "a"),
                task("c", "Write release notes", "writer", TaskState.Queued, 8, "a"),
                task("d", "Build the release", "builder", TaskState.Done, 9, "a"),
                task("e", "Refresh the setup guide", "writer", TaskState.Running, 30),
                task("f", "Check the nightly build", "builder", TaskState.Done, 50),
            ))
            val sandbox = androidx.compose.runtime.mutableStateOf(true)
            compose.setContent {
                EnclosTheme(dark = false) {
                    Box(Modifier.fillMaxSize().background(palette.bg)) {
                        if (sandbox.value) {
                            SandboxScreen(model, "studio/lab", {}, {}, {}, {}, openWork = { sandbox.value = false })
                        } else TeamWorkScreen(model, {}, {})
                    }
                }
            }
            compose.onRoot().captureRoboImage(folder!!.resolve("team-shortcut.png").absolutePath)
            compose.onNodeWithText("Team work").performClick()
            compose.onNodeWithText("lab · studio").assertExists()
            compose.runOnIdle { model.selectWorkSandbox(null) }
            compose.runOnIdle {
                model.agents.add(Agent("studio", "docs/editor", "fixture", listOf("tasks"), displayName = "Editor"))
                model.tasks.received(task("a", "Publish the onboarding guide", "editor", TaskState.Running, 9)
                    .copy(assignee = "docs/editor"))
            }
            compose.onRoot().captureRoboImage(folder.resolve("team-grouped.png").absolutePath)
            compose.onNodeWithText("All sandboxes").performClick()
            compose.onNode(hasText("lab · studio") and hasClickAction()).performClick()
            compose.mainClock.advanceTimeBy(600)
            compose.onRoot().captureRoboImage(folder.resolve("team-filtered.png").absolutePath)
            compose.runOnIdle {
                model.selectWorkSandbox(null)
                model.agents.removeAll { it.name == "docs/editor" }
                model.tasks.removed("studio", "docs/editor", "a")
            }
            compose.onRoot().captureRoboImage(folder.resolve("team-work.png").absolutePath)
            compose.onNodeWithText("Ship the mobile update").performClick()
            compose.onRoot().captureRoboImage(folder.resolve("team-subtasks.png").absolutePath)
            compose.onNodeWithContentDescription("Back").performClick()
            compose.mainClock.advanceTimeBy(600)
            compose.runOnIdle {
                model.paired.add(fixtureHost("laptop"))
                model.agents.add(Agent("laptop", "lab/helper", "fixture", listOf("tasks")))
            }
            compose.onRoot().captureRoboImage(folder.resolve("team-mixed.png").absolutePath)
            compose.runOnIdle {
                model.agents.removeAll { it.host == "laptop" }
                model.paired.removeAll { it.name == "laptop" }
            }
            compose.runOnIdle {
                model.needsYou.items.clear()
                model.agents.removeAll { "activity" in it.capabilities }
                model.links["studio"] = HostLink.Ended("fixture")
            }
            compose.onRoot().captureRoboImage(folder.resolve("team-cached.png").absolutePath)
            compose.runOnIdle { model.tasks.clear() }
            compose.onRoot().captureRoboImage(folder.resolve("team-unavailable.png").absolutePath)
            compose.runOnIdle {
                model.links["studio"] = HostLink.Connected("fixture")
                model.tasks.syncing("studio")
            }
            compose.onRoot().captureRoboImage(folder.resolve("team-syncing.png").absolutePath)
            compose.runOnIdle { model.tasks.synced("studio") }
            compose.onRoot().captureRoboImage(folder.resolve("team-empty.png").absolutePath)
            compose.runOnIdle {
                model.agents.clear()
                model.agents.add(Agent("studio", "lab/writer", "fixture", listOf("activity")))
            }
            compose.onRoot().captureRoboImage(folder.resolve("team-activity.png").absolutePath)
        } finally { model.endFixture() }
    }
}
