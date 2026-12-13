package io.github.victorbonnet.enclos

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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.util.concurrent.TimeUnit

/** A phone with no audio: what voice mode asked of it, and its microphone and player driven by the test. */
internal class FakeVoicePhone : VoicePhone {
    override val catchUp = "Catch me up."
    override val stopWords = listOf("stop")
    var granted = true
    var keptOn = 0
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

    override fun microphoneGranted() = granted
    override fun keepOn(agent: String, stop: () -> Unit): Boolean { keptOn++; return true }
    override fun letGo() {}
    override fun listen(onEvent: (TurnEvent) -> Unit, onPaused: (Boolean) -> Unit, onFailed: () -> Unit) {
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

    /** The person says a turn of [samples] samples. */
    fun say(samples: Int) {
        onEvent!!(TurnEvent.Started)
        onEvent!!(TurnEvent.Turn(ShortArray(samples)))
    }
    fun microphoneFails() = onFailed!!()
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

        override fun conversation(key: ConversationKey) = conversations.firstOrNull { it.host == key.host && it.id == key.id }
        override fun offersVoice(c: Conversation) = offers
        override fun connected(host: String) = connected
        override fun busy(host: String) = busy
        override fun closed(host: String) { closed += host }
        override fun sendText(c: Conversation, text: String): String { texts += text; return "text-${texts.size}" }
        override fun sendClip(c: Conversation, wav: ByteArray): String? {
            // As [SendingFiles]: one message with files at a time, on the host and in the conversation.
            if (busy) return "Wait for the current message."
            if (phase != FilePhase.Draft) return VoiceSession.FILE_MESSAGE_FIRST
            clips += wav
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
        override fun working(conversation: String) = false
        override fun waiting(c: Conversation) = 0
        override fun agentLabel(c: Conversation) = "Ada"

        /** The bridge's receipt for the clip going. */
        fun receipt() { phase = FilePhase.Draft }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val host = Host()
    private val phone = FakeVoicePhone()
    private val session = VoiceSession(scope, host, phone)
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
        assertEquals("a sent cue for each turn taken", 4, phone.cues.count { it == VoiceCue.Sent })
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
        host.busy = false
        idle()
        assertEquals(1, host.clips.size)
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

    @Test fun only_a_clip_sent_here_is_this_conversations_turn() {
        open()
        phone.say(1_000)
        // Spoken on another device meanwhile, with another length: not what was said here.
        val theirs = stored(700, heard = "stop")
        receive(theirs)
        assertEquals("it ends nothing here", key, session.active)
        assertNull(session.state.heard)
        val mine = stored(1_000)
        receive(mine)
        session.heard("h", "c-1", mine.seq, "What is the weather?")
        assertEquals("What is the weather?", session.state.heard)
        // One of the same length that comes after it was matched is another's too.
        receive(stored(1_000, heard = "stop"))
        assertEquals(key, session.active)
        assertEquals("What is the weather?", session.state.heard)
        // The person saying it here ends voice mode.
        host.receipt()
        idle()
        phone.say(900)
        receive(stored(900, heard = "Stop."))
        assertNull(session.active)
        assertNull("the person ended it: nothing to say", session.ended)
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
        assertEquals("said once", 1, phone.cues.count { it == VoiceCue.Error })
        assertEquals(listOf("clip-1"), host.dismissed)
        assertEquals("the turn that waited is not sent later, unannounced", 1, host.clips.size)
        assertEquals(VoicePhase.Listening, session.state.phase)
    }
}
