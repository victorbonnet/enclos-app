package io.github.victorbonnet.enclos

import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.victorbonnet.enclos.ui.CanFrost
import io.github.victorbonnet.enclos.ui.Glass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * The policy request screen as production draws it ([PolicyRequestLayout], [PolicyRequestDetails],
 * [PolicyDecisions], gated as the screen gates them) on a device, under the window's real status and navigation
 * bars, through [PolicyRequestProbeActivity] (a synthetic request only: no model, host, store or network; its
 * controls only record a tap, nothing is decided).
 *
 * Each case shows one of three pages, and the test checks the one shown:
 *
 * - Answering, with decision controls: the decisions are there, and every text and control of the details and the
 *   decisions is whole between the real bars at rest, no text clipped; the decisions offer exactly the case's
 *   controls, each enabled or not as the state allows, and a real tap at a control's centre reaches an enabled one
 *   alone, a disabled one not at all.
 * - An outcome (a decided request, never gated): the decisions hold no control at all, and the only other things to
 *   tap are the page's navigation (Back, and **Open conversation** when the probe's request has a known
 *   conversation), checked apart from them; the details at their top at rest. Pinned below the details, the outcome
 *   is whole between the real bars at rest; when the page is one scroll (the details then the outcome), it scrolls,
 *   and scrolled to its end the outcome is whole between the real bars, so it can be reached.
 * - The notice: no decision control exists; "Make the window taller to answer this request" is a polite live
 *   heading, and Back is the only thing to tap. Under the glass top bar when the room between the bars holds the
 *   notice; else the shortest window's fallback: no top bar, Back beside the notice between the status and
 *   navigation bars, whole, 48 dp and taking a real tap, and the notice scrolling on its own, its start under the
 *   status bar at rest and, scrolled to the end of its range (zero when it fits), its last line whole in the part of
 *   its scroll viewport visible between the bars.
 *
 * The layout also composes copies of its top bar, details, decisions and notice, only to measure them, never placed.
 * The unmerged semantics tree this test reads holds those copies too. So every selector reads only what is placed
 * ([nodes]), and each case first checks the copies apart from the page ([checkCopies]): they are there, none is
 * placed, none reaches a screen reader, and the page's own Back, top bar and controls are counted without them.
 *
 * Cases with [Case.answers] set must show that page, checked before any other, so the fallback cannot stand in for
 * a page that must answer: a decided request always answers its outcome; a short
 * window at 200% font must show the notice (with its top bar or in the fallback, as the device's bars and fonts
 * give); cases with [Case.scrolls] set must show their outcome in one scroll; the short pending request at 100%
 * must answer with its controls in a
 * window at least 412 × 915 dp (the JVM test `PolicyRequestLayoutTest` measures it needing 749 dp of layout at
 * 412 dp wide, under a 24 dp status and a 48 dp navigation bar), so native taps reach real decision controls.
 * Other whole-window cases record which page the device's own bars and fonts give. Screenshots of each case go to
 * the target's external files `policy-layout/`, for `adb pull`.
 */
@RunWith(AndroidJUnit4::class)
class PolicyRequestLayoutDeviceTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    private fun roots(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) +
        if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    /**
     * Every node under [node] in its tree, placed or not. The unmerged tree also holds what the layout composes only
     * to measure ([PolicyRequestLayout]'s copies of its top bar, details, decisions and notice): never placed, and
     * under a node clearing their semantics. Only [checkCopies] reads them.
     */
    private fun everything(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::everything)

    /** Whether [node] is on the page: attached and placed. A node not placed is not drawn and takes no tap. */
    private fun placed(node: SemanticsNode) = node.layoutInfo.isAttached && node.layoutInfo.isPlaced

    /**
     * [node] and what it displays: its placed descendants, a subtree not placed left out whole. Every selector of
     * this test reads these alone, so a measuring copy never stands in for the page's own top bar, text or control.
     */
    private fun nodes(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.filter(::placed).flatMap(::nodes)

    private fun own(node: SemanticsNode): String = node.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
        ?: node.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ").orEmpty()

    private fun texts(node: SemanticsNode): String = nodes(node).joinToString(" ") { own(it) }

    /** What [node] says or does for a screen reader: a text, a description, a click, a heading, a live region. */
    private fun says(node: SemanticsNode) = with(node.config) {
        contains(SemanticsProperties.Text) || contains(SemanticsProperties.ContentDescription) || contains(SemanticsActions.OnClick) ||
            contains(SemanticsProperties.Heading) || contains(SemanticsProperties.LiveRegion)
    }

    private fun SemanticsNode.whole(): Rect = Rect(positionInRoot, Size(size.width.toFloat(), size.height.toFloat()))

    private fun Rect.show() = "[top=%.1f bottom=%.1f left=%.1f right=%.1f]".format(top, bottom, left, right)

    /** One case: how the probe shows its request ([PolicyRequestProbeActivity]'s extras), and what it must offer. */
    private data class Case(
        val name: String,
        val dark: Boolean = false,
        val font: Float = 1f,
        val long: Boolean = false,
        val state: String = "pending",
        val heightDp: Int = 0,
        /** The decision controls, label to enabled, when the page answers. */
        val controls: Map<String, Boolean>,
        /** Whether the page must answer (true), show the notice (false), or either, as the device measures (null). */
        val answers: Boolean? = null,
        /** For an outcome: whether the page must be one scroll (true), pin it (false), or either (null). */
        val scrolls: Boolean? = null,
        val shortPrivateConversation: Boolean? = null,
    )

    private class Screen(val case: Case, val activity: PolicyRequestProbeActivity, val root: View, val statusBottom: Float, val navTop: Float, val density: Float) {
        val name get() = case.name
    }

    /** [block] on the window's Compose root, laid out, on the main thread. */
    private fun <T> onRoot(screen: Screen, block: (RootForTest) -> T): T {
        var result: Result<T>? = null
        runner.runOnMainSync {
            result = runCatching {
                val root = roots(screen.activity.window.decorView).single()
                root.measureAndLayoutForTest()
                block(root)
            }
        }
        return result!!.getOrThrow()
    }

    /** [block] on the page's displayed nodes ([nodes]) in the unmerged tree. */
    private fun <T> read(screen: Screen, block: (List<SemanticsNode>) -> T): T =
        onRoot(screen) { block(nodes(it.semanticsOwner.unmergedRootSemanticsNode)) }

    private fun List<SemanticsNode>.tagged(tag: String) = single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun List<SemanticsNode>.hasTag(tag: String) = any { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun List<SemanticsNode>.control(label: String) =
        single { it.config.contains(SemanticsActions.OnClick) && label in texts(it) }

    private fun settle() {
        runner.waitForIdleSync()
        SystemClock.sleep(400)
        runner.waitForIdleSync()
    }

    /** A real tap (down, up) at the centre of [r], in the root's coordinates. */
    private fun tap(screen: Screen, r: Rect) {
        val at = IntArray(2).also(screen.root::getLocationOnScreen)
        val x = at[0] + r.center.x
        val y = at[1] + r.center.y
        val time = SystemClock.uptimeMillis()
        for ((action, t) in listOf(MotionEvent.ACTION_DOWN to time, MotionEvent.ACTION_UP to time + 50)) {
            val event = MotionEvent.obtain(time, t, action, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try {
                assertTrue("${screen.name}: the tap was not injected", runner.uiAutomation.injectInputEvent(event, true))
            } finally { event.recycle() }
        }
        settle()
    }

    private fun tapExpecting(screen: Screen, what: String, r: Rect, expected: String?) {
        screen.activity.tapped.clear()
        tap(screen, r)
        assertEquals("${screen.name}: a tap on $what", listOfNotNull(expected), screen.activity.tapped.toList())
    }

    private fun shot(screen: Screen, stage: String) {
        runner.waitForIdleSync()
        val image = runner.uiAutomation.takeScreenshot() ?: throw AssertionError("${screen.name}: no screenshot")
        try {
            val dir = File(runner.targetContext.getExternalFilesDir(null), "policy-layout").apply { mkdirs() }
            File(dir, "${screen.name}-$stage.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
    }

    private fun open(case: Case): Screen {
        val activity = runner.startActivitySync(Intent().setClassName(runner.targetContext, "io.github.victorbonnet.enclos.PolicyRequestProbeActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("dark", case.dark).putExtra("font", case.font).putExtra("long", case.long)
            .putExtra("state", case.state).putExtra("height", case.heightDp)
            .apply { case.shortPrivateConversation?.let { putExtra("shortPrivateConversation", it) } }) as PolicyRequestProbeActivity
        settle()
        var screen: Screen? = null
        runner.runOnMainSync {
            val decor = activity.window.decorView
            val root = roots(decor).single() as View
            val insets = WindowInsetsCompat.toWindowInsetsCompat(checkNotNull(decor.rootWindowInsets) { "${case.name}: the window has no insets" }, decor)
            val status = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val nav = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            val inWindow = IntArray(2).also(root::getLocationInWindow)
            screen = Screen(case, activity, root, (status - inWindow[1]).toFloat(), (decor.height - nav - inWindow[1]).toFloat(), activity.resources.displayMetrics.density)
        }
        return screen!!
    }

    private fun SemanticsNode.tag() = config.getOrNull(SemanticsProperties.TestTag)

    /**
     * The layout's measuring copies apart from the page ([PolicyRequestLayout]); the unmerged tree holds both. The
     * copies are there on every page with decisions, the shortest window's fallback included: the top bar with its
     * Back, and the decisions with each of the case's controls. So the selectors' filter ([nodes]) has something to
     * tell apart. None of the copies is placed. Each copy that says or does anything lies under a node clearing its
     * semantics. None reaches the merged tree a screen reader reads: no node there that is not placed says or does
     * anything. The page itself holds one Back, one top bar or none (the fallback), and each of the case's controls
     * once when it answers, never when it shows the notice.
     */
    private fun checkCopies(screen: Screen) {
        class Census(val copies: List<String>, val unshielded: List<String>, val heard: List<String>, val bars: Int, val backs: Int,
            val answering: Boolean, val shown: List<String>)
        val census = onRoot(screen) { root ->
            val unmerged = root.semanticsOwner.unmergedRootSemanticsNode
            val hidden = everything(unmerged).drop(1).filterNot(::placed)
            val page = nodes(unmerged)
            // A copy's words: its own and its descendants', none of them placed.
            fun said(n: SemanticsNode) = everything(n).joinToString(" ") { own(it) }.trim()
            fun describe(n: SemanticsNode) = "'${said(n).take(40)}' (tag ${n.tag()})"
            Census(
                copies = hidden.mapNotNull { n ->
                    when {
                        n.tag() == PolicyRequestTags.TOP_BAR -> "top bar"
                        n.config.contains(SemanticsActions.OnClick) -> said(n)
                        else -> null
                    }
                },
                unshielded = hidden.filter(::says).filterNot { n -> generateSequence(n) { it.parent }.any { it.config.isClearingSemantics } }.map(::describe),
                heard = everything(root.semanticsOwner.rootSemanticsNode).filter { !placed(it) && says(it) }.map(::describe),
                bars = page.count { it.tag() == PolicyRequestTags.TOP_BAR },
                backs = page.count { it.config.contains(SemanticsActions.OnClick) && texts(it).trim() == "Back" },
                answering = page.any { it.tag() == PolicyRequestTags.DECISIONS },
                shown = page.filter { it.config.contains(SemanticsActions.OnClick) }.map { texts(it).trim() },
            )
        }
        Log.i("PolicyRequestLayout", "${screen.name}: copies ${census.copies}, shown ${census.shown}, bars=${census.bars}")
        // Measured on every page with decisions: without them, the filter would have nothing to tell apart.
        assertTrue("${screen.name}: no measuring copy of the top bar: ${census.copies}", "top bar" in census.copies)
        assertTrue("${screen.name}: no measuring copy of Back: ${census.copies}", "Back" in census.copies)
        for (label in screen.case.controls.keys) {
            assertTrue("${screen.name}: no measuring copy of '$label': ${census.copies}", label in census.copies)
        }
        assertEquals("${screen.name}: measuring copies that say or do something without a node clearing their semantics", emptyList<String>(), census.unshielded)
        assertEquals("${screen.name}: nodes not placed that a screen reader reads (merged tree)", emptyList<String>(), census.heard)
        // The page's own: what a tap reaches and a screen reader reads.
        assertEquals("${screen.name}: the page's Back controls", 1, census.backs)
        assertTrue("${screen.name}: the page draws ${census.bars} top bars", census.bars <= 1)
        for (label in screen.case.controls.keys) {
            assertEquals("${screen.name}: how often the page shows '$label' (answers=${census.answering})",
                if (census.answering) 1 else 0, census.shown.count { it == label })
        }
    }

    private fun check(screen: Screen) {
        val case = screen.case
        val dp = { v: Float -> v * screen.density }
        checkCopies(screen)
        // The shortest window's fallback has no top bar: Back sits beside the notice.
        val barred = read(screen) { it.hasTag(PolicyRequestTags.TOP_BAR) }
        val answering = read(screen) { it.hasTag(PolicyRequestTags.DECISIONS) }
        shot(screen, if (answering) "answers" else if (barred) "notice" else "fallback")
        val window = "%.0f × %.0f dp".format(screen.root.width / screen.density, screen.root.height / screen.density)
        // Before either branch: a case that must answer cannot pass on the fallback's notice.
        case.answers?.let { assertEquals("${screen.name}: whether the page answers, in this $window window", it, answering) }
        if (!barred) {
            Log.i("PolicyRequestLayout", "${screen.name}: fallback, answers=$answering navTop=${screen.navTop} sdk=${Build.VERSION.SDK_INT} frost=$CanFrost")
            // Only the notice drops the top bar: a page that answers (decisions or an outcome) keeps it.
            assertTrue("${screen.name}: the page answers without its top bar, in this $window window", !answering)
            checkFallback(screen)
            return
        }
        val top = read(screen) { it.tagged(PolicyRequestTags.TOP_BAR).whole() }
        val glassEnd = top.bottom + if (CanFrost) 0f else dp(Glass.fade.value)
        Log.i("PolicyRequestLayout", "${screen.name}: answers=$answering top=${top.bottom} navTop=${screen.navTop} sdk=${Build.VERSION.SDK_INT} frost=$CanFrost")
        assertTrue("${screen.name}: the top bar ${top.show()} is under the status bar (to ${screen.statusBottom})", top.top >= screen.statusBottom - 0.5f)

        // ---- Back: in its bar, 48 dp, and a tap reaches it alone.
        val back = read(screen) { it.control("Back").whole() }
        assertTrue("${screen.name}: Back ${back.show()} outside its bar ${top.show()}", back.top >= top.top - 0.5f && back.bottom <= top.bottom + 0.5f)
        assertTrue("${screen.name}: Back is ${back.height} px, under 48 dp", back.height >= dp(48f) - 0.5f)
        tapExpecting(screen, "Back", back, "Back")

        if (!answering) {
            val notice = noticeAlone(screen)
            if (screen.navTop - glassEnd >= notice.size.height + dp(40f)) {
                val r = notice.whole()
                assertTrue("${screen.name}: the notice ${r.show()} is not whole between the bars", r.top >= glassEnd - 0.5f && r.bottom <= screen.navTop + 0.5f)
            }
            return
        }
        if (case.controls.isEmpty()) {
            checkOutcome(screen, glassEnd)
            return
        }

        // ---- answering: every text and control of the details and the decisions whole, between the real bars, at rest.
        val decisions = read(screen) { it.tagged(PolicyRequestTags.DECISIONS).whole() }
        assertTrue("${screen.name}: the decisions ${decisions.show()} reach the navigation bar (from ${screen.navTop})", decisions.bottom <= screen.navTop + 0.5f)
        val cut = read(screen) { all ->
            listOf(PolicyRequestTags.DETAILS to decisions.top, PolicyRequestTags.DECISIONS to screen.navTop).flatMap { (tag, bottom) ->
                nodes(all.tagged(tag)).drop(1).mapNotNull { n ->
                    val r = n.whole()
                    val layout = n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
                        ?.let { get -> mutableListOf<TextLayoutResult>().also { get(it) }.firstOrNull() }
                    val clipped = layout != null && (layout.didOverflowHeight || (0 until layout.lineCount).any(layout::isLineEllipsized))
                    val outside = r.top < glassEnd - 0.5f || r.bottom > bottom + 0.5f || abs(n.boundsInRoot.height - r.height) >= 0.5f
                    if (clipped || outside) "'${own(n).take(40)}' ${r.show()} (band $glassEnd..$bottom, clipped=$clipped)" else null
                }
            }
        }
        assertTrue("${screen.name}: not whole at rest: $cut", cut.isEmpty())

        val offered = read(screen) { all ->
            nodes(all.tagged(PolicyRequestTags.DECISIONS)).filter { it.config.contains(SemanticsActions.OnClick) }
                .associate { texts(it).trim() to !it.config.contains(SemanticsProperties.Disabled) }
        }
        assertEquals("${screen.name}: the controls offered, and whether each is enabled", case.controls, offered)
        for ((label, enabled) in case.controls) {
            val r = read(screen) { it.control(label).whole() }
            assertTrue("${screen.name}: $label is ${r.height} px, under 48 dp", r.height >= dp(48f) - 0.5f)
            tapExpecting(screen, label, r, if (enabled) (if (label.startsWith("Approve")) "Approve" else label) else null)
        }
    }

    /** The page shows the notice alone: Back is the only thing to tap, and the notice is a polite live heading. Returns it. */
    private fun noticeAlone(screen: Screen): SemanticsNode {
        val (labels, notice) = read(screen) { all ->
            all.filter { it.config.contains(SemanticsActions.OnClick) }.map { texts(it).trim() } to all.tagged(PolicyRequestTags.NOTICE)
        }
        assertEquals("${screen.name}: below the threshold, anything but Back takes a tap", listOf("Back"), labels)
        assertEquals("${screen.name}: the notice", POLICY_TALLER_NOTICE, own(notice))
        assertTrue("${screen.name}: the notice is not a heading", notice.config.contains(SemanticsProperties.Heading))
        assertEquals("${screen.name}: the notice is not a polite live region", LiveRegionMode.Polite, notice.config.getOrNull(SemanticsProperties.LiveRegion))
        return notice
    }

    /** The top and bottom of [node]'s last laid-out text line, in the root's coordinates. */
    private fun lastLine(node: SemanticsNode): Pair<Float, Float> {
        val layout = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            ?.let { get -> mutableListOf<TextLayoutResult>().also { get(it) }.firstOrNull() }
            ?: throw AssertionError("'${own(node).take(40)}' has no text layout")
        val top = node.whole().top
        return top + layout.getLineTop(layout.lineCount - 1) to top + layout.getLineBottom(layout.lineCount - 1)
    }

    /**
     * The shortest window's fallback, with no top bar: nothing but Back to tap; Back whole between the status and
     * navigation bars, 48 dp, and a real tap reaches it alone; the notice beside it, starting under the status bar at
     * rest, and scrolled to its end (the end of its own scroll range, which is zero when the whole notice fits), its
     * last line whole in the part of its scroll viewport visible between the bars, Back still whole where it was.
     */
    private fun checkFallback(screen: Screen) {
        val dp = { v: Float -> v * screen.density }
        val band = "between the status bar (to ${screen.statusBottom}) and the navigation bar (from ${screen.navTop})"
        val notice = noticeAlone(screen).whole()
        val back = read(screen) { it.control("Back").whole() }
        assertTrue("${screen.name}: Back ${back.show()} is not whole $band", back.top >= screen.statusBottom - 0.5f && back.bottom <= screen.navTop + 0.5f)
        assertTrue("${screen.name}: Back is ${back.height} px, under 48 dp", back.height >= dp(48f) - 0.5f)
        assertTrue("${screen.name}: the notice ${notice.show()} does not start under the status bar (to ${screen.statusBottom})", notice.top >= screen.statusBottom - 0.5f)
        assertTrue("${screen.name}: the notice ${notice.show()} is not beside Back ${back.show()}", notice.left >= back.right - 0.5f)
        tapExpecting(screen, "Back", back, "Back")

        // To the notice's end, as a person scrolls to read on: its own scroll, not the page's.
        val scroller = read(screen) { all ->
            val text = all.tagged(PolicyRequestTags.NOTICE)
            val scroller = generateSequence(text.parent) { it.parent }.firstOrNull { it.config.contains(SemanticsActions.ScrollBy) }
                ?: throw AssertionError("${screen.name}: the notice does not scroll")
            assertTrue("${screen.name}: the notice's scroll has no vertical range", scroller.config.contains(SemanticsProperties.VerticalScrollAxisRange))
            scroller.config[SemanticsActions.ScrollBy].action!!(0f, 1_000_000f)
            scroller.id
        }
        settle()
        shot(screen, "fallback-scrolled")

        class Scrolled(val value: Float, val max: Float, val viewport: Rect, val line: Pair<Float, Float>, val back: Rect)
        val scrolled = read(screen) { all ->
            val node = all.single { it.id == scroller }
            val range = node.config[SemanticsProperties.VerticalScrollAxisRange]
            // The viewport as drawn: the scroll's own bounds, clipped by its ancestors.
            Scrolled(range.value(), range.maxValue(), node.boundsInRoot, lastLine(all.tagged(PolicyRequestTags.NOTICE)), all.control("Back").whole())
        }
        // A zero range is allowed: the whole notice already fits its viewport.
        assertTrue("${screen.name}, scrolled: the notice's scroll range is negative (${scrolled.max})", scrolled.max >= 0f)
        assertEquals("${screen.name}, scrolled: the notice did not scroll to its end (${scrolled.value} of ${scrolled.max})", scrolled.max, scrolled.value, 1f)
        // What can be seen of the viewport: its part between the status and navigation bars.
        val seenTop = maxOf(scrolled.viewport.top, screen.statusBottom)
        val seenBottom = minOf(scrolled.viewport.bottom, screen.navTop)
        val (lineTop, lineBottom) = scrolled.line
        assertTrue("${screen.name}, scrolled: the notice's last line ($lineTop..$lineBottom) is not whole in its visible scroll viewport " +
            "($seenTop..$seenBottom, viewport ${scrolled.viewport.show()}, $band)", lineTop >= seenTop - 0.5f && lineBottom <= seenBottom + 0.5f)
        assertEquals("${screen.name}, scrolled: Back ${scrolled.back.show()} moved from ${back.show()}", back.top, scrolled.back.top, 0.5f)
    }

    /** The page's navigation an outcome of the probe offers: Back, and Open conversation when the request is long (a known conversation). */
    private fun navigation(long: Boolean) = listOf("Back") + if (long) listOf("Open conversation →") else emptyList()

    /** The outcome's own text for the case's state. */
    private fun outcome(state: String) = when (state) { "approved" -> "Approved · policy updated"; "denied" -> "Denied · policy unchanged"; else -> state }

    /**
     * An outcome, never gated: no control in the decisions, and outside them only the page's navigation
     * ([navigation]), each enabled; the details at their top at rest, and the outcome whole between the real bars, at
     * rest when it is pinned below the details, scrolled to the page's end when the page is one scroll (which
     * [Case.scrolls] can require).
     */
    private fun checkOutcome(screen: Screen, glassEnd: Float) {
        val dp = { v: Float -> v * screen.density }
        val notice = read(screen) { it.hasTag(PolicyRequestTags.NOTICE) }
        assertTrue("${screen.name}: the notice shows for a decided request", !notice)
        // The decisions' controls, apart from the page's navigation.
        val (controls, links) = read(screen) { all ->
            val decisions = nodes(all.tagged(PolicyRequestTags.DECISIONS)).map { it.id }.toSet()
            val clickable = all.filter { it.config.contains(SemanticsActions.OnClick) }
            val (inside, outside) = clickable.partition { it.id in decisions }
            inside.map { texts(it).trim() } to outside.associate { texts(it).trim() to !it.config.contains(SemanticsProperties.Disabled) }
        }
        assertEquals("${screen.name}: an outcome offers a decision control", emptyList<String>(), controls)
        assertEquals("${screen.name}: the outcome page's navigation, and whether each is enabled",
            navigation(screen.case.long).associateWith { true }, links)
        val title = read(screen) { it.tagged(PolicyRequestTags.TITLE).whole() }
        assertEquals("${screen.name}: the details are not at their top at rest", glassEnd + dp(20f), title.top, 1f)
        val oneScroll = read(screen) { it.tagged(PolicyRequestTags.PAGE).config.contains(SemanticsProperties.VerticalScrollAxisRange) }
        Log.i("PolicyRequestLayout", "${screen.name}: outcome ${if (oneScroll) "in one scroll" else "pinned"}")
        screen.case.scrolls?.let { assertEquals("${screen.name}: whether the outcome is in one scroll with the details", it, oneScroll) }
        if (oneScroll) {
            // To the page's end, as a person scrolls to read on.
            read(screen) { all -> all.tagged(PolicyRequestTags.PAGE).config[SemanticsActions.ScrollBy].action!!(0f, 1_000_000f) }
            settle()
            val (value, max) = read(screen) { all ->
                val range = all.tagged(PolicyRequestTags.PAGE).config[SemanticsProperties.VerticalScrollAxisRange]
                range.value() to range.maxValue()
            }
            assertTrue("${screen.name}: the page did not scroll ($value of $max)", max > 0f)
            assertEquals("${screen.name}: the page did not scroll to its end", max, value, 1f)
            shot(screen, "scrolled")
        }
        val cut = read(screen) { all ->
            val decisions = all.tagged(PolicyRequestTags.DECISIONS)
            val words = texts(decisions)
            assertTrue("${screen.name}: the outcome '${outcome(screen.case.state)}' is not in '$words'", outcome(screen.case.state) in words)
            nodes(decisions).mapNotNull { n ->
                val r = n.whole()
                val outside = r.top < glassEnd - 0.5f || r.bottom > screen.navTop + 0.5f || abs(n.boundsInRoot.height - r.height) >= 0.5f
                if (outside) "'${own(n).take(40)}' ${r.show()} (band $glassEnd..${screen.navTop})" else null
            }
        }
        assertTrue("${screen.name}: the outcome cannot be reached whole${if (oneScroll) ", scrolled to the end" else " at rest"}: $cut", cut.isEmpty())
    }

    private fun run(cases: List<Case>) {
        for (case in cases) {
            val screen = open(case)
            try {
                check(screen)
            } finally {
                runner.runOnMainSync { screen.activity.finish() }
                runner.waitForIdleSync()
            }
        }
    }

    private fun pending(long: Boolean) = mapOf((if (long) "Approve & restart" else "Approve") to true, "Deny" to true, "Close request" to true)
    private fun offline(long: Boolean) = mapOf((if (long) "Approve & restart" else "Approve") to false, "Deny" to false, "Close request" to false)

    private fun textLayout(node: SemanticsNode): TextLayoutResult? =
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
            ?.let { get -> mutableListOf<TextLayoutResult>().also { get(it) }.firstOrNull() }

    private fun recordPhoneMetrics(screen: Screen) {
        val metadata = read(screen) { all ->
            val activity = screen.activity
            val decor = activity.window.decorView
            val insets = WindowInsetsCompat.toWindowInsetsCompat(checkNotNull(decor.rootWindowInsets), decor)
            val textTag = if (all.hasTag(PolicyRequestTags.NOTICE)) PolicyRequestTags.NOTICE else PolicyRequestTags.TITLE
            val layoutDensity = checkNotNull(textLayout(all.tagged(textTag))).layoutInput.density
            buildString {
                appendLine("sdk=${Build.VERSION.SDK_INT} frost=$CanFrost")
                appendLine("viewportPx=${screen.root.width}x${screen.root.height} windowPx=${decor.width}x${decor.height}")
                appendLine("viewportDp=${screen.root.width / layoutDensity.density}x${screen.root.height / layoutDensity.density}")
                appendLine("density=${layoutDensity.density} fontScale=${layoutDensity.fontScale} systemFontScale=${activity.resources.configuration.fontScale}")
                appendLine("statusBarsPx=${insets.getInsets(WindowInsetsCompat.Type.statusBars())}")
                appendLine("navigationBarsPx=${insets.getInsets(WindowInsetsCompat.Type.navigationBars())}")
                appendLine("displayCutoutPx=${insets.getInsets(WindowInsetsCompat.Type.displayCutout())}")
                appendLine("statusBottomPx=${screen.statusBottom} navTopPx=${screen.navTop} fixtureHeightDp=${screen.case.heightDp}")
            }.also {
                assertEquals(screen.density, layoutDensity.density, 0.001f)
                assertEquals(screen.case.font, layoutDensity.fontScale, 0.001f)
            }
        }
        Log.i("PolicyRequestLayout", "${screen.name}:\n$metadata")
        val dir = File(runner.targetContext.getExternalFilesDir(null), "policy-layout").apply { mkdirs() }
        File(dir, "${screen.name}-metrics.txt").writeText(metadata)
    }

    private fun assertPhoneNodeWhole(screen: Screen, node: SemanticsNode, top: Float, bottom: Float) {
        val bounds = node.whole()
        val clipped = node.boundsInRoot
        val label = "${screen.name}: '${own(node)}' ${bounds.show()}"
        assertTrue("$label outside $top..$bottom", bounds.top >= top - 1f && bounds.bottom <= bottom + 1f)
        assertEquals("$label clips vertically", bounds.height, clipped.height, 0.5f)
        assertEquals("$label clips horizontally", bounds.width, clipped.width, 0.5f)
        textLayout(node)?.let { layout ->
            assertTrue("$label has text overflow", !layout.hasVisualOverflow)
            assertTrue("$label has ellipsized text", (0 until layout.lineCount).none(layout::isLineEllipsized))
        }
    }

    private fun assertShortPrivateAtTop(screen: Screen, glassEnd: Float) = read(screen) { all ->
        assertTrue("${screen.name}: taller-window notice at phone size", !all.hasTag(PolicyRequestTags.NOTICE))
        val details = all.tagged(PolicyRequestTags.DETAILS)
        val supplemental = nodes(all.tagged(PolicyRequestTags.SUPPLEMENTAL)).map { it.id }.toSet()
        val consent = nodes(details).drop(1).filter { it.id !in supplemental && own(it).isNotBlank() }
        val required = listOf(
            "test-host/lab", "Requested by Worker", "Attempted action", "Connect to 10.0.0.1",
            "10.0.0.1", "What approval changes", "Allow network access to 10.0.0.1",
            "Includes private network addresses for this destination.",
            "Approval is saved for the whole sandbox. Every agent learns its active policy for later work. The attempted action is not replayed automatically.",
            "Need this connection.",
        )
        val title = all.tagged(PolicyRequestTags.TITLE)
        assertEquals("${screen.name}: details scroll offset", 0f, details.config[SemanticsProperties.VerticalScrollAxisRange].value(), 0.5f)
        assertTrue("${screen.name}: incorrect consent title", consent.any { it.id == title.id } && own(title) == "Connect to 10.0.0.1")
        assertEquals(required, consent.filter { it.tag() != PolicyRequestTags.TITLE }.map(::own))
        for (line in listOf("Connect to 10.0.0.1", "Need this connection.")) {
            val body = consent.single { it.tag() != PolicyRequestTags.TITLE && own(it) == line }
            assertEquals("${screen.name}: '$line' line count", 1, checkNotNull(textLayout(body)).lineCount)
        }

        val decisions = all.tagged(PolicyRequestTags.DECISIONS)
        Log.i("PolicyRequestLayout", "${screen.name}: clearTop=${glassEnd}px " +
            "consent=${title.whole().top}..${consent.maxOf { it.whole().bottom }}px decisions=${decisions.whole().show()}")
        assertPhoneNodeWhole(screen, decisions, glassEnd, screen.navTop)
        consent.forEach { assertPhoneNodeWhole(screen, it, glassEnd, decisions.whole().top) }
        val controls = nodes(decisions).filter { it.config.contains(SemanticsActions.OnClick) }
        assertEquals(screen.case.controls.keys.sorted(), controls.map { texts(it).trim() }.sorted())
        controls.forEach {
            assertTrue("${screen.name}: ${texts(it)} disabled", !it.config.contains(SemanticsProperties.Disabled))
            assertPhoneNodeWhole(screen, it, decisions.whole().top, screen.navTop)
        }
    }

    private fun scrollPhoneDetails(screen: Screen, delta: Float) {
        read(screen) { all ->
            val config = all.tagged(PolicyRequestTags.DETAILS).config
            if (config[SemanticsProperties.VerticalScrollAxisRange].maxValue() > 0f) {
                assertTrue("${screen.name}: details scroll rejected", config[SemanticsActions.ScrollBy].action!!(0f, delta))
            }
        }
        settle()
    }

    /** Real bars and text layout around the production split composables, with synthetic probe data. */
    @Test fun short_private_request_fits_and_scrolls_at_phone_size() {
        val scrollToEnd = 1_000_000f
        var consentWasObscured = false
        for (font in listOf(1f, 1.3f)) {
            for (stored in listOf(false, true)) {
                val screen = open(Case("short-private-font${(font * 100).toInt()}-stored-$stored",
                    font = font, controls = pending(false), shortPrivateConversation = stored))
                try {
                    shot(screen, "rest")
                    recordPhoneMetrics(screen)
                    // Allow a pixel of rounding when converting the configured dp viewport to physical pixels.
                    assertEquals("${screen.name}: Compose viewport width px", 412f * screen.density, screen.root.width.toFloat(), 1f)
                    assertEquals("${screen.name}: Compose viewport height px", 915f * screen.density, screen.root.height.toFloat(), 1f)
                    val topBar = read(screen) { it.tagged(PolicyRequestTags.TOP_BAR).whole() }
                    assertTrue("${screen.name}: top bar overlaps status bar", topBar.top >= screen.statusBottom - 1f)
                    val glassEnd = topBar.bottom + if (CanFrost) 0f else Glass.fade.value * screen.density
                    assertShortPrivateAtTop(screen, glassEnd)

                    scrollPhoneDetails(screen, scrollToEnd)
                    shot(screen, "scrolled")
                    val obscured = read(screen) { all ->
                        val details = all.tagged(PolicyRequestTags.DETAILS)
                        val range = details.config[SemanticsProperties.VerticalScrollAxisRange]
                        assertEquals("${screen.name}: reached end of details", range.maxValue(), range.value(), 0.5f)
                        val links = nodes(nodes(details).tagged(PolicyRequestTags.SUPPLEMENTAL))
                            .filter { it.config.contains(SemanticsActions.OnClick) }
                        val expected = listOf("Ask Worker why →") + if (stored) listOf("Open conversation →") else emptyList()
                        assertEquals(expected, links.map { texts(it).trim() })
                        links.forEach { assertPhoneNodeWhole(screen, it, glassEnd, minOf(details.whole().bottom, screen.navTop)) }
                        val titleTop = all.tagged(PolicyRequestTags.TITLE).whole().top
                        val titleBehindGlass = titleTop < glassEnd - 1f
                        Log.i("PolicyRequestLayout", "${screen.name}: scroll=${range.value()}px titleTop=${titleTop}px clearTop=${glassEnd}px")
                        if (titleBehindGlass) {
                            assertTrue("${screen.name}: decisions persist beside obscured consent", !all.hasTag(PolicyRequestTags.DECISIONS))
                            assertTrue("${screen.name}: a decision control is still clickable", all.none {
                                it.config.contains(SemanticsActions.OnClick) && texts(it).trim() in screen.case.controls
                            })
                        }
                        titleBehindGlass
                    }
                    consentWasObscured = consentWasObscured || obscured

                    scrollPhoneDetails(screen, -scrollToEnd)
                    shot(screen, "restored")
                    assertShortPrivateAtTop(screen, glassEnd)
                    assertTrue("${screen.name}: scrolling invoked a callback", screen.activity.tapped.isEmpty())
                } finally {
                    runner.runOnMainSync { screen.activity.finish() }
                    runner.waitForIdleSync()
                }
            }
        }
        assertTrue("No phone case scrolled consent behind the glass bar", consentWasObscured)

        val short = open(Case("short-private-font130-stored-true-h420", font = 1.3f, heightDp = 420,
            controls = pending(false), answers = false, shortPrivateConversation = true))
        try {
            recordPhoneMetrics(short)
            check(short)
        } finally {
            runner.runOnMainSync { short.activity.finish() }
            runner.waitForIdleSync()
        }
    }

    private fun name(dark: Boolean, font: Float, long: Boolean, state: String, heightDp: Int = 0) =
        "${if (dark) "dark" else "light"}-font${(font * 100).toInt()}-${if (long) "long" else "short"}-$state" + (if (heightDp > 0) "-h$heightDp" else "")

    /** The whole window, both themes, 100%, 130% and 200%: the page the device's bars and fonts give, whole or the notice. */
    @Test fun the_whole_window_answers_whole_or_shows_only_the_notice() = run(
        listOf(false, true).flatMap { dark -> listOf(1f, 1.3f, 2f).flatMap { font -> listOf(false, true).map { long ->
            Case(name(dark, font, long, "pending"), dark, font, long, controls = pending(long))
        } } })

    /**
     * A decision page that fits: the short pending request at 100%, in the whole window of a device at least
     * 412 × 915 dp, must answer, and a real tap at each control's centre reaches it (see the class's notes).
     */
    @Test fun a_decision_page_that_fits_answers_and_takes_real_taps() = run(listOf(
        Case(name(false, 1f, false, "pending") + "-fits", controls = pending(false), answers = true),
    ))

    /** Every other state, in the whole window. A decided request draws no control and is never gated. */
    @Test fun every_state_answers_whole_or_shows_only_the_notice() = run(listOf(
        Case(name(true, 1f, false, "offline"), dark = true, state = "offline", controls = offline(false)),
        Case(name(false, 1f, false, "unavailable"), state = "unavailable", controls = mapOf("Approve" to false, "Deny" to true, "Close request" to true)),
        Case(name(false, 1f, false, "applying"), state = "applying", controls = mapOf("Saving decision…" to false, "Deny" to false)),
        Case(name(true, 1f, false, "failed"), dark = true, state = "failed", controls = mapOf("Close request" to true)),
        Case(name(false, 1f, false, "approved"), state = "approved", controls = emptyMap(), answers = true),
        Case(name(false, 2f, true, "approved", 300), font = 2f, long = true, state = "approved", heightDp = 300, controls = emptyMap(), answers = true, scrolls = true),
    ))

    /** Short windows at 200% font: the notice and Back only, whatever the state. */
    @Test fun a_short_window_shows_only_the_notice() = run(listOf(
        Case(name(false, 2f, true, "pending", 420), font = 2f, long = true, heightDp = 420, controls = pending(true), answers = false),
        Case(name(true, 2f, true, "offline", 300), dark = true, font = 2f, long = true, state = "offline", heightDp = 300, controls = offline(true), answers = false),
        Case(name(false, 2f, false, "failed", 300), font = 2f, state = "failed", heightDp = 300, controls = mapOf("Close request" to true), answers = false),
        Case(name(false, 2f, true, "pending", 190), font = 2f, long = true, heightDp = 190, controls = pending(true), answers = false),
    ))
}
