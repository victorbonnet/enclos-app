package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.robolectric.RuntimeEnvironment
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Rule
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class CurrentTasksScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val host = "enclos-org"
    private val engineer = Agent(host, "org/engineer", "hermes", listOf("tasks"), displayName = "Engineer")
    private val designer = Agent(host, "org/designer", "hermes", listOf("tasks"), displayName = "Designer")
    private val engineerHome = Conversation(host, engineer.name, "home.org.engineer", home = true)
    private val conversation = Conversation(host, engineer.name, "c-release", title = "Release checks")
    private val now = System.currentTimeMillis() / 1000
    private val running = AgentTask(host, "release", "Check the release build", engineer.name, null, conversation.id, TaskState.Running, now - 480, null)
    private val done = running.copy(id = "notes", title = "Update the release notes", state = TaskState.Done, conversation = null)

    private fun report(model: AppModel, agent: Agent, vararg tasks: AgentTask) {
        tasks.forEach(model.tasks::received)
        model.activities.received(host, JSONObject().put("agent", agent.name).put("since", now - 480)
            .put("doing", JSONArray(tasks.map { JSONObject().put("kind", "task").put("task", it.id) })))
    }

    private fun fixture() = fixtureModel().also { model ->
        model.paired.add(fixtureHost(host))
        FakeBridge().attach(model, host)
        model.agents.addAll(listOf(engineer, designer))
        model.recentUsage[host] = RecentUsage(
            agents = listOf(engineer, designer).associate { agent ->
                agent.name to AgentUsage(agent.name, UsageTotal(120, Tokens(input = 1240000, output = 10000)))
            },
            at = now,
        )
        val designerHome = Conversation(host, designer.name, "home.org.designer", home = true)
        model.conversations.addAll(listOf(engineerHome, designerHome, conversation))
        model.lines[engineerHome.id] = listOf(Line(1, "agent", "The release candidate is ready.", "reply", now - 2400))
        model.lines[designerHome.id] = listOf(Line(1, "agent", "The review frames are ready.", "reply", now - 900))
        model.lines[conversation.id] = listOf(
            Line(1, "person", "How is the release looking?", "reply", now - 3600),
            Line(2, "agent", "", "task_event", now - 2800,
                taskEvent = TaskEvent(done.id, done.title, done.assignee, TaskEventKind.Done, TaskState.Done)),
            Line(3, "agent", "The notes are ready. I am checking the build.", "reply", now - 2500),
        )
        model.conversations.forEach { model.markRead(it.id) }
        val request = OpenItem(host, "q-1", "question", designer.name, designerHome.id, "Use the smaller icon?", now - 600, expired = false)
        model.needsYou.items[request.key] = request
        model.tasks.received(done)
        report(model, engineer, running)
    }

    private fun capture(file: File) {
        compose.waitForIdle()
        compose.onRoot().captureRoboImage(file.path)
    }

    @Test fun inbox() {
        val model = fixture()
        try {
            model.steps[engineerHome.id] = listOf(Step("step-engineer", "build", null))
            val file = compose.drawn("current-tasks-inbox", Look(Phone.Small, false)) { Screens(model) { _, _ -> } }
            compose.onNodeWithText(running.title).assertDoesNotExist()
            compose.onNodeWithText("The release candidate is ready.", useUnmergedTree = true).assertIsDisplayed()
            compose.onNode(hasText("The release candidate is ready.") and hasText("working")).assertIsDisplayed()
            compose.onNodeWithText("build", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithText("working on a task").assertDoesNotExist()
            compose.onNodeWithText("Needs you").assertExists()
            compose.onNodeWithText("Release checks").performSemanticsAction(SemanticsActions.OnClick) {
                assertTrue(it())
            }
            compose.onNodeWithText(done.title).assertExists()
            compose.onNodeWithText("Open task").assertExists()
            capture(File(file.parentFile, "current-tasks-inbox-history.png"))
        } finally {
            model.endFixture()
        }
    }

    @Test fun agentsLightClosedAndOpen() = agents(Look(Phone.Small, false))

    @Test fun agentsDarkLargeText() = agents(Look(Phone.Narrow, true, 1.3f), multi = true)

    private fun assertDisclosureAtRest(description: String) {
        val disclosure = compose.onNodeWithContentDescription(description).assertIsDisplayed().fetchSemanticsNode()
        assertTrue("The disclosure must be unfocused at capture", disclosure.config.getOrNull(SemanticsProperties.Focused) != true)
    }

    private fun agents(look: Look, multi: Boolean = false) {
        val model = fixture()
        val second = running.copy(
            id = "follow-up",
            title = "Compare reconnect behavior across Android versions and document the retry results",
            state = TaskState.Blocked,
            conversation = null,
        )
        try {
            if (multi) report(model, engineer, running, second)
            val folder = screenshotFolder()
            assumeTrue("run through `just screenshots`", folder != null)
            val output = File(folder, "current-tasks-agents").apply { mkdirs() }
            RuntimeEnvironment.setQualifiers("+${look.phone.qualifiers}")
            RuntimeEnvironment.setFontScale(look.fontScale)
            compose.setContent { EnclosTheme(dark = look.dark) { Screens(model) { _, _ -> } } }
            compose.onNodeWithContentDescription("Agents").performSemanticsAction(SemanticsActions.OnClick) {
                assertTrue(it())
            }
            val count = compose.onNodeWithContentDescription("2 agents total").assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            val pill = compose.onNodeWithContentDescription("1 working, agents shown at work").assertIsDisplayed()
                .fetchSemanticsNode().boundsInRoot
            val gap = pill.top - count.bottom
            println("Agents header ${look.name}: count=$count, pill=$pill, gap=${with(compose.density) { gap.toDp() }}")
            assertTrue("The count must stack above the pill", count.left < pill.right && pill.left < count.right)
            assertTrue("The count must be at least 4 dp above the working pill: $gap px",
                gap >= with(compose.density) { 4.dp.roundToPx() })
            compose.onNodeWithContentDescription("Show current tasks for Engineer").assertExists()
            if (!multi) {
                assertDisclosureAtRest("Show current tasks for Engineer")
                capture(File(output, "agents-closed-${look.name}.png"))
            }
            // Semantics click expands without injecting a pointer press or requesting focus.
            compose.onNodeWithContentDescription("Show current tasks for Engineer")
                .performSemanticsAction(SemanticsActions.OnClick) { assertTrue(it()) }
            compose.onNodeWithText(running.title).assertExists()
            if (multi) {
                compose.onNodeWithText(second.title).performScrollTo()
                // Clear the floating search bar so the capture includes the last title line.
                val scroll = with(compose.density) { 104.dp.toPx() }
                compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
                    .performSemanticsAction(SemanticsActions.ScrollBy) {
                        assertTrue(it(0f, scroll))
                    }
                for (task in listOf(second, running)) {
                    compose.onNodeWithText(task.state.wire, useUnmergedTree = true).assertIsDisplayed()
                    val layouts = mutableListOf<TextLayoutResult>()
                    compose.onNodeWithText(task.title, useUnmergedTree = true)
                        .assertIsDisplayed()
                        .performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                            assertTrue(it(layouts))
                        }
                    val layout = layouts.single()
                    assertTrue(
                        "Full title must fit at ${look.fontScale}x: ${task.title}",
                        !layout.hasVisualOverflow && (0 until layout.lineCount).none(layout::isLineEllipsized),
                    )
                }
            }
            assertDisclosureAtRest("Hide current tasks for Engineer")
            capture(File(output, "agents-open-${look.name}.png"))
            val selected = if (multi) second else running
            compose.onNodeWithText(selected.title).performTouchInput { click() }
            compose.runOnIdle { assertEquals(selected.key, model.taskDetails.open) }
        } finally {
            model.endFixture()
        }
    }
}
