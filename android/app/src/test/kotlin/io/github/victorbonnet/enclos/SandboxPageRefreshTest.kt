package io.github.victorbonnet.enclos

import androidx.compose.ui.test.junit4.createComposeRule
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

    @Test fun opening_a_sandbox_page_requests_its_hosts_sandbox_list() {
        model = fixtureModel()
        bridge = FakeBridge()
        bridge.attach(model, "mac")
        model.receive("mac", JSONObject()
            .put("type", "authenticated")
            .put("person", "fixture-person")
            .put("capabilities", JSONArray().put("sandboxes")))
        val before = bridge.ofType("sandboxes").size

        compose.setContent {
            EnclosTheme {
                SandboxScreen(model, "mac/home", back = {}, openAgent = {}, openChat = {}, openPolicy = {})
            }
        }
        compose.waitForIdle()

        assertEquals(before + 1, bridge.ofType("sandboxes").size)
    }
}
