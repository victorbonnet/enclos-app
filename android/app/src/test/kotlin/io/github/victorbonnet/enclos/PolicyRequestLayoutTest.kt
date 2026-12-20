package io.github.victorbonnet.enclos

import android.app.Application
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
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
 * The earlier policy request page ([PolicyRequestLayout]), kept for restart and offline requests in a short window,
 * on Robolectric with synthetic requests: its look is unchanged, and Approve and Deny are composed only while the
 * whole consent and the decisions fit its viewport at once, unscrolled; otherwise neither is, and the page scrolls as
 * before. JVM fixture checks: no device, TalkBack, host or runtime is involved, and the geometry is Robolectric's.
 */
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
    private var operation by mutableStateOf<PolicyRequestAction?>(null)
    private val calls = mutableListOf<String>()

    // Checked at every frame that draws the decisions: the consent and the decisions wholly on screen, unclipped.
    private var consent: LayoutCoordinates? = null
    private var decisionsAt: LayoutCoordinates? = null
    private var phone: LayoutCoordinates? = null
    private var drawnDecisions = 0
    private val exposed = mutableListOf<String>()

    private fun LayoutCoordinates.whole(): Boolean {
        val shown = boundsInRoot()
        return isAttached && shown.height >= size.height - 0.5f && shown.width >= size.width - 0.5f
    }

    private fun show(content: @Composable () -> Unit = {
        PolicyRequestLayout(
            back = { calls += "Back" },
            insets = WindowInsets(bottom = 48.dp),
            consentKey = policyConsentKey(request, requester),
            decisions = { reviewed, answerable ->
                Column(Modifier.onGloballyPositioned { decisionsAt = it }.drawWithContent {
                    if (answerable) {
                        drawnDecisions++
                        val details = consent
                        val decisions = decisionsAt
                        // Above the 48 dp navigation bar of the fixture window, and unclipped by the scroll viewport.
                        val floor = (phone?.boundsInRoot()?.bottom ?: 0f) - 48.dp.toPx() + 0.5f
                        if (details == null || decisions == null || !details.whole() || !decisions.whole() ||
                            decisions.boundsInRoot().bottom > floor) {
                            exposed += "decisions drawn beside consent out of view at ${height}, ${width}"
                        }
                    }
                    drawContent()
                }) {
                    PolicyDecisions(request, operation, live = live, closable = true, error = null, consentReviewed = reviewed,
                        answerable = answerable, decide = { calls += if (it) "Approve" else "Deny" }) { calls += "Close request" }
                }
            },
            supplemental = {
                if (links) PolicyRequestLinks(request, { requester }, worker, true, {},
                    { calls += "Open conversation" })
            },
        ) { Column(Modifier.onGloballyPositioned { consent = it }) { PolicyConsentDetails(request) { requester } } }
    }) {
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, font)) {
                EnclosTheme(dark = dark) {
                    Box(Modifier.width(width).height(height).testTag("phone").onGloballyPositioned { phone = it }) { content() }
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
    private fun decisionsShown() = compose.onAllNodes(hasText("Deny") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
    private fun scrollable() = page().fetchSemanticsNode().config.contains(SemanticsActions.ScrollBy)

    private fun scroll(pixels: Float) {
        page().performSemanticsAction(SemanticsActions.ScrollBy) { assertTrue(it(0f, pixels)) }
        compose.waitForIdle()
    }

    private fun scrollRange() = page().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]

    private fun traverse(observe: () -> Unit = {}) {
        if (!scrollable()) return observe()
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

    /** The consent fields of [fixture], as the earlier page writes them. */
    private fun consentFields(fixture: PolicyRequest): MutableSet<String> {
        val fields = mutableSetOf(fixture.title, "Requested by $requester", "${fixture.host}/${fixture.sandbox}",
            fixture.action, fixture.shown, fixture.change, requireNotNull(fixture.reason),
            "Approval is saved for the whole sandbox. Every agent learns its active policy for later work. The attempted action is not replayed automatically.")
        if (fixture.privateAddress) fields += "Includes private network addresses for this destination."
        if (fixture.restart) fields += "All running work in this sandbox will stop. Its services restart under the updated policy."
        return fields
    }

    private fun DpRect.within(outer: DpRect) = top >= outer.top && bottom <= outer.bottom && left >= outer.left && right <= outer.right

    /** The earlier page's look (its top bar, no notice), and neither Approve nor Deny anywhere in the tree. */
    private fun assertNoDecisions() {
        compose.onNodeWithText(POLICY_TALLER_NOTICE).assertDoesNotExist()
        listOf("Approve", "Approve & restart", "Deny").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNodeWithText(POLICY_REVIEW_REQUIRED).assertDoesNotExist()
    }

    /**
     * Both decisions on screen whole and enabled, every consent field wholly inside the page's viewport above them at
     * once, and nothing to scroll.
     */
    private fun assertDecisionsBesideWholeConsent() {
        compose.onNodeWithText(POLICY_TALLER_NOTICE).assertDoesNotExist()
        page().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.ScrollBy))
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.VerticalScrollAxisRange))
        val viewport = region(PolicyRequestTags.PAGE)
        val details = region(PolicyRequestTags.DETAILS)
        val decisions = region(PolicyRequestTags.DECISIONS)
        assertTrue("details $details, decisions $decisions", details.bottom <= decisions.top)
        // Nothing squeezed: a column cuts its last child first, and the supplemental block (last, with a 20 dp bottom
        // padding) keeps at least that padding, inside the viewport.
        val last = region(PolicyRequestTags.SUPPLEMENTAL)
        assertTrue("squeezed: supplemental $last, viewport $viewport", last.height >= 19.5.dp && last.bottom <= viewport.bottom + 0.5.dp)
        val fields = consentFields(request)
        fields.removeAll { compose.onNodeWithText(it).getUnclippedBoundsInRoot().within(DpRect(viewport.left, viewport.top, viewport.right, decisions.top)) }
        assertTrue("Consent not wholly in view beside the decisions: $fields", fields.isEmpty())
        listOf(approve(), deny()).forEach { it.assertIsDisplayed().assertIsEnabled() }
        listOf(approve(), deny()).forEach { assertTrue(it.getUnclippedBoundsInRoot().within(viewport)) }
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

    private fun network(scope: String) = short.copy(id = scope, target = scope, scope = scope, privateAddress = true,
        action = "Connect to $scope from the synthetic lab sandbox and check whether the fixture service responds. " +
            "Record the response in the temporary test log so a second test can compare the result.",
        change = "Allow the lab sandbox to connect to $scope. This destination is on a private network and the rule is " +
            "saved for the sandbox so its agents can reach the same fixture service during later runs.",
        reason = "The synthetic integration suite checks a fixture dependency that is available only through this test destination.")

    @Test fun phone_matrix_decides_only_beside_the_whole_unscrolled_consent_in_both_themes() {
        val path = "/workspace/fixture/services/generated/openapi/typescript/temporary-build-output/clients/.cache"
        val cases = mapOf(
            "short" to short,
            "private-address" to network("10.0.0.1"),
            "test-vm-ssh" to network("10.0.0.22:22"),
            "long-path" to long.copy(kind = "write", target = "$path/requested-link", scope = path,
                action = "Write the generated client manifest and test build outputs to $path",
                change = "Allow writing to $path and everything beneath it."),
        )
        val fitted = mutableListOf<String>()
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
            compose.onNodeWithText("Sandbox policy").assertIsDisplayed()
            compose.onNodeWithText(fixture.title).assertIsDisplayed()
            capture(stem, "start")
            if (decisionsShown()) {
                fitted += stem
                assertDecisionsBesideWholeConsent()
                approve().performClick()
                deny().performClick()
                compose.onNodeWithContentDescription("Back").performClick()
                compose.runOnIdle { assertEquals(listOf("Approve", "Deny", "Back"), calls) }
            } else {
                assertNoDecisions()
                // Everything is still there to read, by scrolling, and Close request is reachable.
                val fields = consentFields(fixture)
                traverse {
                    val visible = page().getUnclippedBoundsInRoot()
                    fields.removeAll { compose.onNodeWithText(it).getUnclippedBoundsInRoot().within(visible) }
                    assertNoDecisions()
                }
                assertTrue("$stem did not show all consent fields: $fields", fields.isEmpty())
                action("Close request").performScrollTo().assertIsDisplayed().assertIsEnabled()
                capture(stem, "end")
            }
        }
        assertTrue("The short request at 100% fits a 360×800 dp window: $fitted", "short-100-light" in fitted && "short-100-dark" in fitted)
        assertFalse("The long-path request cannot fit a 360×800 dp window: $fitted", fitted.any { it.startsWith("long-path") })
        assertTrue(exposed.toString(), exposed.isEmpty())
    }

    private fun capture(stem: String, stage: String) {
        screenshotFolder()?.resolve("policy-request")?.apply { mkdirs() }?.let {
            compose.onNodeWithTag("phone").captureRoboImage(it.resolve("$stem-$stage.png").absolutePath)
        }
    }

    @Config(qualifiers = "w412dp-h1600dp-xhdpi")
    @Test fun exact_fit_shows_the_decisions_and_one_dp_less_hides_both() {
        show()
        for (fixture in listOf(short, short.copy(restart = true, id = "restart"))) for (scale in listOf(1f, 1.3f)) for (night in listOf(false, true)) {
            compose.runOnIdle { request = fixture.copy(id = "${fixture.id}-$scale-$night"); font = scale; dark = night }
            val fit = fitHeight(high = 1600)
            assertDecisionsBesideWholeConsent()
            compose.runOnIdle { height = (fit - 1).dp }
            assertNoDecisions()
            assertTrue("One dp short, the page scrolls as before", scrollable())
        }
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        assertTrue(drawnDecisions > 0)
        assertTrue(exposed.toString(), exposed.isEmpty())
    }

    @Test fun a_kept_scroll_offset_or_resize_never_exposes_a_decision_beside_hidden_consent() {
        request = short.copy(restart = true)
        show()
        val fit = fitHeight()
        // Scrolled to the end in a window one dp short: the consent's start is out of view, and no decision exists.
        compose.runOnIdle { height = 300.dp }
        scroll(1_000_000f)
        assertTrue(scrollRange().value() > 0f)
        assertNoDecisions()
        // Growing straight to the fit keeps no offset: nothing scrolls, and the whole consent is above the decisions.
        compose.runOnIdle { height = fit.dp }
        assertDecisionsBesideWholeConsent()
        // One dp short again, scrolled to the end; then a resize that changes the width too, then the fit again.
        compose.runOnIdle { height = (fit - 1).dp }
        assertNoDecisions()
        scroll(1_000_000f)
        assertNoDecisions()
        compose.runOnIdle { width = 412.dp; height = 320.dp }
        assertNoDecisions()
        scroll(1_000_000f)
        compose.runOnIdle { width = 360.dp; height = fit.dp }
        assertDecisionsBesideWholeConsent()
        // A wider window fits with less height: the same request, scrolled, then grown only in width.
        compose.runOnIdle { height = (fit - 40).dp }
        assertNoDecisions()
        scroll(1_000_000f)
        compose.runOnIdle { width = 600.dp }
        if (decisionsShown()) assertDecisionsBesideWholeConsent() else assertNoDecisions()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        assertTrue(drawnDecisions > 0)
        assertTrue(exposed.toString(), exposed.isEmpty())
    }

    @Test fun tiny_window_offers_no_decision_but_close_and_back_stay_reachable() {
        height = 145.dp
        font = 2f
        show()
        assertNoDecisions()
        action("Close request").performScrollTo().assertIsDisplayed().assertIsEnabled().performClick()
        assertNoDecisions()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("Close request", "Back"), calls) }
        assertTrue(exposed.toString(), exposed.isEmpty())
    }

    @Test fun zero_viewport_offers_no_decision() {
        height = 0.dp
        show()
        compose.runOnIdle { height = 145.dp }
        assertNoDecisions()
        action("Close request").performScrollTo().assertIsEnabled()
        assertNoDecisions()
    }

    @Test fun consent_changes_return_to_the_start_but_supplemental_changes_do_not() {
        request = short
        height = 300.dp
        show()
        scroll(200f)
        val kept = scrollRange().value()
        assertTrue(kept > 0f)
        compose.runOnIdle { links = true; request = request.copy(conversation = "fixture-conversation") }
        assertEquals(kept, scrollRange().value(), 0f)
        compose.runOnIdle { requester = "Writer" }
        assertEquals(0f, scrollRange().value(), 0f)
        scroll(200f)
        compose.runOnIdle { request = request.copy(change = request.change.replace("Allow", "Grant")) }
        assertEquals(0f, scrollRange().value(), 0f)
        assertNoDecisions()
        // Where it all fits, the links count toward the fit and are on screen too.
        compose.runOnIdle { height = 915.dp }
        assertDecisionsBesideWholeConsent()
        action("Open conversation →").assertIsDisplayed()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
    }

    @Test fun offline_and_in_flight_requests_keep_their_status_without_decisions_in_a_small_window() {
        height = 300.dp
        live = false
        show()
        assertNoDecisions()
        compose.onNodeWithText("Reconnect to ${request.host} and sync to respond.").performScrollTo().assertIsDisplayed()
        action("Close request").performScrollTo().assertIsNotEnabled()
        compose.runOnIdle { live = true; operation = PolicyRequestAction.Approve }
        assertNoDecisions()
        compose.onNodeWithText("Saving decision…").performScrollTo().assertIsDisplayed()
        // Where it fits, the disabled decisions show as they did, with their status.
        compose.runOnIdle { request = short; height = 915.dp }
        action("Saving decision…").assertIsDisplayed().assertIsNotEnabled()
        deny().assertIsDisplayed().assertIsNotEnabled()
        compose.runOnIdle { assertTrue(calls.isEmpty()) }
        assertTrue(exposed.toString(), exposed.isEmpty())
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

    // The production screen keeps this earlier page for a restart request in a short window ([policyKeepsEarlierPage]);
    // other requests get the reduced page (PolicyRequestPageTest).
    @Test fun production_short_window_restart_offers_no_decision_and_close_still_sends_immediately() {
        val model = fixtureModel()
        val bridge = FakeBridge()
        val restart = long
        val host = restart.host
        height = 460.dp
        try {
            bridge.attach(model, host, files = false)
            model.paired.add(fixtureHost(host))
            model.agents.add(worker)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[host] = setOf("approval.close")
            model.approvalsFresh[host] = true
            model.approvals[restart.key] = restart
            show { PolicyRequestScreen(model, restart.key, back = { calls += "Back" }, openChat = {},
                insets = WindowInsets(bottom = 48.dp)) }
            compose.onNodeWithText("Sandbox policy").assertIsDisplayed()
            traverse { assertNoDecisions() }
            assertNoDecisions()
            action("Close request").performScrollTo().assertIsEnabled().performClick()
            compose.runOnIdle {
                assertEquals(listOf("approval.close"), bridge.types())
                assertEquals(restart.id, bridge.ofType("approval.close").single().getString("request"))
                model.approvals[restart.key] = restart.copy(state = "closed")
            }
            compose.runOnIdle { assertEquals(listOf("Back"), calls) }
            compose.runOnIdle { model.approvals.remove(restart.key) }
            compose.onNodeWithText("This request is no longer available. Connect to its host to sync.").assertIsDisplayed()
            action("Deny").assertDoesNotExist()
        } finally {
            model.endFixture()
        }
    }

    // A scope the host says the phone cannot approve (issue #244): a synthetic request with a concrete host reason.
    private val unavailableReason = "Host step 244: widening lab's network policy needs the host operator; run the policy edit on test-host."
    private val unavailable = short.copy(id = "unavailable-1", available = false, reason = unavailableReason, change = "")

    /** [fixture] on the production [PolicyRequestScreen], its host connected; freshly synced (live) only when [fresh]. */
    private fun production(fixture: PolicyRequest, fresh: Boolean, body: (AppModel, FakeBridge) -> Unit) {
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
                PolicyRequestScreen(model, fixture.key, back = { calls += "Back" }, openChat = { calls += "Open conversation" },
                    ask = { calls += "Ask" }, insets = WindowInsets(bottom = 48.dp))
            }
            body(model, bridge)
        } finally {
            model.endFixture()
        }
    }

    /** The generic explanation and the host's reason are each in the tree once, with no Approve and no Ask why. */
    private fun assertUnavailableExplained() {
        compose.onAllNodesWithText(POLICY_CANNOT_APPROVE).assertCountEquals(1)
        compose.onAllNodesWithText(unavailableReason).assertCountEquals(1)
        listOf("Approve", "Approve & restart").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
        compose.onNode(hasText("why", substring = true) and hasClickAction()).assertDoesNotExist()
    }

    /** Scrolls to the generic explanation and the host's reason, each in turn, and checks it is on screen. */
    private fun assertExplanationReachable() {
        listOf(POLICY_CANNOT_APPROVE, unavailableReason).forEach { compose.onNodeWithText(it).performScrollTo().assertIsDisplayed() }
    }

    // An unavailable request whose host is not live, in a short window: the production screen keeps the earlier page
    // ([policyKeepsEarlierPage]), which offers neither Approve nor Deny whatever the scroll or size.
    @Test fun production_short_window_offline_unavailable_request_offers_no_decision_and_keeps_its_explanation() =
        production(unavailable, fresh = false) { _, bridge ->
            val host = unavailable.host
            compose.runOnIdle { height = 460.dp }
            compose.onNodeWithText("Sandbox policy").assertIsDisplayed()
            // Every explanation is on screen at some point of a scroll from start to end, and no decision ever is.
            val explanations = mutableSetOf(POLICY_CANNOT_APPROVE, unavailableReason, "Reconnect to $host and sync to respond.")
            traverse {
                assertNoDecisions()
                assertUnavailableExplained()
                val visible = page().getUnclippedBoundsInRoot()
                explanations.removeAll { compose.onNodeWithText(it).getUnclippedBoundsInRoot().within(visible) }
            }
            assertTrue("Not reached by scrolling: $explanations", explanations.isEmpty())
            assertExplanationReachable()
            // Close request stays, disabled while the host is not live; tapping it sends nothing.
            action("Close request").performScrollTo().assertIsDisplayed().assertIsNotEnabled().performClick()
            assertNoDecisions()
            // Scrolled to the end, then resized within the short window, kept offsets included.
            scroll(1_000_000f)
            assertNoDecisions()
            compose.runOnIdle { width = 412.dp; height = PolicyShortWindow - 1.dp }
            compose.onNodeWithText("Sandbox policy").assertIsDisplayed()
            assertNoDecisions()
            assertUnavailableExplained()
            scroll(1_000_000f)
            assertNoDecisions()
            compose.runOnIdle { width = 360.dp; height = 300.dp }
            assertNoDecisions()
            assertExplanationReachable()
            // A tiny window with large text: Back beside the page, still no decision, the reason still reachable.
            compose.runOnIdle { height = 145.dp; font = 2f }
            assertNoDecisions()
            assertUnavailableExplained()
            assertExplanationReachable()
            action("Close request").performScrollTo().assertIsNotEnabled().performClick()
            compose.onNodeWithContentDescription("Back").assertIsDisplayed().performClick()
            compose.runOnIdle {
                assertEquals(listOf("Back"), calls)
                assertTrue(bridge.types().isEmpty())
            }
        }

    // An unavailable request whose host is live in a tall window: the reduced page ([PolicyRequestPage]), where Deny
    // alone is offered, and only while the whole consent fits above it unscrolled.
    @Config(qualifiers = "w412dp-h1600dp-xhdpi")
    @Test fun production_live_unavailable_request_offers_only_deny_beside_the_whole_consent() =
        production(unavailable, fresh = true) { _, bridge ->
            compose.runOnIdle { width = 412.dp }
            val fit = fitHeight(high = 1600)
            assertTrue("The reduced page, not the earlier one", compose.onAllNodesWithText("Sandbox policy").fetchSemanticsNodes().isEmpty())
            compose.onNodeWithTag(PolicyRequestTags.STATUS).assertTextEquals("Pending · connected and freshly synced")
            compose.onNodeWithText(POLICY_TALLER_NOTICE).assertDoesNotExist()
            assertUnavailableExplained()
            page().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.ScrollBy))
            val window = region("phone")
            val decisions = region(PolicyRequestTags.DECISIONS)
            val above = DpRect(window.left, window.top, window.right, decisions.top)
            val fields = mutableSetOf(unavailable.title, POLICY_CANNOT_APPROVE, unavailableReason,
                "Worker · lab sandbox · test-host", unavailable.action, unavailable.shown)
            fields.removeAll { compose.onNodeWithText(it).getUnclippedBoundsInRoot().within(above) }
            assertTrue("Consent not wholly in view above Deny: $fields", fields.isEmpty())
            deny().assertIsDisplayed().assertIsEnabled()
            assertTrue(deny().getUnclippedBoundsInRoot().within(window))
            // One dp short: no decision at all, the page says to make it taller, and the explanation scrolls into view.
            compose.runOnIdle { height = (fit - 1).dp }
            listOf("Approve", "Approve & restart", "Deny").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
            compose.onNodeWithText(POLICY_TALLER_NOTICE).assertIsDisplayed()
            assertUnavailableExplained()
            assertExplanationReachable()
            scroll(1_000_000f)
            listOf("Approve", "Approve & restart", "Deny").forEach { compose.onNodeWithText(it).assertDoesNotExist() }
            // Back at the fit, no kept offset: Deny alone again, beside the whole consent.
            compose.runOnIdle { height = fit.dp }
            page().assert(SemanticsMatcher.keyNotDefined(SemanticsActions.ScrollBy))
            assertUnavailableExplained()
            deny().assertIsDisplayed().assertIsEnabled()
            compose.runOnIdle {
                assertTrue(calls.isEmpty())
                assertTrue(bridge.types().isEmpty())
            }
        }
}
