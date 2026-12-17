package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import io.github.victorbonnet.enclos.*
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "w360dp-h640dp-xhdpi")
class HeldQuestionGalleryTest {
    @get:Rule val compose = createComposeRule()

    private val first = Attachment("held-first", "image/png", "review-diagram.png", 1024)
    private val second = Attachment("held-second", "image/png", "second.png", 1024)
    private val notes = Attachment("held-notes", "application/pdf", "review-notes.pdf", 248_000)
    private val card = HeldTask(
        "studio", "studio/lead", "home.studio.lead", "t_1", "Review update",
        reason = "The review is waiting on this decision.", since = 100, resume = "",
        stateWire = "held", revision = 1, resumable = false,
        ask = HeldTaskAsk("Choose the review direction", "The review is waiting on this decision.",
            listOf("Approve the update", "Request changes"), recommended = 0, attachments = listOf(first, notes, second)),
    )

    private fun fixture(
        look: Look = Look(Phone.Small, false, 1.3f),
        attachments: List<Attachment> = card.ask!!.attachments,
        failed: Set<Attachment> = emptySet(),
        offline: Boolean = false,
        missing: Set<Attachment> = emptySet(),
        run: (AppModel, FakeBridge) -> Unit,
    ) {
        RuntimeEnvironment.setQualifiers("+${look.phone.qualifiers}")
        RuntimeEnvironment.setFontScale(look.fontScale)
        val decision = if (attachments == listOf(notes)) "Choose how to proceed" else card.ask!!.decision
        val blocked = if (attachments.isEmpty()) "Files cannot be shown with this question." else card.ask!!.blocked
        val shown = card.copy(ask = card.ask!!.copy(decision = decision, blocked = blocked, attachments = attachments))
        val row = OpenItem(card.host, card.task, "held_task", card.agent, card.conversation, card.title,
            card.since, expired = false, version = "held:1", availability = if (offline) "current" else null)
        val model = fixtureModel()
        val bridge = FakeBridge()
        val files = mutableListOf<File>()
        try {
            if (!offline) bridge.attach(model, card.host)
            model.paired.add(fixtureHost(card.host))
            model.agents.add(Agent(card.host, card.agent, "fixture", emptyList(), displayName = "studio · Lead"))
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[card.host] =
                if (attachments.isEmpty()) setOf(HELD_TASK_ANSWER) else setOf(HELD_TASK_ANSWER, HELD_TASK_ATTACHMENTS)
            model.heldTasks.authenticated(card.host, answers = true)
            model.heldTasks.merge(shown)
            model.heldTasks.synced(card.host)
            model.needsYou.restore(listOf(row))
            model.focusedRequest = row
            for (attachment in attachments) {
                val state = when (attachment) {
                    in failed -> FileState.Failed("missing")
                    in missing -> continue
                    else -> {
                        val file = File.createTempFile("gallery-", if (attachment.image) ".png" else ".pdf")
                        files += file
                        if (attachment.image) {
                            val bitmap = Bitmap.createBitmap(480, 210, Bitmap.Config.ARGB_8888)
                            val canvas = Canvas(bitmap)
                            canvas.drawColor(android.graphics.Color.rgb(244, 246, 242))
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 34f }
                            canvas.drawText("REVIEW FLOW", 45f, 90f, paint)
                            canvas.drawText("Start → End", 45f, 144f, paint)
                            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            bitmap.recycle()
                        }
                        FileState.Ready(file)
                    }
                }
                model.files[AttachmentKey(card.host, attachment.id)] = state
            }
            compose.setContent {
                EnclosTheme(dark = look.dark) {
                    Box(Modifier.fillMaxSize().background(palette.bg)) {
                        NeedsYouSheet(model, openChat = {}, openApproval = {})
                    }
                }
            }
            run(model, bridge)
        } finally {
            model.endFixture()
            files.forEach(File::delete)
        }
    }

    private fun image(name: String): SemanticsNodeInteraction {
        val matcher = hasContentDescription(name)
        compose.waitUntil(5_000) { compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return compose.onNode(matcher)
    }

    private fun SemanticsNodeInteraction.action(label: String) {
        val selected = fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == label }
        compose.runOnIdle { check(selected.action()) }
    }

    @Test
    fun mixed_gallery_can_swipe_and_use_screen_reader_actions_and_choices_stay_reachable() = fixture { _, _ ->
        image(first.shownName).assertHasClickAction().assertHeightIsAtLeast(48.dp)
        compose.onNodeWithText("Image 1 of 2").assertExists()
        image(first.shownName).performTouchInput { swipeLeft() }
        image(second.shownName).assertIsDisplayed()
        image(second.shownName).action("Previous image")
        image(first.shownName).action("Next image")
        image(second.shownName).performClick()
        compose.onNodeWithContentDescription("Back").assertExists()
        val enlarged = compose.onNode(hasContentDescription(second.shownName) and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription))
        enlarged.action("Zoom in")
        enlarged.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Zoom 250%"))
        enlarged.action("Exit full screen")
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        image(second.shownName).assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("Back").assertExists()
        compose.runOnIdle { pressDialogBack() }
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        image(second.shownName).assertIsDisplayed()
        compose.onNodeWithText("Previous").assertDoesNotExist()
        compose.onNodeWithText("Next").assertDoesNotExist()
        compose.onNodeWithText("Zoom in").assertDoesNotExist()
        compose.onNodeWithText(notes.shownName).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Request changes").performScrollTo().assertIsDisplayed().assertIsEnabled()
    }

    @Suppress("DEPRECATION")
    private fun pressDialogBack() {
        checkNotNull(ShadowDialog.getLatestDialog()).onBackPressed()
    }

    @Test
    fun retry_uses_only_the_current_questions_host_and_attachment_id() =
        fixture(attachments = listOf(first), failed = setOf(first)) { model, bridge ->
            val other = FakeBridge()
            other.attach(model, "other")
            compose.onNodeWithContentDescription("Retry ${first.shownName}").assertIsEnabled().performClick()
            settle { bridge.ofType("attachment.get").isNotEmpty() }
            assertEquals(listOf(first.id), bridge.ofType("attachment.get").map { it.getString("attachment") })
            assertEquals(emptyList<Any>(), other.ofType("attachment.get"))
        }

    @Test
    fun failed_image_page_can_move_to_the_previous_and_next_images() {
        val third = second.copy(id = "held-third", name = "third.png")
        fixture(attachments = listOf(first, second, third), failed = setOf(second)) { _, _ ->
            val failedPage = compose.onNode(
                SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions) and
                    hasAnyDescendant(hasText(second.shownName)),
            )
            image(first.shownName).action("Next image")
            compose.onNodeWithText("Image 2 of 3").assertIsDisplayed()
            compose.onNodeWithText("Attachment unavailable").assertIsDisplayed()
            failedPage.action("Previous image")
            compose.onNodeWithText("Image 1 of 3").assertIsDisplayed()
            image(first.shownName).action("Next image")
            compose.onNodeWithText("Image 2 of 3").assertIsDisplayed()
            failedPage.action("Next image")
            compose.onNodeWithText("Image 3 of 3").assertIsDisplayed()
            image(third.shownName).assertIsDisplayed()
        }
    }

    @Test
    fun offline_missing_has_no_download_and_keeps_choices_visible() =
        fixture(attachments = listOf(first), offline = true, missing = setOf(first)) { _, bridge ->
            compose.onNodeWithText("Attachment unavailable offline").assertIsDisplayed()
            compose.onNodeWithText("Retry").assertDoesNotExist()
            compose.onNodeWithText("Load attachment").assertDoesNotExist()
            compose.onNodeWithText("Request changes").performScrollTo().assertIsDisplayed().assertIsNotEnabled()
            assertEquals(emptyList<Any>(), bridge.ofType("attachment.get"))
        }

    @Test fun currentSmall() = capture("picture", Look(Phone.Small, false), listOf(first, second))
    @Test fun currentLarge() = capture("picture", Look(Phone.Large, false), listOf(first, second))
    @Test fun currentDark() = capture("picture", Look(Phone.Small, true), listOf(first, second))
    @Test fun fileSmall() = capture("file", Look(Phone.Small, false), listOf(notes))
    @Test fun unavailableLargeText() = capture("missing", Look(Phone.Small, false, 1.3f), listOf(first), setOf(first))
    @Test fun offlineCachedDark() = capture("offline-cached", Look(Phone.Large, true), listOf(first, second), offline = true)
    @Test fun offlineMissingDark() = capture("offline-missing", Look(Phone.Large, true), listOf(first), offline = true, missing = setOf(first))
    @Test fun legacyDark() = capture("legacy", Look(Phone.Small, true), emptyList())

    @OptIn(ExperimentalRoborazziApi::class)
    private fun capture(state: String, look: Look, attachments: List<Attachment>, failed: Set<Attachment> = emptySet(),
        offline: Boolean = false, missing: Set<Attachment> = emptySet()) {
        val folder = screenshotFolder()
        assumeTrue("run with -Penclos.screenshots", folder != null)
        fixture(look, attachments, failed, offline, missing) { _, _ ->
            attachments.firstOrNull { it.image && it !in failed && it !in missing }?.let { image(it.shownName) }
            val file = folder!!.resolve("held-question-gallery/$state-${look.name}.png")
            file.parentFile!!.mkdirs()
            captureScreenRoboImage(file)
        }
    }
}
