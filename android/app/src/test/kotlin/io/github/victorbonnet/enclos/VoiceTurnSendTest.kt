package io.github.victorbonnet.enclos

import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.EmptyCoroutineContext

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

    @Test fun sending_the_catch_up_is_not_pickup_until_the_runtime_reports_answering() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val phone = FakeVoicePhone()
            model.voice.phone = phone
            assertNull(model.voice.start(c))
            assertEquals(1, bridge.ofType("message.send").size)
            assertTrue("the roster counts awaiting a reply", model.working(c.id))
            val main = shadowOf(Looper.getMainLooper())
            main.idleFor(VoiceSession.RING_LEAST_MS + 1_000, TimeUnit.MILLISECONDS)
            assertTrue(phone.rings)
            assertNull(model.voice.seconds)
            assertFalse(VoiceCue.Answered in phone.cues)

            val answering = JSONObject().put("kind", "answering").put("conversation", c.id)
            model.receive(c.host, message("agent.activity", "agent" to c.agent, "since" to 1, "doing" to JSONArray().put(answering)))
            Snapshot.sendApplyNotifications()
            main.idle()
            assertFalse(phone.rings)
            assertEquals(0L, model.voice.seconds)
            assertEquals(listOf(VoiceCue.Answered), phone.cues)
        }
    }

    @Test fun expiring_the_local_wait_does_not_answer_the_call() {
        withAgent(listOf("voice")) { model, c, _ ->
            val phone = FakeVoicePhone()
            model.voice.phone = phone
            assertNull(model.voice.start(c))
            val main = shadowOf(Looper.getMainLooper())
            // Even the expiry of the local wait and two idle checks cannot answer the call.
            main.idleFor(Awaiting().limit + 17_000, TimeUnit.MILLISECONDS)
            assertFalse(model.working(c.id))
            assertTrue(phone.rings)
            assertNull(model.voice.seconds)
            assertTrue(phone.cues.isEmpty())
        }
    }

    /**
     * Holds [bridge]'s upload lane ([BridgeConnection.fileUpload]): no frame of a message with
     * files leaves the phone until the latch returned is released.
     */
    private fun holdUploads(bridge: FakeBridge): CountDownLatch {
        val gate = CountDownLatch(1)
        val held = CountDownLatch(1)
        bridge.connection.fileUpload.dispatch(EmptyCoroutineContext, Runnable { held.countDown(); gate.await(5, TimeUnit.SECONDS) })
        assertTrue(held.await(5, TimeUnit.SECONDS))
        return gate
    }

    /** Waits until what was queued on [bridge]'s upload lane before now has run, or was skipped as cancelled. */
    private fun drainUploads(bridge: FakeBridge) {
        val done = CountDownLatch(1)
        bridge.connection.fileUpload.dispatch(EmptyCoroutineContext, Runnable { done.countDown() })
        assertTrue(done.await(5, TimeUnit.SECONDS))
    }

    /**
     * Voice mode open in [c], its upload lane held, and the person's first turn said: accepted
     * and handed to the connection (the sent cue, the call's clock), with nothing of it gone yet.
     */
    private fun firstTurnHeld(model: AppModel, c: Conversation, bridge: FakeBridge, phone: FakeVoicePhone): CountDownLatch {
        model.voice.phone = phone
        assertNull(model.voice.start(c))
        val gate = holdUploads(bridge)
        phone.say(1_600)
        assertTrue(model.outgoing.files.phase(FileKey(c.host, c.id)) is FilePhase.Sending)
        assertTrue("its begin has not left the phone", bridge.ofType("message.begin").isEmpty())
        assertEquals(listOf(VoiceCue.Sent), phone.cues)
        assertEquals("accepted for upload, the first turn takes the call", 0L, model.voice.seconds)
        assertFalse(phone.rings)
        return gate
    }

    @Test fun a_first_turn_whose_upload_fails_before_its_begin_leaves_does_not_take_the_call() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val key = FileKey(c.host, c.id)
            val phone = FakeVoicePhone()
            val gate = firstTurnHeld(model, c, bridge, phone)
            // The socket ends under the upload before its begin goes: the lane refuses the frame.
            bridge.connection.close("gone")
            gate.countDown()
            drainUploads(bridge)
            settle { Snapshot.sendApplyNotifications(); model.outgoing.files.phase(key) == FilePhase.Draft }
            assertTrue("nothing of the turn left the phone", bridge.ofType("message.begin").isEmpty() && bridge.ofType("message.part").isEmpty())
            assertEquals("said not to have reached the agent", listOf(VoiceCue.Sent, VoiceCue.Error), phone.cues)
            assertNull("the agent did not take the call", model.voice.seconds)
            assertTrue("the catch-up is still unanswered", phone.rings)
        }
    }

    @Test fun a_first_turn_cancelled_with_its_connection_before_its_begin_leaves_does_not_take_the_call() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val key = FileKey(c.host, c.id)
            val phone = FakeVoicePhone()
            val gate = firstTurnHeld(model, c, bridge, phone)
            // The app learns the connection ended: the upload is cancelled before its begin goes.
            AppModel::class.java.getDeclaredMethod("ended", Host::class.java, String::class.java)
                .apply { isAccessible = true }.invoke(model, fixtureHost(c.host), "gone")
            gate.countDown()
            drainUploads(bridge)
            settle { Snapshot.sendApplyNotifications(); model.outgoing.files.phase(key) == FilePhase.Draft }
            assertTrue("nothing of the turn left the phone", bridge.ofType("message.begin").isEmpty() && bridge.ofType("message.part").isEmpty())
            assertEquals(VoiceCue.Error, phone.cues.last())
            assertNull("the agent did not take the call", model.voice.seconds)
            assertTrue("it rings again", phone.rings)
        }
    }

    @Test fun a_first_turn_whose_upload_goes_keeps_the_call_without_the_runtimes_answer() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val key = FileKey(c.host, c.id)
            val phone = FakeVoicePhone()
            val gate = firstTurnHeld(model, c, bridge, phone)
            gate.countDown()
            settle { model.outgoing.files.phase(key) is FilePhase.AwaitingAck }
            val begin = bridge.ofType("message.begin").single()
            assertTrue(bridge.ofType("message.part").isNotEmpty())
            model.receive(c.host, message("ack", "of" to begin.getString("id")))
            settle { Snapshot.sendApplyNotifications(); model.outgoing.files.phase(key) == FilePhase.Draft }
            shadowOf(Looper.getMainLooper()).idleFor(3_000, TimeUnit.MILLISECONDS)
            assertEquals("the call counts from the turn's handoff", 3L, model.voice.seconds)
            assertFalse(phone.rings)
            // The bridge's receipt is not the runtime answering: no answered cue.
            assertEquals(listOf(VoiceCue.Sent), phone.cues)
        }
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

    @Test fun turns_name_their_voice_conversation_and_a_message_reads_it() {
        val voice = "4f1c2a90-7b1e-4c53-9d0a-2f6f0a6f1b11"
        withAgent(listOf("voice")) { model, c, bridge ->
            assertNotNull(model.sendSpokenText(c, "Catch me up.", voice))
            assertEquals(shape(fixture("from_device_message_send_voice")), shape(bridge.ofType("message.send").single()))
            assertNull(model.sendSpokenClip(c, wav(ShortArray(3 * 16_000)), voice))
            settle { model.outgoing.files.phase(FileKey(c.host, c.id)) is FilePhase.AwaitingAck }
            assertEquals(shape(fixture("from_device_message_begin_voice")), shape(bridge.ofType("message.begin").single()))
        }
        assertEquals(VoiceRef(voice, summary = true), lineIn(fixture("to_device_message_voice_summary")).voice)
        assertNull("one the app cannot read shows in its conversation",
            lineIn(fixture("to_device_message_voice_summary").put("voice", JSONObject().put("id", ""))).voice)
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

    @Test fun what_was_heard_said_again_changes_nothing_and_a_message_sent_again_brings_it() {
        withAgent(listOf("voice")) { model, c, _ ->
            val stored = fixture("to_device_message_spoken").put("conversation", c.id).put("agent", c.agent)
            model.receive(c.host, JSONObject(stored.toString()).apply { remove("heard") })
            assertNull(model.lines.getValue(c.id).single().heard)
            // The `message.heard` was missed (the phone was away): the message comes again at a sync, with it.
            model.receive(c.host, stored)
            assertEquals("What is the weather in Paris?", model.lines.getValue(c.id).single().heard)
            // The same words again, either way: nothing is written or told twice.
            val kept = model.lines.getValue(c.id)
            model.receive(c.host, fixture("to_device_message_heard").put("conversation", c.id))
            model.receive(c.host, stored)
            assertSame(kept, model.lines.getValue(c.id))
        }
    }

    @Test fun a_turn_said_in_voice_mode_is_known_by_the_bridges_stored_frame_and_another_devices_is_not() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val phone = FakeVoicePhone()
            model.voice.phone = phone
            assertNull(model.voice.start(c))
            phone.say(1_600)
            settle { model.outgoing.files.phase(FileKey(c.host, c.id)) is FilePhase.AwaitingAck }
            val id = bridge.ofType("message.begin").single().getString("id")
            val size = wav(ShortArray(1_600)).size
            fun echo(seq: Long) = fixture("to_device_message_spoken").put("conversation", c.id).put("agent", c.agent)
                .put("id", "m-$seq").put("seq", seq).apply {
                    remove("heard")
                    getJSONArray("attachments").getJSONObject(0).put("size", size).put("id", java.util.UUID.randomUUID().toString())
                }
            fun stored(of: String, seq: Long) = fixture("to_device_message_stored").put("of", of).put("conversation", c.id).put("seq", seq)
            // Spoken on another device meanwhile, a clip of the same length, and its message comes
            // first: its "stop" ends nothing here.
            model.receive(c.host, echo(60))
            model.receive(c.host, message("message.heard", "conversation" to c.id, "seq" to 60, "text" to "stop"))
            assertEquals(ConversationKey(c.host, c.id), model.voice.active)
            assertNull(model.voice.state.heard)
            // This phone's clip: the bridge says where it stored it, then its message and its receipt.
            model.receive(c.host, stored(id, 61))
            model.receive(c.host, echo(61))
            model.receive(c.host, message("ack", "of" to id))
            assertEquals(ConversationKey(c.host, c.id), model.voice.active)
            model.receive(c.host, message("message.heard", "conversation" to c.id, "seq" to 61, "text" to "Stop."))
            assertNull("the person said so", model.voice.active)
            assertTrue("both are kept as the person's spoken messages", model.lines.getValue(c.id).filter { it.from != "agent" }.all { it.spoken })
        }
    }

    @Test fun the_stored_frame_after_its_message_still_makes_the_turn_this_phones() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val phone = FakeVoicePhone()
            model.voice.phone = phone
            assertNull(model.voice.start(c))
            phone.say(1_600)
            settle { model.outgoing.files.phase(FileKey(c.host, c.id)) is FilePhase.AwaitingAck }
            val id = bridge.ofType("message.begin").single().getString("id")
            val echo = fixture("to_device_message_spoken").put("conversation", c.id).put("agent", c.agent).put("seq", 61).put("heard", "Stop.")
            model.receive(c.host, echo)
            assertEquals("not known to be said here yet", ConversationKey(c.host, c.id), model.voice.active)
            // One about a frame this phone did not send says nothing of it.
            model.receive(c.host, fixture("to_device_message_stored").put("of", "another-frame").put("conversation", c.id).put("seq", 61))
            assertEquals(ConversationKey(c.host, c.id), model.voice.active)
            model.receive(c.host, fixture("to_device_message_stored").put("of", id).put("conversation", c.id).put("seq", 61))
            assertNull(model.voice.active)
        }
    }

    @Test fun the_stored_fixture_is_a_type_the_app_knows() {
        val stored = fixture("to_device_message_stored")
        assertTrue(stored.getString("type") in BRIDGE_TYPES)
        assertTrue("left out with its conversation's other frames", stored.getString("type") in conversationScoped)
        assertEquals(fixture("from_device_message_begin_spoken").getString("id"), stored.getString("of"))
        assertEquals(fixture("to_device_message_spoken").getLong("seq"), stored.getLong("seq"))
    }

    @Test fun a_clip_the_bridge_refuses_as_unsupported_ends_voice_mode_with_the_agent_still_listed_with_voice() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val phone = FakeVoicePhone()
            model.voice.phone = phone
            val held = model.outgoing.files.budget.used()
            assertNull(model.voice.start(c))
            phone.say(1_600)
            settle { model.outgoing.files.phase(FileKey(c.host, c.id)) is FilePhase.AwaitingAck }
            val id = bridge.ofType("message.begin").single().getString("id")
            // No new list of agents came, and no new connection: the bridge's refusal alone says it.
            assertTrue(model.offersVoice(c))
            model.receive(c.host, message("error", "of" to id, "code" to "unsupported", "message" to "this agent takes no spoken turn"))
            assertNull(model.voice.active)
            assertFalse("the microphone is closed", phone.listening)
            assertFalse("the service is stopped", phone.kept)
            assertEquals(VoiceEnded(ConversationKey(c.host, c.id), VoiceSession.AGENT_TAKES_NONE), model.voice.ended)
            assertEquals("the clip is not left for the composer", FilePhase.Draft, model.outgoing.files.phase(FileKey(c.host, c.id)))
            settle { model.outgoing.files.budget.used() == held }
        }
    }

    @Test fun voice_mode_asks_for_the_agents_again_and_a_list_without_voice_ends_it() {
        withAgent(listOf("voice")) { model, c, bridge ->
            val phone = FakeVoicePhone()
            model.voice.phone = phone
            assertNull(model.voice.start(c))
            val before = bridge.ofType("agents").size
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(9, java.util.concurrent.TimeUnit.SECONDS)
            assertEquals("asked at the periodic check", before + 1, bridge.ofType("agents").size)
            model.receive(c.host, message("agents.list").put("agents", org.json.JSONArray().put(
                JSONObject().put("agent", "box/agent").put("runtime", "hermes").put("capabilities", org.json.JSONArray(listOf("typing"))))))
            assertNull(model.voice.active)
            assertFalse(phone.listening || phone.kept)
        }
    }

    @Test fun voice_mode_ending_off_the_screen_closes_the_connection_it_kept_only_with_push_on() {
        fun ended(push: Boolean, onScreen: Boolean): Int {
            var closes = -1
            withAgent(listOf("voice")) { model, c, bridge ->
                model.voice.phone = FakeVoicePhone()
                model.pushOn = { push }
                assertNull(model.voice.start(c))
                if (onScreen) model.foreground() else model.background()
                assertEquals("voice mode's host stays connected", 0, bridge.closes.get())
                model.voice.stop()
                closes = bridge.closes.get()
            }
            return closes
        }
        assertEquals("so that the host pushes to this phone again", 1, ended(push = true, onScreen = false))
        assertEquals("on screen, it stays", 0, ended(push = true, onScreen = true))
        assertEquals("without push, it stays while the phone lets it", 0, ended(push = false, onScreen = false))
    }

    @Test fun an_agent_listed_without_voice_ends_voice_mode_and_its_conversation_says_why_until_left() {
        withAgent(listOf("voice")) { model, c, _ ->
            val phone = FakeVoicePhone()
            model.voice.phone = phone
            assertNull(model.voice.start(c))
            fun listed(vararg capabilities: String) = message("agents.list").put("agents", org.json.JSONArray().put(
                JSONObject().put("agent", "box/agent").put("runtime", "hermes").put("capabilities", org.json.JSONArray(capabilities.toList()))))
            model.receive(c.host, listed("voice", "typing"))
            assertEquals(ConversationKey(c.host, c.id), model.voice.active)
            model.receive(c.host, listed("typing"))
            assertNull(model.voice.active)
            assertFalse(phone.listening)
            assertEquals(VoiceEnded(ConversationKey(c.host, c.id), VoiceSession.AGENT_TAKES_NONE), model.voice.ended)
            model.left(c.id)
            assertNull(model.voice.ended)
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
