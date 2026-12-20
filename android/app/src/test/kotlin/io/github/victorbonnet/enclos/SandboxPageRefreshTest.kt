package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Opening the production sandbox page asks an eligible connected host for a fresh inventory. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class SandboxPageRefreshTest {
    @get:Rule val compose = createComposeRule()

    private lateinit var model: AppModel
    private lateinit var bridge: FakeBridge

    @After fun end() { if (::model.isInitialized) model.endFixture() }

    private var workOpened = false
    private val pageOpen = mutableStateOf(true)

    private fun authenticate(capabilities: JSONArray = JSONArray().put("sandboxes")) {
        model = fixtureModel()
        bridge = FakeBridge()
        bridge.attach(model, "mac")
        model.receive("mac", JSONObject()
            .put("type", "authenticated")
            .put("person", "fixture-person")
            .put("capabilities", capabilities))
    }

    private fun openPage() {
        compose.setContent {
            EnclosTheme {
                if (pageOpen.value) {
                    SandboxScreen(model, "mac/home", back = { pageOpen.value = false },
                        openAgent = {}, openChat = {}, openPolicy = {}, openWork = { workOpened = true })
                }
            }
        }
        compose.waitForIdle()
    }

    private fun requests() = bridge.ofType("sandboxes").size

    @Test fun opening_a_sandbox_page_offline_does_not_refresh() {
        authenticate()
        // Keep the capable bridge attached so an unexpected request would be recorded.
        model.links["mac"] = HostLink.Ended("offline")
        val before = requests()

        openPage()

        assertEquals(before, requests())
    }

    @Test fun opening_a_sandbox_page_without_the_sandboxes_capability_does_not_refresh() {
        authenticate(capabilities = JSONArray())
        val before = requests()

        openPage()

        assertEquals(before, requests())
    }

    @Test fun receiving_the_sandbox_inventory_recomposes_without_requesting_it_again() {
        authenticate()
        val before = requests()
        openPage()
        assertEquals(before + 1, requests())

        compose.runOnIdle {
            model.receive("mac", JSONObject("""{"type":"sandboxes.list","sandboxes":[{"sandbox":"home","runtime":null}]}"""))
        }
        compose.onNodeWithText("No runtime installed · mac").assertExists()
        compose.onNodeWithText("Team work").performClick()
        assertEquals(true, workOpened)
        assertEquals("mac/home", model.workSandbox.value)
        compose.waitForIdle()
        assertEquals(before + 1, requests())
    }

    @Test fun each_opening_of_the_same_sandbox_page_requests_one_fresh_list() {
        authenticate()
        val before = requests()
        openPage()
        assertEquals(before + 1, requests())

        compose.onNodeWithContentDescription("Back").performClick().assertDoesNotExist()
        assertEquals(before + 1, requests())

        compose.runOnIdle { pageOpen.value = true }
        compose.waitForIdle()
        assertEquals(before + 2, requests())
    }
}
