package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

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
}
