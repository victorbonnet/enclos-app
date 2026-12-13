package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.Agent
import io.github.victorbonnet.enclos.AgentKey
import io.github.victorbonnet.enclos.AppModel
import io.github.victorbonnet.enclos.Attachment
import io.github.victorbonnet.enclos.Conversation
import io.github.victorbonnet.enclos.ConversationScreen
import io.github.victorbonnet.enclos.FakeBridge
import io.github.victorbonnet.enclos.HELD_TASK_FRAME
import io.github.victorbonnet.enclos.HeldTask
import io.github.victorbonnet.enclos.HeldTaskAsk
import io.github.victorbonnet.enclos.HoldStatus
import io.github.victorbonnet.enclos.Line
import io.github.victorbonnet.enclos.OpenItem
import io.github.victorbonnet.enclos.TaskSheet
import io.github.victorbonnet.enclos.endFixture
import io.github.victorbonnet.enclos.field
import io.github.victorbonnet.enclos.fixtureHost
import io.github.victorbonnet.enclos.fixtureModel
import io.github.victorbonnet.enclos.message
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class TeamHeldTaskScreenshotTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = System.currentTimeMillis() / 1000
    private val card = HeldTask(
        "studio", "lab/lead", "home.lab.lead", "t_1", "Review the reconnect changes",
        assignee = "Reviewer", reason = "The review is scheduled.", since = now - 7_300,
        resume = "", stateWire = "held", revision = 2, resumable = false,
    )
    private val intro = Line(
        2, "agent", "Held task: Review the reconnect changes\n" +
            "The review is scheduled.\nAssigned to Reviewer.\nThis task cannot be resumed from the app.",
        "notify", now - 7_300, heldTask = card.task,
    )
    private val row = OpenItem(
        card.host, card.task, "held_task", card.agent, card.conversation, card.reason,
        card.since, expired = false, version = "held:2", waitsOnTeam = true,
    )

    private fun fixture(): AppModel = fixtureModel().also { model ->
        model.paired.add(fixtureHost(card.host))
        FakeBridge().attach(model, card.host)
        model.agents.add(Agent(card.host, card.agent, "fixture", emptyList(), displayName = "Lead"))
        model.conversations.add(Conversation(card.host, card.agent, card.conversation, home = true))
        model.heldTasks.cards[card.key] = card
        model.lines[card.conversation] = listOf(
            Line(1, "person", "How is the reconnect fix going?", "reply", intro.time - 60),
            intro,
            Line(3, "agent", "The tests pass. The review is next.", "reply", now - 3_900),
        )
    }

    private fun AppModel.index(vararg rows: OpenItem) {
        needsYou.received(card.host, message(
            "open_items", "revision" to 1, "reset" to true, "complete" to true,
            "items" to JSONArray(rows.map(OpenItem::json)),
        ))
    }

    @Test fun only_the_compact_introduction_leaves_unread() {
        val model = fixture()
        try {
            model.needsYou.restore(listOf(row))
            assertEquals(2, model.unread(card.conversation))
            model.index(row)
            assertEquals(1, model.unread(card.conversation))
            val history = model.lines.getValue(card.conversation)
            val read = model.field<MutableMap<String, Long>>("lastRead")
            read[card.conversation] = intro.seq
            assertEquals(1, model.unread(card.conversation))
            read.clear()

            val mixed = listOf(
                intro.copy(text = intro.text + "\nI also sent the release notes."),
                intro.copy(text = " "),
                intro.copy(attachments = listOf(Attachment("file", "text/plain", "notes.txt", 5))),
                intro.copy(question = "q_1"),
                intro.copy(suggestedReplies = listOf("Tell me more")),
            )
            for (line in mixed) {
                model.lines[card.conversation] = history.map { if (it == intro) line else it }
                assertEquals(line.toString(), 2, model.unread(card.conversation))
            }
            model.lines[card.conversation] = history
            for (other in listOf(
                row.copy(host = "elsewhere"), row.copy(agent = "lab/other"), row.copy(id = "t_other"),
                row.copy(conversation = "other-home"), row.copy(version = "held:1"),
                row.copy(availability = "stale"), row.copy(availability = "unknown"),
                row.copy(expired = true), row.copy(since = row.since + 1),
                row.copy(ownershipUnknown = true),
                row.copy(waitsOnTeam = false), row.copy(waitsOnTeam = false, ownershipUnknown = true),
            )) {
                model.needsYou.items.clear()
                model.needsYou.items[other.key] = other
                assertEquals(other.toString(), 2, model.unread(card.conversation))
            }
            model.needsYou.items.clear()
            assertEquals(2, model.unread(card.conversation))
            model.needsYou.items[row.key] = row.copy(availability = "current")
            val snapshot = intro.copy(text = "A task is held. Open its card for details.")
            model.lines[card.conversation] = history.map { if (it == intro) snapshot else it }
            assertEquals(1, model.unread(card.conversation))
            val agentKey = AgentKey(card.host, card.agent)
            model.quietDecisions.statuses[agentKey] = HoldStatus("stale")
            assertEquals(2, model.unread(card.conversation))
            model.quietDecisions.statuses.remove(agentKey)
            model.heldTasks.cards[card.key] = card.copy(ask = HeldTaskAsk("Approve the changes?", "Review is paused."))
            assertEquals(2, model.unread(card.conversation))
            model.heldTasks.cards[card.key] = card
            model.needsYou.ended(card.host)
            assertEquals(2, model.unread(card.conversation))
        } finally {
            model.endFixture()
        }
    }

    @Test fun preview_skips_only_the_verified_compact_introduction() {
        val model = fixture()
        try {
            val home = model.conversations.single()
            val earlier = model.lines.getValue(home.id).first()
            model.lines[home.id] = listOf(earlier, intro)
            assertEquals(intro, model.conversationPreview(home))

            model.index(row)
            assertEquals(earlier, model.conversationPreview(home))
            model.lines[home.id] = listOf(intro)
            assertEquals(null, model.conversationPreview(home))

            val mixed = intro.copy(text = intro.text + "\nMore context.")
            model.lines[home.id] = listOf(mixed)
            assertEquals(mixed, model.conversationPreview(home))

            val repeated = intro.copy(seq = intro.seq + 1)
            model.lines[home.id] = listOf(intro, repeated)
            assertEquals(intro, model.conversationPreview(home))
            assertEquals(1, model.unread(home.id))

            model.needsYou.ended(card.host)
            assertEquals(repeated, model.conversationPreview(home))
        } finally {
            model.endFixture()
        }
    }

    @Test fun the_compact_line_opens_the_existing_held_task_sheet() {
        val model = fixture()
        try {
            val resumable = card.copy(resumable = true, resume = "Continue the review.")
            model.heldTasks.cards[card.key] = resumable
            model.lines[card.conversation] = listOf(intro.copy(
                text = "Held task: ${card.title}\n${card.reason}\nAssigned to Reviewer.\nResume: ${resumable.resume}",
            ))
            model.index(row)
            compose.setContent {
                EnclosTheme(dark = false) {
                    ConversationScreen(model, card.conversation) {}
                    TaskSheet(model) {}
                }
            }
            compose.onNodeWithText(card.title).assertExists()
            compose.onNodeWithText("Held · 2 hours ago · Waiting on Reviewer").assertExists()
            compose.onNodeWithText("on its own").assertDoesNotExist()
            compose.onNodeWithText("Resume task").assertDoesNotExist()
            compose.onNodeWithText(HELD_TASK_FRAME).assertDoesNotExist()
            compose.onNodeWithText("Open task").assertHasClickAction().performClick()
            compose.runOnIdle { assertEquals(resumable, model.taskDetails.held) }
            compose.onNodeWithText("Resume task").assertExists()
            compose.onNodeWithText("Resume: Continue the review.").assertExists()
            compose.onNodeWithText(card.reason).assertExists()
        } finally {
            model.endFixture()
        }
    }

    @Test fun mixed_content_keeps_its_bubble_with_fresh_team_ownership() {
        val model = fixture()
        try {
            model.index(row)
            compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, card.conversation) {} } }
            val mixedText = "I also sent the release notes."
            compose.runOnIdle {
                model.lines[card.conversation] = listOf(intro.copy(
                    text = mixedText,
                    attachments = listOf(Attachment("file", "text/plain", "notes.txt", 5)),
                ))
            }
            compose.onNodeWithText("Open task").assertDoesNotExist()
            compose.onNodeWithText("on its own").assertExists()
            compose.onNodeWithText(mixedText).assertExists()
            compose.onNodeWithText("notes.txt", substring = true).assertExists()
            compose.onNodeWithText("View task").assertExists()
        } finally {
            model.endFixture()
        }
    }

    @Test fun unknown_ownership_keeps_nonmatching_introduction_text_visible() {
        val model = fixture()
        try {
            val mixedText = "The review is waiting for a new time."
            model.lines[card.conversation] = listOf(intro.copy(text = mixedText))
            // No fresh indexed ownership: fail visible rather than replacing message content with the card.
            compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, card.conversation) {} } }

            compose.onNodeWithText(mixedText).assertExists()
            compose.onNodeWithText(card.reason).assertExists()
            compose.runOnIdle {
                model.index(row)
                model.needsYou.ended(card.host)
            }
            compose.waitForIdle()
            compose.onNodeWithText(mixedText).assertExists()
        } finally {
            model.endFixture()
        }
    }

    @Test fun fresh_team_owned_unlinked_hold_uses_compact_line_and_opens_sheet() {
        val model = fixture()
        try {
            model.lines[card.conversation] = listOf(Line(4, "agent", "Earlier", "reply", now - 60))
            model.index(row.copy(availability = "current"))
            model.quietDecisions.statuses[AgentKey(card.host, card.agent)] = HoldStatus("current")
            compose.setContent {
                EnclosTheme(dark = false) {
                    ConversationScreen(model, card.conversation) {}
                    TaskSheet(model) {}
                }
            }

            compose.onNodeWithText(card.title).assertExists()
            compose.onNodeWithText("Held · 2 hours ago · Waiting on Reviewer").assertExists()
            compose.onNodeWithText(HELD_TASK_FRAME).assertDoesNotExist()
            compose.onNodeWithText("Resume task").assertDoesNotExist()
            compose.onNodeWithText("Open task").assertHasClickAction().performClick()
            compose.runOnIdle { assertEquals(card, model.taskDetails.held) }
        } finally {
            model.endFixture()
        }
    }

    @Test fun stale_agent_status_keeps_unlinked_hold_in_full_card_fallback() {
        val model = fixture()
        try {
            model.lines[card.conversation] = listOf(Line(4, "agent", "Earlier", "reply", now - 60))
            model.index(row.copy(availability = "current"))
            model.quietDecisions.statuses[AgentKey(card.host, card.agent)] = HoldStatus("stale")
            compose.setContent {
                EnclosTheme(dark = false) {
                    ConversationScreen(model, card.conversation) {}
                    TaskSheet(model) {}
                }
            }

            compose.onNodeWithText("Resume task").assertDoesNotExist()
            compose.onNodeWithText("Held · 2 hours ago · Waiting on Reviewer").assertDoesNotExist()
            compose.onNodeWithText("Held task").assertExists()
            compose.onNodeWithText(card.title).assertExists()
        } finally {
            model.endFixture()
        }
    }

    @Test fun person_owned_held_card_replaces_nonmatching_introduction_text() {
        val model = fixture()
        try {
            val oldText = "The review is waiting for a new time."
            model.lines[card.conversation] = listOf(intro.copy(text = oldText))
            model.index(row.copy(waitsOnTeam = false))
            compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, card.conversation) {} } }

            compose.onNodeWithText(card.reason).assertExists()
            compose.onNodeWithText(oldText).assertDoesNotExist()
        } finally {
            model.endFixture()
        }
    }

    private fun draw(look: Look, compare: Boolean = false) {
        assumeTrue(screenshotFolder() != null)
        val model = fixture()
        try {
            compose.activityRule.scenario.onActivity { activity ->
                val bars = if (look.dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            }
            if (!compare) model.index(row)
            val first = compose.drawn("team-held", look) {
                // In the app, the navigation host paints the conversation background.
                Box(Modifier.fillMaxSize().background(palette.bg)) {
                    ConversationScreen(model, card.conversation) {}
                }
            }
            if (compare) {
                val before = ImageIO.read(first)
                compose.runOnIdle { model.index(row) }
                compose.waitForIdle()
                compose.onRoot().captureRoboImage(first.path)
                val after = ImageIO.read(first)
                val paired = BufferedImage(before.width + after.width, maxOf(before.height, after.height), BufferedImage.TYPE_INT_ARGB)
                paired.createGraphics().apply {
                    drawImage(before, 0, 0, null)
                    drawImage(after, before.width, 0, null)
                    dispose()
                }
                ImageIO.write(paired, "png", File(first.parentFile, "team-held-before-after.png"))
            }
        } finally {
            model.endFixture()
        }
    }

    @Test fun light() = draw(Look(Phone.Small, dark = false), compare = true)
    @Test fun dark() = draw(Look(Phone.Small, dark = true))
    @Test fun lightLargeFont() = draw(Look(Phone.Small, dark = false, fontScale = 1.3f))
    @Test fun darkLargeFont() = draw(Look(Phone.Small, dark = true, fontScale = 1.3f))
}
