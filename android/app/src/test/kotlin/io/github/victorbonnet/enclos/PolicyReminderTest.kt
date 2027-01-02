package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A policy request's reminder: its row leads to the detail page directly, where it can be dismissed. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w412dp-h915dp-xhdpi")
class PolicyReminderTest {
    @get:Rule val compose = createComposeRule()

    private val request = probeRequest(long = false, state = "pending")
    private val item = OpenItem(request.host, request.id, "policy_request", null, null, "Policy request", 100, expired = false, version = policySourceVersion(request))
    private val bridge = FakeBridge()
    private lateinit var model: AppModel

    @Before fun start() {
        model = fixtureModel()
        bridge.attach(model, request.host)
        model.paired.add(fixtureHost(request.host))
        model.field<MutableMap<String, Set<String>>>("hostCapabilities")[request.host] = setOf("open_items", "open_item.dismiss", "approval.close")
        model.receive(request.host, message("open_items", "revision" to 1, "reset" to true, "complete" to true, "items" to JSONArray().put(item.json())))
    }

    @After fun end() = model.endFixture()

    @Test fun a_policy_request_opens_its_page_with_no_sheet_before_it() {
        val opened = mutableListOf<String>()
        model.approvals[request.key] = request
        model.focusedRequest = model.attentionItems().single()
        compose.setContent { NeedsYouSheet(model, openChat = {}, openApproval = { opened += it }) }
        compose.runOnIdle {
            assertEquals(listOf(request.key), opened)
            assertNull(model.focusedRequest)
            assertTrue("opening decides nothing", bridge.frames.isEmpty())
        }
        compose.onNodeWithText("Review request").assertDoesNotExist()
    }

    @Test fun a_request_whose_details_are_not_here_keeps_the_sheet() {
        val opened = mutableListOf<String>()
        model.focusedRequest = model.attentionItems().single()
        compose.setContent { NeedsYouSheet(model, openChat = {}, openApproval = { opened += it }) }
        compose.onNodeWithText("Review request").assertExists()
        compose.runOnIdle { assertTrue(opened.isEmpty()) }
    }

    @Test fun the_page_dismisses_the_reminder_and_decides_nothing() {
        model.approvals[request.key] = request
        model.approvalsFresh[request.host] = true
        compose.setContent { PolicyRequestScreen(model, request.key, back = {}, openChat = {}) }
        compose.onNodeWithText("Dismiss reminder").assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        compose.runOnIdle {
            assertEquals(listOf("open_item.dismiss"), bridge.types())
            assertEquals(request.id, bridge.ofType("open_item.dismiss").single().getString("item"))
        }
    }
}
