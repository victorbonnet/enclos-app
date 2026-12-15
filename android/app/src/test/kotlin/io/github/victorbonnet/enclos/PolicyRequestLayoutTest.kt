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
import androidx.compose.ui.semantics.LiveRegionMode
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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The policy request page's layout on Robolectric with synthetic requests: Approve and Deny appear only while the
 * consent details and the whole decisions block fit the viewport at once; otherwise the page says to make the window
 * taller and still scrolls through the details, Close request and the links. These are JVM fixture checks, not a
 * device, TalkBack or Switch Access run.
 */
/** A screen tall enough for the fit boundary of the short request at 130% text, and its height. */
private const val TALL = "w412dp-h1600dp-xhdpi"
private const val TALL_DP = 1600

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
    private var live by mutableStateOf(true)
    private val calls = mutableListOf<String>()

    private fun show(content: @Composable () -> Unit = {
        PolicyRequestLayout(
            back = { calls += "Back" },
            insets = WindowInsets(bottom = 48.dp),
            consentKey = policyConsentKey(request, requester),
            decidable = policyDecisionEnabled(request, null, live),
            decisions = { reviewed, answerable ->
                PolicyDecisions(request, null, live = live, closable = true, error = null, consentReviewed = reviewed,
                    answerable = answerable, decide = { calls += if (it) "Approve" else "Deny" }) { calls += "Close request" }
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
    private fun notice() = compose.onNodeWithText(POLICY_TALLER_NOTICE)
    private fun reduced() = compose.onAllNodesWithText(POLICY_TALLER_NOTICE).fetchSemanticsNodes().isNotEmpty()

    private fun scroll(pixels: Float) {
        page().performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, pixels)) }
        compose.waitForIdle()
    }

    private fun scrollRange() = page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    private fun traverse(observe: () -> Unit = {}) {
        val range = scrollRange()
        if (range.maxValue() > 0f) scroll(-1_000_000f)
        repeat(100) {
            observe()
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

    /**
     * No Approve or Deny anywhere in the tree accessibility services read, and the page says why: on screen unless
     * [scrolled] away (in a viewport too short to pin it, the notice scrolls with the details).
     */
    private fun assertNoDecisions(scrolled: Boolean = false) {
        notice().apply { if (scrolled) assertExists() else assertIsDisplayed() }
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        listOf("Approve", "Approve & restart", "Deny").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText(POLICY_REVIEW_REQUIRED).assertDoesNotExist()
    }

    /** Both decision controls drawn whole inside the viewport, and no notice. */
    private fun assertDecisionsFit() {
        notice().assertDoesNotExist()
        val visible = page().getUnclippedBoundsInRoot()
        listOf(approve(), action("Deny")).forEach { node ->
            val bounds = node.assertIsDisplayed().getUnclippedBoundsInRoot()
            assertTrue("Decision clipped: $bounds outside $visible", bounds.top >= visible.top && bounds.bottom <= visible.bottom)
        }
    }

    private fun density() = compose.activity.resources.displayMetrics.density

    /** The consent fields of [fixture] whose text is not wholly inside the viewport now. */
    private fun consentFields(fixture: PolicyRequest): MutableSet<String> {
        val fields = mutableSetOf(fixture.title, "Requested by $requester", "${fixture.host}/${fixture.sandbox}",
            fixture.action, fixture.shown, fixture.change, requireNotNull(fixture.reason))
        if (fixture.privateAddress) fields += "Includes private network addresses for this destination."
        if (fixture.restart) fields += "All running work in this sandbox will stop. Its services restart under the updated policy."
        return fields
    }

    private fun removeVisible(fields: MutableSet<String>) {
        val visible = page().getUnclippedBoundsInRoot()
        fields.removeAll { field ->
            val text = compose.onNodeWithText(field).getUnclippedBoundsInRoot()
            text.top >= visible.top && text.bottom <= visible.bottom &&
                text.left >= visible.left && text.right <= visible.right
        }
    }

    /** The smallest whole-dp window height at which the page shows its decisions, between [low] (too small) and [high]. */
    private fun fitHeight(low: Int = 0, high: Int = 915): Int {
        compose.runOnIdle { height = high.dp }
        assertFalse("The decisions must fit at $high dp", reduced())
        var lo = low
        var hi = high
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            compose.runOnIdle { height = mid.dp }
            compose.waitForIdle()
            if (reduced()) lo = mid else hi = mid
        }
        compose.runOnIdle { height = hi.dp }
        compose.waitForIdle()
        return hi
    }

    private fun network(scope: String) = short.copy(id = scope, target = scope, scope = scope, privateAddress = true,
        action = "Connect to $scope from the synthetic lab sandbox and check whether the fixture service responds. " +
            "Record the response in the temporary test log so a second test can compare the result.",
        change = "Allow the lab sandbox to connect to $scope. This destination is on a private network and the rule is " +
            "saved for the sandbox so its agents can reach the same fixture service during later runs.",
        reason = "The synthetic integration suite checks a fixture dependency that is available only through this test destination.")

    @Test fun phone_matrix_decides_only_when_consent_and_decisions_fit_in_both_themes() {
        val path = "/workspace/fixture/services/generated/openapi/typescript/temporary-build-output/clients/.cache"
        val cases = mapOf(
            "short" to short,
            "private-address" to network("10.0.0.1"),
            "test-vm-ssh" to network("10.0.0.22:22"),
            "long-path" to long.copy(kind = "write", target = "$path/requested-link", scope = path,
                action = "Write the generated client manifest and test build outputs to $path",
                change = "Allow writing to $path and everything beneath it."),
        )
        // Which of them fit a 360×800 dp window at each text size, as these fixtures measure on Robolectric.
        // Only the short request at 100%: the others are answered in a taller window (see the boundary test).
        val fitting = setOf("short-100")
        val fitted = mutableSetOf<String>()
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
            val size = "$name-${if (scale == 1f) 100 else 130}"
            val stem = "$size-${if (night) "dark" else "light"}"
            compose.onNodeWithContentDescription("Back").assertIsDisplayed()
            compose.onNodeWithText(fixture.title).assertIsDisplayed()
            capture(stem, "start")
            val fields = consentFields(fixture)
            if (!reduced()) {
                fitted += stem
                // The whole consent is in view at the start, beside both decisions.
                removeVisible(fields)
                assertTrue("$stem did not show all consent fields at once: $fields", fields.isEmpty())
                assertDecisionsFit()
                approve().assertIsEnabled()
                action("Deny").assertIsEnabled()
                approve().performClick()
                action("Deny").performClick()
                compose.onNodeWithContentDescription("Back").performClick()
                compose.runOnIdle { assertEquals("$stem calls", listOf("Approve", "Deny", "Back"), calls) }
            } else {
                assertNoDecisions()
                traverse { removeVisible(fields) }
                assertTrue("$stem did not show all consent fields: $fields", fields.isEmpty())
                // Scrolling through every detail still offers no decision.
                assertNoDecisions()
                action("Close request").performScrollTo().assertIsDisplayed().assertIsEnabled()
                capture(stem, "end")
                action("Close request").performClick()
                compose.onNodeWithContentDescription("Back").performClick()
                compose.runOnIdle { assertEquals("$stem calls", listOf("Close request", "Back"), calls) }
            }
        }
        // The expected cases fit, the same in both themes.
        assertEquals(fitting.flatMap { listOf("$it-light", "$it-dark") }.toSet(), fitted)
    }

    private fun capture(stem: String, stage: String) {
        screenshotFolder()?.resolve("policy-request")?.apply { mkdirs() }?.let {
            compose.onNodeWithTag("phone").captureRoboImage(it.resolve("$stem-$stage.png").absolutePath)
        }
    }

    @Config(qualifiers = TALL)
    @Test fun fit_boundary_is_exact_at_both_text_sizes_and_themes() {
        request = short
        width = 412.dp
        show()
        for (scale in listOf(1f, 1.3f)) for (night in listOf(false, true)) {
            compose.runOnIdle { font = scale; dark = night }
            compose.mainClock.advanceTimeBy(500)
            val fit = fitHeight(high = TALL_DP)
            val stem = "boundary-${if (scale == 1f) 100 else 130}-${if (night) "dark" else "light"}"
            assertDecisionsFit()
            approve().assertIsEnabled()
            val fields = consentFields(request)
            removeVisible(fields)
            assertTrue("$stem: consent not wholly visible beside the decisions: $fields", fields.isEmpty())
            capture(stem, "exact")
            compose.runOnIdle { height = (fit - 1).dp }
            assertNoDecisions()
            capture(stem, "one-dp-short")
            compose.runOnIdle { height = fit.dp }
            assertDecisionsFit()
        }
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Config(qualifiers = TALL)
    @Test fun state_transitions_keep_today_s_controls_for_requests_that_cannot_be_decided() {
        request = short
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)
        approve().assertIsEnabled()
        compose.runOnIdle { height = (fit - 1).dp }
        assertNoDecisions()
        action("Close request").performScrollTo().assertIsEnabled()

        // Offline: nothing could be decided, so the page is as before, its controls disabled and no window remedy.
        compose.runOnIdle { live = false }
        notice().assertDoesNotExist()
        approve().assertExists().assertIsNotEnabled()
        action("Deny").assertExists().assertIsNotEnabled()
        compose.onNodeWithText("Reconnect to ${short.host} and sync to respond.").assertExists()
        compose.runOnIdle { live = true }
        assertNoDecisions()

        // Applying (saved on another device): the saving state shows, not the remedy.
        compose.runOnIdle { request = short.copy(state = "applying") }
        notice().assertDoesNotExist()
        compose.onNodeWithText("Saving decision…").assertExists()
        compose.runOnIdle { request = short }
        assertNoDecisions()

        // A scope the phone cannot approve can still be denied: the remedy applies to Deny too. Its decisions block
        // has no review explanation, so it has its own, lower, fit height.
        compose.runOnIdle { request = short.copy(available = false); height = 400.dp }
        assertNoDecisions()
        compose.runOnIdle { height = TALL_DP.dp }
        notice().assertDoesNotExist()
        approve().assertIsNotEnabled()
        action("Deny").assertIsEnabled()

        // Back at the boundary, decisions return; a resize never decided, closed or confirmed anything.
        compose.runOnIdle { request = short; height = fit.dp }
        assertDecisionsFit()
        approve().assertIsEnabled()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Config(qualifiers = TALL)
    @Test fun scrolling_while_decisions_cannot_fit_earns_no_review() {
        request = short.copy(conversation = "fixture-conversation")
        links = true
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)
        compose.runOnIdle { height = (fit - 1).dp }
        assertNoDecisions()
        traverse()
        // The links are outside the fit, so the page still scrolls at the boundary: the consent's top is
        // scrolled away when the decisions return, and that review must be earned again from the top.
        compose.runOnIdle { height = fit.dp }
        assertTrue("Precondition: consent top scrolled away", scrollRange().value() > 20 * density())
        assertReviewRequired()
        action("Deny").assertIsEnabled()
        scroll(-1_000_000f)
        approve().assertIsEnabled()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test fun tiny_window_offers_no_decision_but_close_and_back() {
        request = long
        height = 145.dp
        font = 2f
        show()
        assertNoDecisions()
        // Too short to pin the notice beside the details: it is the scroll's first item.
        assertTrue(notice().getUnclippedBoundsInRoot().top >= page().getUnclippedBoundsInRoot().top)
        action("Close request").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        assertNoDecisions(scrolled = true)
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("Close request", "Back"), calls) }
    }

    @Test fun zero_viewport_offers_no_decision() {
        request = long
        height = 0.dp
        show()
        compose.runOnIdle { height = 145.dp }
        assertNoDecisions()
        action("Close request").performScrollTo().assertIsEnabled()
    }

    @Test fun consent_changes_return_to_the_start_but_supplemental_changes_do_not() {
        request = short.copy(conversation = "fixture-conversation")
        links = true
        show()
        fitHeight()
        approve().assertIsEnabled()
        action("Open conversation →").performScrollTo().assertIsDisplayed()
        val scrolled = scrollRange().value()
        assertTrue(scrolled > 0f)
        // The conversation link is supplemental, outside the consent key: the place is kept.
        compose.runOnIdle { request = request.copy(conversation = "another-conversation") }
        assertEquals(scrolled, scrollRange().value(), 0f)
        compose.runOnIdle { requester = "Writer" }
        assertEquals(0f, scrollRange().value(), 0f)
        // At the start the whole consent is in view beside the decisions.
        approve().assertIsEnabled()
        compose.runOnIdle { request = request.copy(id = "another-request") }
        assertEquals(0f, scrollRange().value(), 0f)
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test fun terminal_outcome_and_failed_close_are_reachable_in_a_small_window() {
        height = 240.dp
        request = long.copy(state = "approved")
        show()
        compose.onNodeWithText("Approved · policy updated").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(POLICY_REVIEW_REQUIRED).assertDoesNotExist()
        notice().assertDoesNotExist()
        action("Deny").assertDoesNotExist()
        compose.runOnIdle { request = request.copy(state = "failed") }
        compose.onNodeWithText("Decision needs review on the host").performScrollTo().assertIsDisplayed()
        notice().assertDoesNotExist()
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
            notice().assertDoesNotExist()
            action("Approve").performScrollTo().assertIsEnabled().performClick()
            action("Deny").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle { assertTrue(bridge.types().isEmpty()) }

            // Too short for the consent and decisions together: no decision, Close still works.
            compose.runOnIdle { height = 300.dp }
            assertNoDecisions()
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
