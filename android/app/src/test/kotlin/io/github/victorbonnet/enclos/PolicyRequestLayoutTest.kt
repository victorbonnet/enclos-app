package io.github.victorbonnet.enclos

import android.app.Application
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.screenshots.screenshotFolder
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolicyRequestLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val short = probeRequest(long = false, state = "pending")
    private val long = probeRequest(long = true, state = "pending")
    private val worker = Agent(short.host, "lab/worker", "hermes", emptyList(), displayName = "Worker")
    private var request by mutableStateOf(long)
    private var requester by mutableStateOf("Worker")
    private var height by mutableStateOf(800.dp)
    private var width by mutableStateOf(360.dp)
    private var font by mutableStateOf(1f)
    private var dark by mutableStateOf(false)
    private var links by mutableStateOf(false)
    private val calls = mutableListOf<String>()

    private fun show(content: @Composable () -> Unit = {
        PolicyRequestLayout(
            back = { calls += "Back" },
            insets = WindowInsets(bottom = 48.dp),
            consentKey = policyConsentKey(request, requester),
            decisions = { reviewed ->
                PolicyDecisions(request, null, live = true, closable = true, error = null, consentReviewed = reviewed,
                    decide = { calls += if (it) "Approve" else "Deny" }) { calls += "Close request" }
            },
            supplemental = {
                if (links) PolicyRequestLinks(request, { requester }, worker, true, {},
                    { calls += "Open conversation" })
            },
        ) { PolicyConsentDetails(request) { requester } }
    }) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, font)) {
                EnclosTheme(dark = dark) {
                    Box(Modifier.width(width).height(height).testTag("phone")) { content() }
                }
            }
        }
        compose.runOnUiThread {
            val activity = compose.activity
            WindowCompat.setDecorFitsSystemWindows(activity.window, false)
            val root = activity.findViewById<ViewGroup>(android.R.id.content)
            val status = WindowInsetsCompat.Type.statusBars()
            val bars = WindowInsetsCompat.Builder()
                .setInsets(status, Insets.of(0, 48, 0, 0))
                .setVisible(status, true).build().toWindowInsets()!!
            root.setOnApplyWindowInsetsListener { _, _ -> bars }
            root.dispatchApplyWindowInsets(bars)
            root.requestApplyInsets()
        }
        compose.waitForIdle()
    }

    private fun action(label: String) = compose.onNode(hasText(label) and hasClickAction())
    private fun approve() = action(if (request.restart) "Approve & restart" else "Approve")
    private fun page() = compose.onNodeWithTag(PolicyRequestTags.PAGE)

    private fun scroll(pixels: Float) {
        page().performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, pixels)) }
        compose.waitForIdle()
    }

    private fun scrollRange() = page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    private fun traverse(observe: () -> Unit = {}) {
        scroll(-1_000_000f)
        repeat(100) {
            observe()
            val range = scrollRange()
            if (range.value() >= range.maxValue()) return
            val viewport = page().fetchSemanticsNode().boundsInRoot.height
            scroll(viewport / 3)
        }
        error("Scroll did not reach the end of the request")
    }

    private fun assertReviewRequired() {
        approve().assertIsNotEnabled().assert(SemanticsMatcher.expectValue(
            SemanticsProperties.StateDescription, POLICY_REVIEW_REQUIRED))
        compose.onNodeWithText(POLICY_REVIEW_REQUIRED).assertExists()
    }

    private fun network(scope: String) = short.copy(id = scope, target = scope, scope = scope, privateAddress = true,
        action = "Connect to $scope from the synthetic lab sandbox and check whether the fixture service responds. " +
            "Record the response in the temporary test log so a second test can compare the result.",
        change = "Allow the lab sandbox to connect to $scope. This destination is on a private network and the rule is " +
            "saved for the sandbox so its agents can reach the same fixture service during later runs.",
        reason = "The synthetic integration suite checks a fixture dependency that is available only through this test destination.")

    @Test fun phone_matrix_shows_all_consent_and_keeps_actions_reachable_in_both_themes() {
        val path = "/workspace/fixture/services/generated/openapi/typescript/temporary-build-output/clients/.cache"
        val cases = mapOf(
            "short" to short,
            "private-address" to network("10.0.0.1"),
            "test-vm-ssh" to network("10.0.0.22:22"),
            "long-path" to long.copy(kind = "write", target = "$path/requested-link", scope = path,
                action = "Write the generated client manifest and test build outputs to $path",
                change = "Allow writing to $path and everything beneath it."),
        )
        show()
        for ((name, fixture) in cases) for (scale in listOf(1f, 1.3f)) for (night in listOf(false, true)) {
            compose.runOnIdle {
                request = fixture.copy(id = "$name-$scale-$night")
                font = scale
                dark = night
                calls.clear()
            }
            // EnclosTheme animates palette colors. Advance through the transition so the captured
            // matrix shows the actual light/dark palette rather than an unreadable crossfade frame.
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
            val stem = "$name-${if (scale == 1f) 100 else 130}-${if (night) "dark" else "light"}"
            compose.onNodeWithContentDescription("Back").assertIsDisplayed()
            compose.onNodeWithText("Make the window taller to answer this request").assertDoesNotExist()
            compose.onNodeWithText(fixture.title).assertIsDisplayed()
            capture(stem, "start")
            val fields = mutableSetOf(fixture.title, "Requested by Worker", "${fixture.host}/${fixture.sandbox}",
                fixture.action, fixture.shown, fixture.change, requireNotNull(fixture.reason))
            if (fixture.privateAddress) fields += "Includes private network addresses for this destination."
            if (fixture.restart) fields += "All running work in this sandbox will stop. Its services restart under the updated policy."
            traverse {
                val visible = page().getUnclippedBoundsInRoot()
                fields.removeAll { field ->
                    val text = compose.onNodeWithText(field).getUnclippedBoundsInRoot()
                    text.top >= visible.top && text.bottom <= visible.bottom &&
                        text.left >= visible.left && text.right <= visible.right
                }
            }
            assertTrue("$stem did not show all consent fields: $fields", fields.isEmpty())
            approve().performScrollTo().assertIsDisplayed().assertIsEnabled()
            action("Deny").assertIsDisplayed().assertIsEnabled()
            capture(stem, "actions")
            approve().performClick()
            action("Deny").performClick()
            compose.onNodeWithContentDescription("Back").performClick()
            compose.runOnIdle { assertEquals(listOf("Approve", "Deny", "Back"), calls) }
        }
    }

    private fun capture(stem: String, stage: String) {
        screenshotFolder()?.resolve("policy-request")?.apply { mkdirs() }?.let {
            compose.onNodeWithTag("phone").captureRoboImage(it.resolve("$stem-$stage.png").absolutePath)
        }
    }

    @Test fun tiny_window_can_deny_after_jumping_past_unread_consent() {
        height = 145.dp
        font = 2f
        show()
        assertReviewRequired()
        action("Deny").performScrollTo().assertIsDisplayed().assertIsEnabled()
        assertReviewRequired()
        approve().performClick()
        action("Deny").performClick()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("Deny", "Back"), calls) }
    }

    @Test fun resizing_after_a_jump_cannot_finish_review_but_scrolling_can() {
        height = 145.dp
        show()
        assertReviewRequired()
        action("Deny").performScrollTo()
        assertReviewRequired()
        compose.runOnIdle { height = 330.dp; width = 412.dp }
        assertReviewRequired()
        compose.runOnIdle { height = 910.dp }
        assertReviewRequired()
        traverse()
        approve().assertIsEnabled()
        compose.runOnIdle { height = 145.dp }
        approve().assertIsEnabled()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test fun consent_changes_reset_review_but_supplemental_changes_do_not() {
        show()
        traverse()
        approve().assertIsEnabled()
        compose.runOnIdle { links = true; request = request.copy(conversation = "fixture-conversation") }
        action("Open conversation →").performScrollTo().assertIsDisplayed()
        approve().assertIsEnabled()
        compose.runOnIdle { requester = "Writer" }
        assertReviewRequired()
        assertEquals(0f, scrollRange().value(), 0f)
        traverse()
        approve().assertIsEnabled()
        compose.runOnIdle { request = request.copy(change = request.change.replace("Allow", "Grant")) }
        assertReviewRequired()
        traverse()
        approve().assertIsEnabled()
        compose.runOnIdle { request = request.copy(id = "another-request") }
        assertReviewRequired()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test fun zero_viewport_cannot_review_consent() {
        height = 0.dp
        show()
        compose.runOnIdle { height = 145.dp }
        assertReviewRequired()
        action("Deny").performScrollTo().assertIsEnabled()
        assertReviewRequired()
    }

    @Test fun terminal_outcome_and_failed_close_are_reachable_in_a_small_window() {
        height = 240.dp
        request = long.copy(state = "approved")
        show()
        compose.onNodeWithText("Approved · policy updated").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(POLICY_REVIEW_REQUIRED).assertDoesNotExist()
        action("Deny").assertDoesNotExist()
        compose.runOnIdle { request = request.copy(state = "failed") }
        compose.onNodeWithText("Decision needs review on the host").performScrollTo().assertIsDisplayed()
        action("Close request").performScrollTo().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("Close request"), calls) }
    }

    @Test fun production_decisions_keep_confirmation_and_close_still_sends_immediately() {
        val model = fixtureModel()
        val bridge = FakeBridge()
        val host = short.host
        try {
            bridge.attach(model, host, files = false)
            model.paired.add(fixtureHost(host))
            model.agents.add(worker)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[host] = setOf("approval.close")
            model.approvalsFresh[host] = true
            model.approvals[short.key] = short
            show { PolicyRequestScreen(model, short.key, back = { calls += "Back" }, openChat = {},
                insets = WindowInsets(bottom = 48.dp)) }
            traverse()
            action("Approve").performScrollTo().assertIsEnabled().performClick()
            action("Deny").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle { assertTrue(bridge.types().isEmpty()) }
            action("Close request").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle {
                assertEquals(listOf("approval.close"), bridge.types())
                assertEquals(short.id, bridge.ofType("approval.close").single().getString("request"))
                model.approvals[short.key] = short.copy(state = "closed")
            }
            compose.runOnIdle { assertEquals(listOf("Back"), calls) }
            compose.runOnIdle { model.approvals.remove(short.key) }
            compose.onNodeWithText("This request is no longer available. Connect to its host to sync.").assertIsDisplayed()
            action("Deny").assertDoesNotExist()
        } finally {
            model.endFixture()
        }
    }
}
