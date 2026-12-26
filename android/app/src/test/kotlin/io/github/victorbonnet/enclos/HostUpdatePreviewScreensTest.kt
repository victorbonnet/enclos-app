package io.github.victorbonnet.enclos

import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescriptionExactly
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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

    // Each row's whole accessible name, written out: the approved prototype's.
    private val releaseName = "Release. Default · stable, published builds"
    private val devName = "Dev. Development builds · not tested by hand · asks before switching"

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)
    private val isRadio = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton)

    private val isPolite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)

    private fun showAvailable(calls: MutableList<String>, content: HostUpdatePresentation = sample) {
        compose.setContent {
            EnclosTheme {
                HostUpdateAvailableScreen(
                    content,
                    back = { calls += "back" },
                    selectTrack = { calls += "track:${it.label}" },
                    review = { calls += "review" },
                )
            }
        }
    }

    private fun showPreview(calls: MutableList<String>, content: HostUpdatePresentation = sample, confirming: Boolean = false) {
        compose.setContent {
            EnclosTheme {
                HostUpdatePreviewScreen(
                    content,
                    back = { calls += "back" },
                    selectTrack = { calls += "track:${it.label}" },
                    update = { calls += "update" },
                    confirming = confirming,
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

    private fun name(track: UpdateTrack) = when (track) {
        UpdateTrack.Release -> releaseName
        UpdateTrack.Dev -> devName
    }

    private fun row(track: UpdateTrack) = compose.onNode(isRadio and hasContentDescriptionExactly(name(track)))

    /**
     * Each track is one enabled radio node named exactly "name. description", with
     * its state and a labelled click whether or not it is selected, and no other
     * node repeats its texts. Checked in Compose's semantics and in the Android
     * accessibility node Compose builds from them (on the JVM, not on a device).
     */
    private fun assertTrackRows(selected: UpdateTrack = UpdateTrack.Release) {
        compose.onAllNodes(isRadio).assertCountEquals(2)
        UpdateTrack.entries.forEach { track ->
            val row = row(track).assertIsEnabled().assertHasClickAction()
            if (track == selected) row.assertIsOn() else row.assertIsOff()
            val node = row.fetchSemanticsNode()
            assertEquals("Select ${track.label}", node.config[SemanticsActions.OnClick].label)
            assertAndroidNode(track, track == selected, node)
        }
        listOf("Release", releaseDescription, "Dev", devDescription).forEach {
            compose.onNodeWithText(it).assertDoesNotExist()
        }
    }

    @Suppress("DEPRECATION") // isChecked: deprecated from API 36 for a tri-state; the boolean is still set.
    private fun assertAndroidNode(track: UpdateTrack, checked: Boolean, node: SemanticsNode) = compose.runOnIdle {
        val provider = (node.root as ViewRootForTest).view.accessibilityNodeProvider
        val info = provider.createAccessibilityNodeInfo(node.id)!!
        val what = "${track.label}'s Android node"
        assertEquals(what, "android.widget.RadioButton", info.className?.toString())
        assertEquals(what, name(track), info.contentDescription?.toString())
        assertEquals("$what's children", 0, info.childCount)
        assertTrue("$what is checkable", info.isCheckable)
        assertEquals("$what is checked", checked, info.isChecked)
        assertEquals(what, if (checked) "Selected" else "Not selected", info.stateDescription?.toString())
        assertTrue("$what is enabled", info.isEnabled)
        assertTrue("$what is focusable", info.isFocusable)
        assertTrue("$what is clickable", info.isClickable)
        val click = info.actionList.single { it.id == AccessibilityNodeInfo.ACTION_CLICK }
        assertEquals(what, "Select ${track.label}", click.label?.toString())
        assertEquals("$what's position", track.ordinal, info.collectionItemInfo?.rowIndex)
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

    /**
     * Taps each row, by touch then by its accessibility action: each reports its own
     * track only, and the page still draws the selection it was given.
     */
    private fun assertTapsOnlyReport(selected: UpdateTrack, calls: MutableList<String>) {
        assertTrackRows(selected)
        UpdateTrack.entries.forEach { track ->
            row(track).performScrollTo().performClick()
            compose.runOnIdle { assertEquals(listOf("track:${track.label}"), calls) }
            assertTrackRows(selected)
            calls.clear()

            row(track).performSemanticsAction(SemanticsActions.OnClick)
            compose.runOnIdle { assertEquals(listOf("track:${track.label}"), calls) }
            assertTrackRows(selected)
            calls.clear()
        }
    }

    @Test fun the_available_page_track_rows_are_named_radios_and_a_tap_only_reports_the_track() {
        val calls = mutableListOf<String>()
        showAvailable(calls)
        assertTapsOnlyReport(UpdateTrack.Release, calls)
    }

    @Test fun the_preview_page_track_rows_are_named_radios_and_a_tap_only_reports_the_track() {
        val calls = mutableListOf<String>()
        showPreview(calls)
        compose.onNodeWithText("Update track").assertExists()
        assertTapsOnlyReport(UpdateTrack.Release, calls)
    }

    @Test fun the_available_page_given_dev_draws_and_names_dev() {
        val calls = mutableListOf<String>()
        showAvailable(calls, sample.copy(track = UpdateTrack.Dev))
        compose.onNodeWithText("A newer Dev build is ready. Nothing changes on this host until you confirm the update.")
            .assert(isPolite)
        assertTapsOnlyReport(UpdateTrack.Dev, calls)
    }

    @Test fun the_preview_page_given_dev_draws_dev_as_selected() {
        val calls = mutableListOf<String>()
        showPreview(calls, sample.copy(track = UpdateTrack.Dev))
        compose.onNodeWithText("Preview is read-only. Check every affected sandbox and service before confirming.")
            .assert(isPolite)
        assertTapsOnlyReport(UpdateTrack.Dev, calls)
    }

    /** The page the approved confirmation image shows behind the dialog. */
    @Test fun the_preview_page_under_the_confirmation_is_read_only() {
        val calls = mutableListOf<String>()
        showPreview(calls, confirming = true)
        UpdateTrack.entries.forEach { track ->
            val row = row(track).assertIsNotEnabled()
            if (track == UpdateTrack.Release) row.assertIsOn() else row.assertIsOff()
            row.performScrollTo().performClick()
        }
        compose.onNodeWithText("Track selection is read-only in this state.").assertExists()
        compose.onNodeWithText("Track changes do not install an update.").assertExists()
        compose.onNodeWithText("Confirm once for this host-wide update. This state is shown in the confirmation dialog.").assertExists()
        compose.onNodeWithText("Preview is read-only.", substring = true).assertDoesNotExist()
        compose.onAllNodes(isPolite).assertCountEquals(0)
        compose.onNodeWithText("Update").assertIsNotEnabled().performScrollTo().performClick()
        compose.runOnIdle { assertEquals(emptyList<String>(), calls) }
    }

    @Test fun the_preview_page_is_not_read_only_without_the_confirmation() {
        showPreview(mutableListOf())
        compose.onNodeWithText("Track selection is read-only in this state.").assertDoesNotExist()
        compose.onNodeWithText("Update").assertIsEnabled()
    }

    @Test fun back_on_the_available_page_calls_only_back() {
        val calls = mutableListOf<String>()
        showAvailable(calls)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle { assertEquals(listOf("back"), calls) }
    }

    @Test fun back_on_the_preview_page_calls_only_back() {
        val calls = mutableListOf<String>()
        showPreview(calls)
        compose.onNodeWithContentDescription("Back").performClick()
        compose.runOnIdle { assertEquals(listOf("back"), calls) }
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
