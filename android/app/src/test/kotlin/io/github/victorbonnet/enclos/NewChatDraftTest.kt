package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.core.app.ApplicationProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Real screen, synthetic transport and a second model on Robolectric. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NewChatDraftTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val host = "mac"
    private val a = Agent(host, "lab/a", "hermes", emptyList(), displayName = "Alpha")
    private val b = a.copy(name = "lab/b", displayName = "Beta")

    private fun pick(from: String, to: String) {
        compose.onNode(hasClickAction() and hasText(from)).performClick()
        compose.onNodeWithText(to).performClick()
        compose.waitForIdle()
    }

    @Test fun untouched_initial_is_temporary_until_explicitly_sent() {
        val model = fixtureModel()
        val bridge = FakeBridge()
        bridge.attach(model, host)
        model.agents.add(a)
        val visible = mutableStateOf(true)
        try {
            compose.setContent {
                EnclosTheme(dark = false) {
                    if (visible.value) NewChatScreen(model, { visible.value = false }, { visible.value = false },
                        a.address, "Why this request?")
                }
            }
            compose.onNodeWithContentDescription("Close").performClick()
            compose.waitForIdle()
            assertTrue(model.conversations.isEmpty())
            assertTrue(bridge.frames.isEmpty())
            visible.value = true
            compose.onNodeWithContentDescription("Send").performClick()
            compose.waitForIdle()
            val id = model.conversations.single().id
            assertEquals("Why this request?", bridge.ofType("message.send").single().getString("text"))
            model.outgoing.ended(host, "lost")
            model.left(id)
            assertEquals("Why this request?", model.unsent[id])
            assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[id])
        } finally {
            visible.value = false
            compose.waitForIdle()
            model.endFixture()
        }
    }

    @Test fun group_clear_then_retry_after_disconnect() = replaceGroupText(reload = false)
    @Test fun group_clear_then_reload_after_disconnect() = replaceGroupText(reload = true)

    private fun replaceGroupText(reload: Boolean) {
        compose.activity.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit()
            .putString("hosts", encodeHosts(listOf(fixtureHost(host)))).commit()
        val bridge = FakeBridge()
        var model = fixtureModel()
        try {
            bridge.attach(model, host)
            val members = listOf(b, a)
            model.writeGroupDraft(members, "original")
            val id = model.groupDraft(members)!!
            assertNull(model.sendGroup(id, "", "original"))
            AppModel::class.java.getDeclaredMethod("ended", Host::class.java, String::class.java)
                .apply { isAccessible = true }.invoke(model, fixtureHost(host), "lost")
            assertEquals("original", model.unsent[id])
            model.outgoing.write(id, "")
            model.outgoing.write(id, "replacement")
            if (reload) {
                model.flushSaving()
                model.endFixture()
                model = fixtureModel()
                assertEquals("replacement", model.unsent[id])
                assertEquals(MAY_NOT_HAVE_ARRIVED, model.outgoing.notSent[id])
                assertEquals(id, model.groupDraft(listOf(a, b)))
            }
            bridge.attach(model, host)
            assertEquals(listOf("group.new", "message.send"), bridge.types())
            if (reload) assertNull(model.sendGroup(id, "", "replacement"))
            else assertNull(model.send(model.conversations.single(), "replacement"))
            assertEquals(listOf("group.new", "message.send", "group.new", "message.send"), bridge.types())
            assertTrue(bridge.frames.all { it.getString("conversation") == id })
            val names = bridge.ofType("group.new").last().getJSONArray("members")
            assertEquals(listOf(b.name, a.name), List(names.length()) { names.getString(it) })
            assertEquals("replacement", bridge.frames.last().getString("text"))
        } finally { model.endFixture() }
    }

    @Test fun group_clear_after_local_message_refusal_reuses_the_queued_creation() {
        val model = fixtureModel()
        val bridge = FakeBridge().apply { rejectType = "message.send" }
        bridge.attach(model, host)
        model.agents.addAll(listOf(a, b))
        try {
            compose.setContent { EnclosTheme(dark = false) { NewChatScreen(model, {}, {}, a.address) } }
            pick("Alpha", "New group")
            compose.onNodeWithText("Beta").performClick()
            val field = compose.onAllNodes(hasSetTextAction()).onLast()
            val send = compose.onNodeWithContentDescription("Send")
            field.performTextInput("original")
            send.performClick()
            field.assertTextEquals("original")
            val id = bridge.ofType("group.new").single().getString("conversation")
            field.performTextClearance()
            field.performTextInput("replacement")
            field.assertTextEquals("replacement")
            assertEquals(listOf("group.new"), bridge.types())
            bridge.rejectType = null
            send.performClick()
            compose.waitForIdle()
            assertEquals(listOf("group.new", "message.send"), bridge.types())
            assertEquals(id, model.conversations.single().id)
            assertEquals(id, bridge.frames.last().getString("conversation"))
            assertEquals("replacement", bridge.frames.last().getString("text"))
        } finally { model.endFixture() }
    }

    @Test fun group_clear_before_any_attempt_discards_the_picker_draft() {
        val model = fixtureModel()
        try {
            val members = listOf(a, b)
            model.writeGroupDraft(members, "original")
            model.writeGroupDraft(members, "")
            assertNull(model.groupDraft(members))
            model.flushSaving()
            assertTrue(compose.activity.getSharedPreferences("unsent-text", Context.MODE_PRIVATE).all.isEmpty())
        } finally { model.endFixture() }
    }

    @Test fun empty_attempted_group_survives_reload_until_host_confirmation() {
        compose.activity.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit()
            .putString("hosts", encodeHosts(listOf(fixtureHost(host)))).commit()
        val bridge = FakeBridge().apply { rejectType = "message.send" }
        var model = fixtureModel()
        try {
            bridge.attach(model, host)
            val members = listOf(b, a)
            model.writeGroupDraft(members, "original")
            val id = model.groupDraft(members)!!
            assertNotNull(model.sendGroup(id, "", "original"))
            model.outgoing.write(id, "")
            model.flushSaving()
            model.endFixture()
            model = fixtureModel()
            bridge.rejectType = null
            bridge.attach(model, host)
            assertEquals(id, model.groupDraft(members))
            assertNull(model.unsent[id])
            model.receive(host, JSONObject().put("type", "conversation").put("conversation", id)
                .put("agent", a.sandbox).put("members", bridge.frames.single().getJSONArray("members")))
            assertNull(model.groupDraft(members))
            model.flushSaving()
            assertTrue(compose.activity.getSharedPreferences("unsent-text", Context.MODE_PRIVATE).all.isEmpty())
            model.outgoing.write(id, "replacement")
            assertEquals(listOf("group.new"), bridge.types())
            assertNull(model.send(model.conversations.single(), "replacement"))
            assertEquals(listOf("group.new", "message.send"), bridge.types())
            assertEquals(id, bridge.frames.last().getString("conversation"))
        } finally { model.endFixture() }
    }

    @Test fun group_transport_refusal_keeps_only_the_draft_until_explicit_retry() {
        val model = fixtureModel()
        val bridge = FakeBridge().apply { rejectType = "group.new" }
        bridge.attach(model, host)
        model.agents.addAll(listOf(a, b))
        try {
            compose.setContent {
                EnclosTheme(dark = false) { NewChatScreen(model, {}, {}, a.address) }
            }
            pick("Alpha", "New group")
            compose.onNodeWithText("Beta").performClick()
            val field = compose.onAllNodes(hasSetTextAction()).onLast()
            field.performTextInput("team")
            val send = compose.onNodeWithContentDescription("Send")
            send.performClick()
            field.assertTextEquals("team")
            compose.onNodeWithText("Your message is still here.", substring = true).assertIsDisplayed()
            assertTrue(bridge.frames.isEmpty())
            assertTrue("No group was started", model.conversations.isEmpty())
            val id = model.groupDraft(listOf(a, b))!!
            assertEquals(KeptOutgoing("team"), model.outgoing.kept(id))
            bridge.rejectType = null
            send.performClick()
            compose.waitForIdle()
            assertEquals(listOf("group.new", "message.send"), bridge.types())
            assertEquals(id, model.conversations.single().id)
            assertFalse(bridge.frames.first().has("title"))
        } finally { model.endFixture() }
    }

    @Test fun group_first_send_refused_by_bridge_returns_to_the_picker() = firstGroup(GroupResult.Refused)
    @Test fun group_first_send_without_an_echo_is_uncertain_on_reload() = firstGroup(GroupResult.NoEcho)
    @Test fun group_first_send_disconnected_before_confirmation_stays_uncertain() = firstGroup(GroupResult.Disconnected)
    @Test fun group_first_send_confirmed_group_still_needs_a_message_echo() = firstGroup(GroupResult.Created)

    private enum class GroupResult { Refused, NoEcho, Disconnected, Created }

    private fun firstGroup(result: GroupResult) {
        val prefs = compose.activity.getSharedPreferences("unsent-text", Context.MODE_PRIVATE)
        compose.activity.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit()
            .putString("hosts", encodeHosts(listOf(fixtureHost(host)))).commit()
        val bridge = FakeBridge()
        fun start() = fixtureModel().also {
            it.agents.addAll(listOf(a, b))
            bridge.attach(it, host)
        }
        var model = start()
        val visible = mutableStateOf(true)
        fun selectGroup(reverse: Boolean = false) {
            if (reverse) pick("Alpha", "Beta")
            pick(if (reverse) "Beta" else "Alpha", "New group")
            compose.onNodeWithText(if (reverse) "Alpha" else "Beta").performClick()
        }
        try {
            compose.setContent {
                EnclosTheme(dark = false) {
                    if (visible.value) NewChatScreen(model, {}, { visible.value = false }, a.address)
                }
            }
            selectGroup(reverse = result == GroupResult.NoEcho)
            val field = compose.onAllNodes(hasSetTextAction()).onLast()
            field.performTextInput("first for both")
            val send = compose.onNodeWithContentDescription("Send")
            send.performClick()
            compose.waitForIdle()
            val create = bridge.ofType("group.new").single()
            val id = create.getString("conversation")
            val echo = JSONObject().put("type", "conversation").put("conversation", id)
                .put("agent", a.sandbox).put("members", create.getJSONArray("members"))
                .put("title", "a, b").put("titled_by", "person")
            when (result) {
                GroupResult.Refused -> model.receive(host, JSONObject().put("type", "error")
                    .put("of", create.getString("id")).put("message", "Unknown member"))
                GroupResult.Disconnected -> model.outgoing.ended(host, "lost")
                GroupResult.Created -> model.receive(host, echo)
                GroupResult.NoEcho -> Unit
            }
            if (result == GroupResult.Refused) assertTrue(model.conversations.none { it.id == id })
            model.flushSaving()
            model.endFixture()
            model = start()
            assertEquals(listOf("group.new", "message.send"), bridge.types())
            if (result == GroupResult.Created) {
                assertEquals(listOf(a.name, b.name), model.conversations.single { it.id == id }.members)
                assertEquals("first for both", model.unsent[id])
                assertTrue(model.outgoing.notSent[id].orEmpty().contains("app closed"))
                assertNull(model.groupDraft(listOf(a, b)))
            } else {
                visible.value = true
                selectGroup()
                field.assertTextEquals("first for both")
                assertEquals(id, model.groupDraft(listOf(b, a)))
                val reason = when (result) {
                    GroupResult.Refused -> "Unknown member"
                    GroupResult.Disconnected -> MAY_NOT_HAVE_ARRIVED
                    else -> "app closed before the host confirmed it"
                }
                compose.onNodeWithText(reason, substring = true).assertIsDisplayed()
                assertEquals(listOf("group.new", "message.send"), bridge.types())
                send.performClick()
                compose.waitForIdle()
                assertEquals(listOf("group.new", "message.send", "group.new", "message.send"), bridge.types())
                assertEquals(id, bridge.ofType("message.send").last().getString("conversation"))
                assertEquals(create.getJSONArray("members").toString(),
                    bridge.ofType("group.new").last().getJSONArray("members").toString())
                model.receive(host, echo)
            }
            assertNotNull(model.outgoing.kept(id))
            model.outgoing.shown(id, "first for both", host)
            model.flushSaving()
            assertTrue(prefs.all.isEmpty())
        } finally {
            visible.value = false
            compose.waitForIdle()
            model.endFixture()
        }
    }

    @Test fun existing_draft_explains_why_the_new_question_is_missing() {
        val model = fixtureModel()
        val visible = mutableStateOf(true)
        val bridge = FakeBridge()
        bridge.attach(model, host)
        model.agents.add(a)
        val id = model.startDraft(a)
        model.outgoing.write(id, "Why the first request?")
        try {
            compose.setContent {
                EnclosTheme(dark = false) {
                    if (visible.value) NewChatScreen(model, {}, {}, a.address, "Why the second request?")
                }
            }
            val field = compose.onNode(hasSetTextAction())
            field.assertTextEquals("Why the first request?")
            val note = compose.onNodeWithText("Your draft is kept: the question was not added.")
            note.assertIsDisplayed()
            assertEquals("Why the first request?", model.unsent[id])
            field.performTextClearance()
            note.assertDoesNotExist()
            assertTrue(bridge.frames.isEmpty())
        } finally {
            visible.value = false
            compose.waitForIdle()
            model.endFixture()
        }
    }

    @Test fun initial_question_survives_transport_refusal() = failedQuestion(false)

    @Test fun initial_question_survives_marker_failure() = failedQuestion(true)

    private fun failedQuestion(failCommit: Boolean) {
        val model = fixtureModel()
        val visible = mutableStateOf(true)
        val bridge = FakeBridge().apply { rejectType = "message.send" }
        bridge.attach(model, host)
        model.agents.add(a)
        val prefs = compose.activity.getSharedPreferences("unsent-text", Context.MODE_PRIVATE)
        if (failCommit) {
            val failing = object : SharedPreferences by prefs {
                override fun edit(): SharedPreferences.Editor {
                    val editor = prefs.edit()
                    return object : SharedPreferences.Editor by editor {
                        override fun putString(key: String?, value: String?) = apply { editor.putString(key, value) }
                        override fun commit() = false
                    }
                }
            }
            AppModel::class.java.getDeclaredField("keptText").apply { isAccessible = true }
                .set(model, KeptText(failing) { it() })
        }
        try {
            compose.setContent {
                EnclosTheme(dark = false) {
                    if (visible.value) NewChatScreen(model, {}, { fail("unexpected open") }, a.address, "Why this request?")
                }
            }
            val field = compose.onNode(hasSetTextAction())
            field.assertTextEquals("Why this request?")
            assertTrue(model.unsent.isEmpty())
            compose.onNodeWithContentDescription("Send").performClick()
            compose.waitForIdle()
            if (failCommit) assertTrue(bridge.frames.isEmpty())
            field.assertTextEquals("Why this request?")
            compose.onNodeWithText(if (failCommit) "Not sent: could not save the message on this phone."
                else "Not sent: not connected to mac. Your message is still here.").assertIsDisplayed()
            model.flushSaving()
            val store = KeptText(prefs) { error("unexpected write") }
            assertEquals(KeptOutgoing("Why this request?"), store.loaded(store.read()).chats.single().outgoing)
        } finally {
            visible.value = false
            compose.waitForIdle()
            model.endFixture()
        }
    }

    @Test fun agents_loaded_after_the_screen_opens_can_start_a_group_without_losing_a_failed_send() {
        val model = fixtureModel()
        val bridge = FakeBridge().apply { rejectType = "message.send" }
        bridge.attach(model, host)
        try {
            compose.setContent {
                EnclosTheme(dark = false) { NewChatScreen(model, {}, {}) }
            }
            compose.waitForIdle()
            model.agents.addAll(listOf(a, b))
            compose.onNode(hasSetTextAction()).assert(hasText("Message Alpha"))
            pick("Alpha", "New group")
            compose.onNodeWithText("Beta").performClick()
            val field = compose.onAllNodes(hasSetTextAction()).onLast()
            field.performTextInput("team")
            val send = compose.onNodeWithContentDescription("Send")
            send.performClick()
            field.assertTextEquals("team")
            assertEquals(listOf("group.new"), bridge.types())
            bridge.rejectType = null
            send.performClick()
            compose.waitForIdle()
            assertEquals(listOf("group.new", "message.send"), bridge.types())
            assertTrue(model.unsent.isEmpty())
            assertTrue(model.outgoing.waiting(model.conversations.single().id))
        } finally { model.endFixture() }
    }

    @Test fun edits_belong_to_the_selected_agent_before_send_and_after_reopening() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        context.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit()
            .putString("hosts", encodeHosts(listOf(fixtureHost(host)))).commit()
        val bridge = FakeBridge()
        fun start() = fixtureModel().also {
            it.agents.addAll(listOf(a, b))
            bridge.attach(it, host)
        }
        var model = start()
        val visible = mutableStateOf(true)
        var opened: String? = null
        try {
            compose.setContent {
                EnclosTheme(dark = false) {
                    if (visible.value) NewChatScreen(model, { visible.value = false }, {
                        opened = it
                        visible.value = false
                    }, startWith = a.address)
                }
            }
            val field = compose.onNode(hasSetTextAction())
            field.performTextInput("for alpha")
            compose.waitForIdle()
            assertEquals("for alpha", model.unsent.values.singleOrNull())
            val id = model.unsent.keys.single()
            pick("Alpha", "Beta")
            field.assert(hasText("") and hasText("Message Beta"))
            field.performTextInput("for beta")
            pick("Beta", "Alpha")
            field.assertTextEquals("for alpha")
            pick("Alpha", "New group")
            compose.onNodeWithText("for alpha").assertDoesNotExist()
            compose.onNodeWithText("Beta").performClick()
            compose.onAllNodes(hasSetTextAction()).onLast().performTextInput("for both")
            compose.waitForIdle()
            assertTrue("group text enters the draft store", "for both" in model.unsent.values)
            compose.onNodeWithContentDescription("Close").performClick()
            compose.waitForIdle()
            model.flushSaving()
            model.endFixture()
            model = start()
            visible.value = true
            field.assertTextEquals("for alpha")
            assertEquals("for alpha", model.unsent[id])
            pick("Alpha", "New group")
            compose.onNodeWithText("for both").assertDoesNotExist()
            compose.onNodeWithText("Beta").performClick()
            compose.onAllNodes(hasSetTextAction()).onLast().assertTextEquals("for both")
            compose.onAllNodes(hasSetTextAction()).onLast().performTextClearance()
            compose.onNodeWithContentDescription("Close").performClick()
            compose.waitForIdle()
            visible.value = true
            field.assertTextEquals("for alpha")
            pick("Alpha", "Beta")
            field.assertTextEquals("for beta")
            field.performTextClearance()
            pick("Beta", "Alpha")
            assertEquals(listOf(id), model.conversations.map { it.id })
            assertTrue(bridge.frames.isEmpty())
            compose.onNodeWithContentDescription("Send").performClick()
            compose.waitForIdle()
            assertEquals(id, opened)
            assertEquals(listOf("conversation.new", "message.send"), bridge.types())
            assertTrue(model.outgoing.waiting(id))
        } finally {
            visible.value = false
            compose.waitForIdle()
            model.endFixture()
        }
    }
}
