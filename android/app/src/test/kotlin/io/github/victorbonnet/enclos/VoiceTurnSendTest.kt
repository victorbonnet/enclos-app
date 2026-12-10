package io.github.victorbonnet.enclos

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A spoken turn on the device leg, against enclos's fixtures (enclos
 * `docs/protocol.md`, Spoken turns): what the app sends, on the path of a
 * message with files, and what it reads back (JVM, Robolectric).
 */
@RunWith(RobolectricTestRunner::class)
class VoiceTurnSendTest {
    private fun fixture(name: String) = JSONObject(javaClass.getResource("/protocol/$name.json")!!.readText())

    private fun withAgent(capabilities: List<String>, body: (AppModel, Conversation, FakeBridge) -> Unit) {
        val model = fixtureModel()
        val bridge = FakeBridge()
        try {
            val agent = Agent("fixture-host", "box/agent", "hermes", capabilities)
            model.agents.add(agent)
            val id = model.newConversation(agent)
            val c = model.conversations.single { it.id == id }
            bridge.attach(model, c.host)
            body(model, c, bridge)
        } finally {
            model.outgoing.clear()
            model.endFixture()
        }
    }

    /** [sent] without what differs each time: its id and its conversation's. */
    private fun shape(sent: JSONObject): Map<String, String> =
        sent.keys().asSequence().filter { it != "id" && it != "conversation" }.associateWith { sent.get(it).toString() }

    @Test fun the_fixtures_messages_read_as_spoken_lines() {
        val turn = lineIn(fixture("to_device_message_spoken"))
        assertTrue(turn.spoken)
        assertEquals("What is the weather in Paris?", turn.heard)
        assertEquals("What is the weather in Paris?", turn.shownText)
        assertEquals("audio/wav", turn.attachments.single().mime)
        assertTrue(turn.shownAttachments.isEmpty())
        val typed = lineIn(fixture("to_device_message_task_event"))
        assertFalse(typed.spoken)
        assertNull(typed.heard)
        assertNull("not text, or no words: nothing heard", heardIn(3) ?: heardIn("  ") ?: heardIn(null))
    }

    @Test fun voice_is_offered_only_with_the_agents_capability() {
        withAgent(listOf("incoming_files")) { model, c, _ ->
            assertFalse(model.offersVoice(c))
            assertNull(model.sendSpokenText(c, "Catch me up."))
            val held = model.outgoing.files.budget.used()
            assertEquals("Voice is unavailable for this agent.", model.sendSpokenClip(c, wav(ShortArray(160))))
            assertEquals("its bytes are released", held, model.outgoing.files.budget.used())
            assertEquals(FilePhase.Draft, model.outgoing.files.phase(FileKey(c.host, c.id)))
        }
        withAgent(listOf("voice")) { model, c, _ -> assertTrue("without taking other files", model.offersVoice(c)) }
    }

    @Test fun the_catch_up_goes_as_spoken_words_and_starts_the_conversation() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val id = model.sendSpokenText(c, "Catch me up.")
            assertNotNull(id)
            assertEquals(listOf("conversation.new", "message.send"), bridge.types())
            val sent = bridge.ofType("message.send").single()
            assertEquals(id, sent.getString("id"))
            assertEquals(shape(fixture("from_device_message_send_spoken")), shape(sent))
            assertTrue("the agent shows at work", model.working(c.id))
            assertNull("it is put in no field", model.unsent[c.id])
            // Refused: nothing of it goes into the person's field, and nothing will answer it.
            model.receive(c.host, message("error", "of" to id, "code" to "agent_unavailable", "message" to "the agent is not connected"))
            assertNull(model.unsent[c.id])
            assertFalse(model.working(c.id))
        }
    }

    @Test fun a_typed_message_is_never_marked_spoken() {
        val c = Conversation("h", "box/agent", "c-42")
        assertFalse(firstSent(c, false, "hello").single().fields.any { it.first == "spoken" })
        assertEquals(listOf("conversation" to "c-42", "text" to "Catch me up.", "spoken" to true), firstSent(c, false, "Catch me up.", spoken = true).single().fields)
    }

    @Test fun a_voice_clip_goes_as_one_file_of_a_spoken_message_and_its_receipt_settles_it() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val key = FileKey(c.host, c.id)
            model.outgoing.write(c.id, "a draft the person was typing")
            val clip = wav(ShortArray(3 * 16_000))
            val held = model.outgoing.files.budget.used()
            assertNull(model.sendSpokenClip(c, clip))
            settle { model.outgoing.files.phase(key) is FilePhase.AwaitingAck }
            val begin = bridge.ofType("message.begin").single()
            assertEquals(shape(fixture("from_device_message_begin_spoken")), shape(begin))
            val parts = bridge.ofType("message.part")
            assertEquals(partCount(listOf(SendFile(VOICE_NAME, VOICE_MIME, clip))), parts.size)
            assertTrue(parts.all { it.getString("message") == begin.getString("id") && it.getInt("file") == 0 })
            assertEquals("the person's draft is theirs", "a draft the person was typing", model.unsent[c.id])
            assertTrue("the agent shows at work", model.working(c.id))
            assertEquals("one message with files goes at a time", "Wait for the current message.", model.sendSpokenClip(c, clip))
            model.receive(c.host, message("ack", "of" to begin.getString("id")))
            assertEquals(FilePhase.Draft, model.outgoing.files.phase(key))
            settle { model.outgoing.files.budget.used() == held }
        }
    }

    @Test fun a_refused_clip_is_final_and_voice_mode_may_drop_it() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val key = FileKey(c.host, c.id)
            val held = model.outgoing.files.budget.used()
            assertNull(model.sendSpokenClip(c, wav(ShortArray(1_600))))
            settle { model.outgoing.files.phase(key) is FilePhase.AwaitingAck }
            val id = bridge.ofType("message.begin").single().getString("id")
            model.receive(c.host, message("error", "of" to id, "code" to "unsupported", "message" to "this agent takes no spoken turn"))
            assertTrue(model.outgoing.files.phase(key) is FilePhase.Failed)
            assertFalse("nothing will answer it", model.working(c.id))
            model.outgoing.files.dismissSpoken(key, "another-id")
            assertTrue(model.outgoing.files.phase(key) is FilePhase.Failed)
            model.outgoing.files.dismissSpoken(key, id)
            assertEquals(FilePhase.Draft, model.outgoing.files.phase(key))
            settle { model.outgoing.files.budget.used() == held }
        }
    }

    @Test fun a_clip_of_unknown_delivery_is_retried_as_the_same_spoken_message() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val key = FileKey(c.host, c.id)
            assertNull(model.sendSpokenClip(c, wav(ShortArray(1_600))))
            settle { model.outgoing.files.phase(key) is FilePhase.AwaitingAck }
            val id = bridge.ofType("message.begin").single().getString("id")
            model.receive(c.host, message("error", "of" to id, "code" to "internal", "message" to "try again"))
            assertTrue(model.outgoing.files.phase(key) is FilePhase.Unknown)
            assertNull(model.retryFiles(c))
            settle { model.outgoing.files.phase(key) is FilePhase.AwaitingAck }
            val again = bridge.ofType("message.begin")
            assertEquals(listOf(id, id), again.map { it.getString("id") })
            assertTrue("still spoken", again.last().getBoolean("spoken"))
            model.receive(c.host, message("ack", "of" to id))
        }
    }

    @Test fun a_voice_clip_never_takes_the_persons_draft_files_with_it() {
        val budget = PreparedBudget(1_000)
        val files = SendingFiles(budget)
        val key = FileKey("h", "c")
        files.drafted(key, SendFile("notes.txt", "text/plain", byteArrayOf(1, 2)), budget = budget)
        assertTrue(budget.reserve(4))
        val send = files.beginSpoken(key, SendFile(VOICE_NAME, VOICE_MIME, byteArrayOf(1, 2, 3, 4)))!!
        assertTrue(send.spoken)
        assertEquals(listOf(VOICE_NAME), send.files.map { it.name })
        assertEquals(listOf("notes.txt"), files.draft(key).map { it.name })
        assertNull("one operation at a time", files.beginSpoken(key, SendFile(VOICE_NAME, VOICE_MIME, byteArrayOf(9))))
        files.dismissSpoken(key, send.id)
        assertEquals(2L, budget.used())
        assertEquals(listOf("notes.txt"), files.draft(key).map { it.name })
        // An ordinary message with files is not voice mode's to drop.
        val typed = files.begin(key, "see attached")!!
        files.dismissSpoken(key, typed.id)
        assertTrue(files.phase(key) is FilePhase.Sending)
    }

    @Test fun what_was_heard_becomes_the_spoken_messages_words() {
        withAgent(listOf("voice")) { model, c, _ ->
            val stored = fixture("to_device_message_spoken").put("conversation", c.id).put("agent", c.agent)
            stored.remove("heard")
            model.receive(c.host, stored)
            assertEquals(SPOKEN_PLACEHOLDER, model.lines.getValue(c.id).single().shownText)
            val heard = fixture("to_device_message_heard").put("conversation", c.id)
            model.receive(c.host, heard)
            assertEquals("What is the weather in Paris?", model.lines.getValue(c.id).single().heard)
            // One for a message that is not spoken, or not here, changes nothing.
            model.receive(c.host, message("message", "conversation" to c.id, "agent" to c.agent, "from" to "agent", "text" to "typed", "kind" to "reply", "seq" to 45, "time" to 1))
            model.receive(c.host, JSONObject(heard.toString()).put("seq", 45).put("text", "not heard"))
            model.receive(c.host, JSONObject(heard.toString()).put("seq", 99))
            assertEquals(listOf("What is the weather in Paris?", null), model.lines.getValue(c.id).map { it.heard })
        }
    }

    @Test fun an_agents_spoken_message_without_words_is_kept_but_never_unread_or_previewed() {
        withAgent(listOf("voice")) { model, c, _ ->
            fun reply(seq: Long, text: String, spoken: Boolean) = message("message", "conversation" to c.id, "agent" to c.agent, "from" to "agent", "text" to text, "kind" to "reply", "seq" to seq, "time" to seq)
                .apply { if (spoken) put("spoken", true).put("attachments", org.json.JSONArray().put(JSONObject().put("id", "0f8fad5b-d9cb-469f-a165-70867728950e").put("mime", "audio/ogg").put("name", "reply.ogg").put("size", 9))) }
            model.receive(c.host, reply(50, "It is sunny.", spoken = false))
            model.receive(c.host, reply(51, "", spoken = true))
            val lines = model.lines.getValue(c.id)
            assertEquals(2, lines.size)
            assertEquals("It is sunny.", previewOf(lines)!!.text)
            assertEquals(1, unreadAmong(lines, 0))
        }
    }
}
