package io.github.victorbonnet.enclos

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.LightPalette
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

/**
 * The home screen's switch between the Inbox (conversations) and the agents keeps its size: its two
 * halves are one width, and the whole switch and each half have the same bounds whichever view is selected and
 * whatever the Inbox's count says (none, one, several digits, 128, 1234, more), measured from the
 * laid-out switch at a roomy and a narrow width, at 100%, 130% and 200% text. At default text size
 * the switch matches the compact ~140 dp width and existing 56 dp height, keeping the room of three
 * exact digits ("999"), and capping that room at a text size where it would push the top line's
 * buttons under 48 dp on a 320 dp phone; the count shown is the exact number, whole, on one line,
 * clear of the glyph, at full `small` size when it fits that room and in smaller text when wider
 * (1234, Int.MAX_VALUE), never cut; each half stays a 48 dp tab that selects its view on a tap,
 * and neither counts nor selection move the switch or the adjacent top-bar buttons.
 *
 * Drawn in the top bar's own row (its padding, the room after the switch, the filters' and Settings'
 * 48 dp buttons), as `HomeShell` lays it out. JVM (Robolectric, native graphics for real text layout),
 * not a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w420dp-h800dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ViewSwitchLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var view by mutableStateOf(View.Conversations)
    private var waiting by mutableIntStateOf(0)
    private var width by mutableIntStateOf(420)
    private var font by mutableFloatStateOf(1f)
    private var densityScale by mutableFloatStateOf(3f)
    private val taps = mutableListOf<View>()
    private var root: android.view.View? = null
    private var measurer: TextMeasurer? = null

    private val switch = "test.switch"
    private val filters = "test.filters"
    private val settings = "test.settings"

    private fun show() {
        compose.setContent {
            root = LocalView.current
            CompositionLocalProvider(LocalDensity provides Density(densityScale, font)) {
                measurer = rememberTextMeasurer()
                EnclosTheme(dark = false) {
                    Row(
                        Modifier.width(width.dp).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.testTag(switch)) {
                            ViewSwitch(view, waiting) {
                                taps += it
                                view = it
                            }
                        }
                        Spacer(Modifier.weight(1f))
                        Box(Modifier.size(48.dp).testTag(filters))
                        Box(Modifier.size(48.dp).testTag(settings))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun set(v: View = view, count: Int = waiting, w: Int = width, f: Float = font, d: Float = densityScale) {
        compose.runOnIdle {
            view = v
            waiting = count
            width = w
            font = f
            densityScale = d
        }
        compose.waitForIdle()
    }

    // ---- what is measured ---------------------------------------------------------------------------------

    private fun tab(option: View) = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and
        hasContentDescription(if (option == View.Conversations) "Conversations" else "Agents", substring = true)

    private fun node(option: View): SemanticsNode = compose.onNode(tab(option)).fetchSemanticsNode()

    private data class Geometry(val switch: Rect, val inbox: Rect, val agents: Rect, val filters: Rect, val settings: Rect)

    private fun geometry() = Geometry(
        compose.onNodeWithTag(switch).fetchSemanticsNode().boundsInRoot,
        node(View.Conversations).boundsInRoot,
        node(View.Agents).boundsInRoot,
        compose.onNodeWithTag(filters).fetchSemanticsNode().boundsInRoot,
        compose.onNodeWithTag(settings).fetchSemanticsNode().boundsInRoot,
    )

    private fun px(dp: Float) = dp * densityScale

    /** A half's width besides its count's text, in dp: its 6 dp padding each side, the 22 dp glyph, the 3 dp gap, the pill's 2 dp each side. */
    private val halfFixed = 6f + 22f + 3f + 2f + 2f + 6f

    private fun Rect.show() = "[%.1f, %.1f – %.1f, %.1f]".format(left, top, right, bottom)

    private fun assertSame(where: String, expected: Rect, actual: Rect) {
        val same = listOf(expected.left to actual.left, expected.top to actual.top, expected.right to actual.right, expected.bottom to actual.bottom)
            .all { (a, b) -> kotlin.math.abs(a - b) < 0.5f }
        assertTrue("$where: ${expected.show()} became ${actual.show()}", same)
    }

    private fun assertSameGeometry(where: String, expected: Geometry, actual: Geometry) {
        assertSame("$where, the switch", expected.switch, actual.switch)
        assertSame("$where, the Inbox half", expected.inbox, actual.inbox)
        assertSame("$where, the agents half", expected.agents, actual.agents)
        assertSame("$where, the filters button", expected.filters, actual.filters)
        assertSame("$where, the Settings button", expected.settings, actual.settings)
    }

    private fun SemanticsNode.layout(): TextLayoutResult? = config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        ?.let { get -> mutableListOf<TextLayoutResult>().also { get(it) }.firstOrNull() }

    /** The count the switch shows: the exact number, or none. */
    private fun shown(count: Int) = if (count <= 0) null else count.toString()

    /** Under a node that clears its subtree's semantics: nothing a person or accessibility service reads. */
    private fun SemanticsNode.cleared(): Boolean = generateSequence(parent) { it.parent }.any { it.config.isClearingSemantics }

    /**
     * The count text nodes inside the Inbox half, in the unmerged tree (each its own text layout), less any
     * whose semantics are cleared; [accentPixels] checks that what is not read is not drawn either.
     */
    private fun countNodes() = compose.onAllNodes(hasAnyAncestor(tab(View.Conversations)) and SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
        .fetchSemanticsNodes().filterNot { it.cleared() }

    /** How many pixels of [r] are drawn in the count's colour (`accent`), the switch drawn into a bitmap. */
    private fun accentPixels(r: Rect): Int {
        val accent = LightPalette.accent.toArgb()
        val bitmap = compose.runOnIdle {
            val v = checkNotNull(root) { "no Compose root" }
            Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        fun near(a: Int, b: Int, shift: Int) = kotlin.math.abs((a shr shift and 0xff) - (b shr shift and 0xff)) <= 8
        var n = 0
        for (y in r.top.toInt() until minOf(r.bottom.toInt(), bitmap.height)) for (x in r.left.toInt() until minOf(r.right.toInt(), bitmap.width)) {
            val c = bitmap.getPixel(x, y)
            if (near(c, accent, 16) && near(c, accent, 8) && near(c, accent, 0)) n++
        }
        return n
    }

    /** What the switch says and shows in this state: its count, the halves' labels and selection, and 48 dp tabs. */
    private fun assertState(where: String, g: Geometry) {
        val expected = shown(waiting)
        val inbox = node(View.Conversations)
        val texts = inbox.config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty()
        assertEquals("$where: the Inbox half's visible count", listOfNotNull(expected), texts)
        assertEquals(
            "$where: the Inbox half's label",
            listOf("Conversations" + if (waiting > 0) ", $waiting needs you" else ""),
            inbox.config.getOrNull(SemanticsProperties.ContentDescription),
        )
        assertEquals("$where: the agents half's label", listOf("Agents"), node(View.Agents).config.getOrNull(SemanticsProperties.ContentDescription))
        val counts = countNodes()
        assertEquals("$where: count nodes", listOfNotNull(expected), counts.map { n -> n.config[SemanticsProperties.Text].joinToString { it.text } })
        counts.forEach { n ->
            val r = n.boundsInRoot
            assertTrue("$where: the count ${r.show()} is not inside the Inbox half ${g.inbox.show()}",
                r.left >= g.inbox.left - 0.5f && r.right <= g.inbox.right + 0.5f && r.top >= g.inbox.top - 0.5f && r.bottom <= g.inbox.bottom + 0.5f)
            // Clear of the glyph: the half's 6 dp padding, the 22 dp glyph, the 3 dp gap and the pill's 2 dp
            // come before the text; the pill's 2 dp and the padding after it.
            assertTrue("$where: the count ${r.show()} runs into the glyph or the edge of ${g.inbox.show()}",
                r.left >= g.inbox.left + px(6f + 22f + 3f + 2f) - 0.5f && r.right <= g.inbox.right - px(2f + 6f) + 0.5f)
            // And as drawn: none of the count's ink from the half's start to its pill (the glyph and the gap).
            val beforePill = Rect(g.inbox.left, g.inbox.top, r.left - px(2f), g.inbox.bottom)
            assertEquals("$where: count-coloured pixels over the glyph ${beforePill.show()}", 0, accentPixels(beforePill))
            val l = checkNotNull(n.layout()) { "$where: the count has no text layout" }
            assertEquals("$where: the text laid out", expected, l.layoutInput.text.text)
            assertEquals("$where: the count is not on one line", 1, l.lineCount)
            // Its size as drawn, against the room the switch keeps ("999" at `small`, at the person's text size):
            // a count that fits it is drawn at `small`, one wider in smaller text, within the room.
            // The room is the half's own, measured from the laid-out switch: the half less its padding, glyph,
            // gap and the count's pill ("999" at `small`, or narrower at a large text size, see the first test).
            val m = checkNotNull(measurer)
            fun lineOf(text: String) = m.measure(text, Type.small, maxLines = 1, softWrap = false).let { it.getLineRight(0) - it.getLineLeft(0) }
            val room = g.inbox.width - px(halfFixed)
            val fullLine = lineOf(expected!!)
            val drawnLine = l.getLineRight(0) - l.getLineLeft(0)
            when {
                fullLine <= room - 0.5f -> assertEquals("$where: the count's line at `small`", fullLine, drawnLine, 0.5f)
                fullLine > room + 1f -> assertTrue("$where: the count's line $drawnLine px is not smaller than at `small` ($fullLine px)", drawnLine < fullLine - 0.5f)
                else -> assertTrue("$where: the count's line $drawnLine px is wider than at `small` ($fullLine px)", drawnLine <= fullLine + 0.5f)
            }
            assertTrue("$where: the count's line $drawnLine px is wider than the room ($room px)", drawnLine <= room + 1f)
            if (expected.length <= 3 && fullLine <= room + 0.5f) assertEquals("$where: a count up to three digits at `small`", fullLine, drawnLine, 0.5f)
            // Its one line's own ink width, not the paragraph's (laid out at the constraint's width on one line).
            val line = l.getLineRight(0) - l.getLineLeft(0)
            assertFalse(
                "$where: the count is cut (its line $line px in ${r.width} px, height ${l.didOverflowHeight}, ellipsis ${l.isLineEllipsized(0)})",
                line > r.width + 0.5f || l.didOverflowHeight || l.isLineEllipsized(0),
            )
        }
        // Drawn: the count's colour shows in the Inbox half exactly when a count does, and never in the agents half.
        val drawn = accentPixels(g.inbox)
        if (expected == null) assertEquals("$where: count-coloured pixels with no count", 0, drawn)
        else assertTrue("$where: the count $expected is not drawn", drawn > 0)
        assertEquals("$where: count-coloured pixels in the agents half", 0, accentPixels(g.agents))
        if (view == View.Conversations) {
            compose.onNode(tab(View.Conversations)).assertIsSelected()
            compose.onNode(tab(View.Agents)).assertIsNotSelected()
        } else {
            compose.onNode(tab(View.Agents)).assertIsSelected()
            compose.onNode(tab(View.Conversations)).assertIsNotSelected()
        }
        // The two halves are one width, measured from the laid-out switch.
        assertEquals("$where: the agents half ${g.agents.show()} is not the Inbox half's width ${g.inbox.show()}", g.inbox.width, g.agents.width, 0.5f)
        for ((name, r) in listOf("Inbox" to g.inbox, "agents" to g.agents)) {
            assertTrue("$where: the $name half ${r.show()} is under 48 dp tall", r.height >= px(48f) - 0.5f)
            assertTrue("$where: the $name half ${r.show()} is under 48 dp wide", r.width >= px(48f) - 0.5f)
        }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$where: the switch ${g.switch.show()} runs past the window ${root.show()}", g.switch.right <= root.right + 0.5f)
        // The top line's buttons keep their 48 dp and their place after the switch.
        val f = compose.onNodeWithTag(filters).fetchSemanticsNode().boundsInRoot
        val s = compose.onNodeWithTag(settings).fetchSemanticsNode().boundsInRoot
        assertTrue("$where: the switch ${g.switch.show()} runs into the filters ${f.show()}", g.switch.right <= f.left + 0.5f)
        for ((name, r) in listOf("filters" to f, "Settings" to s)) {
            assertTrue("$where: the $name button ${r.show()} is not 48 dp", kotlin.math.abs(r.width - px(48f)) < 0.5f)
            assertTrue("$where: the $name button ${r.show()} runs past the window ${root.show()}", r.right <= root.right + 0.5f)
        }
    }

    /** Counts in the order a person sees them: none, the first, 3, more, 3 digits (128, 999), 4+ digits, cleared. */
    private val counts = listOf(0, 1, 3, 7, 12, 99, 100, 128, 999, 1234, 9999, 123456, Int.MAX_VALUE, 3, 0)

    /** A roomy phone at 100% and 130% text; a narrow one (320 dp) at 100%, 130% and 200%. */
    private val windows = listOf(420 to 1f, 420 to 1.3f, 320 to 1f, 320 to 1.3f, 320 to 2f)

    @Test fun the_switch_and_both_halves_keep_their_bounds_through_counts_and_selection() {
        show()
        for ((w, f) in windows) {
            set(View.Conversations, 0, w, f)
            val first = geometry()
            val at = "${w} dp at ${(f * 100).toInt()}%"
            assertState("$at, Inbox, no count", first)
            // Compact design B: at default text size the switch is ~140 dp wide and keeps its existing 56 dp height.
            if (f == 1f) {
                val widthDp = first.switch.width / densityScale
                val heightDp = first.switch.height / densityScale
                assertTrue("$at: switch width ${"%.1f".format(widthDp)} dp is not about 140 dp", widthDp in 134f..146f)
                assertEquals("$at: switch height should remain 56 dp", 56f, heightDp, 0.5f)
            }
            // Compact: the Inbox half is the room of three exact digits ("999") (padding, glyph, gap, pill, text) and no more,
            // at every text size where a switch of two such halves fits the narrowest phone's top line (320 dp, less
            // its 24 dp of padding and the two 48 dp buttons, less 2 dp for rounding to whole pixels). At a larger
            // text size, the room narrows and the switch still fits that line; the count's checks in assertState
            // then measure against the narrower room.
            val room = checkNotNull(measurer).measure("999", Type.small, maxLines = 1, softWrap = false).let { it.getLineRight(0) - it.getLineLeft(0) }
            val compact = px(halfFixed) + room
            val narrowLine = px(320f - 24f - 96f - 2f)
            if (px(4f + 2f + 4f) + 2 * compact <= narrowLine) {
                assertTrue("$at: the Inbox half ${first.inbox.show()} is not the room of \"999\" (${"%.1f".format(compact)} px)",
                    kotlin.math.abs(first.inbox.width - compact) <= 2f)
            } else {
                assertTrue("$at: the Inbox half ${first.inbox.show()} does not narrow from the room of \"999\" (${"%.1f".format(compact)} px)",
                    first.inbox.width < compact - 2f)
                assertTrue("$at: the switch ${first.switch.show()} does not fit the narrowest top line (${"%.1f".format(narrowLine)} px)",
                    first.switch.width <= narrowLine + px(2f) + 0.5f)
            }
            for (count in counts) {
                for (v in listOf(View.Conversations, View.Agents, View.Conversations)) {
                    set(v, count)
                    val where = "$at, ${v.name} selected, count $count"
                    val g = geometry()
                    assertSameGeometry(where, first, g)
                    assertState(where, g)
                }
            }
        }
    }

    /** 120 dpi and large text still leave both adjacent controls at their 48 dp touch size. */
    @Test fun fractional_density_keeps_both_top_bar_controls_and_equal_segments() {
        show()
        set(View.Conversations, 0, 320, 2f, 0.75f)
        val first = geometry()
        assertState("320 dp at 200% text and 120 dpi", first)
        assertTrue("fractional-density switch and halves have unequal widths", kotlin.math.abs(first.inbox.width - first.agents.width) < 0.5f)
    }

    /** The selection alone, the count held: neither half moves when the other is chosen. */
    @Test fun selecting_either_view_does_not_move_the_switch_whatever_the_count() {
        show()
        for ((w, f) in windows) {
            for (count in listOf(0, 1, 12, 100, 1234)) {
                set(View.Conversations, count, w, f)
                val inbox = geometry()
                set(View.Agents)
                assertSameGeometry("$w dp at ${(f * 100).toInt()}%, count $count, Agents after Inbox", inbox, geometry())
            }
        }
    }

    /**
     * Taps: each half selects its own view, once a tap, the switch staying where it was; a tap on
     * the count lands on the Inbox half, and a count that comes, grows or goes between taps changes
     * nothing of that.
     */
    @Test fun taps_select_each_view_and_move_nothing() {
        show()
        for ((w, f) in listOf(420 to 1f, 320 to 1.3f, 320 to 2f)) {
            set(View.Conversations, 0, w, f)
            val first = geometry()
            val at = "${w} dp at ${(f * 100).toInt()}%"
            taps.clear()

            compose.onNode(tab(View.Agents)).performClick()
            compose.waitForIdle()
            assertEquals("$at: a tap on Agents", listOf(View.Agents), taps)
            assertSameGeometry("$at, after a tap on Agents", first, geometry())
            assertState("$at, after a tap on Agents", geometry())

            set(count = 12)
            assertSameGeometry("$at, a count of 12 on Agents", first, geometry())

            compose.onNode(tab(View.Conversations)).performClick()
            compose.waitForIdle()
            assertEquals("$at: a tap on the Inbox", listOf(View.Agents, View.Conversations), taps)
            assertSameGeometry("$at, after a tap on the Inbox", first, geometry())
            assertState("$at, after a tap on the Inbox", geometry())

            // A tap on the count itself, the Agents view showing: it is the Inbox half's.
            set(View.Agents, 1234)
            val badge = countNodes().single().boundsInRoot.center
            compose.onRoot().performTouchInput { click(badge) }
            compose.waitForIdle()
            assertEquals("$at: a tap on the count", listOf(View.Agents, View.Conversations, View.Conversations), taps)
            assertSameGeometry("$at, after a tap on the count", first, geometry())
            assertState("$at, after a tap on the count", geometry())

            set(count = 0)
            compose.onNode(tab(View.Agents)).performClick()
            compose.waitForIdle()
            assertEquals("$at: a tap on Agents, the count cleared", View.Agents, taps.last())
            assertSameGeometry("$at, the count cleared", first, geometry())
            assertState("$at, the count cleared", geometry())
        }
    }
}
