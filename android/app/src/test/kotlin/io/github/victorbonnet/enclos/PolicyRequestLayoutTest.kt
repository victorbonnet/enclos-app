package io.github.victorbonnet.enclos

import android.app.Application
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.github.takahirom.roborazzi.captureRoboImage
import io.github.victorbonnet.enclos.screenshots.screenshotFolder
import io.github.victorbonnet.enclos.ui.CanFrost
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.Glass
import io.github.victorbonnet.enclos.ui.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The policy request page's full-fit rule (`docs/spec.md`, the sandbox policy request) shows decision controls only when the request and
 * decisions fit, subject to the 130% limitation. This is measured on Robolectric with real text layout and simulated system bars
 * (a 24 dp status bar, a 48 dp three-button or 24 dp gesture navigation bar):
 *
 * - A page that draws decision controls shows them only when the room between the bars holds, whole and at
 *   rest, the request's displayed details (from their top padding to the bottom of their last element: the
 *   request, every consequence, Ask why and Open conversation when drawn) and the whole decisions block, and
 *   leaves room for four lines of the details' body text below their padding. Every threshold here is measured
 *   from the page itself, drawn in a tall window, never taken from the implementation.
 * - At that threshold every text and control of the details and the decisions is whole between the bars and no
 *   text is clipped; one dp below it, no decision control exists: the page shows "Make the window taller to
 *   answer this request" and Back, and Back is the only thing to tap. Back at the threshold, the decisions return
 *   whole, enabled as before, the details at their top, and nothing was called by the change.
 * - At the threshold each enabled control calls its own action once on a tap, a disabled one nothing; on the real
 *   screen Close sends `approval.close` at once, with no added confirmation, and Approve and Deny still go through
 *   the screen-lock confirmation (here, with no unlocker, nothing is sent).
 * - A page that draws no decision control (approved, denied, closed, diagnostic, no request) is never gated.
 * - The combined probe fixtures retain the original full-details thresholds. The production screen measures its
 *   consent details separately from supplemental links. On 412 × 915 the short request answers at both scales,
 *   and the controls disappear if scrolling to the links obscures consent text.
 *
 * Not device proof: fonts, bars and line breaks on a phone may differ by a few dp.
 */
/** The device window the device test's must-answer case needs (412 dp wide), and the room it keeps spare in it. */
private const val PROBE_FIT_HEIGHT_DP = 915
private const val PROBE_FIT_SPARE_DP = 48

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w420dp-h2600dp-xxhdpi")
// Real text layout: Robolectric's legacy graphics measure text the same at any font scale.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolicyRequestLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val host = "test-host"
    private val worker = Agent(host, "lab/worker", "hermes", emptyList(), displayName = "Worker")

    // ---- requests (synthetic: a real request's shape, no real host) ----------------------------------------

    private val network = PolicyRequest(
        host, "req-net-1", "lab", "lab/worker", null, "network", "registry.npmjs.org:443", false,
        "Connect to registry.npmjs.org:443 to download package metadata", 1_700_000_000, "pending",
        "Allow outbound HTTPS connections to registry.npmjs.org:443.", false, "rev-1", true,
        "Install pinned dependencies for the build.", "registry.npmjs.org:443",
    )

    private val writeRestart = PolicyRequest(
        host, "req-write-2", "lab", "lab/worker", null, "write", "/workspace/project/links/shared-output", false,
        "Write build manifest and lockfile to /workspace/project/links/shared-output/manifest.json", 1_700_000_120, "pending",
        "Allow writing to /workspace/project/releases/2026-11/artifacts/build-output and everything beneath it.", true, "rev-2", true,
        "Persist release manifest after running the deterministic verification suite.",
        "/workspace/project/releases/2026-11/artifacts/build-output",
    )

    private val long = PolicyRequest(
        host, "req-long-3", "lab", "lab/worker", null, "write",
        "/workspace/monorepo/services/payments-reconciliation/generated/openapi-clients/typescript/node_modules/.cache", true,
        "Write regenerated OpenAPI clients for every payments-reconciliation service, then rebuild the TypeScript cache in place",
        1_700_000_240, "pending",
        "Allow writing to /workspace/monorepo/services/payments-reconciliation/generated/openapi-clients/typescript/node_modules/.cache and everything beneath it.",
        true, "rev-3", true,
        "The generator writes its cache next to the clients; without it every build regenerates all forty clients, which takes about twelve minutes on this host.",
        "/workspace/monorepo/services/payments-reconciliation/generated/openapi-clients/typescript/node_modules/.cache",
    )

    private val unavailable = network.copy(id = "req-unavail-4", kind = "read", target = "/etc/shadow", scope = "/etc/shadow",
        action = "Read /etc/shadow", change = "", available = false, reason = "Sensitive read scopes cannot be approved from the phone; review on the host.")

    private val closeNote = "Closing only removes this request from the Inbox."
    private val offlineNote = "Reconnect to test-host and sync to respond."
    private val cannotClose = "This host cannot close requests yet."
    private val errorNote = "Nothing was sent. The screen lock was cancelled."

    /** Every label a decision control can have: none may exist below the threshold. */
    private val controlLabels = listOf("Approve", "Approve & restart", "Deny", "Close request", "Saving decision…", "Closing request…")

    /**
     * One page: [request] with its details as the screen draws them ([asked], [askedWrote], [conversation]: Open
     * conversation drawn) and its decisions ([operation] in flight, [live], [closable], [error]), at [font] and
     * [width] dp, over a [nav] dp navigation bar; the decision controls it must offer (label to enabled) and texts
     * of the decisions that must show whole.
     */
    private data class Variant(
        val name: String,
        val request: PolicyRequest,
        val font: Float = 1f,
        val width: Int = 360,
        val nav: Int = 48,
        val operation: PolicyRequestAction? = null,
        val live: Boolean = true,
        val closable: Boolean = true,
        val error: String? = null,
        val asked: Agent? = null,
        val askedWrote: Boolean = true,
        val conversation: Boolean = false,
        val controls: Map<String, Boolean>,
        val notes: List<String> = emptyList(),
        /** Texts of the details that must show whole: the request and its consequences. */
        val fields: List<String> = emptyList(),
    )

    private fun pending(r: PolicyRequest, closable: Boolean = true) =
        mapOf((if (r.restart) "Approve & restart" else "Approve") to true, "Deny" to true, "Close request" to closable)

    private fun required(r: PolicyRequest) = listOfNotNull(r.title, "${r.host}/${r.sandbox}", "Attempted action", r.action, r.shown,
        "What approval changes", r.change.ifBlank { "This scope cannot be approved from the phone." },
        "Includes private network addresses".takeIf { r.privateAddress }, "All running work in this sandbox will stop.".takeIf { r.restart },
        "Approval is saved for the whole sandbox.", r.reason)

    private fun variants(): List<Variant> = listOf(
        Variant("network, 100%, asks why", network, asked = worker, controls = pending(network), notes = listOf(closeNote),
            fields = required(network) + "Ask Worker why →"),
        Variant("write and restart, 130%, capable host", writeRestart, font = 1.3f, asked = worker, controls = pending(writeRestart),
            notes = listOf(closeNote), fields = required(writeRestart) + "Ask Worker why →" + "Requested as /workspace/project/links/shared-output"),
        Variant("write and restart, 130%, current host cannot close", writeRestart, font = 1.3f, closable = false, asked = worker,
            controls = pending(writeRestart, closable = false), notes = listOf(closeNote, cannotClose), fields = required(writeRestart)),
        Variant("long, 200%, 412 dp, open conversation", long, font = 2f, width = 412, asked = worker, conversation = true,
            controls = pending(long), notes = listOf(closeNote), fields = required(long) + "Ask Worker why →" + "Open conversation →"),
        Variant("proxy refusal, no message yet, 130%, gesture", network.copy(agent = ""), font = 1.3f, nav = 24, asked = worker, askedWrote = false,
            controls = pending(network), notes = listOf(closeNote),
            fields = required(network) + "The proxy records this for the sandbox" + "No agent of lab has a message here yet"),
        Variant("agent not listed", network, asked = null, controls = pending(network), notes = listOf(closeNote),
            fields = required(network) + "To ask Worker why, this phone needs to list it"),
        Variant("cannot approve", unavailable, asked = worker,
            controls = mapOf("Approve" to false, "Deny" to true, "Close request" to true), notes = listOf(closeNote), fields = required(unavailable)),
        Variant("offline, 130%", network, font = 1.3f, live = false, asked = worker,
            controls = mapOf("Approve" to false, "Deny" to false, "Close request" to false), notes = listOf(closeNote, offlineNote)),
        Variant("failed, with an error", network.copy(state = "failed", reason = "Restart failed after saving policy"), error = errorNote,
            controls = mapOf("Close request" to true), notes = listOf("Decision needs review on the host", closeNote, errorNote),
            fields = listOf("Restart failed after saving policy")),
        Variant("applying", network.copy(state = "applying"), controls = mapOf("Saving decision…" to false, "Deny" to false)),
        Variant("closing", network, operation = PolicyRequestAction.Close, asked = worker,
            controls = mapOf("Approve" to false, "Deny" to false, "Closing request…" to false), notes = listOf(closeNote)),
    )

    // ---- the window: a layout [height] × [width] dp at the window's top, simulated bars --------------------------

    private var width by mutableIntStateOf(360)
    private var height by mutableIntStateOf(2400)
    private var font by mutableFloatStateOf(1f)
    private var nav = 48
    /** A navigation bar on the window's right side (landscape, three-button), dp; 0: none. */
    private var sideNav = 0
    /** A display cutout on the window's left side (landscape), dp; 0: none. */
    private var cutout = 0
    private val calls = mutableListOf<String>()

    private val window = "test.window"

    private fun show(content: @Composable () -> Unit) {
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, font)) {
                EnclosTheme(dark = false) {
                    Box(Modifier.width(width.dp).height(height.dp).testTag(window)) { content() }
                }
            }
        }
        compose.waitForIdle()
        bars()
    }

    /**
     * Gives the activity's content a 24 dp status bar and a [nav] dp navigation bar as its window insets, so the
     * page's own `WindowInsets.statusBars` and `navigationBars` read them; [sideNav] puts a navigation bar on the
     * right side too, and [cutout] a display cutout on the left.
     */
    private fun bars() {
        val activity = compose.activity
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val d = activity.resources.displayMetrics.density
        val ours = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, (24 * d).roundToInt(), 0, 0))
            .setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, (sideNav * d).roundToInt(), (nav * d).roundToInt()))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of((cutout * d).roundToInt(), 0, 0, 0))
            .setVisible(WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.navigationBars(), true)
            .build().toWindowInsets()!!
        val content = activity.findViewById<ViewGroup>(android.R.id.content)
        compose.runOnUiThread {
            content.setOnApplyWindowInsetsListener { _, _ -> ours }
            content.dispatchApplyWindowInsets(ours)
            content.requestApplyInsets()
        }
        compose.waitForIdle()
    }

    private fun at(dp: Int) {
        compose.runOnIdle { height = dp }
        compose.waitForIdle()
    }

    @Composable
    private fun Variant.Page() {
        PolicyRequestLayout(back = { calls += "Back" }, answers = decisionControlsDrawn(request, operation), decisions = {
            PolicyDecisions(request, operation, live, closable, error,
                decide = { calls += if (it) "Approve" else "Deny" }, close = { calls += "Close request" })
        }) {
            PolicyRequestDetails(request, agentLabel = { "Worker" }, asked = asked, askedWrote = askedWrote, ask = { calls += "Ask" },
                openConversation = if (conversation) ({ calls += "Open conversation" }) else null)
        }
    }

    // ---- measurements -------------------------------------------------------------------------------------

    private fun px(dp: Float) = dp * compose.density.density

    private fun SemanticsNode.whole(): Rect = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun Rect.show() = "[top=%.1f bottom=%.1f]".format(top, bottom)

    private fun bounds(tag: String): Rect = compose.onNodeWithTag(tag).fetchSemanticsNode().boundsInRoot

    private fun exists(tag: String) = compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    /** The top of the clear band: below the top bar, and below its fade where the phone cannot blur. */
    private fun glassEnd() = bounds(PolicyRequestTags.TOP_BAR).bottom + if (CanFrost) 0f else px(Glass.fade.value)

    private fun navTop() = bounds(window).bottom - px(nav.toFloat())

    /** The safe band's sides: right of the cutout, left of the side navigation bar. */
    private fun safeLeft() = bounds(window).left + px(cutout.toFloat())

    private fun safeRight() = bounds(window).right - px(sideNav.toFloat())

    private fun Rect.beside() = left >= safeLeft() - 0.5f && right <= safeRight() + 0.5f

    /** Back, whole between the side insets. */
    private fun assertBackBeside(where: String) {
        val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().whole()
        assertTrue("$where: Back [left=${back.left} right=${back.right}] is under a side inset (${safeLeft()}..${safeRight()})", back.beside())
    }

    private fun within(tag: String) = hasAnyAncestor(hasTestTag(tag))

    private fun nodesIn(tag: String) = compose.onAllNodes(within(tag), useUnmergedTree = true).fetchSemanticsNodes()

    private fun consentNodes() = compose.onAllNodes(
        within(PolicyRequestTags.DETAILS) and !hasTestTag(PolicyRequestTags.SUPPLEMENTAL) and !within(PolicyRequestTags.SUPPLEMENTAL),
        useUnmergedTree = true,
    ).fetchSemanticsNodes()

    private fun SemanticsNode.layout(): TextLayoutResult? = config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        ?.let { get -> mutableListOf<TextLayoutResult>().also { get(it) }.firstOrNull() }

    private fun SemanticsNode.text(): String = config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
        ?: config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()

    /** The height of one line of body text ([Type.small]) as laid out: a middle line of a laid-out paragraph of it. */
    private fun bodyLine(text: String, tag: String): Float {
        val node = nodesIn(tag).first { text in it.text() && it.layout() != null }
        val l = node.layout()!!
        assertTrue("'$text' has ${l.lineCount} lines: a middle line is needed", l.lineCount >= 3)
        return l.getLineBottom(1) - l.getLineBottom(0)
    }

    /**
     * What the page needs between the bars to show its decisions, measured on the page itself in a tall window:
     * the details from the top of their viewport to the bottom of their last element, the decisions' block, and
     * four lines of body text below the details' top padding. [fixed] is the rest of the layout: the bars.
     */
    private data class Need(val details: Float, val decisions: Float, val least: Float, val fixed: Float, val density: Float) {
        val threshold get() = maxOf(details + decisions, decisions + least)
        /** The smallest whole-dp layout height that holds it. */
        val heightDp get() = ceil((threshold + fixed) / density - 1e-4f).toInt()
    }

    /**
     * [lines]: the height of four laid-out lines of body text, measured on the page. When null, four times a
     * middle line of the details' sandbox-wide paragraph: an upper bound, which [checkBoundary] only accepts
     * where the details, not the four lines, decide the threshold.
     */
    private fun need(lines: (() -> Float)? = null): Need {
        at(2400)
        assertTrue("a 2400 dp layout does not answer", exists(PolicyRequestTags.DECISIONS))
        val top = glassEnd()
        val last = consentNodes().maxOf { it.whole().bottom }
        val decisions = compose.onNodeWithTag(PolicyRequestTags.DECISIONS).fetchSemanticsNode().whole().height
        // Whole pixels: the room is laid out in them.
        val least = px(20f) + (lines?.invoke()?.let { ceil(it) } ?: (POLICY_DETAILS_LINES * bodyLine("Approval is saved for the whole sandbox.", PolicyRequestTags.DETAILS)))
        val fixed = bounds(window).height - (navTop() - top)
        return Need(last - top, decisions, least, fixed, compose.density.density)
    }

    /** Clickable nodes of the page, by their label. */
    private fun clickables(): List<String> = compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.text().trim() }

    private fun offered(): Map<String, Boolean> =
        compose.onAllNodes(hasClickAction() and within(PolicyRequestTags.DECISIONS)).fetchSemanticsNodes()
            .associate { it.text().trim() to !it.config.contains(SemanticsProperties.Disabled) }

    /** At the threshold: the decisions are there, and every text and control of the page is whole between the bars. */
    private fun assertAnswersWhole(where: String, v: Variant) {
        assertTrue("$where: no decisions", exists(PolicyRequestTags.DECISIONS))
        assertFalse("$where: the taller-window notice shows with the decisions", exists(PolicyRequestTags.NOTICE))
        val top = glassEnd()
        val navTop = navTop()
        val decisions = compose.onNodeWithTag(PolicyRequestTags.DECISIONS).fetchSemanticsNode().whole()
        assertTrue("$where: the decisions ${decisions.show()} run into the navigation bar ($navTop)", decisions.bottom <= navTop + 0.5f)
        assertTrue("$where: the decisions ${decisions.show()} start above the clear band ($top)", decisions.top >= top - 0.5f)
        // At rest, at the details' top: the title sits below their 20 dp padding.
        val title = compose.onNodeWithTag(PolicyRequestTags.TITLE).fetchSemanticsNode().whole()
        assertEquals("$where: the details are not at their top", top + px(20f), title.top, 1f)

        var lines = 0
        for ((tag, bottom) in listOf(PolicyRequestTags.DETAILS to decisions.top, PolicyRequestTags.DECISIONS to navTop)) {
            for (n in if (tag == PolicyRequestTags.DETAILS) consentNodes() else nodesIn(tag)) {
                val r = n.whole()
                val shown = n.boundsInRoot
                val label = "$where: '${n.text().take(48)}' ${r.show()}"
                assertTrue("$label is cut: shown ${shown.show()}", kotlin.math.abs(shown.height - r.height) < 0.5f)
                assertTrue("$label is not between $top and $bottom", r.top >= top - 0.5f && r.bottom <= bottom + 0.5f)
                assertTrue("$label [left=${r.left} right=${r.right}] is under a side inset (${safeLeft()}..${safeRight()})", r.beside())
                n.layout()?.let { l ->
                    assertFalse("$label: text clipped (${l.lineCount} lines, needs ${l.multiParagraph.height})",
                        l.didOverflowHeight || (0 until l.lineCount).any(l::isLineEllipsized))
                    // Every laid-out line of it lies in the clear band.
                    for (i in 0 until l.lineCount) {
                        assertTrue("$label: line $i is not in view", r.top + l.getLineTop(i) >= top - 0.5f && r.top + l.getLineBottom(i) <= bottom + 0.5f)
                    }
                    if (tag == PolicyRequestTags.DETAILS) lines += l.lineCount
                }
            }
        }
        assertTrue("$where: the details show $lines lines of text, under $POLICY_DETAILS_LINES", lines >= POLICY_DETAILS_LINES)
        assertBackBeside(where)
        assertEquals("$where: the controls offered, and whether each is enabled", v.controls, offered())
        val details = consentNodes().joinToString("\n") { it.text() }
        for (f in v.fields) assertTrue("$where: '$f' not in the details", f in details)
        val texts = nodesIn(PolicyRequestTags.DECISIONS).joinToString("\n") { it.text() }
        for (note in v.notes) assertTrue("$where: '$note' not in the decisions", note in texts)
    }

    /** Below the threshold: no decision control exists, only the notice and Back. */
    private fun assertNotice(where: String, whole: Boolean = true) {
        assertFalse("$where: decisions shown below the threshold", exists(PolicyRequestTags.DECISIONS))
        // Placed nodes, in the unmerged tree: the layout's measuring copies are composed but never placed, and their
        // semantics are cleared (the merged tree, which accessibility services and taps reach, has none of them).
        fun placed(text: String) = compose.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().filter { it.layoutInfo.isPlaced } +
            compose.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes()
        for (label in controlLabels) assertTrue("$where: a '$label' node is shown", placed(label).isEmpty())
        assertTrue("$where: the Close explanation shows", placed(closeNote).isEmpty())
        assertEquals("$where: anything but Back takes a tap", listOf("Back"), clickables())
        val notice = compose.onNodeWithTag(PolicyRequestTags.NOTICE).fetchSemanticsNode()
        assertEquals("$where: the notice", POLICY_TALLER_NOTICE, notice.text())
        assertTrue("$where: the notice is not a heading", notice.config.contains(SemanticsProperties.Heading))
        assertEquals("$where: the notice is not a polite live region", LiveRegionMode.Polite, notice.config.getOrNull(SemanticsProperties.LiveRegion))
        val r = notice.whole()
        if (whole) assertTrue("$where: the notice ${r.show()} is not whole between the bars", r.top >= glassEnd() - 0.5f && r.bottom <= navTop() + 0.5f)
        assertTrue("$where: the notice [left=${r.left} right=${r.right}] is under a side inset (${safeLeft()}..${safeRight()})", r.beside())
        val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().whole()
        assertTrue("$where: Back is under 48 dp", back.height >= px(48f) - 0.5f)
        assertBackBeside(where)
    }

    private fun checkBoundary(v: Variant): Need {
        val need = need()
        println("%s: details=%.1f decisions=%.1f least=%.1f threshold=%.1f dp, layout >= %d dp".format(v.name,
            need.details / need.density, need.decisions / need.density, need.least / need.density, need.threshold / need.density, need.heightDp))
        assertTrue("${v.name}: the four lines' upper bound, not the details, would decide", need.details > need.least)
        at(need.heightDp)
        assertAnswersWhole("${v.name} at ${need.heightDp} dp", v)
        at(need.heightDp - 1)
        assertNotice("${v.name} at ${need.heightDp - 1} dp")
        // Recovery: back at the threshold, the same page as before, whole.
        at(need.heightDp)
        assertAnswersWhole("${v.name} back at ${need.heightDp} dp", v)
        assertEquals("${v.name}: called without a tap", emptyList<String>(), calls)
        return need
    }

    private fun showVariants(): (Variant) -> Unit {
        var current by mutableStateOf(variants().first())
        show { key(current.name) { current.Page() } }
        return { v ->
            compose.runOnIdle { current = v; width = v.width; font = v.font }
            nav = v.nav
            bars()
        }
    }

    // ---- boundaries and recovery --------------------------------------------------------------------------

    @Test fun each_variant_answers_whole_at_its_threshold_and_only_shows_the_notice_one_dp_below() {
        val select = showVariants()
        for (v in variants()) {
            select(v)
            checkBoundary(v)
        }
    }

    /** What the threshold counts: Ask why and Open conversation when drawn, each consequence, the decisions' notes. */
    @Test fun the_threshold_grows_with_what_the_page_displays() {
        val select = showVariants()
        val base = Variant("network", network, font = 1.3f, controls = pending(network), notes = listOf(closeNote))
        fun threshold(v: Variant): Int { select(v); return checkBoundary(v).heightDp }
        val plain = threshold(base)
        val asks = threshold(base.copy(name = "with Ask why", asked = worker))
        val conversation = threshold(base.copy(name = "with Ask why and the conversation", asked = worker, conversation = true))
        val privateAddress = threshold(base.copy(name = "private addresses", request = network.copy(privateAddress = true)))
        val restart = threshold(base.copy(name = "restart", request = network.copy(restart = true), controls = pending(network.copy(restart = true))))
        val cannotClose = threshold(base.copy(name = "current host", closable = false, controls = pending(network, closable = false),
            notes = listOf(closeNote, this.cannotClose)))
        val larger = threshold(base.copy(name = "200%", font = 2f))
        assertTrue("Open conversation ($conversation dp) is not counted over $asks dp", conversation > asks)
        assertTrue("the private-address warning ($privateAddress dp) is not counted over $plain dp", privateAddress > plain)
        assertTrue("the restart warning ($restart dp) is not counted over $plain dp", restart > plain)
        assertTrue("the cannot-close note ($cannotClose dp) is not counted over $plain dp", cannotClose > plain)
        assertTrue("200% ($larger dp) does not need more than 130% ($plain dp)", larger > plain)
    }

    /**
     * Shrinking and growing across the threshold, back and forth, far below it, at ordinary (100%), 130% and large
     * (200%) text: the decisions go and come back with the same controls, enabled as before, whole, the details at
     * their top and showing at least four lines of their own text; nothing is decided, closed or asked by the change.
     */
    @Test fun resizing_across_the_threshold_recovers_and_calls_nothing() {
        val select = showVariants()
        for (v in listOf(variants()[0], variants()[1], variants()[3])) {
            select(v)
            val t = need().heightDp
            for (h in listOf(t, t - 1, 300, 140, t - 1, t, 2400, t)) {
                at(h)
                // Far below the threshold the notice may not be whole (140 dp leaves a few dp between the bars).
                if (h >= t) assertAnswersWhole("${v.name} at $h dp", v) else assertNotice("${v.name} at $h dp", whole = h == t - 1)
                assertEquals("${v.name} at $h dp: called without a tap", emptyList<String>(), calls)
            }
        }
    }

    // ---- actions ------------------------------------------------------------------------------------------

    /** At the threshold a tap on an enabled control calls its own action once; a disabled one calls nothing. */
    @Test fun at_the_threshold_each_control_keeps_its_action_and_availability() {
        val select = showVariants()
        val meaning = mapOf("Approve" to "Approve", "Approve & restart" to "Approve", "Deny" to "Deny", "Close request" to "Close request")
        for (v in variants()) {
            select(v)
            val t = need().heightDp
            at(t)
            assertAnswersWhole("${v.name} at $t dp", v)
            for ((label, enabled) in v.controls) {
                calls.clear()
                compose.onNode(hasClickAction() and hasText(label) and within(PolicyRequestTags.DECISIONS)).performClick()
                compose.waitForIdle()
                assertEquals("${v.name}: a tap on $label", listOfNotNull(meaning[label].takeIf { enabled }), calls)
            }
            calls.clear()
            at(t - 1)
            compose.onNodeWithContentDescription("Back").performClick()
            compose.waitForIdle()
            assertEquals("${v.name}: Back from the notice", listOf("Back"), calls)
            calls.clear()
        }
    }

    // ---- four lines of the details' body text, below their padding ----------------------------------------------

    private val ruler = "test.ruler"

    /** A paragraph of body text laid out on the page, apart from the layout: the bottom of its fourth line. */
    private fun fourLines(): Float {
        val node = compose.onNodeWithTag(ruler, useUnmergedTree = true).fetchSemanticsNode()
        val l = node.layout()!!
        assertTrue("the ruler has ${l.lineCount} lines", l.lineCount > POLICY_DETAILS_LINES)
        return l.getLineBottom(POLICY_DETAILS_LINES - 1)
    }

    /**
     * Details shorter than four lines: the decisions still need room for four lines of body text, as text layout
     * lays them out at 130% (not four times the style's line height), below the details' 20 dp top padding; one dp
     * less shows the notice.
     */
    @Test fun the_decisions_leave_four_body_lines_below_the_details_padding() {
        font = 1.3f
        show {
            PolicyRequestLayout(back = { calls += "Back" }, answers = true, decisions = {
                PolicyDecisions(network, null, live = true, closable = true, error = null, decide = {}, close = {})
            }) {
                Text("One short line.", style = Type.small, modifier = Modifier.testTag(PolicyRequestTags.TITLE))
            }
            Text(List(8) { "Ruler line ${it + 1}" }.joinToString("\n"), style = Type.small, modifier = Modifier.testTag(ruler))
        }
        val need = need { fourLines() }
        println("four lines: details=%.1f decisions=%.1f least=%.1f fixed=%.1f px, four laid-out lines %.2f px (4 × style line height %.2f px), layout >= %d dp".format(
            need.details, need.decisions, need.least, need.fixed, fourLines(),
            POLICY_DETAILS_LINES * Density(compose.density.density, font).run { Type.small.lineHeight.toPx() }, need.heightDp))
        assertTrue("the four lines (${need.least}) do not decide this threshold (${need.details} + ${need.decisions})", need.details < need.least)
        at(need.heightDp)
        assertTrue("no decisions at the four-line threshold", exists(PolicyRequestTags.DECISIONS))
        val text = compose.onNodeWithTag(PolicyRequestTags.TITLE).fetchSemanticsNode().whole()
        val decisions = bounds(PolicyRequestTags.DECISIONS)
        assertEquals("the text does not start below the 20 dp padding", glassEnd() + px(20f), text.top, 1f)
        assertTrue("from the text's top (${text.top}) to the decisions (${decisions.top}): under four laid-out lines (${fourLines()} px)",
            decisions.top - text.top >= fourLines() - 0.5f)
        at(need.heightDp - 1)
        assertNotice("four lines less one dp")
    }

    /**
     * A page with no decision control (approved): never gated. Its outcome is pinned while the details keep four
     * whole lines of their laid-out body text below their padding; with less, the page is one scroll.
     */
    @Test fun a_decided_request_is_never_gated_and_keeps_four_whole_lines() {
        val approved = network.copy(state = "approved")
        val paragraph = List(12) { "Line of body text number ${it + 1} in the details." }.joinToString(" ")
        show {
            PolicyRequestLayout(back = {}, answers = decisionControlsDrawn(approved, null), decisions = {
                PolicyDecisions(approved, null, live = true, closable = true, error = null, decide = { calls += "decide" }, close = { calls += "close" })
            }) {
                Text(paragraph, style = Type.small, modifier = Modifier.testTag(PolicyRequestTags.TITLE))
            }
        }
        assertFalse("an approved request draws decision controls", decisionControlsDrawn(approved, null))
        at(2400)
        val decisions = compose.onNodeWithTag(PolicyRequestTags.DECISIONS).fetchSemanticsNode().whole().height
        // Four lines of this paragraph as laid out: the bottom of its fourth line.
        val lines = compose.onNodeWithTag(PolicyRequestTags.TITLE).fetchSemanticsNode().layout()!!.getLineBottom(POLICY_DETAILS_LINES - 1)
        val fixed = bounds(window).height - (navTop() - glassEnd())
        val pinned = ceil((decisions + px(20f) + ceil(lines) + fixed) / compose.density.density - 1e-4f).toInt()
        for (h in listOf(pinned, pinned - 1, 120)) {
            at(h)
            assertFalse("at $h dp: the notice shows for a decided request", exists(PolicyRequestTags.NOTICE))
            assertTrue("at $h dp: the outcome is not shown", compose.onAllNodes(hasText("Approved · policy updated")).fetchSemanticsNodes().isNotEmpty())
            val one = compose.onNodeWithTag(PolicyRequestTags.PAGE).fetchSemanticsNode().config.contains(SemanticsProperties.VerticalScrollAxisRange)
            assertEquals("at $h dp: one scroll", h < pinned, one)
            if (!one) {
                val node = compose.onNodeWithTag(PolicyRequestTags.TITLE).fetchSemanticsNode()
                val r = node.whole()
                val l = node.layout()!!
                val bottom = bounds(PolicyRequestTags.DECISIONS).top
                val whole = (0 until l.lineCount).count { r.top + l.getLineTop(it) >= glassEnd() - 0.5f && r.top + l.getLineBottom(it) <= bottom + 0.5f }
                assertTrue("at $h dp: $whole whole lines of body text beside the outcome", whole >= POLICY_DETAILS_LINES)
            }
        }
        assertEquals(emptyList<String>(), calls)
    }

    /** Every laid-out line of the details' text, as the bottom of each line in root pixels, top to bottom. */
    private fun detailLineBottoms(): List<Float> = nodesIn(PolicyRequestTags.DETAILS).flatMap { n ->
        val l = n.layout() ?: return@flatMap emptyList()
        val top = n.whole().top
        (0 until l.lineCount).map { top + l.getLineBottom(it) }
    }.sorted()

    /** How many laid-out lines of the details' text are whole between [top] and [bottom]. */
    private fun wholeDetailLines(top: Float, bottom: Float): Int = nodesIn(PolicyRequestTags.DETAILS).sumOf { n ->
        val l = n.layout() ?: return@sumOf 0
        val r = n.whole()
        (0 until l.lineCount).count { r.top + l.getLineTop(it) >= top - 0.5f && r.top + l.getLineBottom(it) <= bottom + 0.5f }
    }

    /**
     * A decided request's actual details, as the screen draws them: a heading title (wrapped over several lines when
     * the scope is long), the host in code, body text. Its outcome stays pinned below the details while their viewport
     * shows, at rest, four whole lines of their own laid-out text below the 20 dp padding (and at least the room of four
     * body-text lines); one dp less, the page is one scroll, the details first, still four whole lines at rest; and back,
     * pinned again with the details at their top. At 100%, 130% and 200%; nothing is called by the change.
     */
    @Test fun a_decided_request_keeps_four_lines_of_its_own_details_beside_the_outcome() {
        var current by mutableStateOf(network.copy(state = "approved"))
        show {
            val r = current
            key(r.id, r.state) {
                PolicyRequestLayout(back = { calls += "Back" }, answers = decisionControlsDrawn(r, null), decisions = {
                    PolicyDecisions(r, null, live = true, closable = true, error = null, decide = { calls += "decide" }, close = { calls += "close" })
                }) {
                    PolicyRequestDetails(r, agentLabel = { "Worker" }, asked = null, askedWrote = false, ask = { calls += "Ask" }, openConversation = null)
                }
            }
            Text(List(8) { "Ruler line ${it + 1}" }.joinToString("\n"), style = Type.small, modifier = Modifier.testTag(ruler))
        }
        val cases = listOf(
            network.copy(state = "approved") to 1f,
            long.copy(state = "approved") to 1f,
            writeRestart.copy(state = "denied") to 1.3f,
            long.copy(state = "approved") to 2f,
        )
        for ((r, scale) in cases) {
            compose.runOnIdle { current = r; font = scale; width = 360 }
            compose.waitForIdle()
            val where = "${r.id} ${r.state} at ${(scale * 100).roundToInt()}%"
            at(2400)
            assertFalse("$where: a decided request draws decision controls", decisionControlsDrawn(r, null))
            val top = glassEnd()
            val bottoms = detailLineBottoms()
            assertTrue("$where: the details have ${bottoms.size} lines", bottoms.size >= POLICY_DETAILS_LINES)
            // The details' own fourth line, from the clear band's top (their 20 dp padding included), in whole pixels.
            val fourth = ceil(bottoms[POLICY_DETAILS_LINES - 1] - top)
            val body = px(20f) + ceil(fourLines())
            // The heading and the gaps make the details' own four lines taller than four body lines: what this checks.
            assertTrue("$where: the details' own four lines ($fourth px) are not taller than four body lines ($body px)", fourth > body)
            val decisions = compose.onNodeWithTag(PolicyRequestTags.DECISIONS).fetchSemanticsNode().whole().height
            val fixed = bounds(window).height - (navTop() - top)
            val pinned = ceil((decisions + maxOf(fourth, body) + fixed) / compose.density.density - 1e-4f).toInt()
            println("%s: fourth actual line %.1f dp, four body lines %.1f dp, outcome %.1f dp, pinned >= %d dp".format(where,
                fourth / compose.density.density, body / compose.density.density, decisions / compose.density.density, pinned))
            fun oneScroll() = compose.onNodeWithTag(PolicyRequestTags.PAGE).fetchSemanticsNode().config.contains(SemanticsProperties.VerticalScrollAxisRange)
            for ((h, label) in listOf(pinned to "at", pinned - 1 to "one dp below", pinned to "back at")) {
                at(h)
                val here = "$where, $label the pinned threshold ($h dp)"
                assertFalse("$here: the notice shows for a decided request", exists(PolicyRequestTags.NOTICE))
                assertEquals("$here: one scroll", h < pinned, oneScroll())
                val title = compose.onNodeWithTag(PolicyRequestTags.TITLE).fetchSemanticsNode().whole()
                assertEquals("$here: the details are not at their top", glassEnd() + px(20f), title.top, 1f)
                val bottom = if (h < pinned) navTop() else bounds(PolicyRequestTags.DECISIONS).top
                val whole = wholeDetailLines(glassEnd(), bottom)
                assertTrue("$here: $whole whole lines of the details' own text at rest", whole >= POLICY_DETAILS_LINES)
                if (h >= pinned) {
                    val outcome = bounds(PolicyRequestTags.DECISIONS)
                    assertTrue("$here: the outcome ${outcome.show()} runs into the navigation bar (${navTop()})", outcome.bottom <= navTop() + 0.5f)
                }
            }
        }
        assertEquals("called without a tap", emptyList<String>(), calls)
    }

    /** No request: the page says so, with no decisions and no notice. */
    @Test fun no_request_is_never_gated() {
        show { PolicyRequestLayout(back = {}) { Text("This request is no longer available.", style = Type.small) } }
        for (h in listOf(2400, 160)) {
            at(h)
            assertFalse(exists(PolicyRequestTags.NOTICE))
            assertFalse(exists(PolicyRequestTags.DECISIONS))
            assertTrue(compose.onAllNodes(hasText("This request is no longer available.")).fetchSemanticsNodes().isNotEmpty())
        }
    }

    /** Which requests draw a decision control is exactly what [PolicyDecisions] draws, for every state and operation. */
    @Test fun the_gate_applies_exactly_when_the_decisions_draw_a_control() {
        var shown by mutableStateOf(network to (null as PolicyRequestAction?))
        show { PolicyDecisions(shown.first, shown.second, live = true, closable = true, error = null, decide = {}, close = {}) }
        for (state in listOf("pending", "applying", "failed", "approved", "denied", "closed", "diagnostic")) {
            for (operation in listOf(null) + PolicyRequestAction.entries) {
                val r = network.copy(state = state)
                compose.runOnIdle { shown = r to operation }
                compose.waitForIdle()
                val drawn = controlLabels.any { compose.onAllNodes(hasText(it) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
                assertEquals("$state, $operation", drawn, decisionControlsDrawn(r, operation))
            }
        }
    }

    // ---- the real screen, with its model ----------------------------------------------------------------------

    private fun screen(request: PolicyRequest, block: (AppModel, FakeBridge) -> Unit) {
        val model = fixtureModel()
        val bridge = FakeBridge()
        try {
            bridge.attach(model, host, files = false)
            model.paired.add(fixtureHost(host))
            model.agents.add(worker)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[host] = setOf("approval.close")
            model.approvalsFresh[host] = true
            model.approvals[request.key] = request
            show { PolicyRequestScreen(model, request.key, back = { calls += "Back" }, openChat = { calls += "Open $it" }, ask = { calls += "Ask" }) }
            block(model, bridge)
        } finally {
            model.endFixture()
        }
    }

    /**
     * On the real screen, at its own threshold: Close sends `approval.close` on one tap, with no confirmation added;
     * Deny and Approve still go through the screen-lock confirmation (no unlocker here: nothing is sent). One dp
     * below, nothing but Back, and nothing sent.
     */
    @Test fun the_screen_keeps_production_close_and_deny_and_gates_below_its_threshold() {
        font = 1.3f
        screen(writeRestart) { _, bridge ->
            val v = Variant("screen", writeRestart, font = 1.3f, controls = pending(writeRestart), notes = listOf(closeNote),
                fields = required(writeRestart))
            val need = checkBoundary(v)
            at(need.heightDp)
            for (label in listOf("Deny", "Approve & restart")) {
                compose.onNode(hasClickAction() and hasText(label)).performClick()
                compose.waitForIdle()
                assertEquals("a tap on $label sent without the screen-lock confirmation", emptyList<String>(), bridge.types())
            }
            compose.onNode(hasClickAction() and hasText("Close request")).performClick()
            compose.waitForIdle()
            assertEquals("one tap on Close request", listOf("approval.close"), bridge.types())
            assertEquals(writeRestart.id, bridge.ofType("approval.close").single().getString("request"))
            at(need.heightDp - 1)
            assertNotice("screen, closing, one dp below")
            compose.onNodeWithContentDescription("Back").performClick()
            compose.waitForIdle()
            assertEquals(listOf("Back"), calls)
            assertEquals("sent below the threshold", listOf("approval.close"), bridge.types())
        }
    }

    // ---- whole phones: the approved limitation --------------------------------------------------------------

    /** The page of [request] in the whole window, as [wholePhones] shows it, at [scale]: whether it answers. */
    private fun wholePhones(): (PolicyRequest, Float) -> Boolean {
        var request by mutableStateOf(network)
        compose.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, font)) {
                EnclosTheme(dark = false) {
                    Box(Modifier.fillMaxSize().testTag(window)) {
                        val r = request
                        key(r.id) {
                            PolicyRequestLayout(back = {}, answers = true, decisions = {
                                PolicyDecisions(r, null, live = true, closable = true, error = null, decide = {}, close = {})
                            }) {
                                PolicyRequestDetails(r, agentLabel = { "Worker" }, asked = worker, askedWrote = true, ask = {}, openConversation = null)
                            }
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        nav = 48
        bars()
        return { r, scale ->
            compose.runOnIdle { request = r; font = scale }
            compose.waitForIdle()
            exists(PolicyRequestTags.DECISIONS)
        }
    }

    /** At 130% no sampled request answers on a whole 360 × 640 phone (recorded limitation, not softened). */
    @Test
    @Config(qualifiers = "w360dp-h640dp-xxhdpi")
    fun at_130_percent_a_whole_small_phone_only_shows_the_notice() {
        val answers = wholePhones()
        assertEquals("the whole window is not the phone", px(640f), bounds(window).height, 1f)
        for (r in listOf(network, writeRestart, long)) {
            assertFalse("${r.id} answers on 360 × 640 at 130%", answers(r, 1.3f))
            assertNotice("${r.id}, 360 × 640, 130%")
        }
    }

    /** At 130% no sampled request answers on a whole 412 × 915 phone; at 100% the plain network request does. */
    @Test
    @Config(qualifiers = "w412dp-h915dp-xxhdpi")
    fun at_130_percent_a_whole_large_phone_only_shows_the_notice() {
        val answers = wholePhones()
        assertEquals("the whole window is not the phone", px(915f), bounds(window).height, 1f)
        for (r in listOf(network, writeRestart, long)) {
            assertFalse("${r.id} answers on 412 × 915 at 130%", answers(r, 1.3f))
            assertNotice("${r.id}, 412 × 915, 130%")
        }
        assertTrue("the network request does not answer on 412 × 915 at 100%", answers(network, 1f))
    }

    /** The actual screen and AppModel, with an in-memory bridge and simulated portrait window and bars. */
    @Test fun the_screen_measures_a_short_private_network_request_on_a_412_by_915_phone() {
        val request = probeRequest(long = false, state = "pending").copy(
            target = "10.0.0.1", scope = "10.0.0.1", action = "Connect to 10.0.0.1",
            change = "Allow network access to 10.0.0.1", reason = "Need this connection.",
            privateAddress = true, conversation = "fixture-conversation",
        )
        val plain = Variant("short private network request", request, width = 412, controls = pending(request),
            notes = listOf(closeNote), fields = required(request) + "Requested by Worker")
        val chatLink = "Open conversation →"
        width = 412
        screen(request) { model, bridge ->
            val conversation = Conversation(host, request.agent, "fixture-conversation")
            for ((scale, navigation) in listOf(1f to 48, 1.3f to 48, 1.3f to 24)) {
                nav = navigation
                bars()
                var withoutChat = 0
                for (holdsChat in listOf(false, true)) {
                    compose.runOnIdle {
                        font = scale
                        model.conversations.clear()
                        if (holdsChat) model.conversations.add(conversation)
                    }
                    val name = "short-font-$scale-nav-$nav-conversation-$holdsChat"
                    val variant = plain.copy(name = name, font = scale, nav = nav)
                    val measured = checkBoundary(variant)
                    at(2400)
                    val details = consentNodes()
                    val fullDetails = (nodesIn(PolicyRequestTags.DETAILS).maxOf { it.whole().bottom } - glassEnd()) / measured.density
                    for (line in listOf(request.action, request.reason)) {
                        val body = details.single { it.text() == line && it.config.getOrNull(SemanticsProperties.TestTag) != PolicyRequestTags.TITLE }
                        assertEquals("$name: '$line' wraps", 1, body.layout()?.lineCount)
                    }
                    assertEquals(holdsChat, chatLink in clickables())
                    if (!holdsChat) withoutChat = measured.heightDp
                    else assertEquals("$name: the conversation affects the consent threshold", withoutChat, measured.heightDp)

                    at(915)
                    assertEquals(412f, bounds(window).width / measured.density, 0.01f)
                    assertEquals(915f, bounds(window).height / measured.density, 0.01f)
                    assertAnswersWhole("$name at 915 dp", variant)
                    val links = listOf("Ask Worker why →") + if (holdsChat) listOf(chatLink) else emptyList()
                    val lastLink = compose.onNode(hasClickAction() and hasText(links.last()))
                    val scrollNeeded = scale == 1.3f && (holdsChat || navigation == 48)
                    if (scrollNeeded) {
                        val link = lastLink.fetchSemanticsNode()
                        assertTrue("$name: the last link should require scrolling", link.boundsInRoot.height < link.whole().height)
                    }
                    val topBar = bounds(PolicyRequestTags.TOP_BAR)
                    val origin = bounds(window).top
                    val status = (topBar.top - origin) / measured.density
                    assertEquals("$name: status inset", 24f, status, 0.01f)
                    println("$name: viewport=412x915dp density=${measured.density} status=${status}dp nav=${nav}dp " +
                        "topBar=${topBar.height / measured.density}dp clearTop=${(glassEnd() - origin) / measured.density}dp " +
                        "consent=${measured.details / measured.density}dp fullDetails=${fullDetails}dp decisions=${measured.decisions / measured.density}dp " +
                        "threshold=${measured.heightDp}dp scrollNeeded=$scrollNeeded")
                    screenshotFolder()?.let { folder ->
                        val file = File(folder, "policy-request-phone/$name.png")
                        file.parentFile!!.mkdirs()
                        compose.onNodeWithTag(window).captureRoboImage(file.path)
                    }
                    if (scrollNeeded) scrollDetailsBy(1_000_000f)
                    for (label in links) {
                        val link = compose.onNode(hasClickAction() and hasText(label)).fetchSemanticsNode()
                        assertEquals("$name: $label is clipped", link.whole().height, link.boundsInRoot.height, 0.5f)
                        assertTrue("$name: $label overlaps the bar", link.whole().top >= glassEnd())
                    }
                    if (scale == 1.3f && holdsChat) {
                        assertFalse("$name: decisions still shown beside obscured consent", exists(PolicyRequestTags.DECISIONS))
                        assertTrue("$name: consent did not scroll behind the bar",
                            compose.onNodeWithTag(PolicyRequestTags.TITLE).fetchSemanticsNode().whole().top < glassEnd())
                        screenshotFolder()?.let { folder ->
                            compose.onNodeWithTag(window).captureRoboImage(File(folder, "policy-request-phone/$name-scrolled.png").path)
                        }
                    }
                    scrollDetailsBy(-1_000_000f)
                    assertAnswersWhole("$name after returning to the top", variant)
                }
            }

            nav = 48
            bars()
            val lengthy = request.copy(reason = List(12) {
                "This synthetic connection requires a separate explanation for each step of the build."
            }.joinToString("\n\n"))
            compose.runOnIdle {
                font = 1.3f
                model.conversations.clear()
                model.approvals[request.key] = lengthy
            }
            assertNotice("long details on the same screen")
            assertFalse(exists(PolicyRequestTags.DETAILS))
            at(120)
            assertNotice("short window with long details", whole = false)
            assertFalse(exists(PolicyRequestTags.DETAILS))
            assertEquals(emptyList<String>(), bridge.types())

            compose.runOnIdle {
                model.approvals[request.key] = request
                model.conversations.add(conversation)
            }
            at(915)
            assertAnswersWhole("short request restored", plain)
            scrollDetailsBy(1_000_000f)
            for (label in listOf("Ask Worker why →", chatLink)) {
                compose.onNode(hasClickAction() and hasText(label)).performClick()
                compose.waitForIdle()
            }
            scrollDetailsBy(-1_000_000f)
            assertAnswersWhole("short request restored after opening links", plain)
            for (label in listOf("Approve", "Deny")) {
                compose.onNode(hasClickAction() and hasText(label)).performClick()
                compose.waitForIdle()
            }
            assertEquals(listOf("Ask", "Open fixture-conversation"), calls)
            assertEquals("Approve and Deny require screen-lock confirmation", emptyList<String>(), bridge.types())
            compose.onNode(hasClickAction() and hasText("Close request")).performClick()
            compose.waitForIdle()
            assertEquals(listOf("approval.close"), bridge.types())
            assertEquals(request.id, bridge.ofType("approval.close").single().getString("request"))
        }
    }

    /**
     * The device test's decision-bearing case that must answer (`PolicyRequestLayoutDeviceTest`,
     * [PolicyRequestProbeActivity]'s short pending request at 100%): at 412 dp wide, with these simulated bars, it
     * answers whole, offering Approve, Deny and Close request enabled, in a layout of [PROBE_FIT_HEIGHT_DP] dp
     * less [PROBE_FIT_SPARE_DP] dp (room for a device's taller status bar), and only shows the notice one dp below its
     * own threshold. The device test requires a window at least 412 × [PROBE_FIT_HEIGHT_DP] dp for it.
     */
    @Test fun the_probe_case_that_must_answer_fits_a_412_by_915_window_with_room_to_spare() {
        val r = probeRequest(long = false, state = "pending")
        val v = Variant("probe short pending", r, width = 412, asked = worker, controls = pending(r), notes = listOf(closeNote),
            fields = required(r) + "Ask Worker why →")
        width = 412
        show {
            PolicyRequestLayout(back = { calls += "Back" }, answers = decisionControlsDrawn(r, null), decisions = {
                PolicyDecisions(r, null, live = true, closable = true, error = null,
                    decide = { calls += if (it) "Approve" else "Deny" }, close = { calls += "Close request" })
            }) {
                PolicyRequestDetails(r, agentLabel = { "Worker" }, asked = worker, askedWrote = true, ask = { calls += "Ask" }, openConversation = null)
            }
        }
        val t = checkBoundary(v).heightDp
        assertTrue("the probe's short pending request needs $t dp: over $PROBE_FIT_HEIGHT_DP − $PROBE_FIT_SPARE_DP dp",
            t <= PROBE_FIT_HEIGHT_DP - PROBE_FIT_SPARE_DP)
    }

    // ---- scrolling the notice -------------------------------------------------------------------------------

    /** A window shorter than the notice: it scrolls, and Back stays whole. */
    @Test fun a_window_shorter_than_the_notice_scrolls_it() {
        val select = showVariants()
        select(variants()[1].copy(font = 2f))
        at(190)
        assertFalse(exists(PolicyRequestTags.DECISIONS))
        assertEquals(listOf("Back"), clickables())
        val notice = compose.onNodeWithTag(PolicyRequestTags.NOTICE)
        val scroller = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
        compose.waitForIdle()
        val r = notice.fetchSemanticsNode().whole()
        assertTrue("the notice's end ${r.show()} cannot be scrolled above the navigation bar (${navTop()})", r.bottom <= navTop() + 0.5f)
    }

    private fun statusEnd() = bounds(window).top + px(24f)

    /**
     * The notice's own threshold, measured on the page: from the clear band's top to the notice's bottom (its 20 dp
     * padding and its text), with the glass bar and the navigation bar. At it, the notice is whole under the glass
     * bar; one dp below, the page drops the glass bar and shows Back beside the notice, between the status and
     * navigation bars, the notice scrolling on its own (the design's fallback). Back is whole down to the status bar,
     * 48 dp and the navigation bar (120 dp here), where the rest of the notice is read by scrolling. Back at the
     * notice's threshold, the glass bar returns. Nothing but Back is called.
     */
    @Test fun below_the_notice_back_sits_beside_it_between_the_bars() {
        val select = showVariants()
        val v = variants()[1]
        select(v)
        at(600)
        assertNotice("${v.name} at 600 dp")
        val fixed = bounds(window).height - (navTop() - glassEnd())
        val notice = compose.onNodeWithTag(PolicyRequestTags.NOTICE).fetchSemanticsNode().whole().bottom - glassEnd()
        val n = ceil((notice + fixed) / compose.density.density - 1e-4f).toInt()
        println("notice: %.1f dp between the bars, layout >= %d dp".format(notice / compose.density.density, n))

        at(n)
        assertTrue("at $n dp: no glass bar over the notice", exists(PolicyRequestTags.TOP_BAR))
        assertNotice("${v.name} at the notice's threshold, $n dp")

        for (h in listOf(n - 1, 160, 120)) {
            at(h)
            assertFalse("at $h dp: the glass bar is drawn over a notice it cannot hold", exists(PolicyRequestTags.TOP_BAR))
            assertNotice("${v.name} at $h dp", whole = false)
            val back = compose.onNodeWithContentDescription("Back").fetchSemanticsNode().whole()
            assertTrue("at $h dp: Back ${back.show()} is not whole between the status bar (${statusEnd()}) and the navigation bar (${navTop()})",
                back.top >= statusEnd() - 0.5f && back.bottom <= navTop() + 0.5f)
            val text = compose.onNodeWithTag(PolicyRequestTags.NOTICE).fetchSemanticsNode().whole()
            assertTrue("at $h dp: the notice ${text.show()} does not start under the status bar", text.top >= statusEnd() - 0.5f)
            assertTrue("at $h dp: the notice ${text.show()} is not beside Back ${back.show()}", text.left >= back.right - 0.5f)
        }
        // At 120 dp the notice is cut at rest: scrolled to its end, its last line is in view above the navigation bar.
        val scroller = compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange))
        scroller.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
        compose.waitForIdle()
        val node = compose.onNodeWithTag(PolicyRequestTags.NOTICE).fetchSemanticsNode()
        val l = node.layout()!!
        val last = node.whole().top + l.getLineBottom(l.lineCount - 1)
        assertTrue("at 120 dp, scrolled: the notice's last line (to $last) is not above the navigation bar (${navTop()})", last <= navTop() + 0.5f)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.waitForIdle()
        assertEquals(listOf("Back"), calls)

        at(n)
        assertTrue("back at $n dp: the glass bar does not return", exists(PolicyRequestTags.TOP_BAR))
        assertNotice("${v.name} back at $n dp")
        at(need().heightDp)
        assertAnswersWhole("${v.name} back at its threshold", v)
        assertEquals(listOf("Back"), calls)
    }

    private fun scrollDetailsBy(pixels: Float) {
        compose.onNodeWithTag(PolicyRequestTags.DETAILS).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, pixels) }
        compose.waitForIdle()
    }

    /** At the threshold, scrolls the details by all they can move (their bottom padding, when they are whole). */
    private fun scrollTheDetails(where: String) {
        compose.onNodeWithTag(PolicyRequestTags.DETAILS).performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 1_000_000f) }
        compose.waitForIdle()
        val title = compose.onNodeWithTag(PolicyRequestTags.TITLE).fetchSemanticsNode().whole()
        assertTrue("$where: the details did not scroll (title ${title.show()})", title.top < glassEnd() + px(20f) - 1f)
    }

    /**
     * The details' place is not kept across the notice, nor across the shortest window's fallback (Back beside the
     * notice, no glass bar), reached straight from the decisions: scrolled, then gated, then restored, they are back
     * at their top.
     */
    @Test fun restored_the_details_are_at_their_top() {
        val select = showVariants()
        val v = variants()[1]
        select(v)
        val t = need().heightDp
        at(t)
        scrollTheDetails("${v.name} at $t dp")
        at(t - 1)
        assertNotice("${v.name} at ${t - 1} dp")
        at(t)
        assertAnswersWhole("${v.name} restored at $t dp", v)

        // Straight from the decisions to the shortest window, and straight back.
        scrollTheDetails("${v.name} at $t dp, again")
        at(120)
        assertFalse("at 120 dp: the glass bar is drawn over a notice it cannot hold", exists(PolicyRequestTags.TOP_BAR))
        assertNotice("${v.name} at 120 dp", whole = false)
        at(t)
        assertAnswersWhole("${v.name} restored at $t dp from 120 dp", v)
        assertEquals(emptyList<String>(), calls)
    }

    // ---- side insets: a landscape window ---------------------------------------------------------------------

    /**
     * A landscape window (440 dp wide: split screen) with a navigation bar on its right side and a display cutout on
     * its left: the page measures its details and decisions at the width between them and draws them there. At the
     * threshold measured on the page every text and control is whole between the side insets (and Back too), one dp
     * below it the notice shows, and in the shortest window Back and the notice stay between the side insets.
     */
    @Test
    @Config(qualifiers = "w480dp-h2600dp-xxhdpi")
    fun side_insets_narrow_what_the_gate_measures_and_what_the_page_draws() {
        sideNav = 48
        cutout = 32
        val select = showVariants()
        // Not the long request at 200%: between these sides it needs more than the 2400 dp the test measures in.
        for (v in listOf(variants()[0], variants()[1], variants()[4], variants()[6])) {
            val landscape = v.copy(name = "${v.name}, landscape", width = 440, nav = 0)
            select(landscape)
            checkBoundary(landscape)
            at(120)
            assertFalse("${landscape.name} at 120 dp: the glass bar is drawn", exists(PolicyRequestTags.TOP_BAR))
            assertNotice("${landscape.name} at 120 dp", whole = false)
        }
    }

    // ---- live changes on the same page -----------------------------------------------------------------------

    /**
     * The same page, in a window that does not change, while what it displays changes under it: the conversation
     * becomes known (Open conversation), the host goes offline, an error shows. Each change that no longer fits
     * gates the page at once (the notice and Back only); in a window that holds the grown page it answers whole; when
     * the change is undone, the decisions return in the first window, whole, the details at their top. Nothing is
     * called by the changes.
     */
    @Test fun a_live_change_on_the_same_page_gates_and_recovers() {
        var live by mutableStateOf(true)
        var error by mutableStateOf<String?>(null)
        var conversation by mutableStateOf(false)
        font = 1.3f
        show {
            // One page, never recreated: no key on what changes.
            PolicyRequestLayout(back = { calls += "Back" }, answers = decisionControlsDrawn(writeRestart, null), decisions = {
                PolicyDecisions(writeRestart, null, live, closable = true, error = error,
                    decide = { calls += if (it) "Approve" else "Deny" }, close = { calls += "Close request" })
            }) {
                PolicyRequestDetails(writeRestart, agentLabel = { "Worker" }, asked = worker, askedWrote = true, ask = { calls += "Ask" },
                    openConversation = if (conversation) ({ calls += "Open conversation" }) else null)
            }
        }
        val v = Variant("live", writeRestart, font = 1.3f, asked = worker, controls = pending(writeRestart), notes = listOf(closeNote),
            fields = required(writeRestart) + "Ask Worker why →")
        val t = need().heightDp
        at(t)
        assertAnswersWhole("${v.name} at $t dp", v)
        val changes = listOf(
            Triple("the conversation becomes known", { conversation = true }, v.copy(fields = v.fields + "Open conversation →")),
            Triple("the host goes offline", { live = false },
                v.copy(controls = pending(writeRestart).mapValues { false }, notes = listOf(closeNote, offlineNote))),
            Triple("an error shows", { error = errorNote }, v.copy(notes = listOf(closeNote, errorNote))),
        )
        for ((what, change, grown) in changes) {
            compose.runOnIdle { change() }
            compose.waitForIdle()
            assertNotice("$what, at $t dp")
            val g = need().heightDp
            assertTrue("$what: the page needs $g dp, not more than $t dp", g > t)
            at(g)
            assertAnswersWhole("$what, at $g dp", grown)
            at(t)
            assertNotice("$what, back at $t dp")
            compose.runOnIdle { live = true; error = null; conversation = false }
            compose.waitForIdle()
            assertAnswersWhole("$what, undone at $t dp", v)
        }
        assertEquals("called without a tap", emptyList<String>(), calls)
    }
}
