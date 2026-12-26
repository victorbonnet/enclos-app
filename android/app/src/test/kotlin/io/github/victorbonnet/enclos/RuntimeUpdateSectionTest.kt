package io.github.victorbonnet.enclos

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RuntimeUpdateSectionTest {
    @get:Rule val compose = createComposeRule()

    private val sandbox = Sandbox("mac", "home", "hermes", "running", "1.0.6", RuntimeRelease("1.0.7", false), true)
    private val finished = RuntimeUpdate.Finished("1.0.6", UpdatedServices.Running, true)

    @Test fun a_new_release_replaces_the_previous_success_and_only_requests_a_preview() {
        val listed = mutableStateOf(sandbox.copy(outdated = false, release = RuntimeRelease("1.0.6", true)))
        val calls = mutableListOf<String>()
        val actions = UpdateActions(review = { calls += "preview" }, confirm = { calls += "confirm" }, dismiss = { calls += "dismiss" })
        compose.setContent { EnclosTheme { RuntimeUpdateSection(listed.value, true, finished, actions) } }
        compose.onNodeWithText("Update finished").assertIsDisplayed()
        compose.runOnIdle { listed.value = sandbox }
        compose.onNodeWithText("Update finished").assertDoesNotExist()
        compose.onNodeWithText("Dismiss").assertDoesNotExist()
        compose.onNodeWithText("Update").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf("dismiss", "preview"), calls) }
    }

    @Test fun a_stale_listing_or_missing_audit_evidence_does_not_hide_the_result() {
        val result = mutableStateOf(finished.copy(version = "1.0.7"))
        compose.setContent { EnclosTheme { RuntimeUpdateSection(sandbox, true, result.value, UpdateActions()) } }
        compose.onNodeWithText("Update finished").assertIsDisplayed()
        compose.onNodeWithText("Update").assertDoesNotExist()
        compose.runOnIdle { result.value = finished.copy(recorded = null) }
        compose.onNodeWithText("Dismiss").assertIsDisplayed()
        compose.onNodeWithText("Update finished").assertIsDisplayed()
    }

    /**
     * The confirmation's save error, at 200% text in a short window with a long preview: the dialog's content
     * overflows (measured, not assumed), the error arriving in the open dialog sits below the fold, scrolls into
     * view inside the dialog, exposes its text, and Update and Cancel stay on screen. Nothing is confirmed or
     * dismissed by the error arriving.
     *
     * The dialog draws in its own window, which may take its density from the configuration rather than from a
     * [LocalDensity] provider around it, so the font scale is set on the configuration too; the title's height
     * checks that it reached the dialog.
     */
    @Test @Config(qualifiers = "w320dp-h400dp")
    fun a_save_error_in_an_overflowing_confirmation_at_large_text_scrolls_into_view_with_its_text() {
        val font = 2f
        RuntimeEnvironment.setFontScale(font)
        val update = mutableStateOf(RuntimeUpdate.Confirm(longPreview))
        val calls = mutableListOf<String>()
        val actions = UpdateActions(review = { calls += "preview" }, confirm = { calls += "confirm" }, dismiss = { calls += "dismiss" })
        compose.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = font)) {
                EnclosTheme { RuntimeUpdateSection(sandbox, true, update.value, actions) }
            }
        }

        // Type.name is 21 dp a line at 100%: well over that shows the enlarged text reached the dialog.
        compose.onNode(hasText("Update Hermes?") and inDialog, useUnmergedTree = true).assertIsDisplayed().assertHeightIsAtLeast(30.dp)
        compose.onNode(hasText("Host-reported activity entries: 3") and inDialog, useUnmergedTree = true).assertIsDisplayed()
        compose.onNode(hasText(missing.last(), substring = true) and inDialog, useUnmergedTree = true).assertExists()
        val before = dialogScroll().fetchSemanticsNode()
        val range = before.config[SemanticsProperties.VerticalScrollAxisRange]
        assertTrue("the long preview overflows the dialog", range.maxValue() > 0f)
        assertEquals(0f, range.value(), 0f)
        compose.onNodeWithText(ERROR, substring = true).assertDoesNotExist()

        compose.runOnIdle { update.value = RuntimeUpdate.Confirm(longPreview, error = ERROR) }

        val error = compose.onNode(hasText(ERROR) and inDialog, useUnmergedTree = true)
        error.assertExists().assertIsNotDisplayed()
        error.performScrollTo().assertIsDisplayed().assertTextEquals(ERROR)
        val after = dialogScroll().fetchSemanticsNode()
        assertEquals("the same dialog stays open", before.id, after.id)
        assertTrue("the dialog scrolled to reach the error", after.config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f)
        dialogButton("Update").assertIsDisplayed()
        dialogButton("Cancel").assertIsDisplayed()
        // Current semantics, recorded, not a wanted guarantee: the error is plain text with no live region on it
        // or around it, so nothing here says a screen reader announces it.
        error.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
            .assert(!hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)))
        compose.runOnIdle { assertEquals(emptyList<String>(), calls) }
    }

    /** The control: a short preview at 100% text in a tall window fits, so the same error shows without scrolling. */
    @Test @Config(qualifiers = "w412dp-h915dp")
    fun a_save_error_in_a_short_confirmation_shows_without_scrolling() {
        val update = mutableStateOf(RuntimeUpdate.Confirm(shortPreview))
        compose.setContent { EnclosTheme { RuntimeUpdateSection(sandbox, true, update.value, UpdateActions()) } }
        compose.runOnIdle { update.value = RuntimeUpdate.Confirm(shortPreview, error = ERROR) }
        compose.onNode(hasText(ERROR) and inDialog, useUnmergedTree = true).assertIsDisplayed().assertTextEquals(ERROR)
        val range = dialogScroll().fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
        assertEquals("the short preview fits the dialog", 0f, range.maxValue(), 0f)
        dialogButton("Update").assertIsDisplayed()
    }

    private val inDialog = hasAnyAncestor(isDialog())
    private fun dialogScroll() =
        compose.onNode(inDialog and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange), useUnmergedTree = true)
    private fun dialogButton(label: String) = compose.onNode(hasText(label) and hasClickAction() and inDialog)

    private val missing = (1..16).map { "telemetry-ingest-%02d.eu-west.runtime-vendor.example".format(it) }
    private val longPreview = UpdatePreview("token", "hermes", "1.0.6", "1.0.7", 3, missing)
    private val shortPreview = UpdatePreview("token", "hermes", "1.0.6", "1.0.7", 0, emptyList())

    private companion object {
        const val ERROR = "Fixture save error 7Q4: this phone could not keep the update before sending it."
    }
}
