package io.github.victorbonnet.enclos

import android.media.AudioManager
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onCompletion
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.TimeUnit

/** A phone with no audio: what voice mode asked of it, and its microphone and player driven by the test. */
internal class FakeVoicePhone : VoicePhone {
    override val catchUp = "Catch me up."
    override val stopWords = listOf("stop")
    var granted = true
    var keptOn = 0
    /** Whether the service that keeps voice mode on runs. */
    var kept = false
    var listening = false
    val cues = mutableListOf<VoiceCue>()
    /** Every file asked to play, in order; the one playing now, and what to tell when it ends. */
    val played = mutableListOf<File>()
    var playing: File? = null
    private var done: ((Boolean) -> Unit)? = null
    /** Files the player refuses as it is asked, as one it cannot decode. */
    val unplayable = mutableSetOf<File>()
    private var onEvent: ((TurnEvent) -> Unit)? = null
    private var onFailed: (() -> Unit)? = null
    override val audioHeld = MutableStateFlow(false)

    override fun microphoneGranted() = granted
    override fun keepOn(agent: String, stop: () -> Unit): Boolean { keptOn++; kept = true; return true }
    override fun letGo() { kept = false }
    override fun listen(onEvent: (TurnEvent) -> Unit, onFailed: () -> Unit) {
        listening = true
        this.onEvent = onEvent
        this.onFailed = onFailed
    }
    override fun stopListening() { listening = false }
    override fun play(file: File, done: (played: Boolean) -> Unit) {
        played += file
        if (file in unplayable) return done(false)
        playing = file
        this.done = done
    }
    override fun stopPlaying() { playing = null; done = null }
    override fun cue(cue: VoiceCue) { cues += cue }
    /** Whether it rings, and how many times it was asked to start. */
    var rings = false
    var rang = 0
    override fun ring(on: Boolean) { if (on && !rings) rang++; rings = on }

    /** The person says a turn of [samples] samples. */
    fun say(samples: Int) {
        onEvent!!(TurnEvent.Started)
        onEvent!!(TurnEvent.Turn(ShortArray(samples)))
    }
    /** A sound starts, and turns out to be no turn. */
    fun hear() = onEvent!!(TurnEvent.Started)
    fun drop() = onEvent!!(TurnEvent.Dropped)
    fun microphoneFails() = onFailed!!()
    /** Another app takes the audio (a call), or gives it back. */
    fun call(on: Boolean) { audioHeld.value = on }
    /** What plays reaches its end; the callback it returns is that reply's, to call again late. */
    fun finish(): (Boolean) -> Unit {
        val ended = done!!
        playing = null
        done = null
        ended(true)
        return ended
    }
}

/** Voice mode on the phone, with a phone and an app that are the test's (JVM, Robolectric for the main looper). */
@RunWith(RobolectricTestRunner::class)
class VoiceSessionTest {
    private class Host : VoiceHost {
        val conversations = mutableStateListOf<Conversation>()
        var offers = true
        var connected = true
        var busy by mutableStateOf(false)
        var phase by mutableStateOf<FilePhase>(FilePhase.Draft)
        val files = mutableStateMapOf<String, FileState>()
        val texts = mutableListOf<String>()
        val clips = mutableListOf<ByteArray>()
        val dismissed = mutableListOf<String>()
        val closed = mutableListOf<String>()
        /** The hosts asked for their agents again. */
        val asked = mutableListOf<String>()
        var waits by mutableStateOf(0)

        override fun conversation(key: ConversationKey) = conversations.firstOrNull { it.host == key.host && it.id == key.id }
        override fun offersVoice(c: Conversation) = offers
        override fun connected(host: String) = connected
        override fun busy(host: String) = busy
        override fun closed(host: String) { closed += host }
        /** The voice conversations opened, and the one each text and clip sent named. */
        var keepsVoice = true
        val opened = mutableListOf<String>()
        val named = mutableListOf<String?>()
        override fun opened(c: Conversation): String? = if (keepsVoice) "voice-${opened.size + 1}".also { opened += it } else null
        /** Whether the host's connection takes the spoken words sent (the catch-up asked for). */
        var takesText = true
        override fun sendText(c: Conversation, text: String, voice: String?): String? {
            if (!takesText) return null
            texts += text
            named += voice
            return "text-${texts.size}"
        }
        override fun sendClip(c: Conversation, wav: ByteArray, voice: String?): String? {
            // As [SendingFiles]: one message with files at a time, on the host and in the conversation.
            if (busy) return "Wait for the current message."
            if (phase != FilePhase.Draft) return VoiceSession.FILE_MESSAGE_FIRST
            clips += wav
            named += voice
            phase = FilePhase.Sending(FileSend("clip-${clips.size}", c.host, c.id, "", listOf(SendFile(VOICE_NAME, VOICE_MIME, wav)), spoken = true), 0)
            return null
        }
        override fun clip(c: Conversation) = phase
        override fun dismissClip(c: Conversation, id: String) {
            dismissed += id
            if (phase.operation() == id) phase = FilePhase.Draft
        }
        override fun fetch(host: String, audio: Attachment) {}
        override fun file(host: String, id: String) = files[id]
        override fun askAgents(host: String) { asked += host }
        var works by mutableStateOf(false)
        override fun working(conversation: String) = works
        override fun runtimeWorking(conversation: String) = works
        override fun waiting(c: Conversation) = waits
        override fun agentLabel(c: Conversation) = "Ada"

        /** The bridge's receipt for the clip going. */
        fun receipt() { phase = FilePhase.Draft }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val host = Host()
    private val phone = FakeVoicePhone()
    private val session = VoiceSession(scope, host, phone, clock = { now })
    private var now = 1_000L
    private val c = Conversation("h", "box/agent", "c-1").also { host.conversations += it }
    private val key = ConversationKey("h", "c-1")
    private var seq = 10L

    @After fun end() {
        session.close()
        scope.cancel()
    }

    /** What changed is told to who watches it, and what waits on the main looper runs. */
    private fun idle() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun reply(text: String, name: String): Line {
        val audio = Attachment(name, "audio/mpeg", "$name.mp3", 2_000)
        host.files[name] = FileState.Ready(File("/replies/$name.mp3"))
        return Line(++seq, "agent", text, "reply", 0, attachments = listOf(audio), spoken = true)
    }
    private fun receive(line: Line) = session.received("h", "c-1", line)
    private fun file(name: String) = File("/replies/$name.mp3")

    /** The person's spoken message as the bridge stored it, with a clip of [samples] samples. */
    private fun stored(samples: Int, heard: String? = null) =
        Line(++seq, "person", "", "message", 0, attachments = listOf(Attachment("clip-$seq", VOICE_MIME, VOICE_NAME, 44L + samples * 2)), spoken = true, heard = heard)

    @Test fun the_call_rings_until_the_agent_takes_it() {
        assertNull(session.start(c))
        assertTrue("it rings as it opens", phone.rings)
        // Seen at work on what was asked: on the line, long before its first words.
        host.works = true
        shadowOf(Looper.getMainLooper()).idleFor(VoiceSession.RING_LEAST_MS, TimeUnit.MILLISECONDS)
        idle()
        assertFalse(phone.rings)
        assertEquals(listOf(VoiceCue.Answered), phone.cues)
        now += 3_000
        assertEquals("the call lasts from then", 3L, session.seconds)
        receive(reply("Nothing new.", "catch-up"))
        assertEquals("its first words change neither", listOf(VoiceCue.Answered), phone.cues)
        assertEquals(1, phone.rang)
    }

    @Test fun an_agent_already_at_work_still_rings_once() {
        host.works = true
        assertNull(session.start(c))
        idle()
        assertTrue(phone.rings)
        assertNull(session.seconds)
        shadowOf(Looper.getMainLooper()).idleFor(VoiceSession.RING_LEAST_MS, TimeUnit.MILLISECONDS)
        idle()
        assertFalse(phone.rings)
    }

    @Test fun the_ring_stops_while_the_person_speaks_and_for_good_at_the_first_answer() {
        assertNull(session.start(c))
        phone.hear()
        assertFalse("nothing rings over the person", phone.rings)
        phone.drop()
        assertTrue("that was no turn: it still calls", phone.rings)
        receive(reply("Nothing new.", "catch-up"))
        assertFalse(phone.rings)
        assertFalse("its voice says it answered", VoiceCue.Answered in phone.cues)
    }

    @Test fun a_muted_call_still_observes_android_call_mode_until_it_ends() {
        val app = RuntimeEnvironment.getApplication()
        val manager = checkNotNull(app.getSystemService(AudioManager::class.java))
        var observationEnded = false
        session.phone = object : VoicePhone by phone {
            override val audioHeld = AndroidVoicePhone(app).audioHeld.onCompletion { observationEnded = true }
        }
        fun mode(value: Int) {
            manager.mode = value
            shadowOf(Looper.getMainLooper()).idleFor(600, TimeUnit.MILLISECONDS)
        }
        assertNull(session.start(c))
        session.mute(true)
        assertTrue(phone.rings)
        assertFalse(phone.listening)
        mode(AudioManager.MODE_IN_COMMUNICATION)
        assertTrue(session.state.paused)
        assertFalse(phone.rings)
        mode(AudioManager.MODE_NORMAL)
        assertTrue(phone.rings)
        assertTrue(session.muted)
        assertFalse(phone.listening)
        mode(AudioManager.MODE_IN_CALL)
        assertFalse(phone.rings)
        session.stop()
        mode(AudioManager.MODE_NORMAL)
        assertFalse(phone.rings)
        assertEquals(2, phone.rang)
        assertTrue(observationEnded)
    }

    @Test fun the_persons_first_turn_starts_the_clock_without_an_answered_cue() {
        assertNull(session.start(c))
        phone.say(1_600)
        assertFalse(phone.rings)
        assertEquals(0L, session.seconds)
        assertEquals(listOf(VoiceCue.Sent), phone.cues)
    }

    @Test fun a_first_turn_dropped_before_the_agent_shows_anything_gives_the_call_back() {
        assertNull(session.start(c))
        phone.say(1_600)
        assertEquals(0L, session.seconds)
        // Its upload stopped: delivery unknown, said, and dropped.
        host.phase = FilePhase.Unknown((host.phase as FilePhase.Sending).send)
        idle()
        assertEquals(listOf("clip-1"), host.dismissed)
        assertNull("the agent did not take the call", session.seconds)
        assertEquals(listOf(VoiceCue.Sent, VoiceCue.Error), phone.cues)
        // The turn said again takes it.
        now += 2_000
        phone.say(1_600)
        assertEquals(0L, session.seconds)
        assertFalse(phone.rings)
    }

    @Test fun a_first_turn_dropped_after_the_agent_answered_keeps_the_call() {
        assertNull(session.start(c))
        phone.say(1_600)
        receive(reply("Nothing new.", "catch-up"))
        now += 3_000
        host.phase = FilePhase.Failed("clip-1", "", listOf(VOICE_NAME), "refused", spoken = true)
        idle()
        assertEquals(listOf("clip-1"), host.dismissed)
        assertEquals("the agent took the call", 3L, session.seconds)
        assertFalse(phone.rings)
    }

    @Test fun a_first_turn_waiting_for_a_busy_host_does_not_start_the_call_clock_until_sent() {
        assertNull(session.start(c))
        host.busy = true
        idle()
        phone.say(1_600)
        assertTrue(host.clips.isEmpty())
        assertNull("recording a queued turn is not pickup", session.seconds)
        now += 4_000
        assertNull(session.seconds)
        host.busy = false
        idle()
        assertEquals(1, host.clips.size)
        assertEquals(0L, session.seconds)
        assertEquals(listOf(VoiceCue.Sent), phone.cues)
    }

    @Test fun a_queued_first_turn_dropped_by_disconnect_does_not_start_the_call_clock() {
        assertNull(session.start(c))
        host.busy = true
        idle()
        phone.say(1_600)
        assertTrue(host.clips.isEmpty())
        assertNull(session.seconds)
        session.disconnected("h")
        assertNull("a queued turn dropped with its connection is not pickup", session.seconds)
        assertEquals(VoiceCue.Error, phone.cues.last())
        host.busy = false
        idle()
        assertTrue("the disconnected turn is not sent later", host.clips.isEmpty())
        assertNull(session.seconds)
    }

    @Test fun a_first_turn_refused_before_sending_does_not_start_the_call_clock() {
        assertNull(session.start(c))
        host.phase = FilePhase.Unknown(FileSend("typed", "h", "c-1", "see this", listOf(SendFile("a.txt", "text/plain", byteArrayOf(1)))))
        phone.say(1_600)
        assertTrue(host.clips.isEmpty())
        assertNull("a turn that could not start is not pickup", session.seconds)
        assertEquals(listOf(VoiceCue.Error), phone.cues)
    }

    @Test fun a_refused_catch_up_is_no_answer() {
        assertNull(session.start(c))
        assertTrue(session.refused("h", "text-1", "agent_unavailable", "not connected"))
        assertNull("the agent did not take the call", session.seconds)
        assertFalse(VoiceCue.Answered in phone.cues)
        // Its first answer, later, is.
        now += 4_000
        receive(reply("Nothing new.", "catch-up"))
        now += 2_000
        assertEquals(2L, session.seconds)
    }

    @Test fun a_catch_up_never_sent_is_no_answer() {
        host.takesText = false
        assertNull(session.start(c))
        assertEquals(listOf(VoiceCue.Error), phone.cues)
        assertNull("the agent did not take the call", session.seconds)
        // The person's first turn still starts the clock.
        now += 4_000
        phone.say(1_600)
        assertEquals(0L, session.seconds)
        assertEquals(listOf(VoiceCue.Error, VoiceCue.Sent), phone.cues)
    }

    @Test fun a_disconnection_before_the_agent_takes_the_call_is_no_answer() {
        assertNull(session.start(c))
        session.disconnected("h")
        assertNull("the agent did not take the call", session.seconds)
        assertEquals("the catch-up may not have reached it", listOf(VoiceCue.Error), phone.cues)
        // Seen at work later: it takes the call then.
        host.works = true
        shadowOf(Looper.getMainLooper()).idleFor(VoiceSession.RING_LEAST_MS, TimeUnit.MILLISECONDS)
        idle()
        assertEquals(0L, session.seconds)
        assertEquals(listOf(VoiceCue.Error, VoiceCue.Answered), phone.cues)
    }

    @Test fun nothing_rings_over_another_apps_call_or_after_the_end() {
        assertNull(session.start(c))
        phone.call(true)
        assertFalse(phone.rings)
        phone.call(false)
        assertTrue(phone.rings)
        session.stop()
        assertFalse(phone.rings)
    }

    @Test fun the_call_lasts_from_the_agents_first_answer() {
        assertNull(session.start(c))
        now += 5_000
        assertNull("it has not answered", session.seconds)
        receive(reply("Nothing new.", "catch-up"))
        now += 7_900
        assertEquals(7L, session.seconds)
        session.stop()
        assertNull(session.start(c))
        assertNull("a new call counts from its own answer", session.seconds)
    }

    /** Voice mode open, its catch-up answered aloud and played to its end. */
    private fun open() {
        assertNull(session.start(c))
        receive(reply("Nothing new.", "catch-up"))
        idle()
        phone.finish()
        assertEquals(VoicePhase.Listening, session.state.phase)
    }

    @Test fun a_microphone_that_fails_ends_voice_mode_and_its_conversation_says_why() {
        assertNull(session.start(c))
        assertTrue(phone.listening)
        phone.microphoneFails()
        assertNull("no voice view is left listening to nothing", session.active)
        assertFalse(phone.listening)
        assertEquals(listOf(VoiceCue.Error), phone.cues)
        assertEquals(VoiceEnded(key, VoiceSession.MICROPHONE_FAILED), session.ended)
        assertEquals("its host need not stay connected for it", listOf("h"), host.closed)
        // Said until the person leaves the conversation, or opens voice mode again.
        session.left("another")
        assertEquals(VoiceSession.MICROPHONE_FAILED, session.ended?.why)
        session.left("c-1")
        assertNull(session.ended)
        assertNull(session.start(c))
        phone.microphoneFails()
        assertNull(session.start(c))
        assertNull(session.ended)
        assertEquals(key, session.active)
    }

    @Test fun the_microphone_turned_off_hears_nothing_until_it_is_turned_on_and_voice_mode_opens_with_it_on() {
        open()
        session.mute(true)
        assertTrue(session.muted)
        assertFalse("the microphone is closed, not only ignored", phone.listening)
        assertEquals(key, session.active)
        assertEquals(VoicePhase.Listening, session.state.phase)
        session.mute(false)
        assertFalse(session.muted)
        assertTrue(phone.listening)
        phone.say(1_600)
        assertEquals("a turn said once it is on again goes", 1, host.clips.size)
        session.mute(true)
        session.stop()
        assertNull(session.start(c))
        assertFalse("a new voice conversation starts with the microphone on", session.muted)
        assertTrue(phone.listening)
    }

    @Test fun every_turn_names_its_voice_conversation_and_each_opening_starts_another() {
        open()
        phone.say(1_600)
        assertEquals("the catch-up and the clip", listOf<String?>("voice-1", "voice-1"), host.named)
        assertNull("a second tap opens no other", session.start(c))
        session.stop()
        host.receipt()
        assertNull(session.start(c))
        assertEquals(listOf("voice-1", "voice-2"), host.opened)
        assertEquals("voice-2", host.named.last())
        session.stop()
        // A bridge that keeps none: spoken turns as before.
        host.keepsVoice = false
        assertNull(session.start(c))
        assertNull(host.named.last())
    }

    @Test fun a_second_tap_on_the_voice_button_leaves_voice_mode_as_it_is() {
        assertNull(session.start(c))
        phone.say(1_600)
        val state = session.state
        assertNull(session.start(c))
        assertEquals("one catch-up asked for", listOf("Catch me up."), host.texts)
        assertEquals("the service started once", 1, phone.keptOn)
        assertEquals(state, session.state)
        assertEquals("the turn going is not forgotten", 1, host.clips.size)
        assertTrue(host.closed.isEmpty())
    }

    @Test fun turns_said_while_one_goes_wait_and_go_in_order_and_one_too_many_is_said() {
        open()
        // Each turn's length tells it from the others.
        phone.say(1_000)
        assertEquals(1, host.clips.size)
        phone.say(2_000)
        phone.say(3_000)
        phone.say(4_000)
        assertEquals("one message with files goes at a time", 1, host.clips.size)
        assertFalse(VoiceCue.Error in phone.cues)
        phone.say(5_000)
        idle()
        assertEquals(VoiceMode.TOO_MANY_TURNS, session.state.problem)
        assertEquals(1, phone.cues.count { it == VoiceCue.Error })
        assertEquals("a sent cue for the one turn that went: the others wait", 1, phone.cues.count { it == VoiceCue.Sent })
        // Each receipt lets the next go, without waiting for anything else.
        for (sent in 2..4) {
            host.receipt()
            idle()
            assertEquals(sent, host.clips.size)
            idle()
        }
        host.receipt()
        idle()
        assertEquals(listOf(1_000, 2_000, 3_000, 4_000).map { 44 + it * 2 }, host.clips.map { it.size })
        assertEquals("a sent cue for each, as it went", 4, phone.cues.count { it == VoiceCue.Sent })
        // There is room again.
        phone.say(6_000)
        assertEquals(5, host.clips.size)
    }

    @Test fun a_turn_waits_while_another_conversations_files_go_to_the_host() {
        open()
        host.busy = true
        idle()
        phone.say(1_000)
        assertTrue(host.clips.isEmpty())
        assertNull("waiting is no failure", session.state.problem)
        assertEquals(VoicePhase.Working, session.state.phase)
        assertFalse("not sent yet: no cue says so", VoiceCue.Sent in phone.cues)
        host.busy = false
        idle()
        assertEquals(1, host.clips.size)
        assertEquals(1, phone.cues.count { it == VoiceCue.Sent })
    }

    @Test fun a_turn_that_never_went_is_said_when_the_connection_ends_even_after_the_agent_showed_idle() {
        open()
        // The host is busy with another conversation's files: the turn waits to go.
        host.busy = true
        idle()
        phone.say(1_000)
        // Two checks find the agent idle: no reply is waited for, but the turn still is.
        shadowOf(Looper.getMainLooper()).idleFor(17, TimeUnit.SECONDS)
        assertTrue(host.clips.isEmpty())
        assertEquals(VoicePhase.Working, session.state.phase)
        assertTrue("nothing said yet", phone.cues.none { it == VoiceCue.Sent || it == VoiceCue.Error })
        session.disconnected("h")
        idle()
        assertEquals("the listener hears that the turn was dropped", 1, phone.cues.count { it == VoiceCue.Error })
        assertEquals("The connection to the host ended. Your last turn was not sent: say it again.", session.state.problem)
        assertEquals(VoicePhase.Listening, session.state.phase)
        host.busy = false
        idle()
        assertTrue("it is not sent later, unannounced", host.clips.isEmpty())
        assertFalse(VoiceCue.Sent in phone.cues)
    }

    @Test fun a_turn_that_cannot_start_to_go_gives_an_error_cue_and_no_sent_cue() {
        open()
        // Another message with files holds the conversation by the time the turn would go.
        host.phase = FilePhase.Unknown(FileSend("typed", "h", "c-1", "see this", listOf(SendFile("a.txt", "text/plain", byteArrayOf(1)))))
        phone.say(1_000)
        idle()
        assertEquals(VoiceSession.FILE_MESSAGE_FIRST, session.state.problem)
        assertEquals(listOf(VoiceCue.Error), phone.cues)
        assertEquals(VoicePhase.Listening, session.state.phase)
    }

    @Test fun no_cue_sounds_during_a_call_and_the_most_pressing_one_sounds_after_it() {
        open()
        phone.say(1_000)
        assertEquals(listOf(VoiceCue.Sent), phone.cues)
        phone.call(true)
        assertTrue(session.state.paused)
        // A question waits, a reply comes as text, a turn is refused: shown, with no sound over the call.
        host.waits = 1
        idle()
        assertTrue(session.state.waiting)
        receive(Line(++seq, "agent", "It is sunny.", "reply", 0))
        assertEquals("It is sunny.", session.state.reply)
        host.receipt()
        idle()
        phone.call(false)
        phone.call(true)
        assertEquals("what waits for the person sounds once the call ends", listOf(VoiceCue.Sent, VoiceCue.Attention), phone.cues)
        host.waits = 2
        idle()
        host.phase = FilePhase.Failed("clip-1", "", listOf(VOICE_NAME), "The agent is not connected: nothing was sent.", spoken = true)
        idle()
        assertEquals("The agent is not connected: nothing was sent.", session.state.problem)
        assertEquals("still nothing over the call", listOf(VoiceCue.Sent, VoiceCue.Attention), phone.cues)
        phone.call(false)
        assertFalse(session.state.paused)
        assertEquals("the failure first, once", listOf(VoiceCue.Sent, VoiceCue.Attention, VoiceCue.Error), phone.cues)
        phone.call(true)
        phone.call(false)
        assertEquals("nothing is said twice", 3, phone.cues.size)
    }

    @Test fun a_file_message_left_unsettled_keeps_voice_mode_from_opening() {
        val typed = FileSend("typed", "h", "c-1", "see attached", listOf(SendFile("notes.txt", "text/plain", byteArrayOf(1))))
        host.phase = FilePhase.Unknown(typed)
        assertEquals(VoiceSession.FILE_MESSAGE_FIRST, session.start(c))
        host.phase = FilePhase.Failed("typed", "see attached", listOf("notes.txt"), "refused")
        assertEquals(VoiceSession.FILE_MESSAGE_FIRST, session.start(c))
        assertNull(session.active)
        assertTrue("it is the person's to retry or discard", host.dismissed.isEmpty())
        assertTrue(host.texts.isEmpty())
        // A voice clip an earlier voice conversation left is dropped, as it would have been there.
        host.phase = FilePhase.Failed("old-clip", "", listOf(VOICE_NAME), "refused", spoken = true)
        assertNull(session.start(c))
        assertEquals(listOf("old-clip"), host.dismissed)
        assertEquals(key, session.active)
    }

    @Test fun replies_play_one_after_the_other_and_a_late_word_from_an_old_one_is_ignored() {
        assertNull(session.start(c))
        receive(reply("First.", "one"))
        idle()
        receive(reply("Second.", "two"))
        receive(reply("Third.", "three"))
        idle()
        assertEquals("the first is not cut", listOf(file("one")), phone.played)
        assertEquals("First.", session.state.reply)
        val first = phone.finish()
        idle()
        assertEquals(listOf(file("one"), file("two")), phone.played)
        assertEquals(VoicePhase.Speaking to "Second.", session.state.phase to session.state.reply)
        // The first reply's player says again that it ended: not the second's end.
        first(true)
        idle()
        assertEquals(file("two"), phone.playing)
        assertEquals(listOf(file("one"), file("two")), phone.played)
        phone.finish()
        idle()
        assertEquals(file("three"), phone.playing)
        phone.finish()
        idle()
        assertEquals(VoicePhase.Listening, session.state.phase)
    }

    @Test fun a_reply_that_cannot_be_played_gives_way_to_the_next_which_plays_to_its_end() {
        assertNull(session.start(c))
        receive(reply("First.", "one"))
        idle()
        receive(reply("Second.", "two"))
        receive(reply("Third.", "three"))
        phone.unplayable += file("two")
        phone.finish()
        idle()
        assertEquals(listOf(file("one"), file("two"), file("three")), phone.played)
        assertEquals(listOf(VoiceCue.Error), phone.cues)
        assertEquals(file("three"), phone.playing)
        assertEquals(VoicePhase.Speaking, session.state.phase)
        // Interrupting it stops it, and what it would have said at its end is no one's.
        session.tapped()
        assertNull(phone.playing)
        assertEquals(VoicePhase.Listening, session.state.phase)
    }

    @Test fun only_a_clip_the_bridge_says_was_stored_for_this_phone_is_this_conversations_turn() {
        open()
        phone.say(1_000)
        // Spoken on another device meanwhile, a clip of the very same length, and its message comes
        // first: no `message.stored` names it for this phone, so it is not what was said here.
        val theirs = stored(1_000)
        receive(theirs)
        session.heard("h", "c-1", theirs.seq, "stop")
        assertEquals("it ends nothing here", key, session.active)
        assertNull(session.state.heard)
        // This phone's clip: the bridge says where it stored it, then sends the message.
        val mine = stored(1_000)
        session.stored("h", "clip-1", "c-1", mine.seq)
        receive(mine)
        session.heard("h", "c-1", mine.seq, "What is the weather?")
        assertEquals("What is the weather?", session.state.heard)
        // Said again for the same clip (its id sent twice), or about a frame not sent here: nothing changes.
        session.stored("h", "clip-1", "c-1", mine.seq)
        session.stored("h", "not-sent-here", "c-1", theirs.seq)
        session.stored("another-host", "clip-1", "c-1", theirs.seq)
        session.heard("h", "c-1", theirs.seq, "stop")
        assertEquals(key, session.active)
        assertEquals("What is the weather?", session.state.heard)
        // The person saying it here ends voice mode, also when the message and what was heard in
        // it come before the bridge says it is this phone's.
        host.receipt()
        idle()
        phone.say(1_000)
        val last = stored(1_000)
        receive(last)
        session.heard("h", "c-1", last.seq, "Stop.")
        assertEquals("not known to be said here yet", key, session.active)
        session.stored("h", "clip-2", "c-1", last.seq)
        assertNull(session.active)
        assertNull("the person ended it: nothing to say", session.ended)
    }

    @Test fun a_turn_refused_as_unsupported_ends_voice_mode_whatever_the_phone_knows_of_the_agent() {
        open()
        phone.say(1_000)
        assertTrue(phone.listening && phone.kept)
        // The phone's list still says the agent takes spoken turns; the bridge says it does not.
        assertTrue(host.offers)
        assertTrue("settled here", session.refused("h", "clip-1", "unsupported", "this agent takes no spoken turn"))
        assertNull(session.active)
        assertFalse("the microphone is closed", phone.listening)
        assertFalse("the service is stopped", phone.kept)
        assertEquals(VoiceEnded(key, VoiceSession.AGENT_TAKES_NONE), session.ended)
        assertEquals("the refused clip is left to no one", listOf("clip-1"), host.dismissed)
        assertEquals(VoiceCue.Error, phone.cues.last())
        // The catch-up's words refused the same way end it too.
        assertNull(session.start(c))
        assertTrue(session.refused("h", "text-2", "unsupported", "this agent takes no spoken turn"))
        assertNull(session.active)
        assertFalse(phone.listening || phone.kept)
    }

    @Test fun the_agents_are_asked_for_again_while_voice_mode_is_on() {
        assertNull(session.start(c))
        idle()
        assertTrue(host.asked.isEmpty())
        shadowOf(Looper.getMainLooper()).idleFor(17, TimeUnit.SECONDS)
        assertEquals(listOf("h", "h"), host.asked)
        // Not of a host the phone lost, and not once voice mode is off.
        host.connected = false
        shadowOf(Looper.getMainLooper()).idleFor(8, TimeUnit.SECONDS)
        session.stop()
        shadowOf(Looper.getMainLooper()).idleFor(17, TimeUnit.SECONDS)
        assertEquals(2, host.asked.size)
    }

    @Test fun voice_mode_ending_lets_its_hosts_connection_go_but_not_the_apps_end() {
        assertNull(session.start(c))
        session.stop()
        assertEquals(listOf("h"), host.closed)
        assertNull(session.start(c))
        session.close()
        assertEquals("the ViewModel ending closes nothing more", listOf("h"), host.closed)
    }

    @Test fun an_agent_that_takes_no_spoken_turn_any_more_ends_voice_mode_saying_so() {
        assertNull(session.start(c))
        host.offers = false
        // What the phone knows of a host it lost says nothing of now.
        host.connected = false
        session.agentsListed("h")
        assertEquals(key, session.active)
        host.connected = true
        session.agentsListed("another-host")
        assertEquals(key, session.active)
        session.agentsListed("h")
        assertNull(session.active)
        assertEquals(VoiceEnded(key, VoiceSession.AGENT_TAKES_NONE), session.ended)
        assertEquals(listOf(VoiceCue.Error), phone.cues)
    }

    @Test fun the_agents_loss_of_voice_is_also_seen_at_the_next_working_cue() {
        assertNull(session.start(c))
        idle()
        host.offers = false
        shadowOf(Looper.getMainLooper()).idleFor(9, TimeUnit.SECONDS)
        assertNull(session.active)
        assertEquals(VoiceSession.AGENT_TAKES_NONE, session.ended?.why)
    }

    @Test fun a_conversation_that_leaves_the_phone_ends_voice_mode() {
        assertNull(session.start(c))
        idle()
        host.conversations.clear()
        idle()
        assertNull(session.active)
        assertFalse(phone.listening)
    }

    @Test fun the_connection_ending_drops_the_turns_that_waited_to_go() {
        open()
        phone.say(1_000)
        phone.say(2_000)
        assertEquals(1, host.clips.size)
        // [SendingFiles] makes the clip going one of unknown delivery, then voice mode is told.
        host.phase = FilePhase.Unknown((host.phase as FilePhase.Sending).send)
        session.disconnected("h")
        idle()
        assertEquals("one for the turn that may not have arrived, one for the turn that never went", 2, phone.cues.count { it == VoiceCue.Error })
        assertEquals("The connection to the host ended. Your last turn was not sent: say it again.", session.state.problem)
        assertEquals(listOf("clip-1"), host.dismissed)
        assertEquals("the turn that waited is not sent later, unannounced", 1, host.clips.size)
        assertEquals(VoicePhase.Listening, session.state.phase)
    }
}
