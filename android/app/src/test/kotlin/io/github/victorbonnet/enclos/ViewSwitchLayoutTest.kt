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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.LightPalette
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
 * The home screen's switch between the Inbox (conversations) and the agents keeps its size: the
 * whole switch and each of its two halves have the same bounds whichever view is selected and
 * whatever the Inbox's count says (none, one, several digits, "99+"), measured from the laid-out
 * switch at a roomy and a narrow width, at 100%, 130% and 200% text. The count stays the one the
 * switch shows today ("99+" past 99), whole and on one line; each half stays a 48 dp tab that
 * selects its view on a tap, and the selection does not move it either.
 *
 * Drawn in the top bar's own row (its padding, the room after the switch, a 48 dp button), as
 * `HomeShell` lays it out. JVM (Robolectric, native graphics for real text layout), not a phone.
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
    private val taps = mutableListOf<View>()
    private var root: android.view.View? = null

    private val switch = "test.switch"

    private fun show() {
        compose.setContent {
            root = LocalView.current
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, font)) {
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
                        Box(Modifier.size(48.dp))
                    }
                }
            }
        }
        compose.waitForIdle()
    }

    private fun set(v: View = view, count: Int = waiting, w: Int = width, f: Float = font) {
        compose.runOnIdle {
            view = v
            waiting = count
            width = w
            font = f
        }
        compose.waitForIdle()
    }

    // ---- what is measured ---------------------------------------------------------------------------------

    private fun tab(option: View) = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and
        hasContentDescription(if (option == View.Conversations) "Conversations" else "Agents", substring = true)

    private fun node(option: View): SemanticsNode = compose.onNode(tab(option)).fetchSemanticsNode()

    private data class Geometry(val switch: Rect, val inbox: Rect, val agents: Rect)

    private fun geometry() = Geometry(
        compose.onNodeWithTag(switch).fetchSemanticsNode().boundsInRoot,
        node(View.Conversations).boundsInRoot,
        node(View.Agents).boundsInRoot,
    )

    private fun px(dp: Float) = dp * compose.density.density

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
    }

    private fun SemanticsNode.layout(): TextLayoutResult? = config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        ?.let { get -> mutableListOf<TextLayoutResult>().also { get(it) }.firstOrNull() }

    /** The count as the switch has always written it. */
    private fun shown(count: Int) = when {
        count <= 0 -> null
        count > 99 -> "99+"
        else -> count.toString()
    }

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
            val l = checkNotNull(n.layout()) { "$where: the count has no text layout" }
            assertEquals("$where: the count is not on one line", 1, l.lineCount)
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
        for ((name, r) in listOf("Inbox" to g.inbox, "agents" to g.agents)) {
            assertTrue("$where: the $name half ${r.show()} is under 48 dp tall", r.height >= px(48f) - 0.5f)
            assertTrue("$where: the $name half ${r.show()} is under 48 dp wide", r.width >= px(48f) - 0.5f)
        }
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$where: the switch ${g.switch.show()} runs past the window ${root.show()}", g.switch.right <= root.right + 0.5f)
    }

    /** Counts in the order a person sees them: none, the first, more, many digits, past 99, cleared. */
    private val counts = listOf(0, 1, 7, 12, 99, 100, 1234, 3, 0)

    /** A roomy phone at 100% and 130% text; a narrow one (320 dp) at 100%, 130% and 200%. */
    private val windows = listOf(420 to 1f, 420 to 1.3f, 320 to 1f, 320 to 1.3f, 320 to 2f)

    @Test fun the_switch_and_both_halves_keep_their_bounds_through_counts_and_selection() {
        show()
        for ((w, f) in windows) {
            set(View.Conversations, 0, w, f)
            val first = geometry()
            val at = "${w} dp at ${(f * 100).toInt()}%"
            assertState("$at, Inbox, no count", first)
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

    /** The selection alone, the count held: neither half moves when the other is chosen. */
    @Test fun selecting_either_view_does_not_move_the_switch_whatever_the_count() {
        show()
        for ((w, f) in windows) {
            for (count in listOf(0, 1, 12, 100)) {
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
            set(View.Agents, 100)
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
