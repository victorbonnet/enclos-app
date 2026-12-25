package io.github.victorbonnet.enclos

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class DecisionAlertsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val manager = app.getSystemService(NotificationManager::class.java)

    @Before fun allowed() = shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    private fun read(json: JSONObject) = Push.preview("mac", 42, json.toString().toByteArray())
    private fun json(text: String, kind: Any? = null) = JSONObject()
        .put("agent", "lab/main").put("conversation", "c-1").put("text", text).apply { kind?.let { put("kind", it) } }

    @Test fun the_hosts_kind_tells_a_decision_and_the_words_do_when_it_sends_none() {
        for (kind in listOf("needs_you", "question", "runtime_approval", "held_task")) {
            assertTrue(kind, read(json("Deploy?", kind))!!.decision)
        }
        assertTrue(read(json("Needs you: Deploy?"))!!.decision)
        assertTrue(read(json("Files cannot be shown with this question. Needs you: Deploy?"))!!.decision)
        assertTrue("a kind to come keeps the words' meaning", read(json("Needs you: Deploy?", "later"))!!.decision)
        assertFalse(read(json("All done. Needs you: nothing"))!!.decision)
        assertFalse(read(json("needs you to look"))!!.decision)
        assertFalse("the host says it is a message", read(json("Needs you: x", "routine_result"))!!.decision)
        assertFalse(read(json("Sunny"))!!.decision)
        assertTrue(read(json("Needs you: x", Push.REMINDER_KIND))!!.reminder)
    }

    @Test fun a_policy_request_needs_no_conversation_and_every_other_decision_does() {
        val bare = JSONObject().put("kind", "policy_request").put("text", "Needs you: Read /data")
        assertEquals(PushPreview("mac", "", "", "Needs you: Read /data", 42, decision = true), read(bare))
        assertEquals("answered from Needs you, whatever its conversation", "", read(json("Read /data", "policy_request"))!!.conversation)
        assertNull(read(JSONObject().put("agent", "lab/main").put("kind", "question").put("text", "x")))
    }

    private fun decide(json: JSONObject, message: Long? = null, decision: Long? = null) = Push.decide(
        data = mapOf("v" to "1", "host" to "mac", "seq" to "42", "preview" to "x"),
        hosts = listOf(fixtureHost("mac")),
        decode = { byteArrayOf(1) },
        unwrap = { it },
        open = { _, _, _, _ -> json.toString().toByteArray() },
        lastShown = { _, _ -> message },
        decisionShown = { _, _ -> decision },
    )

    @Test fun a_later_message_shown_first_does_not_make_a_decision_old() {
        assertTrue(decide(json("Needs you: Deploy?"), message = 50) is PushDecision.Show)
        assertEquals(PushDecision.Drop(null), decide(json("Needs you: Deploy?"), decision = 42))
        assertTrue(decide(json("Sunny"), decision = 50) is PushDecision.Show)
        assertEquals(PushDecision.Drop(null), decide(json("Sunny"), message = 42))
        assertTrue(decide(JSONObject().put("kind", "policy_request").put("text", "x"), message = 50, decision = 50) is PushDecision.Show)
    }

    @Test fun a_decisions_marks_and_tag_are_its_own_and_its_hosts() {
        assertNotEquals("mac", DecisionAlerts.tag("mac"))
        assertNotEquals(DecisionAlerts.shownKey("mac", "c-1"), Push.shownKey("mac", "c-1"))
        assertTrue(DecisionAlerts.shownKey("mac", "c-1").startsWith(DecisionAlerts.shownPrefix("mac")))
        assertFalse(DecisionAlerts.shownKey("mac2", "c-1").startsWith(DecisionAlerts.shownPrefix("mac")))
    }

    @Test fun locked_a_decision_says_it_needs_the_person_and_nothing_else() {
        val preview = PushPreview("mac", "lab/main", "c-1", "Needs you: **Deploy** to production?", 42, decision = true)
        assertEquals("lab/main" to "Needs you: Deploy to production?", DecisionAlerts.words(preview, locked = false))
        val (title, text) = DecisionAlerts.words(preview, locked = true)
        assertEquals("Needs you", title)
        assertEquals("Needs you: open Enclos to review it.", text)
        assertEquals("Needs you", DecisionAlerts.words(preview.copy(agent = ""), locked = false).first)
    }

    private fun text(n: Notification) = n.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private fun shown() = manager.activeNotifications.associate { it.tag to it.notification }

    @Test fun a_decision_is_on_the_needs_you_channel_with_the_locked_words_on_its_public_version() {
        assertTrue(DecisionNotifier.show(app, PushPreview("mac", "lab/main", "c-1", "Needs you: Deploy?", 42, decision = true)))
        val n = shown().getValue(DecisionAlerts.tag("mac"))
        assertEquals(Push.reminderChannel("mac"), n.channelId)
        assertEquals("Needs you: Deploy?", text(n))
        assertEquals(DecisionAlerts.LOCKED_TEXT, text(n.publicVersion))
        assertEquals(Notifier.OPEN_CONVERSATION, shadowOf(n.contentIntent).savedIntent.action)

        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit(commit = true) { putBoolean("lock", true) }
        DecisionNotifier.show(app, PushPreview("mac", "", "", "Needs you: Read /data", 43, decision = true))
        val policy = manager.activeNotifications.single { it.id == DecisionAlerts.id("") }.notification
        assertEquals(DecisionAlerts.LOCKED_TEXT, text(policy))
        assertEquals(Notifier.OPEN_NEEDS_YOU, shadowOf(policy.contentIntent).savedIntent.action)
    }

    private fun item(id: String, conversation: String?, kind: String = "question", expired: Boolean = false, team: Boolean = false) =
        OpenItem("mac", id, kind, "lab/main", conversation, "x", 1, expired, waitsOnTeam = team)

    @Test fun only_the_hosts_own_current_list_takes_a_settled_decision_away() {
        fun ids() = manager.activeNotifications.filter { it.tag == DecisionAlerts.tag("mac") }.map { it.id }.toSet()
        for (c in listOf("c-1", "c-2", "c-3", "")) DecisionNotifier.show(app, PushPreview("mac", "lab/main", c, "Needs you: x", 42, decision = true))
        DecisionNotifier.show(app, PushPreview("pi", "lab/main", "c-1", "Needs you: x", 42, decision = true))
        DecisionNotifier.settled(app, "mac", listOf(item("q1", "c-1"), item("q2", "c-2", expired = true), item("t", "c-3", "held_task", team = true), item("p", null, "policy_request")))
        assertEquals(setOf(DecisionAlerts.id("c-1"), DecisionAlerts.id("")), ids())
        DecisionNotifier.opened(app, "mac", "c-1")
        assertEquals(setOf(DecisionAlerts.id("")), ids())
        DecisionNotifier.settled(app, "mac", emptyList())
        assertTrue(ids().isEmpty())
        assertEquals("another host's stays", 1, manager.activeNotifications.count { it.tag == DecisionAlerts.tag("pi") })
    }

    @Test fun a_whole_list_received_by_the_app_settles_it() {
        val model = fixtureModel()
        try {
            DecisionNotifier.show(app, PushPreview("mac", "lab/main", "c-1", "Needs you: x", 42, decision = true))
            fun list(revision: Int, complete: Boolean) = message("open_items", "revision" to revision, "reset" to true, "complete" to complete).put("items", JSONArray())
            model.receive("mac", list(1, complete = false))
            assertEquals("a list not whole settles nothing", 1, manager.activeNotifications.size)
            model.receive("mac", list(2, complete = true))
            assertEquals(0, manager.activeNotifications.size)
        } finally {
            model.endFixture()
        }
    }
}
