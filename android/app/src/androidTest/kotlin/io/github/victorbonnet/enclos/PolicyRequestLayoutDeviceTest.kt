package io.github.victorbonnet.enclos

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Device smoke test of the synthetic probe with actual window insets and accessibility scroll. */
@RunWith(AndroidJUnit4::class)
class PolicyRequestLayoutDeviceTest {
    private val runner = InstrumentationRegistry.getInstrumentation()

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) +
            if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun descendants(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::descendants)

    private fun SemanticsNode.hasText(text: String): Boolean =
        config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

    private fun SemanticsNode.control(text: String): SemanticsNode = descendants(this).single {
        it.config.contains(SemanticsActions.OnClick) && descendants(it).any { child -> child.hasText(text) }
    }

    private fun inspect(activity: PolicyRequestProbeActivity, block: (SemanticsNode) -> Unit) {
        runner.waitForIdleSync()
        runner.runOnMainSync { block(roots(activity.window.decorView).single().semanticsOwner.unmergedRootSemanticsNode) }
    }

    @Test fun small_window_can_scroll_to_deny_and_keeps_back() {
        val activity = runner.startActivitySync(Intent().setClassName(runner.targetContext,
            PolicyRequestProbeActivity::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("long", true).putExtra("font", 2f).putExtra("height", 260)) as PolicyRequestProbeActivity
        try {
            var denyVisible = false
            repeat(100) {
                if (denyVisible) return@repeat
                inspect(activity) { root ->
                    val nodes = descendants(root)
                    val page = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == PolicyRequestTags.PAGE }
                    val back = nodes.single { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Back") }
                    assertTrue(back.boundsInRoot.height > 0)
                    assertFalse(nodes.any { it.hasText("Make the window taller to answer this request") })
                    val deny = root.control("Deny")
                    assertFalse(deny.config.contains(SemanticsProperties.Disabled))
                    denyVisible = deny.boundsInRoot.height > 0
                    if (denyVisible) {
                        assertTrue(deny.config[SemanticsActions.OnClick].action!!.invoke())
                        assertTrue(back.config[SemanticsActions.OnClick].action!!.invoke())
                    } else {
                        assertTrue(page.config[SemanticsActions.ScrollBy].action!!.invoke(0f, page.boundsInRoot.height / 2))
                    }
                }
                if (!denyVisible) Thread.sleep(350)
            }
            assertTrue("Deny never became visible", denyVisible)
            assertEquals(listOf("Deny", "Back"), activity.tapped.toList())
        } finally {
            runner.runOnMainSync { activity.finish() }
        }
    }
}
