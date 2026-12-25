package io.github.victorbonnet.enclos.prototype

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * The test-only direct-state launch input opens an existing fixture with no selector interaction:
 * no node is clicked and the selector menu is never opened.
 */
@RunWith(RobolectricTestRunner::class)
class DirectStateLaunchTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** Sets the debuggable flag explicitly, so the result does not depend on the unit-test variant. */
    private fun launch(key: String?, debuggable: Boolean = true, assertions: () -> Unit) {
        val info = context.applicationInfo
        val flags = info.flags
        info.flags = if (debuggable) flags or ApplicationInfo.FLAG_DEBUGGABLE else flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
        val intent = Intent(context, PrototypeActivity::class.java)
        if (key != null) intent.putExtra(PrototypeActivity.EXTRA_DIRECT_STATE, key)
        try {
            ActivityScenario.launch<PrototypeActivity>(intent).use {
                compose.waitForIdle()
                assertions()
                // The selector was never opened: none of its menu items is composed.
                compose.onAllNodes(hasContentDescription("Show prototype state:", substring = true))
                    .fetchSemanticsNodes().let { check(it.isEmpty()) { "selector menu is open" } }
            }
        } finally {
            info.flags = flags
        }
    }

    private fun assertState(label: String) {
        compose.onNodeWithContentDescription("Prototype state selector. Current state: $label").assertExists()
    }

    private fun assertText(text: String) {
        compose.onNodeWithText(text, substring = true).assertExists()
    }

    private fun assertNoText(text: String) {
        compose.onNodeWithText(text, substring = true).assertDoesNotExist()
    }

    private val keptAfterRestart = "Kept from before the app restarted · fake operation op-0193"
    private val unresolved = "Unresolved · this outcome stays until the host reports a result"

    @Test fun omittedKeepsNormalStartup() = launch(null) {
        assertState("Update available")
        assertText("A newer Release build is shown here when the host can verify one.")
        assertNoText(keptAfterRestart)
    }

    @Test fun success() = launch("Success") {
        assertState("Completed")
        assertText("Update complete · Release 1.4.3 · build 143. The host bridge is running.")
        assertNoText(keptAfterRestart)
    }

    @Test fun restored() = launch("Restored") {
        assertState("Failed · rollback confirmed")
        assertText("Some service states remain unverified.")
        assertNoText(keptAfterRestart)
    }

    @Test fun notRestored() = launch("NotRestored") {
        assertState("Failed · service not restored")
        assertText("one service did not return to its earlier state.")
        assertNoText(keptAfterRestart)
    }

    @Test fun unknown() = launch("Unknown") {
        assertState("Unknown / unreachable")
        assertText("Host unreachable. Outcome unknown")
        assertNoText(keptAfterRestart)
        assertNoText(unresolved)
    }

    @Test fun successKeptAfterRestart() = launch("Success.restarted") {
        assertState("Completed · kept after restart")
        assertText("Update complete · Release 1.4.3 · build 143.")
        assertText(keptAfterRestart)
        assertNoText(unresolved)
    }

    @Test fun notRestoredKeptAfterRestart() = launch("NotRestored.restarted") {
        assertState("Failed · service not restored · kept after restart")
        assertText(keptAfterRestart)
    }

    @Test fun unknownKeptAfterRestart() = launch("Unknown.restarted") {
        assertState("Unknown / unreachable · kept after restart")
        assertText(keptAfterRestart)
        assertText(unresolved)
    }

    @Test fun recoveryKeptAfterRestart() = launch("Recovery.restarted") {
        assertState("Recovery needed · kept after restart")
        assertText(keptAfterRestart)
        assertText(unresolved)
    }

    @Test fun restoredKeptAfterRestart() = launch("Restored.restarted") {
        assertState("Failed · rollback confirmed · kept after restart")
        compose.onNodeWithContentDescription("Prototype state selector. Current state: Failed · rollback confirmed")
            .assertDoesNotExist()
        compose.onNodeWithText(
            "$keptAfterRestart. Simulated: the screen was rebuilt from an in-memory fake record; nothing is stored on this phone.",
        ).assertExists()
        compose.onNodeWithText(
            "Update failed. The host confirmed restoration of the previous Enclos binary and host state database. " +
                "Some service states remain unverified.",
        ).assertExists()
        compose.onNodeWithText("Host bridge · Running again.").assertExists()
        compose.onNodeWithText("research · Proxy running again. Runtime status unverified.").assertExists()
        compose.onNodeWithText("ops · Proxy remains stopped. Runtime status unverified.").assertExists()
        compose.onNodeWithText(
            "Possible data loss · Newer session or network records may have been lost when the host state database was restored. " +
                "Services running again does not show that those records were recovered. Proposed wording · fake data.",
        ).assertExists()
        compose.onNodeWithText("Dismiss").assertHasClickAction().assertIsEnabled()
        assertNoText("one service did not return to its earlier state.")
        assertNoText("Recovery required.")
        assertNoText(unresolved)
    }

    @Test fun unknownValueFallsBack() = launch("NoSuchState") {
        assertState("Update available")
        assertNoText(keptAfterRestart)
    }

    @Test fun matchIsExact() = launch("success") {
        assertState("Update available")
    }

    @Test fun ignoredWhenNotDebuggable() = launch("Success.restarted", debuggable = false) {
        assertState("Update available")
        assertNoText(keptAfterRestart)
    }

    @Test fun restoredRestartIgnoredWhenNotDebuggable() = launch("Restored.restarted", debuggable = false) {
        assertState("Update available")
        assertNoText(keptAfterRestart)
        assertNoText("Update failed. The host confirmed restoration of the previous Enclos binary and host state database.")
    }
}
