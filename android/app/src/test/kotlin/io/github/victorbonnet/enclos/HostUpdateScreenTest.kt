package io.github.victorbonnet.enclos

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HostUpdateScreenTest {
    @get:Rule val compose = createComposeRule()

    private val restored = HostUpdateState.Restored(
        host = "laptop · personal host",
        update = RestoredUpdate(
            InstalledBuild(UpdateTrack.Release, "1.4.2", 142),
            listOf(
                RestoredService("research", ProxyRecovery.RunningAgain, RuntimeRecovery.Unverified),
                RestoredService("ops", ProxyRecovery.RemainsStopped, RuntimeRecovery.Unverified),
            ),
        ),
    )

    private fun show(dismiss: () -> Unit = {}) {
        compose.setContent { EnclosTheme { HostUpdateScreen(restored, back = {}, dismiss = dismiss) } }
    }

    @Test fun the_restored_record_its_services_and_the_data_loss_warning_are_shown_and_dismiss_is_called_once() {
        val calls = mutableListOf<String>()
        show(dismiss = { calls += "dismiss" })
        compose.onNodeWithText("laptop · personal host").assertExists()
        compose.onNodeWithText("Kept from before the app restarted").assertExists()
        compose.onNodeWithText("Installed · Release 1.4.2 · build 142").assertExists()
        compose.onNodeWithText("research · Proxy running again. Runtime status unverified.").assertExists()
        compose.onNodeWithText("ops · Proxy remains stopped. Runtime status unverified.").assertExists()
        compose.onNodeWithText(
            "Possible data loss · Newer session or network records may have been lost when the host state database was restored. Services running again does not show that those records were recovered.",
        ).assertExists()
        compose.onNodeWithText("Dismiss").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("dismiss"), calls) }
    }

    @Test fun the_update_track_is_shown_read_only() {
        show()
        compose.onNodeWithText("Update track").assertExists()
        compose.onNodeWithText("Release").assertIsSelected().assertIsNotEnabled()
        compose.onNodeWithText("Default · stable, published builds").assertExists()
        compose.onNodeWithText("Dev").assertIsNotSelected().assertIsNotEnabled()
        compose.onNodeWithText("Development builds · not tested by hand · asks before switching").assertExists()
        compose.onNodeWithText("Track selection is read-only in this state.").assertExists()
        compose.onNodeWithText("Track changes do not install an update.").assertExists()
    }

    @Test fun no_prototype_chrome_is_drawn() {
        show()
        listOf("PROTOTYPE", "op-0193", "Simulate app restart", "Prototype state", "Proposed capability", "fake").forEach {
            compose.onAllNodesWithText(it, substring = true, ignoreCase = true).assertCountEquals(0)
        }
    }

    @Test fun the_failure_is_one_exact_sentence_group_and_the_bridge_is_running_again() {
        show()
        compose.onNodeWithText(
            "Update failed. The host confirmed restoration of the previous Enclos binary and host state database. Some service states remain unverified.",
        ).assertExists()
        compose.onNodeWithText("Host bridge · Running again.").assertExists()
    }
}
