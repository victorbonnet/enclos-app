package io.github.victorbonnet.enclos

import android.graphics.Rect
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
 * node's bounds, the geometry check it fails, and the display's size. Test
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

    private companion object {
        const val W = 1080
        const val H = 2400
    }
}
