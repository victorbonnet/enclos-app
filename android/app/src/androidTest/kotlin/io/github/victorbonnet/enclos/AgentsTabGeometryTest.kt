package io.github.victorbonnet.enclos

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.victorbonnet.enclos.AgentsWorkingCountSimulatedModelTest.Node
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * #271: the simulated-model scenario's Agents tab selector
 * ([AgentsTabGeometry.accepts]) still refuses a node outside the display,
 * and its timeout's diagnostic ([AgentsTabGeometry.describe]) names each
 * node's bounds, the geometry check it fails, and the display's size.
 * #275: the action probe's click target ([AgentsTabClickTarget.index]) is
 * only a visible, enabled node advertising ACTION_CLICK on the Agents
 * node's exact bounds, never a larger ancestor, and its probe lines are
 * bounded. Test
 * code testing test code: synthetic nodes on a fixed 1080x2400 px display;
 * no window, Activity, app store or key is read or touched. On device
 * because [Rect] is the platform's.
 */
@RunWith(AndroidJUnit4::class)
class AgentsTabGeometryTest {
    private fun agents(bounds: Rect, visible: Boolean = true, enabled: Boolean = true, desc: String = "Agents") = Node(
        text = null, desc = desc, state = null, className = "android.view.View",
        checkable = false, checked = false, clickable = false, enabled = enabled, editable = false,
        visible = visible, clickLabel = null, bounds = bounds, depth = 3, texts = listOf(desc),
    )

    private fun accepts(n: Node) = AgentsTabGeometry.accepts(n, W, H)

    @Test
    fun a_node_inside_the_display_is_accepted_edges_included() {
        for (bounds in listOf(Rect(0, 2200, 540, 2400), Rect(0, 0, W, H), Rect(540, 2260, 1080, 2400))) {
            assertTrue("refused inside the display: ${bounds.toShortString()}", accepts(agents(bounds)))
            assertEquals(emptyList<String>(), AgentsTabGeometry.problems(bounds, W, H))
        }
    }

    @Test
    fun a_node_outside_the_display_or_empty_is_still_refused_each_check_named() {
        val cases = listOf(
            Rect(540, 2200, 1081, 2400) to listOf("right 1081 > display width 1080"),
            Rect(0, 2300, 540, 2401) to listOf("bottom 2401 > display height 2400"),
            Rect(-1, 2200, 540, 2400) to listOf("left -1 < 0"),
            Rect(0, -1, 540, 100) to listOf("top -1 < 0"),
            Rect(10, 10, 10, 50) to listOf("empty"),
            Rect(1200, 2500, 1300, 2600) to listOf("right 1300 > display width 1080", "bottom 2600 > display height 2400"),
            Rect(-20, -10, -5, -1) to listOf("left -20 < 0", "top -10 < 0"),
        )
        for ((bounds, expected) in cases) {
            assertFalse("accepted outside the display: ${bounds.toShortString()}", accepts(agents(bounds)))
            assertEquals("geometry problems of ${bounds.toShortString()}", expected, AgentsTabGeometry.problems(bounds, W, H))
        }
    }

    @Test
    fun valid_geometry_does_not_lift_the_other_conditions() {
        val inside = Rect(0, 2200, 540, 2400)
        assertFalse("accepted hidden", accepts(agents(inside, visible = false)))
        assertFalse("accepted disabled", accepts(agents(inside, enabled = false)))
        assertFalse("accepted another description", accepts(agents(inside, desc = "Conversations")))
    }

    private fun step(n: Node, click: Boolean = true, selected: Boolean = false) =
        AgentsTabClickTarget.Step(n, selected, if (click) listOf(CLICK to null, FOCUS to null) else listOf(FOCUS to null))

    private fun target(vararg path: AgentsTabClickTarget.Step) = AgentsTabClickTarget.index(path.toList())

    @Test
    fun click_target_is_the_first_enabled_visible_click_on_the_tab_s_exact_bounds() {
        assertEquals("the tab itself", 0, target(step(tab), step(sameBoundsParent), step(largerAncestor)))
        assertEquals("same-bounds parent", 1, target(step(tab, click = false), step(sameBoundsParent), step(largerAncestor)))
        assertEquals(
            "same bounds further up",
            2,
            target(step(tab, click = false), step(sameBoundsParent, click = false), step(sameBoundsParent.copy(depth = 1))),
        )
    }

    @Test
    fun click_target_never_falls_back_to_a_larger_clickable_ancestor() {
        assertEquals(-1, target(step(tab, click = false), step(largerAncestor)))
        assertEquals(-1, target(step(tab, click = false), step(sameBoundsParent, click = false), step(largerAncestor)))
        // One pixel larger is larger.
        assertEquals(-1, target(step(tab, click = false), step(agents(Rect(400, 0, 681, 120), desc = "tab container"))))
        // Contained, not equal: a smaller node is no target either.
        assertEquals(-1, target(step(tab, click = false), step(agents(Rect(410, 10, 670, 110), desc = "icon"))))
    }

    @Test
    fun click_target_refuses_disabled_or_hidden_nodes_even_on_the_tab_s_bounds() {
        assertEquals("disabled tab", -1, target(step(tab.copy(enabled = false)), step(largerAncestor)))
        assertEquals(
            "disabled same-bounds parent",
            -1,
            target(step(tab, click = false), step(sameBoundsParent.copy(enabled = false)), step(largerAncestor)),
        )
        assertEquals(
            "hidden same-bounds parent",
            -1,
            target(step(tab, click = false), step(sameBoundsParent.copy(visible = false)), step(largerAncestor)),
        )
    }

    @Test
    fun click_target_is_missing_without_an_advertised_click() {
        assertEquals("empty path", -1, target())
        assertEquals("no ACTION_CLICK anywhere", -1, target(step(tab, click = false), step(sameBoundsParent, click = false)))
        assertEquals("no actions at all", -1, target(AgentsTabClickTarget.Step(tab, false, emptyList())))
        assertEquals("empty tab bounds", -1, target(step(agents(Rect(400, 0, 400, 120))), step(sameBoundsParent)))
    }

    @Test
    fun the_probe_line_names_text_description_state_and_selected() {
        val n = tab.copy(text = "Agents", state = "Not selected")
        assertEquals(
            "node=Agents depth=3 class=android.view.View bounds=[400,0][680,120] " +
                "text=\"Agents\" desc=\"Agents\" state=\"Not selected\" selected=false " +
                "isVisible=true isEnabled=true isClickable=false actionList=[16=null, 1=\"Focus\"]",
            AgentsTabClickTarget.line("Agents", AgentsTabClickTarget.Step(n, false, listOf(CLICK to null, FOCUS to "Focus"))),
        )
        val selected = AgentsTabClickTarget.line("ancestor-1", step(sameBoundsParent, selected = true))
        assertTrue(selected, selected.contains("text=\"\" desc=\"tab container\" state=\"\" selected=true "))
    }

    @Test
    fun the_probe_class_name_is_bounded_and_normal_names_are_unchanged() {
        val normal = AgentsTabClickTarget.line("Agents", step(tab.copy(className = "android.view.View")))
        assertTrue(normal, normal.contains("class=android.view.View bounds="))

        val maxClassNameChars = 80
        val longClassName = "c".repeat(maxClassNameChars + 40)
        val long = AgentsTabClickTarget.line("Agents", step(tab.copy(className = longClassName)))
        assertTrue(long, long.contains("class=" + "c".repeat(maxClassNameChars) + "…[truncated 40 chars] bounds="))
        assertFalse("full class name kept in line", long.contains(longClassName))
    }

    @Test
    fun the_probe_lines_are_bounded_and_their_cuts_marked() {
        val long = "x".repeat(AgentsTabClickTarget.MAX_FIELD_CHARS + 40)
        val line = AgentsTabClickTarget.line(
            "Agents",
            AgentsTabClickTarget.Step(tab.copy(text = long, desc = long, state = long), false, (0 until 200).map { it to "action $it" }),
        )
        assertEquals("text, description and state cut", 3, Regex("\\[truncated 40 chars]").findAll(line).count())
        assertFalse("a field kept whole: ${line.take(120)}", line.contains(long))
        assertTrue("actions not cut: ${line.takeLast(80)}", line.endsWith(" chars]"))
        assertFalse("actions kept whole", line.contains("199=\"action 199\""))

        val ancestors = (1..20).map { step(agents(Rect(0, 0, 1080, 2400), desc = "ancestor").copy(depth = 3 - it)) }
        val lines = AgentsTabClickTarget.lines(listOf(step(tab)) + ancestors)
        assertEquals("lines", 1 + AgentsTabClickTarget.MAX_ANCESTORS + 1, lines.size)
        assertTrue(lines.first(), lines.first().startsWith("node=Agents "))
        assertTrue(lines[AgentsTabClickTarget.MAX_ANCESTORS], lines[AgentsTabClickTarget.MAX_ANCESTORS].startsWith("node=ancestor-${AgentsTabClickTarget.MAX_ANCESTORS} "))
        assertEquals("ancestors omitted=${20 - AgentsTabClickTarget.MAX_ANCESTORS} (truncated)", lines.last())
        assertEquals("no cut mark when all fit", 3, AgentsTabClickTarget.lines(listOf(step(tab), step(sameBoundsParent), step(largerAncestor))).size)
    }

    @Test
    fun the_diagnostic_names_bounds_failed_checks_and_display_size() {
        val nodes = listOf(
            agents(Rect(540, 2350, 1080, 2520)),
            agents(Rect(0, 2350, 540, 2400), enabled = false),
            agents(Rect(0, 0, 100, 100), desc = "Conversations"),
        )
        val text = AgentsTabGeometry.describe(nodes, W, H)
        assertEquals(
            "display 1080x2400 px (resources.displayMetrics); 2 nodes described \"Agents\": [" +
                "bounds=[540,2350][1080,2520] visible=true enabled=true clickable=false geometry=outside (bottom 2520 > display height 2400), " +
                "bounds=[0,2350][540,2400] visible=true enabled=false clickable=false geometry=inside]",
            text,
        )
        assertEquals(
            "display 1080x2400 px (resources.displayMetrics); 0 nodes described \"Agents\": []",
            AgentsTabGeometry.describe(emptyList(), W, H),
        )
    }

    @Test
    fun the_diagnostic_is_bounded_and_its_cuts_marked() {
        val many = (0 until 20).map { agents(Rect(it, 2300, 2000 + it, 2400)) }
        val text = AgentsTabGeometry.describe(many, W, H)
        assertTrue("display size lost: $text", text.startsWith("display 1080x2400 px (resources.displayMetrics); 20 nodes described \"Agents\": [bounds=[0,2300][2000,2400] "))
        assertTrue("node cut not marked: ${text.takeLast(80)}", text.endsWith("(+${20 - AgentsTabGeometry.MAX_NODES} more, truncated)"))
        assertEquals("nodes listed", AgentsTabGeometry.MAX_NODES, Regex("bounds=").findAll(text).count())
        assertTrue("not bounded: ${text.length}", text.length <= AgentsTabGeometry.MAX_CHARS)
    }

    private val tab = agents(Rect(400, 0, 680, 120))
    private val sameBoundsParent = agents(Rect(400, 0, 680, 120), desc = "tab container").copy(depth = 2)
    private val largerAncestor = agents(Rect(0, 0, 1080, 160), desc = "navigation bar").copy(depth = 1)

    private companion object {
        const val W = 1080
        const val H = 2400
        const val CLICK = AccessibilityNodeInfo.ACTION_CLICK
        const val FOCUS = AccessibilityNodeInfo.ACTION_FOCUS
    }
}
