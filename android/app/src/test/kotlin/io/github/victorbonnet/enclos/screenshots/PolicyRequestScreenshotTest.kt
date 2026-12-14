package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextStyle
import org.robolectric.RuntimeEnvironment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.ui.ActionButton
import io.github.victorbonnet.enclos.ui.DarkPalette
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.LightPalette
import io.github.victorbonnet.enclos.ui.PrimaryButton
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private const val requestHeading = "request-heading"
private const val unavailableDecision = "Decision actions are unavailable. "
private const val availableDecision = "Decision actions are available."
private const val headingFallback = " The layout changed. Reading moved to the request heading."
private const val compactNotice = "Make the window taller to answer this request."
private const val noReplay = "Approval does not replay the blocked action."
private const val askWhy = "Ask why"
private const val askExplanation = "Nothing is sent. If you have a draft, it stays as it is and the question is not added."
private const val askAlreadyDecided = "This request was already decided, so Ask why is unavailable."
private const val noListedAgent = "No listed agent can open a conversation for this request."
private const val directRoute = "Open conversation"
private const val newRoute = "Open a new conversation with Lumen"
private const val existingDraft = "Can we compare the snapshots from last week?"
private const val draftKept = "Your draft was kept. The question was not added."

private enum class Phase(val status: String) {
    Pending("Pending · connected and freshly synced"),
    Offline("Offline · cached details may be stale"),
    Applying("Saving decision"),
    Failed("Decision failed · check the host before taking further action"),
}

private enum class AuthPromptReturn(val announcement: String) {
    Cancelled("Authentication cancelled · no decision sent"),
    Failed("Authentication failed · no decision sent"),
}

private enum class Target { RetargetedWrite, PublicNetwork, PrivateNetwork }
private enum class Conversation { Direct, New, Unlisted }
private enum class ConversationAction { Ask, Open }
private enum class RequestContext { Regular, Long }

private val longRestart = Request(restart = true, context = RequestContext.Long)
private val longOffline = Request(phase = Phase.Offline, context = RequestContext.Long)

private data class Request(
    val phase: Phase = Phase.Pending,
    val target: Target = Target.RetargetedWrite,
    val conversation: Conversation = Conversation.Direct,
    val restart: Boolean = false,
    val pairedAuthority: Boolean = true,
    val supportedScope: Boolean = true,
    val hostAvailable: Boolean = true,
    val lockAvailable: Boolean = true,
    val authPromptReturn: AuthPromptReturn? = null,
    val context: RequestContext = RequestContext.Regular,
) {
    // Pending is the connected, freshly synced phase. A prompt return leaves it intact.
    val eligible: Boolean
        get() = phase == Phase.Pending && pairedAuthority && supportedScope && hostAvailable && lockAvailable &&
            conversation != Conversation.Unlisted
    val enabled: Boolean get() = phase != Phase.Applying
    val approval: String get() = if (restart) "Approve & restart" else "Approve"
    val status: String
        get() = when {
            phase != Phase.Pending -> phase.status
            !hostAvailable -> "Host unavailable"
            !pairedAuthority -> "Only an authorized paired device can decide"
            !supportedScope -> "This host does not support this policy scope"
            !lockAvailable -> "The device lock is unavailable"
            else -> phase.status
        }
    val reason: String
        get() = when {
            context == RequestContext.Long ->
                "The review job generates before-and-after snapshots for each Atlas workspace. It needs to save both sets in the shared review directory so the team can compare them with last week's baseline. The workspace output path points to that directory through a symbolic link. Without this permission, the job can generate snapshots locally but cannot save them where reviewers expect to find them."
            target == Target.RetargetedWrite ->
                "The review job needs to save its snapshots where the team can compare them."
            else -> "The review job needs the reference catalog to validate snapshot labels."
        }
    val restartConsequence: String
        get() = when (context) {
            RequestContext.Regular -> "Atlas restarts to apply the policy. Active turns stop and open sessions end."
            RequestContext.Long ->
                "Atlas restarts to apply the policy. Active turns stop and open sessions end. Anyone working in Atlas should save their progress before the restart. After Atlas comes back, the review job must be started again to write its snapshots."
        }
    val persistentEffect: String
        get() = when (context) {
            RequestContext.Regular ->
                "This changes the policy for the whole sandbox until someone edits it. Agents in Atlas can learn about the new permission later."
            RequestContext.Long ->
                "The write permission applies to the whole Atlas sandbox and remains in effect until someone edits the policy. Future Atlas agents can learn about and use it. It applies to the host-resolved shared directory shown above, including later writes under that directory."
        }
    val closeReason: String
        get() = when {
            phase == Phase.Offline || !hostAvailable -> "Closing requires a fresh connection."
            phase == Phase.Applying -> "Wait for the host to finish saving the decision."
            else -> "This host cannot close requests yet"
        }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class PolicyRequestScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Test fun readyLight() = draw("ready", false)
    @Test fun readyDark() = draw("ready", true)
    @Test fun restartLight() = draw("restart", false, Request(restart = true))
    @Test fun restartDark() = draw("restart", true, Request(restart = true))
    @Test fun offlineLight() = draw("offline", false, Request(phase = Phase.Offline))
    @Test fun offlineDark() = draw("offline", true, Request(phase = Phase.Offline))
    @Test fun restartShortLight() = drawShort("restart-short", false, Request(restart = true))
    @Test fun restartShortDark() = drawShort("restart-short", true, Request(restart = true))
    @Test fun offlineShortLight() = drawShort("offline-short", false, Request(phase = Phase.Offline))
    @Test fun offlineShortDark() = drawShort("offline-short", true, Request(phase = Phase.Offline))
    @Test fun restartShortLongLight() = drawShort("restart-short-long", false, longRestart)
    @Test fun restartShortLongDark() = drawShort("restart-short-long", true, longRestart)
    @Test fun offlineShortLongLight() = drawShort("offline-short-long", false, longOffline)
    @Test fun offlineShortLongDark() = drawShort("offline-short-long", true, longOffline)
    @Test fun restartShortScaledLight() = drawShort("restart-short", false, Request(restart = true), scale = 1.3f)
    @Test fun restartShortScaledDark() = drawShort("restart-short", true, Request(restart = true), scale = 1.3f)
    @Test fun offlineShortScaledLight() = drawShort("offline-short", false, Request(phase = Phase.Offline), scale = 1.3f)
    @Test fun offlineShortScaledDark() = drawShort("offline-short", true, Request(phase = Phase.Offline), scale = 1.3f)
    @Test fun applyingLight() = draw("applying", false, Request(phase = Phase.Applying))
    @Test fun applyingDark() = draw("applying", true, Request(phase = Phase.Applying))
    @Test fun failedLight() = draw("failed", false, Request(phase = Phase.Failed))
    @Test fun failedDark() = draw("failed", true, Request(phase = Phase.Failed))
    @Test fun newConversationLight() = draw("new-conversation", false, Request(conversation = Conversation.New))
    @Test fun newConversationDark() = draw("new-conversation", true, Request(conversation = Conversation.New))
    @Test fun noListedAgentLight() = draw("no-listed-agent", false, Request(conversation = Conversation.Unlisted))
    @Test fun noListedAgentDark() = draw("no-listed-agent", true, Request(conversation = Conversation.Unlisted))
    @Test fun publicLight() = draw("public", false, Request(target = Target.PublicNetwork))
    @Test fun publicDark() = draw("public", true, Request(target = Target.PublicNetwork))
    @Test fun privateLight() = draw("private", false, Request(target = Target.PrivateNetwork))
    @Test fun privateDark() = draw("private", true, Request(target = Target.PrivateNetwork))
    @Test fun compactLight() = draw("compact", false, height = 460.dp)
    @Test fun compactDark() = draw("compact", true, height = 460.dp)
    @Test fun largeTextLight() = draw("large-text", false, height = 460.dp, scale = 1.3f)
    @Test fun largeTextDark() = draw("large-text", true, height = 460.dp, scale = 1.3f)
    @Test fun extremeLight() = draw("extreme", false, height = 150.dp, scale = 2f)
    @Test fun extremeDark() = draw("extreme", true, height = 150.dp, scale = 2f)

    @Test fun exactFitLight() = verifyFitBoundary(dark = false)
    @Test fun exactFitDark() = verifyFitBoundary(dark = true)

    @Test fun rasterCropRejectsImmediateOutsideBottomMutation() {
        val folder = kotlin.io.path.createTempDirectory("policy-crop").toFile()
        try {
            val oracle = File(folder, "oracle.png")
            val mutant = File(folder, "mutant.png")
            val bitmap = Bitmap.createBitmap(24, 2, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.WHITE)
            oracle.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.setPixel(23, 1, Color.MAGENTA)
            mutant.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
            val failure = assertThrows(AssertionError::class.java) {
                verifyRasterCrops(oracle, 2, listOf(DetailCrop(mutant, 0, 1, 0)), Color.WHITE)
            }
            assertTrue(failure.message.orEmpty().contains("immediate outside-bottom"))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test fun resizePreservesReadingAnchorAndExplainsFallback() {
        RuntimeEnvironment.setQualifiers("+w412dp-h1400dp-xxhdpi")
        val height = mutableStateOf(1300.dp)
        val request = longRestart
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            EnclosTheme(dark = false) { PolicyScreen(request, Modifier.size(360.dp, height.value)) }
        }
        compose.runOnIdle { assertTrue(inputMode.requestInputMode(InputMode.Keyboard)) }

        val frame = compose.onNodeWithTag("frame")
        val heading = compose.onNodeWithText("Write review snapshots")
        val anchor = compose.onNodeWithText(request.persistentEffect)
        fun checkAnnouncement(message: String) {
            frame.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, message))
        }
        fun checkAnchor() {
            anchor.assertIsFocused()
            val details = compose.onNodeWithTag("details").fetchSemanticsNode().boundsInRoot
            assertTrue(isFullyInDetails(request.persistentEffect, details.top, details.bottom))
        }

        frame.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
        assertDecision(request.approval, visible = true)
        anchor.performSemanticsAction(SemanticsActions.RequestFocus)
        anchor.assertIsFocused()
        compose.runOnIdle { height.value = 460.dp }
        assertDecision(request.approval, visible = false)
        checkAnnouncement("Decision actions are unavailable. Make the window taller to answer this request.")
        checkAnchor()

        compose.runOnIdle { height.value = 1300.dp }
        assertDecision(request.approval, visible = true)
        checkAnnouncement("Decision actions are available.")
        checkAnchor()

        compose.onNodeWithText(request.approval).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText(request.approval).assertIsFocused()
        compose.runOnIdle { height.value = 460.dp }
        assertDecision(request.approval, visible = false)
        checkAnnouncement("Decision actions are unavailable. Make the window taller to answer this request. The layout changed. Reading moved to the request heading.")
        heading.assertIsFocused().assertIsDisplayed()

        compose.runOnIdle { height.value = 1300.dp }
        checkAnnouncement("Decision actions are available.")
        heading.assertIsFocused().assertIsDisplayed()
    }

    @Test fun requestUpdatesPreserveReadingAnchorAndExplainFallback() {
        RuntimeEnvironment.setQualifiers("+w412dp-h1400dp-xxhdpi")
        val regular = Request(restart = true)
        val expanded = regular.copy(context = RequestContext.Long)
        val request = mutableStateOf(regular)
        val height = mutableStateOf<Int?>(null)
        var required = 0
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            EnclosTheme(dark = false) {
                val frameHeight = height.value
                val heightModifier = if (frameHeight == null) Modifier.fillMaxHeight() else with(LocalDensity.current) {
                    Modifier.height(frameHeight.toDp())
                }
                PolicyScreen(request.value, Modifier.width(360.dp).then(heightModifier), onRequiredHeight = { required = it })
            }
        }
        val regularFit = compose.runOnIdle { required }
        assertTrue(regularFit > 0)
        compose.runOnIdle {
            assertTrue(inputMode.requestInputMode(InputMode.Keyboard))
            height.value = regularFit
        }

        val frame = compose.onNodeWithTag("frame")
        val frameBounds = frame.fetchSemanticsNode().boundsInRoot
        val heading = compose.onNodeWithText("Write review snapshots")
        val approval = compose.onNodeWithText(regular.approval)
        val anchor = compose.onNodeWithText(noReplay)
        fun updateRequest(next: Request, fits: Boolean) {
            compose.runOnIdle { request.value = next }
            assertDecision(next.approval, visible = fits)
            assertEquals(frameBounds, frame.fetchSemanticsNode().boundsInRoot)
            val measured = compose.runOnIdle { required }
            if (fits) {
                assertEquals(regularFit, measured)
            } else {
                assertTrue("Long context must require more room at the same dimensions", measured > regularFit)
                compose.onNodeWithText(compactNotice).assertIsDisplayed()
            }
        }
        fun checkAnnouncement(message: String) {
            frame.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, message))
        }
        fun checkAnchor() {
            anchor.assertIsFocused()
            val details = compose.onNodeWithTag("details").fetchSemanticsNode().boundsInRoot
            assertTrue(isFullyInDetails(noReplay, details.top, details.bottom))
        }

        assertDecision(regular.approval, visible = true)
        approval.performSemanticsAction(SemanticsActions.RequestFocus)
        approval.assertIsFocused()
        updateRequest(expanded, fits = false)
        checkAnnouncement(unavailableDecision + compactNotice + headingFallback)
        heading.assertIsFocused().assertIsDisplayed()

        updateRequest(regular, fits = true)
        checkAnnouncement(availableDecision)
        heading.assertIsFocused().assertIsDisplayed()

        anchor.performSemanticsAction(SemanticsActions.RequestFocus)
        checkAnchor()
        updateRequest(expanded, fits = false)
        checkAnnouncement(unavailableDecision + compactNotice)
        checkAnchor()

        updateRequest(regular, fits = true)
        checkAnnouncement(availableDecision)
        checkAnchor()
    }

    @Test fun ineligibleRequestUpdatesAnnounceTheirOwnStatus() {
        RuntimeEnvironment.setQualifiers("+w412dp-h1400dp-xxhdpi")
        val regular = Request(restart = true)
        val expanded = regular.copy(context = RequestContext.Long)
        val request = mutableStateOf(regular)
        val height = mutableStateOf<Int?>(null)
        var required = 0
        lateinit var inputMode: InputModeManager
        compose.setContent {
            inputMode = LocalInputModeManager.current
            EnclosTheme(dark = false) {
                val frameHeight = height.value
                val heightModifier = if (frameHeight == null) Modifier.fillMaxHeight() else with(LocalDensity.current) {
                    Modifier.height(frameHeight.toDp())
                }
                PolicyScreen(request.value, Modifier.width(360.dp).then(heightModifier), onRequiredHeight = { required = it })
            }
        }
        val regularFit = compose.runOnIdle { required }
        assertTrue(regularFit > 0)
        compose.runOnIdle {
            assertTrue(inputMode.requestInputMode(InputMode.Keyboard))
            height.value = regularFit
        }

        val frame = compose.onNodeWithTag("frame")
        val heading = compose.onNodeWithText("Write review snapshots")
        fun update(next: Request) {
            compose.runOnIdle { request.value = next }
            assertDecision(next.approval, visible = next == regular)
        }
        fun checkAnnouncement(message: String) {
            frame.assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, message))
        }
        // An ineligible request states its own status and never the window remedy.
        fun checkIneligible(next: Request, fallback: Boolean) {
            compose.onNodeWithText(next.status).assertIsDisplayed()
            compose.onNodeWithText(compactNotice).assertDoesNotExist()
            checkAnnouncement(unavailableDecision + next.status + "." + if (fallback) headingFallback else "")
            assertFalse(frame.fetchSemanticsNode().config[SemanticsProperties.StateDescription].contains(compactNotice))
        }

        // Fit -> Applying with the approval focused: decisions leave because the decision is saving.
        assertDecision(regular.approval, visible = true)
        compose.onNodeWithText(regular.approval).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.onNodeWithText(regular.approval).assertIsFocused()
        val applying = regular.copy(phase = Phase.Applying)
        update(applying)
        // Focus is already on the heading when the tracker decides, so it adds no
        // fallback sentence here. Focus tracking itself is outside this correction.
        checkIneligible(applying, fallback = false)
        heading.assertIsFocused().assertIsDisplayed()
        compose.onNodeWithTag("bottom-back").assertIsNotEnabled()

        update(regular)
        checkAnnouncement(availableDecision)

        // Fit -> Offline with the heading still focused: no fallback, no window remedy.
        val offline = regular.copy(phase = Phase.Offline)
        update(offline)
        checkIneligible(offline, fallback = false)
        heading.assertIsFocused()

        update(regular)
        checkAnnouncement(availableDecision)

        // Eligible but not fitting keeps the window remedy...
        update(expanded)
        compose.onNodeWithText(compactNotice).assertIsDisplayed()
        checkAnnouncement(unavailableDecision + compactNotice)

        // ...until the request becomes ineligible, which replaces it with its own status.
        val expandedOffline = expanded.copy(phase = Phase.Offline)
        update(expandedOffline)
        checkIneligible(expandedOffline, fallback = false)

        update(regular)
        checkAnnouncement(availableDecision)
    }

    @Test fun askWhyRoutesWithoutSending() {
        RuntimeEnvironment.setQualifiers("+${Phone.Large.qualifiers}")
        val request = mutableStateOf(Request())
        compose.setContent {
            EnclosTheme(dark = false) { PolicyScreen(request.value, Modifier.fillMaxSize()) }
        }

        assertAsk(request.value)
        compose.onNodeWithText(askWhy).performClick()
        compose.onNodeWithText("Conversation with Lumen").assertIsDisplayed()
        compose.onNodeWithText(existingDraft).assertIsDisplayed()
        compose.onNodeWithText(draftKept).assertIsDisplayed()
        compose.onNodeWithText("Nothing was sent.").assertIsDisplayed()
        compose.onNodeWithText("Back to request").performClick()

        compose.runOnIdle { request.value = Request(conversation = Conversation.New) }
        assertAsk(request.value)
        compose.onNodeWithText(askWhy).performClick()
        compose.onNodeWithText("New conversation with Lumen").assertIsDisplayed()
        compose.onNodeWithText("Why do you need the policy change for this request?").assertIsDisplayed()
        compose.onNodeWithText("Nothing was sent.").assertIsDisplayed()
        compose.onNodeWithText("Back to request").performClick()

        compose.runOnIdle { request.value = Request(phase = Phase.Applying) }
        assertAsk(request.value)
        compose.runOnIdle { request.value = Request(phase = Phase.Failed) }
        assertAsk(request.value)
    }

    private fun assertAsk(request: Request) {
        val ask = compose.onNodeWithText(askWhy)
        when {
            request.phase == Phase.Failed -> {
                ask.assertDoesNotExist()
                compose.onNodeWithText(askAlreadyDecided).assertIsDisplayed()
            }
            request.conversation == Conversation.Unlisted -> {
                ask.assertDoesNotExist()
                compose.onNodeWithText(noListedAgent).assertIsDisplayed()
            }
            else -> {
                ask.assertIsDisplayed().assertHasClickAction()
                compose.onNodeWithText(askExplanation).assertIsDisplayed()
                if (request.enabled) ask.assertIsEnabled() else ask.assertIsNotEnabled()
            }
        }
    }

    private fun drawShort(name: String, dark: Boolean, request: Request, scale: Float = 1f) {
        // The scaled restart header includes a wrapped fit notice. Give its end capture
        // room for the entire no-replay line box above the route and Close explanation.
        val height = when {
            scale == 1f -> 460.dp
            request.restart -> 560.dp
            else -> 520.dp
        }
        draw(name, dark, request, height = height, scale = scale, verifyCrops = true)
    }

    private fun draw(
        name: String,
        dark: Boolean,
        request: Request = Request(),
        height: Dp? = null,
        scale: Float = 1f,
        verifyCrops: Boolean = name == "compact" || name == "large-text",
    ) {
        val folder = screenshotFolder()
        assumeTrue("run through `just screenshots`", folder != null)
        // Keep the 460dp enlarged-text capture names when adding its taller oracle host.
        val phone = if (height == null || (verifyCrops && name != "large-text")) Phone.Large else Phone.Small
        val look = Look(phone, dark, scale)
        // The oracle needs room for all details. The short frame is constrained separately.
        val qualifiers = if (verifyCrops && (scale > 1f || request.context == RequestContext.Long)) {
            "w412dp-h1400dp-xxhdpi"
        } else look.phone.qualifiers
        RuntimeEnvironment.setQualifiers("+$qualifiers")
        RuntimeEnvironment.setFontScale(scale)
        val file = File(folder, "policy-request-$name/policy-request-$name-${look.name}.png")
        file.parentFile!!.mkdirs()
        val showOracle = mutableStateOf(false)
        var detailsHeight = 0
        compose.setContent {
            EnclosTheme(dark = dark) {
                if (showOracle.value) {
                    Box(Modifier.width(360.dp).background(palette.bg)) { Details(request) }
                } else {
                    val modifier = if (height == null) Modifier.fillMaxHeight() else Modifier.size(360.dp, height)
                    PolicyScreen(request, modifier, onDetailsHeight = { detailsHeight = it })
                }
            }
        }
        val frame = compose.onNodeWithTag("frame")
        frame.captureRoboImage(file.path)

        var crops: List<DetailCrop> = emptyList()
        if (height == null) {
            // The complete restart fixture exceeds this phone's viewport.
            assertDecision(request.approval, request.eligible && !request.restart)
            if (request.restart) {
                compose.onNodeWithText(compactNotice).assertIsDisplayed()
                compose.onNodeWithText(request.closeReason).performScrollTo()
                frame.captureRoboImage(sibling(file, "ask").path)
            }
            compose.onNodeWithText(request.status).assertIsDisplayed()
            compose.onNodeWithTag("close").assertIsNotEnabled()
            compose.onNodeWithText(request.closeReason).assertIsDisplayed()
            assertAsk(request)
            if (request.conversation == Conversation.Direct) {
                val route = compose.onNodeWithText(directRoute)
                route.assertIsDisplayed()
                if (request.enabled) route.assertIsEnabled() else route.assertIsNotEnabled()
            } else {
                compose.onNodeWithText(directRoute).assertDoesNotExist()
                if (request.conversation == Conversation.New) compose.onNodeWithText(newRoute).assertIsDisplayed()
            }
        } else {
            assertDecision(request.approval, visible = false)
            compose.onNodeWithText(request.status).assertIsDisplayed()
            if (scale == 2f) {
                compose.onNodeWithText(compactNotice).performScrollTo().assertIsDisplayed()
                frame.captureRoboImage(sibling(file, "notice").path)
                compose.onNodeWithTag("bottom-back").performScrollTo().assertIsDisplayed()
                val details = compose.onNodeWithTag("details")
                val range = details.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                details.performSemanticsAction(SemanticsActions.ScrollBy) { scroll ->
                    assertTrue(scroll(0f, range.maxValue()))
                }
                compose.onNodeWithText(request.closeReason).assertIsDisplayed()
                compose.onNodeWithTag("bottom-back").assertIsDisplayed()
                frame.captureRoboImage(sibling(file, "back").path)
            } else {
                if (request.eligible) {
                    compose.onNodeWithText(compactNotice).assertIsDisplayed()
                } else {
                    compose.onNodeWithText(compactNotice).assertDoesNotExist()
                }
                compose.onNodeWithTag("bottom-back").assertIsDisplayed()
                assertRegions()
                val details = compose.onNodeWithTag("details")
                val bounds = details.fetchSemanticsNode().boundsInRoot
                val viewport = bounds.height
                val top = (bounds.top - frame.fetchSemanticsNode().boundsInRoot.top).toInt()
                val range = details.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
                val end = range.maxValue()
                assertEquals(detailsHeight.toFloat(), viewport + end, 1f)
                if (verifyCrops) {
                    val footer = compose.onNodeWithTag("footer").fetchSemanticsNode().boundsInRoot
                    assertEquals(footer.top, bounds.bottom, 0f)
                    val frames = mutableListOf(DetailCrop(file, top, viewport.toInt(), 0))
                    val endFields = listOf(noReplay, askWhy, askExplanation, directRoute, "Close request", request.closeReason)
                    val unseen = (listOf(
                        "Write review snapshots",
                        "Requester", "Lumen · Atlas sandbox · Dovetail host",
                        "Attempted action", "Save generated review snapshots from the atlas workspace.",
                        "Host-resolved scope", "/shared/atlas/review-snapshots/",
                        "Original path", "/work/atlas/output/review/",
                        "A symbolic link led to the shared directory shown above.",
                        "Policy change", "Allow writes under /shared/atlas/review-snapshots/.",
                        "Reason", request.reason,
                        "Persistent effect", request.persistentEffect,
                    ) + (if (request.restart) listOf(
                        "Restart consequence", request.restartConsequence,
                    ) else emptyList()) + endFields).toMutableSet()
                    fun recordVisibleFields() {
                        unseen.removeAll { isFullyInDetails(it, bounds.top, bounds.bottom) }
                    }
                    assertEquals(0f, range.value(), 0f)
                    assertTrue("The short window must require scrolling", end > 0)
                    recordVisibleFields()
                    var offset = 0f
                    var index = 0
                    while (offset < end) {
                        val step = minOf(viewport * 0.5f, end - offset)
                        details.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, step)) }
                        compose.waitForIdle()
                        val next = range.value()
                        assertTrue("Scroll captures must advance without a gap", next > offset && next - offset < viewport)
                        offset = next
                        index++
                        val crop = sibling(file, if (offset >= end) "end" else "scroll-$index")
                        frame.captureRoboImage(crop.path)
                        frames += DetailCrop(crop, top, viewport.toInt(), offset.toInt())
                        recordVisibleFields()
                    }
                    assertEquals(end, offset)
                    crops = frames
                    assertTrue("Fields missing from scroll captures: $unseen", unseen.isEmpty())
                    // The 460dp enlarged-text window shows the final Close reason at
                    // the end. Its earlier overlapping captures prove the rest reachable.
                    val requiredAtEnd = if (name == "large-text") listOf(request.closeReason) else endFields
                    requiredAtEnd.forEach { field ->
                        assertTrue("Field clipped at exact end: $field", isFullyInDetails(field, bounds.top, bounds.bottom))
                    }
                    if (name != "large-text") assertAsk(request)
                    compose.onNodeWithTag("close").assertIsNotEnabled()
                    assertDecision(request.approval, visible = false)
                    if (request.phase == Phase.Offline) {
                        compose.onNodeWithText("Restart consequence").assertDoesNotExist()
                        compose.onNodeWithText("Retry", ignoreCase = true).assertDoesNotExist()
                        compose.onNodeWithText("Queue", ignoreCase = true).assertDoesNotExist()
                    }
                } else {
                    details.performSemanticsAction(SemanticsActions.ScrollBy) { scroll -> assertTrue(scroll(0f, end)) }
                    compose.waitForIdle()
                    frame.captureRoboImage(sibling(file, "end").path)
                    compose.onNodeWithText(noReplay).performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText(request.closeReason).performScrollTo()
                }
                compose.onNodeWithText(request.closeReason).assertIsDisplayed()
            }
        }
        if (request.enabled) {
            compose.onNodeWithTag("bottom-back").assertIsEnabled()
            compose.onNodeWithTag("top-back").assertIsEnabled()
        } else {
            compose.onNodeWithTag("bottom-back").assertIsNotEnabled()
            compose.onNodeWithTag("top-back").assertIsNotEnabled()
        }
        if (verifyCrops) {
            compose.runOnIdle { showOracle.value = true }
            val oracleFile = sibling(file, "full-details-oracle")
            compose.onNodeWithTag("request-content").captureRoboImage(oracleFile.path)
            verifyRasterCrops(oracleFile, detailsHeight, crops, (if (dark) DarkPalette else LightPalette).surface.toArgb())
        }
    }

    private fun sibling(file: File, suffix: String) = File(file.parentFile, "${file.nameWithoutExtension}-$suffix.png")

    private fun isFullyInDetails(text: String, top: Float, bottom: Float): Boolean {
        val node = compose.onNodeWithText(text).fetchSemanticsNode()
        val y = node.positionInRoot.y
        return y >= top && y + node.size.height <= bottom && node.size.height > 0
    }

    private fun assertDecision(approval: String, visible: Boolean) {
        if (visible) {
            compose.onNodeWithText(approval).assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithText("Deny").assertIsDisplayed().assertIsEnabled()
            compose.onNodeWithText(if (approval == "Approve") "Approve & restart" else "Approve").assertDoesNotExist()
        } else {
            listOf("Approve", "Approve & restart", "Deny").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        }
    }

    private fun assertRegions() {
        val header = compose.onNodeWithTag("header").fetchSemanticsNode().boundsInRoot
        val details = compose.onNode(hasTestTag("details") or (hasTestTag("request-content") and !hasAnyAncestor(hasTestTag("details")))).fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("footer").fetchSemanticsNode().boundsInRoot
        assertTrue(header.bottom <= details.top && details.bottom <= footer.top)
        assertTrue(details.height > 0)
    }

    private fun verifyFitBoundary(dark: Boolean) {
        RuntimeEnvironment.setQualifiers("+w412dp-h1400dp-xxhdpi")
        val height = mutableStateOf<Int?>(null)
        val width = mutableStateOf(412.dp)
        val scale = mutableStateOf(1f)
        val request = mutableStateOf(Request(restart = true, conversation = Conversation.New))
        var required = 0
        compose.setContent {
            EnclosTheme(dark = dark) {
                val cap = height.value
                val heightModifier = if (cap == null) Modifier.fillMaxHeight() else with(LocalDensity.current) {
                    Modifier.height(cap.toDp())
                }
                CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, scale.value)) {
                    PolicyScreen(request.value, Modifier.width(width.value).then(heightModifier), onRequiredHeight = { required = it })
                }
            }
        }

        val fit = compose.runOnIdle { required }
        assertTrue(fit > 0)
        compose.runOnIdle { height.value = fit }
        assertDecision(request.value.approval, visible = true)
        assertAsk(request.value)
        compose.onNodeWithText(newRoute).assertIsDisplayed()
        val frame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
        val footer = compose.onNodeWithTag("footer").fetchSemanticsNode().boundsInRoot
        assertEquals(frame.bottom, footer.bottom, 0f)
        assertRegions()
        captureBoundary(dark, "exact")
        compose.runOnIdle { height.value = fit - 1 }
        assertDecision(request.value.approval, visible = false)
        compose.onNodeWithText(compactNotice).assertIsDisplayed()
        assertRegions()
        captureBoundary(dark, "one-pixel-short")

        val regular = request.value
        val expanded = regular.copy(context = RequestContext.Long)
        compose.runOnIdle {
            height.value = fit
            request.value = expanded
        }
        val longFit = compose.runOnIdle { required }
        assertTrue("Long context must require more room at the same width and font scale", longFit > fit)
        assertDecision(expanded.approval, visible = false)
        compose.onNodeWithText(compactNotice).assertIsDisplayed()
        assertEquals(frame, compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot)
        assertRegions()
        captureBoundary(dark, "long-at-regular-fit")

        for (pixelsShort in 0..1) {
            compose.runOnIdle { height.value = longFit - pixelsShort }
            assertEquals(longFit, compose.runOnIdle { required })
            val longFrame = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot
            assertEquals(frame.width, longFrame.width, 0f)
            assertEquals((longFit - pixelsShort).toFloat(), longFrame.height, 0f)
            assertDecision(expanded.approval, visible = pixelsShort == 0)
            if (pixelsShort == 0) {
                val details = assertUnclipped("request-content", longFrame)
                val decisions = assertUnclipped("decisions", longFrame)
                val header = assertUnclipped("header", longFrame)
                val longFooter = assertUnclipped("footer", longFrame)
                assertTrue(header.bottom <= details.top && details.bottom <= decisions.top && decisions.bottom <= longFooter.top)
                listOf(expanded.approval, "Deny").forEach {
                    assertUnclipped(compose.onNodeWithText(it).fetchSemanticsNode(), decisions)
                }
                listOf(expanded.reason, expanded.restartConsequence, expanded.persistentEffect, newRoute, expanded.closeReason)
                    .forEach { assertUnclipped(compose.onNodeWithText(it).fetchSemanticsNode(), details) }
                assertEquals(longFrame.bottom, compose.onNodeWithTag("footer").fetchSemanticsNode().boundsInRoot.bottom, 0f)
                compose.onNodeWithText(compactNotice).assertDoesNotExist()
            } else {
                compose.onNodeWithText(compactNotice).assertIsDisplayed()
            }
            assertRegions()
            captureBoundary(dark, if (pixelsShort == 0) "long-exact" else "long-one-pixel-short")
        }

        compose.runOnIdle {
            height.value = fit
            request.value = regular
            width.value = 300.dp
        }
        assertTrue(compose.runOnIdle { required } > fit)
        assertDecision(request.value.approval, visible = false)

        compose.runOnIdle {
            width.value = 412.dp
            scale.value = 1.3f
        }
        assertTrue(compose.runOnIdle { required } > fit)
        assertDecision(request.value.approval, visible = false)

        compose.runOnIdle {
            scale.value = 1f
            height.value = null
        }
        val pending = request.value
        for (outcome in AuthPromptReturn.entries) {
            compose.runOnIdle {
                height.value = null
                request.value = pending.copy(authPromptReturn = outcome)
            }
            val returnedFit = compose.runOnIdle { required }
            assertTrue(returnedFit > fit)
            for (pixelsShort in 0..1) {
                compose.runOnIdle { height.value = returnedFit - pixelsShort }
                assertDecision(pending.approval, visible = pixelsShort == 0)
                compose.onNodeWithText(outcome.announcement).assertIsDisplayed()
                    .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
                compose.onNodeWithTag("top-back").assertIsDisplayed().assertIsEnabled()
                compose.onNodeWithTag("bottom-back").assertIsDisplayed().assertIsEnabled()
                assertRegions()
                val frameHeight = compose.onNodeWithTag("frame").fetchSemanticsNode().boundsInRoot.height
                assertEquals((returnedFit - pixelsShort).toFloat(), frameHeight, 0f)
                val boundary = if (pixelsShort == 0) "exact" else "one-pixel-short"
                captureBoundary(dark, "auth-${outcome.name.lowercase()}-$boundary")
            }
        }
        compose.runOnIdle {
            height.value = null
            request.value = pending.copy(conversation = Conversation.Direct)
        }
        val directRestartFit = compose.runOnIdle { required }
        compose.runOnIdle { height.value = directRestartFit }
        assertDecision(pending.approval, visible = true)
        compose.onNodeWithText(directRoute).assertIsDisplayed()
        assertRegions()
        captureBoundary(dark, "restart-direct-exact")
        compose.runOnIdle { height.value = null }
        val ineligible = listOf(
            Request(phase = Phase.Failed),
            Request(phase = Phase.Offline, authPromptReturn = AuthPromptReturn.Failed),
            Request(pairedAuthority = false),
            Request(supportedScope = false),
            Request(hostAvailable = false),
            Request(lockAvailable = false),
        )
        for (fixture in ineligible) {
            compose.runOnIdle { request.value = fixture }
            assertDecision(fixture.approval, visible = false)
            compose.onNodeWithText(fixture.status).assertIsDisplayed()
            compose.onNodeWithTag("bottom-back").assertIsEnabled()
        }
    }
    private fun assertUnclipped(tag: String, container: Rect): Rect =
        assertUnclipped(compose.onNodeWithTag(tag).fetchSemanticsNode(), container)

    private fun assertUnclipped(node: SemanticsNode, container: Rect): Rect {
        val raw = Rect(node.positionInRoot, Size(node.size.width.toFloat(), node.size.height.toFloat()))
        assertTrue("Clipped node: ${node.config}", raw.width > 0 && raw.height > 0 &&
            raw.left >= container.left && raw.top >= container.top &&
            raw.right <= container.right && raw.bottom <= container.bottom)
        assertEquals(raw, node.boundsInRoot)
        return raw
    }

    private fun captureBoundary(dark: Boolean, state: String) {
        val folder = screenshotFolder() ?: return
        val theme = if (dark) "dark" else "light"
        val file = File(folder, "policy-request-boundary/policy-request-boundary-$theme-$state.png")
        file.parentFile!!.mkdirs()
        compose.onNodeWithTag("frame").captureRoboImage(file.path)
    }
}

private data class DetailCrop(val file: File, val top: Int, val height: Int, val offset: Int)

private fun verifyRasterCrops(oracleFile: File, detailsHeight: Int, crops: List<DetailCrop>, footerColor: Int) {
    val oracle = BitmapFactory.decodeFile(oracleFile.path)
    assertEquals(detailsHeight, oracle.height)
    for (crop in crops) {
        val raster = BitmapFactory.decodeFile(crop.file.path)
        assertEquals(oracle.width, raster.width)
        // The rightmost 6dp gutter contains the drawn scroll thumb at 3x.
        val width = oracle.width - 18
        val expected = IntArray(width * crop.height)
        val actual = IntArray(expected.size)
        oracle.getPixels(expected, 0, width, 0, crop.offset, width, crop.height)
        raster.getPixels(actual, 0, width, 0, crop.top, width, crop.height)
        assertTrue("Details pixels differ from the unscrolled oracle in ${crop.file.name}", expected.contentEquals(actual))
        val outside = crop.top + crop.height
        assertTrue("Missing immediate outside-bottom row in ${crop.file.name}", outside < raster.height)
        val row = IntArray(raster.width)
        raster.getPixels(row, 0, raster.width, 0, outside, raster.width, 1)
        assertTrue("Incorrect immediate outside-bottom row at $outside in ${crop.file.name}",
            row.all { it == footerColor })
        raster.recycle()
    }
    oracle.recycle()
}

/**
 * Measure the exact complete candidate before placing it. Fallback chrome is
 * measured separately because the compact notice only exists in that branch.
 */
@Composable
private fun PolicyScreen(
    request: Request,
    modifier: Modifier,
    onRequiredHeight: (Int) -> Unit = {},
    onDetailsHeight: (Int) -> Unit = {},
) {
    val conversationAction = remember(request) { mutableStateOf<ConversationAction?>(null) }
    val detailsScroll = rememberScrollState()
    val pageScroll = rememberScrollState()
    val action = conversationAction.value
    if (action != null) {
        ConversationPreview(request.conversation, action, modifier) { conversationAction.value = null }
        return
    }
    val onConversation: (ConversationAction) -> Unit = { conversationAction.value = it }
    val reading = remember { ReadingPosition() }
    val announcement = reading.announcement
    SubcomposeLayout(modifier.background(palette.bg).testTag("frame").semantics {
        liveRegion = LiveRegionMode.Polite
        if (announcement != null) stateDescription = announcement
    }) { constraints ->
        val available = constraints.maxHeight
        val natural = Constraints.fixedWidth(constraints.maxWidth)
        val full = Constraints.fixed(constraints.maxWidth, available)
        val decisions = if (request.eligible) {
            val required = subcompose("complete-measurement") {
                Measurement {
                    Header(request, compact = false)
                    Details(request)
                    DecisionActions(request)
                    BackFooter(request)
                }
            }.single().measure(natural).height
            onRequiredHeight(required)
            required <= available
        } else false

        val compact = request.eligible && !decisions
        // The window remedy explains only an eligible request that does not fit.
        // Any other unavailable request states its own status.
        val availability = when {
            decisions -> availableDecision
            compact -> unavailableDecision + compactNotice
            else -> unavailableDecision + request.status + "."
        }
        val pageScrolls = if (decisions) false else {
            val chromeHeight = subcompose("compact-measurement") {
                Measurement {
                    Header(request, compact)
                    BackFooter(request)
                }
            }.single().measure(natural).height
            available - chromeHeight < 72.dp.roundToPx()
        }
        // Keep the same details nodes across the fit threshold so a surviving
        // reading target can retain focus. Only their viewport and chrome change.
        val page = subcompose("page") {
            val pageModifier = if (pageScrolls) Modifier.verticalScroll(pageScroll) else Modifier
            CompositionLocalProvider(LocalReadingPosition provides reading) {
                LaunchedEffect(reading, decisions, availability) { reading.onAvailabilityChanged(decisions, availability) }
                Column(Modifier.fillMaxSize().then(pageModifier).testTag("page")) {
                    Header(request, compact)
                    val detailsModifier = when {
                        decisions -> Modifier
                        pageScrolls -> Modifier.height(120.dp)
                        else -> Modifier.weight(1f)
                    }
                    ScrollDetails(request, detailsModifier.onSizeChanged { reading.viewportHeight = it.height },
                        detailsScroll, onDetailsHeight, onConversation)
                    if (decisions) {
                        DecisionActions(request)
                        Spacer(Modifier.weight(1f))
                    }
                    BackFooter(request)
                }
            }
        }.single().measure(full)
        layout(full.maxWidth, available) { page.placeRelative(0, 0) }
    }
}

private class ReadingTarget {
    val focus = FocusRequester()
    val relocation = BringIntoViewRequester()
    var height = 0
}

private class ReadingPosition {
    val targets = mutableMapOf<String, ReadingTarget>()
    var focused: String? = null
    var viewportHeight = 0
    var announcement by mutableStateOf<String?>(null)
        private set
    private var previousAvailability: Boolean? = null
    private var previousMessage: String? = null

    suspend fun onAvailabilityChanged(available: Boolean, message: String) {
        val previous = previousAvailability
        val previousReason = previousMessage
        previousAvailability = available
        previousMessage = message
        if (previous == null) return
        if (previous == available) {
            // Same availability for a different reason, such as an eligible request
            // that did not fit going offline: keep a shown announcement truthful.
            if (announcement != null && message != previousReason) announcement = message
            return
        }

        // Decide after the resized viewport has been placed.
        withFrameNanos {}
        val anchor = focused
        val retained = anchor?.let(targets::get)?.takeIf { it.height in 1..viewportHeight }
        val fallback = anchor != null && retained == null
        val destination = if (fallback) targets[requestHeading] else retained
        if (fallback) destination?.focus?.requestFocus()
        destination?.relocation?.bringIntoView()
        announcement = message + if (fallback) headingFallback else ""
    }
}

private val LocalReadingPosition = compositionLocalOf<ReadingPosition?> { null }

@Composable
private fun readingAnchor(key: String, focusableText: Boolean = true): Modifier {
    val reading = LocalReadingPosition.current ?: return Modifier
    val target = remember { ReadingTarget() }
    DisposableEffect(reading, key, target) {
        reading.targets[key] = target
        onDispose { reading.targets.remove(key) }
    }
    val anchor = Modifier.focusRequester(target.focus)
        .onFocusChanged { if (it.isFocused) reading.focused = key }
        .onSizeChanged { target.height = it.height }
        .bringIntoViewRequester(target.relocation)
    return if (focusableText) anchor.focusable() else anchor
}

@Composable
private fun ReadingText(text: String, style: TextStyle, color: ComposeColor, isHeading: Boolean = false) {
    val anchor = if (isHeading) readingAnchor(requestHeading).semantics { heading() } else readingAnchor(text)
    Text(text, anchor, style = style, color = color)
}

/** Measurements share the rendered components. The probe is never placed or exposed in merged semantics. */
@Composable
private fun Measurement(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.clearAndSetSemantics { hideFromAccessibility() }, content = content)
}

@Composable
private fun Header(request: Request, compact: Boolean) {
    Column(Modifier.fillMaxWidth().background(palette.surface).testTag("header")) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ActionButton("‹ Back", modifier = Modifier.testTag("top-back"), enabled = request.enabled, wrap = true, onClick = {})
            Text("Policy request", Modifier.weight(1f).semantics { heading() }, style = Type.name, color = palette.text)
        }
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(request.status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Type.small, color = palette.textMuted)
            request.authPromptReturn?.let {
                Text(it.announcement, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = Type.small, color = palette.textMuted)
            }
            if (compact) Text(compactNotice, style = Type.label, color = palette.text)
        }
    }
}

@Composable
private fun Details(
    request: Request,
    onContentHeight: (Int) -> Unit = ignoreHeight,
    onConversation: (ConversationAction) -> Unit = {},
) {
    val write = request.target == Target.RetargetedWrite
    val destination = when (request.target) {
        Target.RetargetedWrite -> "/shared/atlas/review-snapshots/"
        Target.PublicNetwork -> "catalog.example:443"
        Target.PrivateNetwork -> "10.255.42.19:443"
    }
    Column(
        Modifier.fillMaxWidth().testTag("request-content")
            .then(if (onContentHeight === ignoreHeight) Modifier else Modifier.layoutHeight(onContentHeight))
            .padding(start = 16.dp, end = 18.dp, top = 14.dp, bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        ReadingText(if (write) "Write review snapshots" else "Connect to the catalog", Type.titleLarge, palette.text, isHeading = true)
        Detail("Requester", if (request.conversation == Conversation.Unlisted) "Lumen · no longer listed · Atlas sandbox" else "Lumen · Atlas sandbox · Dovetail host")
        Detail("Attempted action", if (write) "Save generated review snapshots from the atlas workspace." else "Fetch the reference catalog over HTTPS.")
        Detail("Host-resolved scope", destination)
        if (write) {
            Detail("Original path", "/work/atlas/output/review/")
            ReadingText("A symbolic link led to the shared directory shown above.", style = Type.small, color = palette.textMuted)
        }
        Detail("Policy change", if (write) "Allow writes under /shared/atlas/review-snapshots/." else "Allow outbound connections to $destination.")
        Detail("Reason", request.reason)
        if (request.restart) Detail("Restart consequence", request.restartConsequence)
        Detail("Persistent effect", request.persistentEffect)
        ReadingText(noReplay, style = Type.small, color = palette.text)
        if (request.target == Target.PrivateNetwork) {
            Detail("Private address", "The host classifies this as private network access. The sandbox will be able to reach this destination.")
        }
        ConversationRoute(request, onConversation)
        CloseControl(request)
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        ReadingText(label, style = Type.meta, color = palette.textMuted)
        ReadingText(value, style = Type.small, color = palette.text)
    }
}

@Composable
private fun ConversationRoute(request: Request, onConversation: (ConversationAction) -> Unit) {
    Column {
        when {
            request.phase == Phase.Failed ->
                ReadingText(askAlreadyDecided, style = Type.small, color = palette.textMuted)
            request.conversation == Conversation.Unlisted ->
                ReadingText(noListedAgent, style = Type.small, color = palette.textMuted)
            else -> {
                ActionButton(askWhy, readingAnchor(askWhy, focusableText = false), enabled = request.enabled, wrap = true) { onConversation(ConversationAction.Ask) }
                ReadingText(askExplanation, style = Type.small, color = palette.textMuted)
            }
        }
        if (request.conversation == Conversation.Direct) {
            ActionButton(directRoute, readingAnchor(directRoute, focusableText = false), enabled = request.enabled, wrap = true) { onConversation(ConversationAction.Open) }
        }
        if (request.conversation == Conversation.New && request.phase != Phase.Failed) {
            ReadingText(newRoute, style = Type.small, color = palette.textMuted)
        }
    }
}

@Composable
private fun ConversationPreview(conversation: Conversation, action: ConversationAction, modifier: Modifier, back: () -> Unit) {
    Column(
        modifier.background(palette.bg).verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        ActionButton("Back to request", wrap = true, onClick = back)
        if (conversation == Conversation.Direct) {
            Text("Conversation with Lumen", style = Type.titleLarge, color = palette.text)
            Detail("Draft", existingDraft)
            if (action == ConversationAction.Ask) Text(draftKept, style = Type.small, color = palette.textMuted)
        } else {
            Text("New conversation with Lumen", style = Type.titleLarge, color = palette.text)
            Detail("Draft", "Why do you need the policy change for this request?")
        }
        Text("Nothing was sent.", style = Type.small, color = palette.textMuted)
    }
}

@Composable
private fun CloseControl(request: Request) {
    Column {
        ActionButton("Close request", Modifier.testTag("close"), enabled = false, wrap = true, onClick = {})
        ReadingText(request.closeReason, style = Type.small, color = palette.textMuted)
        if (request.phase == Phase.Failed) {
            ReadingText("Closing does not undo or retry the decision.", style = Type.small, color = palette.textMuted)
        }
    }
}

@Composable
private fun DecisionActions(request: Request) {
    Column(Modifier.fillMaxWidth().testTag("decisions").padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PrimaryButton(request.approval, modifier = readingAnchor(request.approval, focusableText = false), onClick = {})
        ActionButton("Deny", Modifier.fillMaxWidth().then(readingAnchor("Deny", focusableText = false)), wrap = true, onClick = {})
    }
}

@Composable
private fun BackFooter(request: Request) {
    Box(Modifier.fillMaxWidth().background(palette.surface).testTag("footer").padding(horizontal = 8.dp)) {
        ActionButton("Back", Modifier.testTag("bottom-back"), enabled = request.enabled, wrap = true, onClick = {})
    }
}

@Composable
private fun ScrollDetails(
    request: Request,
    modifier: Modifier,
    scroll: ScrollState,
    onContentHeight: (Int) -> Unit,
    onConversation: (ConversationAction) -> Unit,
) {
    val cue = palette.textMuted
    Box(
        modifier.fillMaxWidth().testTag("details")
            .semantics { contentDescription = "Request details" }
            .drawWithContent {
                drawContent()
                val extent = scroll.maxValue
                if (extent > 0 && extent < Int.MAX_VALUE && size.height > 0) {
                    val thumb = size.height * (size.height / (size.height + extent))
                    val top = (size.height - thumb) * (scroll.value.toFloat() / extent)
                    drawRect(cue, Offset(size.width - 6.dp.toPx(), top), Size(2.dp.toPx(), thumb))
                }
            }
            .verticalScroll(scroll),
    ) {
        Details(request, onContentHeight, onConversation)
    }
}

private val ignoreHeight: (Int) -> Unit = {}

private fun Modifier.layoutHeight(onHeight: (Int) -> Unit): Modifier = layout { measurable, constraints ->
    val content = measurable.measure(constraints)
    onHeight(content.height)
    layout(content.width, content.height) { content.placeRelative(0, 0) }
}
