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
import androidx.compose.ui.unit.DpRect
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

/** A screen tall enough for the fit boundary of the short request at 130% text, and its height. */
private const val TALL = "w412dp-h1600dp-xhdpi"
private const val TALL_DP = 1600

/**
 * The reduced policy request page ([PolicyRequestPage]) on Robolectric with synthetic requests: Approve and Deny are
 * on screen only while the header, the whole consent, the links and Close request, both decisions and the footer fit
 * the window at once, unscrolled; otherwise the header says to make the window taller and the rest scrolls. The
 * production screen's choice between this page and the earlier one (a restart or offline request in a short window)
 * is checked through [PolicyRequestScreen]. These are JVM fixture checks: no device, TalkBack, Switch Access, host or
 * runtime is involved, and the geometry is Robolectric's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolicyRequestPageTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val short = probeRequest(long = false, state = "pending")
    private val long = probeRequest(long = true, state = "pending")
    private val worker = Agent(short.host, "lab/worker", "hermes", emptyList(), displayName = "Worker")
    private var request by mutableStateOf(short)
    private var requester by mutableStateOf("Worker")
    private var height by mutableStateOf(800.dp)
    private var width by mutableStateOf(360.dp)
    private var font by mutableStateOf(1f)
    private var dark by mutableStateOf(false)
    private var links by mutableStateOf(false)
    private var opensNew by mutableStateOf(false)
    private var live by mutableStateOf(true)
    private var operation by mutableStateOf<PolicyRequestAction?>(null)
    private var error by mutableStateOf<String?>(null)
    private val calls = mutableListOf<String>()

    /** The reduced page as [PolicyRequestScreen] composes it, with synthetic state and recorded callbacks. */
    @Composable
    private fun Page() {
        val enabled = policyDecisionEnabled(request, operation, live)
        PolicyRequestPage(
            back = { calls += "Back" },
            insets = WindowInsets(bottom = 48.dp),
            consentKey = policyConsentKey(request, requester),
            status = policyStatus(request, operation, connected = live, live = live),
            error = error,
            decidable = enabled,
            decisions = { PolicyDecisionActions(request, enabled) { calls += if (it) "Approve" else "Deny" } },
            after = {
                if (links) PolicyRequestRoutes(request, { requester }, worker, true, { calls += "Ask" }, { calls += "Open conversation" },
                    saving = policySaving(request, operation), closing = operation == PolicyRequestAction.Close, opensNew = opensNew)
                PolicyCloseControl(request, operation, live, closable = true) { calls += "Close request" }
            },
        ) { PolicyConsentFields(request) { requester } }
    }

    private fun show(content: @Composable () -> Unit = { Page() }) {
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
    private fun approveLabel() = if (request.restart) "Approve & restart" else "Approve"
    private fun approve() = action(approveLabel())
    private fun deny() = action("Deny")
    private fun page() = compose.onNodeWithTag(PolicyRequestTags.PAGE)
    private fun region(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot()
    private fun window() = region("phone")
    private fun notice() = compose.onNodeWithText(POLICY_TALLER_NOTICE)
    private fun decisionsShown() = compose.onAllNodes(hasText("Deny") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()

    @Test fun an_unavailable_request_without_a_reason_shows_only_the_general_explanation() {
        request = short.copy(available = false, reason = null, change = "")
        show()

        compose.onNodeWithText(POLICY_CANNOT_APPROVE).assertIsDisplayed()
        compose.onNodeWithText("Reason").assertDoesNotExist()
        approve().assertDoesNotExist()
        deny().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("Deny"), calls) }
    }

    private fun scroll(pixels: Float) {
        page().performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, pixels)) }
        compose.waitForIdle()
    }

    private fun scrollRange() = page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    /** Scrolls the page from its start to its end a third of a viewport at a time, calling [observe] at each place. */
    private fun traverse(observe: () -> Unit = {}) {
        val range = scrollRange()
        if (range.maxValue() > 0f) scroll(-1_000_000f)
        repeat(200) {
            observe()
            if (range.value() >= range.maxValue()) return
            scroll(page().fetchSemanticsNode().boundsInRoot.height / 3)
        }
        error("Scroll did not reach the end of the request")
    }

    /** Neither Approve nor Deny anywhere in the tree accessibility services read, and the header says why. */
    private fun assertNoDecisions(notice: Boolean = true) {
        listOf("Approve", "Approve & restart", "Deny").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        if (notice) notice().assertExists().assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        else notice().assertDoesNotExist()
    }

    /** The consent fields of [fixture], as the reduced page writes them. */
    private fun consentFields(fixture: PolicyRequest): MutableSet<String> {
        val fields = mutableSetOf(fixture.title, "$requester · ${fixture.sandbox} sandbox · ${fixture.host}",
            fixture.action, fixture.shown, fixture.change, requireNotNull(fixture.reason),
            "Approval is saved for the whole sandbox. Every agent learns its active policy for later work.",
            "The attempted action is not replayed automatically.")
        if (fixture.privateAddress) fields += "Includes private network addresses for this destination."
        if (fixture.restart) fields += "All running work in this sandbox will stop. Its services restart under the updated policy."
        return fields
    }

    private fun DpRect.within(outer: DpRect) = top >= outer.top && bottom <= outer.bottom && left >= outer.left && right <= outer.right

    /** Removes from [fields] those wholly inside [viewport] now. */
    private fun removeVisible(fields: MutableSet<String>, viewport: DpRect) {
        fields.removeAll { compose.onNodeWithText(it).getUnclippedBoundsInRoot().within(viewport) }
    }

    /**
     * While [traverse] scrolls in steps of a third of the viewport: records which fields' start and end have been in
     * the page's viewport, so a field taller than the viewport counts once both have (the steps overlap, skipping
     * nothing between them). Returns the fields not yet seen whole.
     */
    private fun unseenWhileScrolling(fields: Set<String>): () -> Set<String> {
        val starts = mutableSetOf<String>()
        val ends = mutableSetOf<String>()
        traverse {
            val viewport = region(PolicyRequestTags.PAGE)
            for (field in fields) {
                val text = compose.onNodeWithText(field).getUnclippedBoundsInRoot()
                if (text.top >= viewport.top && text.top < viewport.bottom) starts += field
                if (text.bottom <= viewport.bottom && text.bottom > viewport.top) ends += field
            }
        }
        return { fields.filterNot { it in starts && it in ends }.toSet() }
    }

    /**
     * Both decisions on screen whole and enabled, with every consent field wholly in view above them at once, between
     * the header and the decisions, and nothing to scroll.
     */
    private fun assertDecisionsBesideWholeConsent() {
        notice().assertDoesNotExist()
        page().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.ScrollBy))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.VerticalScrollAxisRange))
        val screen = window()
        val header = region(PolicyRequestTags.HEADER)
        val details = region(PolicyRequestTags.DETAILS)
        val decisions = region(PolicyRequestTags.DECISIONS)
        val footer = region(PolicyRequestTags.FOOTER)
        assertTrue("header $header, details $details", header.bottom <= details.top)
        assertTrue("details $details, decisions $decisions", details.bottom <= decisions.top)
        assertTrue("decisions $decisions, footer $footer", decisions.bottom <= footer.top && footer.bottom <= screen.bottom)
        val fields = consentFields(request)
        removeVisible(fields, DpRect(screen.left, header.bottom, screen.right, decisions.top))
        assertTrue("Consent not wholly in view beside the decisions: $fields", fields.isEmpty())
        listOf(approve(), deny()).forEach { it.assertIsDisplayed().assertIsEnabled() }
        listOf(approve(), deny()).forEach { assertTrue(it.getUnclippedBoundsInRoot().within(decisions)) }
    }

    /** The smallest whole-dp window height at which the page shows its decisions, between [low] (too small) and [high]. */
    private fun fitHeight(low: Int = 0, high: Int = 915): Int {
        compose.runOnIdle { height = high.dp }
        assertTrue("The decisions must fit at $high dp", decisionsShown())
        var lo = low
        var hi = high
        while (hi - lo > 1) {
            val mid = (lo + hi) / 2
            compose.runOnIdle { height = mid.dp }
            if (decisionsShown()) hi = mid else lo = mid
        }
        compose.runOnIdle { height = hi.dp }
        return hi
    }

    private fun capture(stem: String) {
        screenshotFolder()?.resolve("policy-request-page")?.apply { mkdirs() }?.let {
            compose.onNodeWithTag("phone").captureRoboImage(it.resolve("$stem.png").absolutePath)
        }
    }

    private fun network(scope: String) = short.copy(id = scope, target = scope, scope = scope, privateAddress = true,
        action = "Connect to $scope from the synthetic lab sandbox and check whether the fixture service responds. " +
            "Record the response in the temporary test log so a second test can compare the result.",
        change = "Allow the lab sandbox to connect to $scope. This destination is on a private network and the rule is " +
            "saved for the sandbox so its agents can reach the same fixture service during later runs.",
        reason = "The synthetic integration suite checks a fixture dependency that is available only through this test destination.")

    @Test fun phone_matrix_decides_only_beside_the_whole_consent_in_both_themes() {
        val path = "/workspace/fixture/services/generated/openapi/typescript/temporary-build-output/clients/.cache"
        val cases = mapOf(
            "short" to short,
            "private-address" to network("10.0.0.1"),
            "long-path" to long.copy(kind = "write", target = "$path/requested-link", scope = path,
                action = "Write the generated client manifest and test build outputs to $path",
                change = "Allow writing to $path and everything beneath it."),
        )
        val fitted = mutableSetOf<String>()
        show()
        for ((name, fixture) in cases) for (scale in listOf(1f, 1.3f)) for (night in listOf(false, true)) {
            compose.runOnIdle {
                request = fixture.copy(id = "$name-$scale-$night")
                font = scale
                dark = night
                calls.clear()
            }
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
            val stem = "$name-${if (scale == 1f) 100 else 130}-${if (night) "dark" else "light"}"
            compose.onNodeWithText("Policy request").assertIsDisplayed()
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Pending · connected and freshly synced")
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
            compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsDisplayed()
            compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertIsDisplayed()
            capture("$stem-start")
            if (decisionsShown()) {
                fitted += stem
                assertDecisionsBesideWholeConsent()
                approve().performClick()
                deny().performClick()
                compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).performClick()
                compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).performClick()
                compose.runOnIdle { assertEquals(stem, listOf("Approve", "Deny", "Back", "Back"), calls) }
            } else {
                assertNoDecisions()
                notice().assertIsDisplayed()
                val unseen = unseenWhileScrolling(consentFields(fixture))()
                assertTrue("$stem did not show all consent fields: $unseen", unseen.isEmpty())
                // Scrolling through every detail still offers no decision.
                assertNoDecisions()
                action("Close request").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
                capture("$stem-end")
                compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertIsDisplayed().performClick()
                compose.runOnIdle { assertEquals(stem, listOf("Close request", "Back"), calls) }
            }
        }
        assertTrue("The short request at 100% fits a 360×800 dp window: $fitted", "short-100-light" in fitted && "short-100-dark" in fitted)
        assertFalse("The long request at 130% cannot fit a 360×800 dp window", "long-path-130-light" in fitted)
    }

    @Config(qualifiers = TALL)
    @Test fun exact_fit_is_the_page_s_natural_height_and_one_dp_less_offers_no_decision() {
        width = 412.dp
        show()
        for (fixture in listOf(short, short.copy(restart = true, id = "restart"))) for (scale in listOf(1f, 1.3f)) for (night in listOf(false, true)) {
            compose.runOnIdle { request = fixture; font = scale; dark = night }
            compose.mainClock.advanceTimeBy(500)
            val fit = fitHeight(high = TALL_DP)
            val stem = "boundary-${if (fixture.restart) "restart" else "plain"}-${if (scale == 1f) 100 else 130}-${if (night) "dark" else "light"}"
            assertDecisionsBesideWholeConsent()
            // Independently of the threshold the page computes: the regions it lays out add up to between one dp
            // less than the window and the window, so the boundary is the page's own natural height.
            val total = listOf(PolicyRequestTags.HEADER, PolicyRequestTags.PAGE, PolicyRequestTags.DECISIONS, PolicyRequestTags.FOOTER)
                .sumOf { region(it).let { r -> (r.bottom - r.top).value.toDouble() } }
            assertTrue("$stem: regions $total dp, window $fit dp", total <= fit + 0.01 && total > fit - 1)
            capture("$stem-exact")
            compose.runOnIdle { height = (fit - 1).dp }
            assertNoDecisions()
            notice().assertIsDisplayed()
            action("Close request").performScrollTo().assertIsEnabled()
            capture("$stem-one-dp-short")
            compose.runOnIdle { height = fit.dp }
            assertDecisionsBesideWholeConsent()
        }
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Config(qualifiers = TALL)
    @Test fun a_kept_scroll_position_or_resize_never_brings_a_decision_beside_hidden_consent() {
        request = short.copy(conversation = "fixture-conversation")
        links = true
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)
        // In a smaller window, scroll to the very end, so the consent's start is far out of view. (One dp short, the
        // page without its decisions has nothing to scroll: the notice is shorter than the decisions it replaces.)
        compose.runOnIdle { height = (fit - 200).dp }
        assertNoDecisions()
        traverse()
        assertTrue("Precondition: scrolled past the consent's start", scrollRange().value() > 0f)
        assertTrue(compose.onNodeWithTag(PolicyRequestTags.TITLE).getUnclippedBoundsInRoot().bottom < region(PolicyRequestTags.PAGE).top)
        // Grow to the exact fit: the decisions come back only with the whole consent in view, from its start.
        compose.runOnIdle { height = fit.dp }
        assertDecisionsBesideWholeConsent()
        assertTrue(compose.onNodeWithTag(PolicyRequestTags.TITLE).getUnclippedBoundsInRoot().top >= region(PolicyRequestTags.HEADER).bottom)
        // Every height around the boundary, shrinking then growing, with the page scrolled to its end whenever it
        // scrolls: Approve and Deny are both present or both absent, and present only beside the whole consent.
        val heights = (fit - 240..fit + 60 step 5) + (fit + 60 downTo fit - 240 step 7)
        for (h in heights) {
            compose.runOnIdle { height = h.dp }
            val approveShown = compose.onAllNodes(hasText(approveLabel()) and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
            assertEquals("At $h dp, Approve and Deny together", approveShown, decisionsShown())
            assertEquals("At $h dp", h >= fit, approveShown)
            if (approveShown) assertDecisionsBesideWholeConsent()
            else {
                assertNoDecisions()
                // To the end, wherever the page was kept (it may be there already).
                page().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
                compose.waitForIdle()
                assertNoDecisions()
            }
        }
        // Both decisions, tapped beside the whole consent, are the only calls.
        compose.runOnIdle { height = fit.dp }
        assertDecisionsBesideWholeConsent()
        approve().performClick()
        deny().performClick()
        compose.runOnIdle { assertEquals(listOf("Approve", "Deny"), calls) }
    }

    @Config(qualifiers = TALL)
    @Test fun scrolling_cannot_move_the_consent_while_the_decisions_show() {
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)
        val title = compose.onNodeWithTag(PolicyRequestTags.TITLE).getUnclippedBoundsInRoot()
        // Nothing on the page scrolls: no scroll action anywhere, nor a scroll container to bring a decision into
        // view through (performScrollTo finds none), so nothing can move the consent.
        assertTrue(compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollBy)).fetchSemanticsNodes().isEmpty())
        assertTrue(runCatching { deny().performScrollTo() }.isFailure)
        assertTrue(runCatching { approve().performScrollTo() }.isFailure)
        assertEquals(title, compose.onNodeWithTag(PolicyRequestTags.TITLE).getUnclippedBoundsInRoot())
        assertDecisionsBesideWholeConsent()
        // In a smaller window the page scrolls, and scrolling it anywhere offers no decision.
        compose.runOnIdle { height = (fit - 200).dp }
        traverse { assertNoDecisions() }
        scroll(-1_000_000f)
        assertNoDecisions()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Config(qualifiers = TALL)
    @Test fun requests_nothing_could_decide_state_why_without_the_window_remedy() {
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)
        for (h in listOf(fit - 1, fit)) {
            compose.runOnIdle { height = h.dp }
            // Offline: the header says the details may be stale; no decision and no remedy, Close disabled with why.
            compose.runOnIdle { live = false }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Offline · cached details may be stale")
            assertNoDecisions(notice = false)
            action("Close request").performScrollTo().assertIsNotEnabled()
            compose.onNodeWithText("Reconnect to ${short.host} and sync to respond.").assertExists()
            compose.runOnIdle { live = true }
            // Saving a decision: the header says so; no decision, Close disabled.
            compose.runOnIdle { operation = PolicyRequestAction.Approve }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Saving decision")
            assertNoDecisions(notice = false)
            action("Close request").performScrollTo().assertIsNotEnabled()
            compose.runOnIdle { operation = PolicyRequestAction.Close }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Closing request")
            assertNoDecisions(notice = false)
            compose.runOnIdle { operation = null }
            // Saved on another device and applying, then failed, then approved: the header carries the outcome.
            compose.runOnIdle { request = short.copy(state = "applying") }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Saving decision")
            assertNoDecisions(notice = false)
            compose.runOnIdle { request = short.copy(state = "failed") }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Decision needs review on the host")
            assertNoDecisions(notice = false)
            action("Close request").performScrollTo().assertIsEnabled()
            compose.runOnIdle { request = short.copy(state = "approved") }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Approved · policy updated")
            assertNoDecisions(notice = false)
            action("Close request").assertDoesNotExist()
            compose.runOnIdle { request = short }
        }
        // Offline in a smaller window, scrolled to the end, then live at the fit: decisions only beside the whole
        // consent, from its start; what was scrolled offline counts for nothing.
        compose.runOnIdle { height = (fit - 200).dp; live = false }
        traverse()
        assertTrue("Precondition: scrolled while offline", scrollRange().value() > 0f)
        compose.runOnIdle { height = fit.dp; live = true }
        assertDecisionsBesideWholeConsent()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Config(qualifiers = TALL)
    @Test fun an_unavailable_request_shows_the_hosts_step_verbatim_and_can_be_denied() {
        val reason = "Host step [unrecognized]: open the sandbox settings.\nThen retry from the host."
        request = short.copy(available = false, reason = reason, restart = true)
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)

        compose.onNodeWithText(POLICY_CANNOT_APPROVE).assertIsDisplayed()
        compose.onNodeWithText(reason).assertIsDisplayed()
        compose.onNodeWithText("Approve").assertDoesNotExist()
        compose.onNodeWithText("Approve & restart").assertDoesNotExist()
        deny().assertIsDisplayed().assertIsEnabled().performClick()
        compose.runOnIdle { assertEquals(listOf("Deny"), calls) }

        compose.runOnIdle { height = (fit - 1).dp }
        assertNoDecisions()
        compose.onNodeWithText(reason).assertIsDisplayed()
    }

    @Config(qualifiers = TALL)
    @Test fun an_error_is_announced_in_the_header_and_counts_toward_the_fit() {
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)
        compose.runOnIdle { error = "Nothing was sent. The screen lock was cancelled." }
        compose.onNodeWithText("Nothing was sent. The screen lock was cancelled.").assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite))
        assertTrue(compose.onNodeWithText("Nothing was sent. The screen lock was cancelled.").getUnclippedBoundsInRoot()
            .within(region(PolicyRequestTags.HEADER)))
        // The header grew by the error's line, so the same window no longer holds the whole page.
        assertNoDecisions()
        val withError = fitHeight(low = fit, high = TALL_DP)
        assertTrue(withError > fit)
        assertDecisionsBesideWholeConsent()
    }

    @Test fun a_tiny_window_puts_back_beside_the_page_and_offers_no_decision() {
        request = long
        height = 145.dp
        font = 2f
        show()
        compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsDisplayed()
        compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertDoesNotExist()
        assertNoDecisions()
        action("Close request").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        assertNoDecisions()
        compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("Close request", "Back"), calls) }
    }

    @Test fun a_zero_viewport_offers_no_decision() {
        request = long
        height = 0.dp
        show()
        compose.runOnIdle { height = 145.dp }
        assertNoDecisions()
        action("Close request").performScrollTo().assertIsEnabled()
    }

    @Test fun consent_changes_return_to_the_start_but_supplemental_changes_do_not() {
        request = long.copy(conversation = "fixture-conversation")
        links = true
        show()
        assertNoDecisions()
        action("Open conversation").performScrollTo().assertIsDisplayed()
        val scrolled = scrollRange().value()
        assertTrue(scrolled > 0f)
        compose.runOnIdle { request = request.copy(conversation = "another-conversation") }
        assertEquals(scrolled, scrollRange().value(), 0f)
        compose.runOnIdle { request = request.copy(state = "applying") }
        assertTrue(scrollRange().value() > 0f)
        compose.runOnIdle { request = request.copy(state = "pending") }
        assertTrue(scrollRange().value() > 0f)
        compose.runOnIdle { requester = "Writer" }
        assertEquals(0f, scrollRange().value(), 0f)
        action("Open conversation").performScrollTo()
        compose.runOnIdle { request = request.copy(id = "another-request") }
        assertEquals(0f, scrollRange().value(), 0f)
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test fun ask_why_says_nothing_is_sent_and_routes_without_deciding() {
        request = short.copy(conversation = "fixture-conversation")
        links = true
        height = 915.dp
        show()
        compose.onNodeWithText(POLICY_ASK_NOTE).assertExists()
        action("Ask Worker why").performScrollTo().performClick()
        action("Open conversation").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("Ask", "Open conversation"), calls) }
    }

    private val closeNote = "Closing only removes this request from the Inbox. It does not approve or deny access, undo earlier changes, or resume work."

    /** The normal pending controls: Ask why, Open conversation and Close request enabled, Close's explanation, no wait. */
    private fun assertPendingControls(askLabel: String = "Ask Worker why") {
        listOf(askLabel, "Open conversation", "Close request").forEach { action(it).assertExists().assertIsEnabled() }
        compose.onNodeWithText(closeNote).assertExists()
        compose.onNodeWithText(POLICY_SAVING_WAIT).assertDoesNotExist()
    }

    /**
     * A decision being saved: the header says so; neither decision nor the window remedy; Ask why, Open conversation
     * and Close request on the page, disabled (a tap does nothing), with the wait in place of Close's explanation.
     */
    private fun assertSavingControls(askLabel: String? = "Ask Worker why") {
        compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Saving decision")
        assertNoDecisions(notice = false)
        listOfNotNull(askLabel, "Open conversation", "Close request").forEach {
            action(it).performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
        }
        if (askLabel == null) compose.onAllNodes(hasText("why", substring = true) and hasClickAction()).assertCountEquals(0)
        compose.onNodeWithText(POLICY_SAVING_WAIT).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(closeNote).assertDoesNotExist()
        compose.onNodeWithText(policyNewConversationNote(requester)).assertDoesNotExist()
        compose.onNodeWithText("Reconnect to ${request.host} and sync to respond.").assertDoesNotExist()
    }

    @Config(qualifiers = TALL)
    @Test fun saving_a_decision_disables_ask_open_and_close_and_says_to_wait() {
        val pending = short.copy(conversation = "fixture-conversation")
        request = pending
        links = true
        width = 412.dp
        show()
        val fit = fitHeight(high = TALL_DP)
        assertDecisionsBesideWholeConsent()
        assertPendingControls()
        for (h in listOf(fit, fit - 1, fit - 200)) {
            compose.runOnIdle { height = h.dp }
            // This phone's Approve, then Deny, in flight while the host still says pending.
            for (op in listOf(PolicyRequestAction.Approve, PolicyRequestAction.Deny)) {
                compose.runOnIdle { operation = op }
                assertSavingControls()
                compose.runOnIdle { operation = null }
            }
            // The host applying a decision, from this phone or another.
            compose.runOnIdle { request = pending.copy(state = "applying") }
            assertSavingControls()
            compose.onNodeWithText("Reconnect to ${pending.host} and sync to check the decision.").assertDoesNotExist()
            // Offline, it also says how to check the decision.
            compose.runOnIdle { live = false }
            assertSavingControls()
            compose.onNodeWithText("Reconnect to ${pending.host} and sync to check the decision.").assertExists()
            // A scope the phone cannot approve was never one to ask about: no Ask why while it is saved either.
            compose.runOnIdle { live = true; request = pending.copy(state = "applying", available = false) }
            assertSavingControls(askLabel = null)
            compose.runOnIdle { request = pending }
        }
        // Saved, the normal pending controls come back at the fit, unchanged, beside the decisions and whole consent.
        compose.runOnIdle { height = fit.dp }
        assertDecisionsBesideWholeConsent()
        assertPendingControls()
        // Closing is not saving a decision: Close says so, disabled, with its own explanation and no wait;
        // Ask why and Open conversation stay disabled too while submitting.
        compose.runOnIdle { operation = PolicyRequestAction.Close }
        compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Closing request")
        action("Closing request…").performScrollTo().assertIsNotEnabled()
        action("Ask Worker why").performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
        action("Open conversation").performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
        compose.onNodeWithText(closeNote).assertExists()
        compose.onNodeWithText(POLICY_SAVING_WAIT).assertDoesNotExist()
        compose.runOnIdle { operation = null }
        // A failed decision is not being saved: Close request and Open conversation work again; Ask why is not offered.
        compose.runOnIdle { request = pending.copy(state = "failed") }
        action("Close request").performScrollTo().assertIsEnabled()
        action("Open conversation").assertIsEnabled()
        action("Ask Worker why").assertDoesNotExist()
        compose.onNodeWithText(POLICY_SAVING_WAIT).assertDoesNotExist()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Config(qualifiers = TALL)
    @Test fun the_new_conversation_line_shows_only_for_a_new_conversation_and_counts_toward_the_fit() {
        links = true
        width = 412.dp
        show()
        for ((scale, night) in listOf(1f to false, 1.3f to true)) {
            compose.runOnIdle { font = scale; dark = night; opensNew = false; calls.clear() }
            compose.mainClock.advanceTimeBy(500)
            val note = policyNewConversationNote(requester)
            compose.onNodeWithText(note).assertDoesNotExist()
            val fit = fitHeight(high = TALL_DP)
            assertDecisionsBesideWholeConsent()
            // Asking would open a new conversation: the line says so, under Ask why's note, above the decisions.
            compose.runOnIdle { opensNew = true }
            compose.onNodeWithText(note).assertExists()
            // It is part of the page measured for the fit: the same window no longer holds the whole page.
            assertNoDecisions()
            val withLine = fitHeight(low = fit, high = TALL_DP)
            assertTrue("$scale: $withLine > $fit", withLine > fit)
            assertDecisionsBesideWholeConsent()
            val line = compose.onNodeWithText(note).assertIsDisplayed().getUnclippedBoundsInRoot()
            val askNote = compose.onNodeWithText(POLICY_ASK_NOTE).getUnclippedBoundsInRoot()
            assertTrue("$scale: line $line, note $askNote", line.top >= askNote.bottom)
            assertTrue("$scale: line $line", line.bottom <= region(PolicyRequestTags.DECISIONS).top)
            compose.runOnIdle { height = (withLine - 1).dp }
            assertNoDecisions()
            capture("new-conversation-${if (scale == 1f) 100 else 130}-${if (night) "dark" else "light"}-one-dp-short")
            compose.runOnIdle { height = withLine.dp }
            capture("new-conversation-${if (scale == 1f) 100 else 130}-${if (night) "dark" else "light"}-exact")
            // Asking still only routes, and still says nothing is sent and a draft is kept.
            action("Ask Worker why").performClick()
            compose.onNodeWithText(POLICY_ASK_NOTE).assertExists()
            // While a decision is saved, Ask why is disabled and the line goes.
            compose.runOnIdle { operation = PolicyRequestAction.Approve }
            assertSavingControls()
            compose.runOnIdle { operation = null }
            assertDecisionsBesideWholeConsent()
            compose.onNodeWithText(note).assertExists()
            compose.runOnIdle { assertEquals(listOf("Ask"), calls) }
        }
    }

    // The production screen: which page it shows, and that its decisions keep their confirmation.

    private fun production(fixture: PolicyRequest, fresh: Boolean = true, body: (AppModel, FakeBridge) -> Unit) {
        request = fixture
        val model = fixtureModel()
        val bridge = FakeBridge()
        try {
            bridge.attach(model, fixture.host, files = false)
            model.paired.add(fixtureHost(fixture.host))
            model.agents.add(worker)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[fixture.host] = setOf("approval.close")
            if (fresh) model.approvalsFresh[fixture.host] = true
            model.approvals[fixture.key] = fixture
            show {
                PolicyRequestScreen(model, fixture.key, back = { calls += "Back" },
                    openChat = { calls += "Open conversation" }, ask = { calls += "Ask" }, insets = WindowInsets(bottom = 48.dp))
            }
            body(model, bridge)
        } finally {
            model.endFixture()
        }
    }

    private fun earlierPage() = compose.onAllNodesWithText("Sandbox policy").fetchSemanticsNodes().isNotEmpty()

    @Config(qualifiers = TALL)
    @Test fun production_reduced_page_keeps_confirmation_and_close_sends_immediately() {
        height = TALL_DP.dp
        width = 412.dp
        production(short) { model, bridge -> productionReduced(model, bridge) }
    }

    private fun productionReduced(model: AppModel, bridge: FakeBridge) {
        compose.onNodeWithText("Policy request").assertIsDisplayed()
        compose.onNodeWithText(POLICY_ASK_NOTE).assertIsDisplayed()
        assertFalse(earlierPage())
        assertDecisionsBesideWholeConsent()
        // No unlocker in this activity: the confirmation cannot be given, so nothing is sent.
        approve().performClick()
        deny().performClick()
        compose.runOnIdle { assertTrue(bridge.types().isEmpty()) }
        // Too short for the whole page: no decision, Close still sends.
        compose.runOnIdle { height = 300.dp }
        assertFalse("A pending request that needs no restart keeps the reduced page in a short window", earlierPage())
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
        assertNoDecisions(notice = false)
    }

    @Config(qualifiers = TALL)
    @Test fun production_says_ask_why_opens_a_new_conversation_only_without_the_request_s_own() {
        height = TALL_DP.dp
        width = 412.dp
        val own = Conversation(short.host, short.agent, "c1")
        production(short.copy(conversation = "c1")) { model, bridge ->
            val ask = "Ask ${model.agentLabel(worker.address)} why"
            val note = policyNewConversationNote(model.agentLabel(worker.address))
            // The phone does not hold the request's conversation: asking opens a new one, and the page says so.
            action(ask).assertIsEnabled()
            compose.onNodeWithText(note).assertIsDisplayed()
            action("Open conversation").assertDoesNotExist()
            assertDecisionsBesideWholeConsent()
            // Held as the agent's direct, unarchived conversation: asking puts the question there, so no line.
            compose.runOnIdle { model.conversations.add(own) }
            compose.onNodeWithText(note).assertDoesNotExist()
            action("Open conversation").assertIsEnabled()
            assertDecisionsBesideWholeConsent()
            // Archived, a group or another agent's: a new conversation again.
            for (other in listOf(own.copy(archived = true), own.copy(members = listOf(short.agent, "lab/other")), own.copy(agent = "lab/other"))) {
                compose.runOnIdle { model.conversations[0] = other }
                compose.onNodeWithText(note).assertIsDisplayed()
                assertDecisionsBesideWholeConsent()
            }
            // A proxy refusal never has its own conversation: the line names the agent it asks.
            compose.runOnIdle { model.conversations[0] = own; model.approvals[short.key] = short.copy(agent = "", conversation = "c1"); request = model.approvals[short.key]!! }
            compose.onNodeWithText(note).assertExists()
            // Nothing was sent, and no draft was touched, by the page saying where asking goes.
            compose.runOnIdle {
                assertTrue(bridge.types().isEmpty())
                assertTrue(model.outgoing.unsent.isEmpty())
                assertTrue(calls.isEmpty())
            }
        }
    }

    @Test fun state_update_keeps_long_request_position_and_shows_terminal_outcome() {
        height = 460.dp
        production(long) { model, _ ->
            // Start at the end of the long request so a terminal result remains visible after the host update.
            scroll(1_000_000f)
            val before = scrollRange().value()
            assertTrue(before > 0f)
            compose.runOnIdle {
                model.approvals[long.key] = long.copy(state = "applying")
                request = long.copy(state = "applying")
            }
            compose.waitForIdle()
            assertTrue(scrollRange().value() > 0f)
            assertEquals("applying keeps the view at the end after controls leave", scrollRange().maxValue(), scrollRange().value(), 0f)
            compose.onNodeWithText("Saving decision…").assertIsDisplayed()
            compose.runOnIdle {
                model.approvals[long.key] = long.copy(state = "approved")
                request = long.copy(state = "approved")
            }
            compose.waitForIdle()
            assertTrue(scrollRange().value() > 0f)
            assertEquals("approved keeps the view at the end after controls leave", scrollRange().maxValue(), scrollRange().value(), 0f)
            compose.onNodeWithText("Approved · policy updated").assertIsDisplayed()
            // State updates preserve the viewport only; changed consent resets the scroll position and key.
            assertEquals(policyConsentKey(long, requester), policyConsentKey(long.copy(state = "approved"), requester))
            assertTrue(policyConsentKey(long, requester) != policyConsentKey(long.copy(reason = "Changed consent"), requester))
            compose.runOnIdle {
                model.approvals[long.key] = long.copy(reason = "Changed consent")
                request = long.copy(reason = "Changed consent")
            }
            compose.waitForIdle()
            assertEquals("consent content change resets to the top", 0f, scrollRange().value(), 0f)
        }
    }

    @Config(qualifiers = TALL)
    @Test fun production_saving_states_disable_ask_open_and_close() {
        height = TALL_DP.dp
        width = 412.dp
        val fixture = short.copy(conversation = "c1")
        production(fixture) { model, bridge ->
            val ask = "Ask ${model.agentLabel(worker.address)} why"
            compose.runOnIdle { model.conversations.add(Conversation(fixture.host, fixture.agent, "c1")) }
            assertDecisionsBesideWholeConsent()
            assertPendingControls(ask)
            compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsEnabled()
            compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertIsEnabled()
            // This phone's decision in flight, as a sent Approve or Deny leaves it, while the host still says pending.
            for (op in listOf(PolicyRequestAction.Approve, PolicyRequestAction.Deny)) {
                compose.runOnIdle { model.pendingApprovalActions[fixture.key] = PendingPolicyRequestAction("m-$op", op) }
                assertSavingControls(ask)
                compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsNotEnabled()
                compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertIsNotEnabled()
                compose.runOnIdle { model.pendingApprovalActions.remove(fixture.key) }
                assertDecisionsBesideWholeConsent()
                assertPendingControls(ask)
                compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsEnabled()
                compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertIsEnabled()
            }
            // The host applying the decision: Ask why stays on the page, disabled, for the agent it would ask.
            compose.runOnIdle { model.approvals[fixture.key] = fixture.copy(state = "applying"); request = model.approvals[fixture.key]!! }
            assertSavingControls(ask)
            compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsNotEnabled()
            compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertIsNotEnabled()
            // Applied: the outcome, no Close request, the links back as they are for a decided request.
            compose.runOnIdle { model.approvals[fixture.key] = fixture.copy(state = "approved"); request = model.approvals[fixture.key]!! }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Approved · policy updated")
            action("Close request").assertDoesNotExist()
            action("Open conversation").assertIsEnabled()
            compose.onNodeWithTag(PolicyRequestTags.TOP_BACK).assertIsEnabled()
            compose.onNodeWithTag(PolicyRequestTags.BOTTOM_BACK).assertIsEnabled()
            compose.onNodeWithText(POLICY_SAVING_WAIT).assertDoesNotExist()
            compose.runOnIdle { assertTrue(bridge.types().isEmpty()) }
        }
    }

    @Config(qualifiers = TALL)
    @Test fun production_closing_disables_ask_and_open_until_not_closing() {
        height = TALL_DP.dp
        width = 412.dp
        val fixture = short.copy(conversation = "c1")
        production(fixture) { model, bridge ->
            val ask = "Ask ${model.agentLabel(worker.address)} why"
            compose.runOnIdle { model.conversations.add(Conversation(fixture.host, fixture.agent, "c1")) }
            assertDecisionsBesideWholeConsent()
            assertPendingControls(ask)
            // While closing/submitting, Ask why, Open conversation and Close are disabled and cannot invoke navigation.
            compose.runOnIdle { model.pendingApprovalActions[fixture.key] = PendingPolicyRequestAction("m-close", PolicyRequestAction.Close) }
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Closing request")
            assertNoDecisions(notice = false)
            action("Closing request…").performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
            action(ask).performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
            action("Open conversation").performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
            compose.runOnIdle { assertTrue(calls.isEmpty()) }
            // Once not closing, Ask why and Open conversation retain their normal enabled navigation behavior.
            compose.runOnIdle { model.pendingApprovalActions.remove(fixture.key) }
            assertDecisionsBesideWholeConsent()
            assertPendingControls(ask)
            action(ask).assertIsEnabled().performClick()
            action("Open conversation").assertIsEnabled().performClick()
            compose.runOnIdle {
                assertEquals(listOf("Ask", "Open conversation"), calls)
                assertTrue(bridge.types().isEmpty())
            }
        }
    }

    @Test fun production_earlier_page_closing_disables_ask_and_open_until_not_closing() {
        val fixture = long.copy(conversation = "c1")
        production(fixture) { model, bridge ->
            compose.runOnIdle {
                height = 460.dp
                model.conversations.add(Conversation(fixture.host, fixture.agent, "c1"))
            }
            assertEarlierPageWithoutDecisions()
            val ask = "Ask ${model.agentLabel(worker.address)} why →"
            compose.runOnIdle { model.pendingApprovalActions[fixture.key] = PendingPolicyRequestAction("m-close", PolicyRequestAction.Close) }
            action("Closing request…").performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
            action(ask).performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
            action("Open conversation →").performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
            compose.runOnIdle { assertTrue(calls.isEmpty()) }
            compose.runOnIdle { model.pendingApprovalActions.remove(fixture.key) }
            action(ask).performScrollTo().assertIsEnabled().performClick()
            action("Open conversation →").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle {
                assertEquals(listOf("Ask", "Open conversation"), calls)
                assertTrue(bridge.types().isEmpty())
            }
        }
    }

    /**
     * The earlier page in a window it does not fit: its look as before (Sandbox policy, no notice), neither Approve nor
     * Deny in the tree, and the rest still scrolls.
     */
    private fun assertEarlierPageWithoutDecisions() {
        assertTrue(earlierPage())
        notice().assertDoesNotExist()
        listOf("Approve", "Approve & restart", "Deny").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText(POLICY_REVIEW_REQUIRED).assertDoesNotExist()
    }

    @Test fun production_restart_request_in_a_short_window_keeps_the_earlier_page() = production(long) { _, _ ->
        // At the reference's short size, the earlier page, which cannot show the consent and the decisions at once.
        compose.runOnIdle { height = 460.dp }
        assertEarlierPageWithoutDecisions()
        // Scrolling to the end, past the consent, brings no decision; nor does a resize that keeps that offset.
        scroll(1_000_000f)
        assertTrue(scrollRange().value() > 0f)
        assertEarlierPageWithoutDecisions()
        action("Close request").assertIsDisplayed().assertIsEnabled()
        compose.runOnIdle { width = 412.dp; height = PolicyShortWindow - 1.dp }
        assertEarlierPageWithoutDecisions()
        scroll(1_000_000f)
        compose.runOnIdle { width = 360.dp; height = 300.dp }
        assertEarlierPageWithoutDecisions()
        compose.runOnIdle { height = 460.dp }
        // The edge of the short window: below it the earlier page, at it the reduced one.
        compose.runOnIdle { height = PolicyShortWindow - 1.dp }
        assertTrue(earlierPage())
        compose.runOnIdle { height = PolicyShortWindow }
        assertFalse(earlierPage())
        assertNoDecisions()
        // A standard height (the approved restart frame) is the reduced page: this restart request does not fit
        // a 360×915 dp window, so it says to make the window taller and offers no decision.
        compose.runOnIdle { height = 915.dp }
        assertFalse(earlierPage())
        compose.onNodeWithText("Policy request").assertIsDisplayed()
        assertNoDecisions()
        notice().assertIsDisplayed()
        // Back to the short window, the earlier page, still without decisions.
        compose.runOnIdle { height = 460.dp }
        assertEarlierPageWithoutDecisions()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test fun production_offline_request_keeps_the_earlier_page_only_in_a_short_window() = production(short, fresh = false) { _, _ ->
        compose.runOnIdle { height = 460.dp }
        assertEarlierPageWithoutDecisions()
        compose.onNodeWithText("Reconnect to ${short.host} and sync to respond.").assertExists()
        scroll(1_000_000f)
        compose.runOnIdle { width = 412.dp; height = 470.dp }
        assertEarlierPageWithoutDecisions()
        compose.runOnIdle { width = 360.dp; height = 800.dp }
        assertFalse(earlierPage())
        compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextContains("cached details may be stale", substring = true)
        assertNoDecisions(notice = false)
        action("Close request").performScrollTo().assertIsNotEnabled()
    }
}
