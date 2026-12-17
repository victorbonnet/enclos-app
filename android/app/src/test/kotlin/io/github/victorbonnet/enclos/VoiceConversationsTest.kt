package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** What a chat shows of its voice conversations, and when the agent is asked to sum one up. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VoiceConversationsTest {
    private val clip = Attachment("clip", VOICE_MIME, VOICE_NAME, 3_000)
    private val audio = Attachment("audio", "audio/mpeg", "reply.mp3", 3_000)
    private fun typed(seq: Long, text: String) = Line(seq, "person", text, "message", seq * 60)
    private fun catchUp(seq: Long, voice: String = "v1") = Line(seq, "person", "Catch me up.", "message", seq * 60, spoken = true, voice = VoiceRef(voice))
    private fun turn(seq: Long, heard: String?, voice: String = "v1") =
        Line(seq, "person", "", "message", seq * 60, attachments = listOf(clip), spoken = true, heard = heard, voice = VoiceRef(voice))
    private fun answer(seq: Long, text: String, voice: String = "v1") =
        Line(seq, "agent", text, "reply", seq * 60, attachments = listOf(audio), spoken = true, voice = VoiceRef(voice))
    private fun request(seq: Long) = Line(seq, "person", "Sum it up.", "message", seq * 60, voice = VoiceRef("v1", summary = true))
    private fun summary(seq: Long, text: String) = Line(seq, "agent", text, "reply", seq * 60, voice = VoiceRef("v1", summary = true))

    private val talk = listOf(typed(1, "Hello"), catchUp(2), answer(3, "Nothing new."), turn(4, "Ship it."), answer(5, "Shipping."))

    @Test fun a_chat_shows_a_voice_conversation_as_one_line_where_it_ended() {
        val shown = chatLines(talk + typed(6, "Thanks"))
        assertEquals(listOf("Hello", "Voice conversation", "Thanks"), shown.map { it.text })
        assertTrue(shown[1].voiceLine)
        assertEquals(Drawn.Voice, drawnAs(shown[1]))
        val summed = chatLines(talk + request(6) + summary(7, "You agreed to ship."))
        assertEquals(listOf("Hello", "You agreed to ship."), summed.map { it.text })
        assertEquals("nothing spoken: the very same lines", listOf(talk[0]), chatLines(listOf(talk[0])))
    }

    @Test fun two_voice_conversations_are_two_lines() {
        val shown = chatLines(talk + catchUp(6, "v2") + answer(7, "Still nothing.", "v2"))
        assertEquals(listOf(null, "v1", "v2"), shown.map { it.voice?.id })
    }

    @Test fun what_waits_for_the_person_stays_in_the_chat() {
        val question = Line(6, "agent", "Which one?", "question", 360, question = "q1", voice = VoiceRef("v1"))
        val held = Line(7, "agent", "Held.", "notify", 420, heldTask = "t1", voice = VoiceRef("v1"))
        assertEquals(listOf("Hello", "Voice conversation", "Which one?", "Held."), chatLines(talk + question + held).map { it.text })
        assertEquals(2, unreadAmong(talk + question + held, 0))
    }

    @Test fun only_the_summary_is_unread_and_previewed() {
        assertEquals(0, unreadAmong(talk, 0))
        assertEquals("Voice conversation", previewOf(talk)?.text)
        val summed = talk + request(6) + summary(7, "You agreed to ship.")
        assertEquals(1, unreadAmong(summed, 0))
        assertEquals("You agreed to ship.", previewOf(summed)?.text)
    }

    @Test fun all_of_it_is_what_was_said_without_the_apps_own_requests() {
        val silent = answer(8, "").copy(time = 480)
        val all = voiceTalks(talk + request(6) + summary(7, "You agreed to ship.") + silent).getValue("v1")
        assertEquals(listOf("Nothing new.", "Ship it.", "Shipping."), all.said.map { it.shownText })
        assertEquals("You agreed to ship.", all.summary)
        assertTrue(all.asked)
        assertEquals("from its first message to its last, the summary aside", "6 min", all.length)
        assertEquals("Ship it.", all.firstWords)
        assertEquals("under a minute", voiceTalks(listOf(catchUp(2))).getValue("v1").length)
    }

    @Test fun something_was_said_when_words_were_heard_or_a_turn_was_answered() {
        val stop = listOf("stop")
        fun said(vararg lines: Line) = voiceTalks(lines.toList()).getValue("v1").spokenTo(stop)
        assertFalse("the catch-up alone", said(catchUp(1), answer(2, "Nothing new.")))
        assertFalse("the word that ends it", said(catchUp(1), turn(2, "Stop."), answer(3, "Bye.")))
        assertTrue(said(catchUp(1), turn(2, "Ship it.")))
        assertFalse("not heard, nor answered", said(catchUp(1), turn(2, null)))
        assertTrue("a runtime that does not say what it heard", said(turn(2, null), answer(3, "Shipping.")))
    }

    // ---------- Asking for the summary ----------

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val saved = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("test", Context.MODE_PRIVATE)
    private val key = ConversationKey("h", "c1")
    private var clock = 1_000_000L

    private inner class Host : SummaryHost {
        var free by mutableStateOf(false)
        var lines = talk
        var goes = true
        val asked = mutableListOf<String>()
        override val stopWords = listOf("stop")
        override fun free(key: ConversationKey) = free
        override fun lines(conversation: String) = lines
        override fun ask(key: ConversationKey, voice: String): Boolean { if (goes) asked += voice; return goes }
    }
    private val host = Host()
    private fun summaries() = VoiceSummaries(scope, host, saved) { clock }

    @After fun end() = scope.cancel()

    private fun pass(ms: Long) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    }

    @Test fun the_summary_is_asked_for_once_and_only_when_the_agent_stays_idle() {
        val summaries = summaries()
        summaries.opened(key, "v1")
        pass(60_000)
        assertEquals("the agent works, or the person still talks", emptyList<String>(), host.asked)
        host.free = true
        pass(1_000)
        host.free = false
        pass(10_000)
        assertEquals("idle for a moment only", emptyList<String>(), host.asked)
        host.free = true
        pass(4_000)
        assertEquals(listOf("v1"), host.asked)
        assertFalse(summaries.owes("v1"))
        host.free = false
        pass(1_000)
        host.free = true
        pass(10_000)
        assertEquals(listOf("v1"), host.asked)
    }

    @Test fun a_voice_conversation_with_nothing_said_is_not_summed_up_until_a_sync_brings_more() {
        host.lines = talk.take(3)
        host.free = true
        val summaries = summaries()
        summaries.opened(key, "v1")
        pass(10_000)
        assertEquals(emptyList<String>(), host.asked)
        host.lines = talk
        summaries.synced()
        pass(4_000)
        assertEquals(listOf("v1"), host.asked)
    }

    @Test fun what_is_owed_outlives_the_app_for_a_day() {
        summaries().opened(key, "v1")
        assertTrue(summaries().owes("v1"))
        clock += 25 * 60 * 60 * 1000L
        assertFalse(summaries().owes("v1"))
    }

    @Test fun one_asked_for_already_or_not_gone_is_handled() {
        host.free = true
        host.goes = false
        val summaries = summaries()
        summaries.opened(key, "v1")
        pass(4_000)
        assertTrue("not handed to the connection: still owed", summaries.owes("v1"))
        host.lines = talk + request(6)
        summaries.synced()
        pass(4_000)
        assertFalse("the bridge has the request", summaries.owes("v1"))
        assertEquals(emptyList<String>(), host.asked)
    }

    @Test fun the_request_goes_as_the_protocol_has_it_and_its_refusal_is_said_nowhere() {
        val model = fixtureModel()
        val bridge = FakeBridge()
        try {
            val agent = Agent("fixture-host", "box/agent", "hermes", listOf("voice"))
            model.agents.add(agent)
            val c = model.newConversation(agent).let { id -> model.conversations.single { it.id == id } }
            bridge.attach(model, c.host)
            model.field<MutableMap<String, Set<String>>>("hostCapabilities")[c.host] = setOf("message.begin", VOICE_CONVERSATIONS)
            model.voice.phone = FakeVoicePhone()
            assertNull(model.voice.start(c))
            val voice = bridge.ofType("message.send").single().getJSONObject("voice").getString("id")
            model.voice.stop()
            fun bridgeSays(line: Pair<Long, JSONObject>) = model.receive(c.host, line.second.put("conversation", c.id).put("agent", c.agent).put("seq", line.first))
            val named = JSONObject().put("id", voice)
            bridgeSays(60L to fixture("to_device_message_spoken").put("heard", "Ship it.").put("voice", named))
            bridgeSays(61L to fixture("to_device_message_voice_summary").put("text", "Shipping.").put("voice", named))
            pass(10_000)
            val asked = bridge.ofType("message.send").last()
            assertEquals(JSONObject(named.toString()).put("summary", true).toString(), asked.getJSONObject("voice").toString())
            assertFalse(asked.has("spoken"))
            assertEquals(fixture("from_device_message_send_voice_summary").keySet(), asked.keySet())
            model.receive(c.host, message("error", "of" to asked.getString("id"), "code" to "agent_unavailable", "message" to "the agent is not connected"))
            assertNull(model.said[c.host])
            assertNull(model.unsent[c.id])
        } finally {
            model.outgoing.clear()
            model.endFixture()
        }
    }

    private fun fixture(name: String) = JSONObject(javaClass.getResource("/protocol/$name.json")!!.readText())
    private fun JSONObject.keySet() = keys().asSequence().toSet()
}
