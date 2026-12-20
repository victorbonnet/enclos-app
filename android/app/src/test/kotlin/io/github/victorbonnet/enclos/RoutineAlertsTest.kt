package io.github.victorbonnet.enclos

import android.app.Application
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w360dp-h720dp")
class RoutineAlertsTest {
    @get:Rule val compose = createComposeRule()
    private val chat = Conversation("host", "lab/worker", "home", home = true)
    private val key = AgentKey(chat.host, chat.agent)
    private val report = Line(2, "agent", "Synthetic report", "notify", 20, routine = RoutineRef("job", "Daily check", success = true))

    @Test fun only_plain_identified_results_qualify() {
        assertTrue(report.plainReport)
        listOf(
            report.copy(kind = "reply"), report.copy(from = "person"), report.copy(routine = null),
            report.copy(question = "q"), report.copy(heldTask = "t"), report.copy(spoken = true),
            report.copy(voice = VoiceRef("call")), report.copy(suggestedReplies = listOf("Yes")),
            report.copy(attachments = listOf(Attachment("id", "text/plain", "notes", 1))),
        ).forEach { assertFalse(it.plainReport) }
    }

    @Test fun failures_and_unknown_runs_survive_a_later_quiet_success() {
        val model = fixtureModel()
        try {
            model.conversations.add(chat)
            for (value in listOf(false, null, "true", 1)) {
                val json = report.routine!!.json().put("success", value)
                val ref = RoutineRef.from(json)!!
                assertEquals(ref, RoutineRef.from(ref.json()))
                val failed = report.copy(routine = ref)
                assertFalse(failed.plainReport)
                model.lines[chat.id] = listOf(failed, report.copy(seq = 3, time = 30))
                assertEquals(1, model.unread(chat.id))
                assertEquals(20L, model.inboxTime(chat))
                assertEquals(failed, model.conversationPreview(chat))
            }
            assertTrue(report.copy(routine = RoutineRef.from(report.routine!!.json())).plainReport)
        } finally {
            model.endFixture()
        }
    }

    @Test fun inheritance_restart_and_host_isolation() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val alerts = RoutineAlerts(app)
        val other = AgentKey("host/lab", "worker")
        alerts.set(null, RoutineMode.Inbox)
        alerts.set(key, RoutineMode.All)
        alerts.set(other, RoutineMode.Activity)
        assertTrue(RoutineAlerts.allowsPush(app, key))
        assertFalse(RoutineAlerts.allowsPush(app, other))
        val restored = RoutineAlerts(app)
        assertEquals(RoutineMode.All, restored.mode(key))
        restored.forget(key.host)
        assertFalse(RoutineAlerts.allowsPush(app, key))
        restored.set(null, RoutineMode.All)
        assertTrue(RoutineAlerts.allowsPush(app, key))
        assertFalse(RoutineAlerts.allowsPush(app, other))
        restored.set(null, RoutineMode.Inbox)
        assertEquals(RoutineMode.Inbox, RoutineAlerts(app).mode(key))
        assertEquals(RoutineMode.Activity, RoutineAlerts(app).mode(other))
    }

    @Test fun quiet_reports_are_searchable_without_raising_the_chat() {
        val model = fixtureModel()
        try {
            model.conversations.add(chat)
            val reply = Line(1, "agent", "Ready", "reply", 10)
            model.lines[chat.id] = listOf(reply, report, report.copy(seq = 3, time = 30))
            assertEquals(1, model.unread(chat.id))
            fun displayedAge() = agentInboxTimes(model.conversations.associateWith(model::inboxTime))[chat.address]
            assertEquals(10L, model.inboxTime(chat))
            assertEquals(10L, displayedAge())
            assertEquals(reply, model.conversationPreview(chat))
            val found = search(listOf(chat), { model.lines[it].orEmpty() }, model::unread, "synthetic", InboxFilter.All)
            assertEquals(3L, found.single().match?.seq)
            model.routineAlerts.set(key, RoutineMode.Inbox)
            assertEquals(3, model.unread(chat.id))
            assertEquals(30L, model.inboxTime(chat))
            assertEquals(30L, displayedAge())
            assertEquals(3L, model.conversationPreview(chat)?.seq)
            model.routineAlerts.set(key, null)
            model.lines[chat.id] = listOf(report)
            assertNull(model.inboxTime(chat))
            assertNull(displayedAge())
            assertNull(model.conversationPreview(chat))
            assertEquals(0, model.unread(chat.id))
        } finally {
            model.endFixture()
        }
    }

    @Test fun a_report_opens_and_closes_without_changing_the_preference() {
        val model = fixtureModel()
        try {
            model.agents.add(Agent(chat.host, chat.agent, "hermes", emptyList()))
            model.conversations.add(chat)
            model.lines[chat.id] = listOf(report)
            compose.setContent { EnclosTheme(dark = false) { ConversationScreen(model, chat.id) {} } }
            compose.onNodeWithText(report.text).assertDoesNotExist()
            compose.onNodeWithText("Daily check").performClick()
            compose.onNodeWithText(report.text).assertExists()
            compose.onNodeWithText("Daily check").performClick()
            compose.onNodeWithText(report.text).assertDoesNotExist()
            compose.runOnIdle { assertNull(model.routineAlerts.selected(key)) }
        } finally {
            model.endFixture()
        }
    }

    @Test fun the_agent_picker_can_override_then_return_to_the_default() {
        val alerts = RoutineAlerts(ApplicationProvider.getApplicationContext<Application>())
        compose.setContent { EnclosTheme(dark = true) { RoutineAlertSetting(alerts, key) } }
        compose.onNodeWithText("Routine results").performClick()
        compose.onNodeWithText("Inbox and alerts").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(RoutineMode.All, alerts.mode(key)) }
        compose.onNodeWithText("Routine results").performClick()
        compose.onNodeWithText("Use default (Activity only)").performClick()
        compose.runOnIdle { assertNull(alerts.selected(key)) }
    }
}
