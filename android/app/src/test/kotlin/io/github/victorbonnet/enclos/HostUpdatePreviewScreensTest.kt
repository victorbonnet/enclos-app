package io.github.victorbonnet.enclos

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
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

/**
 * The approved host-update offer presentation, drawn from synthetic display text in
 * Compose on Robolectric. It checks copy, semantics and that each control calls only
 * its own callback; it says nothing about a host, a bridge or an updater.
 */
@RunWith(RobolectricTestRunner::class)
class HostUpdatePreviewScreensTest {
    @get:Rule val compose = createComposeRule()

    // Synthetic display text matching the approved images; not a host's report.
    private val sample = HostUpdatePresentation(
        hostLine = "laptop · personal host",
        hostName = "laptop",
        track = UpdateTrack.Release,
        installed = "Release 1.4.2 · build 142",
        target = "Release 1.4.3 · build 143",
        targetVersion = "1.4.3",
        notes = "Maintenance and compatibility updates",
        workflow = "Enclos Release workflow",
        commit = "7ac41d2",
        verification = "SHA-256 verified",
        affected = "The host bridge will restart. In research, the proxy and runtime will stop. " +
            "In ops, both services are already stopped.",
        affectedNow = "The host bridge restarts. In research, the proxy and runtime stop. " +
            "In ops, both services are already stopped.",
    )

    private val risk = "Policies, secrets and sandbox home contents are not rolled back, newer session or network " +
        "records may be lost if data is restored, and actions already performed by agents cannot be undone."

    private val releaseDescription = "Default · stable, published builds"
    private val devDescription = "Development builds · not tested by hand · asks before switching"

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val isRadio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private fun showAvailable(calls: MutableList<String>) {
        compose.setContent {
            EnclosTheme {
                HostUpdateAvailableScreen(
                    sample,
                    back = { calls += "back" },
                    selectTrack = { calls += "track:${it.label}" },
                    review = { calls += "review" },
                )
            }
        }
    }

    private fun showPreview(calls: MutableList<String>) {
        compose.setContent {
            EnclosTheme {
                HostUpdatePreviewScreen(
                    sample,
                    back = { calls += "back" },
                    selectTrack = { calls += "track:${it.label}" },
                    update = { calls += "update" },
                )
            }
        }
    }

    private fun showConfirm(calls: MutableList<String>) {
        compose.setContent {
            EnclosTheme {
                HostUpdateConfirmDialog(sample, install = { calls += "install" }, cancel = { calls += "cancel" })
            }
        }
    }

    /** Each track is one radio node carrying its name, its whole description and its selected state. */
    private fun assertTrackRows() {
        compose.onAllNodes(isRadio).assertCountEquals(2)
        compose.onNode(isRadio and hasText("Release") and hasText(releaseDescription))
            .assertIsSelected().assertIsEnabled()
        compose.onNode(isRadio and hasText("Dev") and hasText(devDescription))
            .assertIsNotSelected().assertIsEnabled()
    }

    @Test fun the_available_page_shows_the_approved_copy_and_review_update_calls_only_review() {
        val calls = mutableListOf<String>()
        showAvailable(calls)
        compose.onNode(hasText("Host update") and isHeading).assertExists()
        compose.onNodeWithText("laptop · personal host").assertExists()
        compose.onNode(hasText("Enclos itself") and isHeading).assertExists()
        compose.onNodeWithText("This changes the Enclos host. Sandbox runtime updates are separate.").assertExists()
        compose.onNodeWithText("Update track").assertExists()
        assertTrackRows()
        compose.onNodeWithText("Track changes do not install an update.").assertExists()
        compose.onNodeWithText("Installed · Release 1.4.2 · build 142").assertExists()
        compose.onNodeWithText("Install · Release 1.4.3 · build 143").assertExists()
        compose.onNodeWithText("Maintenance and compatibility updates").assertExists()
        compose.onNodeWithText(
            "A newer Release build is ready. Nothing changes on this host until you confirm the update.",
        ).assertExists()
        // The review page's parts are not on this page.
        compose.onNodeWithText("Before you continue").assertDoesNotExist()
        compose.onNodeWithText("Update").assertDoesNotExist()

        compose.onNodeWithText("Review update").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("review"), calls) }
    }

    @Test fun the_preview_page_shows_the_approved_copy_and_update_calls_only_update() {
        val calls = mutableListOf<String>()
        showPreview(calls)
        compose.onNode(hasText("Host update") and isHeading).assertExists()
        compose.onNodeWithText("laptop · personal host").assertExists()
        compose.onNode(hasText("Enclos itself") and isHeading).assertExists()
        compose.onNodeWithText("Installed · Release 1.4.2 · build 142").assertExists()
        compose.onNodeWithText("Install · Release 1.4.3 · build 143").assertExists()
        compose.onNodeWithText("Preview is read-only. Check every affected sandbox and service before confirming.").assertExists()
        compose.onNodeWithText("Before you continue").assert(isHeading)
        compose.onNodeWithText(risk).assertExists()
        compose.onNodeWithText("Preview · laptop · Enclos Release workflow · verified mark required").assertExists()
        compose.onNodeWithText("Target · Release 1.4.3 · build 143").assertExists()
        compose.onNodeWithText("commit 7ac41d2 · SHA-256 verified").assertExists()
        compose.onNodeWithText("Notes · Maintenance and compatibility updates").assertExists()
        compose.onNodeWithText(
            "Affected · The host bridge will restart. In research, the proxy and runtime will stop. In ops, both services are already stopped.",
        ).assertExists()
        // The available page's action and the dialog's are not on this page.
        compose.onNodeWithText("Review update").assertDoesNotExist()
        compose.onNodeWithText("Install 1.4.3").assertDoesNotExist()

        compose.onNodeWithText("Update").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(listOf("update"), calls) }
    }

    @Test fun the_preview_page_track_rows_are_radios_and_a_tap_only_reports_the_track() {
        val calls = mutableListOf<String>()
        showPreview(calls)
        compose.onNodeWithText("Update track").assertExists()
        assertTrackRows()

        compose.onNode(isRadio and hasText("Dev")).performClick()
        compose.runOnIdle { assertEquals(listOf("track:Dev"), calls) }
        // The page draws the selection it is given: a tap alone changes nothing on it.
        assertTrackRows()
    }

    @Test fun the_confirmation_shows_only_the_approved_summary_and_install_calls_only_install() {
        val calls = mutableListOf<String>()
        showConfirm(calls)
        compose.onNode(hasText("Update this host?") and isHeading).assertExists()
        compose.onNodeWithText("Install Release 1.4.3 · build 143 on laptop now.").assertExists()
        compose.onNodeWithText(
            "The host bridge restarts. In research, the proxy and runtime stop. In ops, both services are already stopped.",
        ).assertExists()
        compose.onNodeWithText(risk).assertExists()
        compose.onNodeWithText("Cancel").assertExists()
        // No provenance or notes blocks are repeated in the dialog.
        listOf("Notes ·", "commit", "Target ·", "Preview ·", "workflow", "Affected ·").forEach {
            compose.onAllNodesWithText(it, substring = true).assertCountEquals(0)
        }

        compose.onNodeWithText("Install 1.4.3").performClick()
        compose.runOnIdle { assertEquals(listOf("install"), calls) }
    }

    @Test fun cancel_on_the_confirmation_calls_only_cancel() {
        val calls = mutableListOf<String>()
        showConfirm(calls)
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { assertEquals(listOf("cancel"), calls) }
    }
}
