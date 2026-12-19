package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What voice mode does on each event: sending, playing, cues, and what its screen shows. */
class VoiceModeTest {
    @Test fun a_calls_length_reads_as_a_phones() {
        assertEquals(listOf("00:00", "00:07", "12:34", "1:02:03"), listOf(-1L, 7L, 754L, 3_723L).map(::callLength))
    }

    private val clip = Attachment("a1", "audio/wav", "turn.wav", 96_044)
    private val audio = Attachment("a2", "audio/mpeg", "reply.mp3", 20_000)
    private var seq = 40L

    private fun mode() = VoiceMode("Catch me up.", listOf("stop"))
    private fun turn(heard: String? = null) = Line(++seq, "person", "", "message", 0, attachments = listOf(clip), spoken = true, heard = heard)
    private fun spokenReply(text: String = "It is sunny.") = Line(++seq, "agent", text, "reply", 0, attachments = listOf(audio), spoken = true)
    private fun textReply(text: String) = Line(++seq, "agent", text, "reply", 0)
    private fun cue(cue: VoiceCue) = VoiceAction.Cue(cue)

    /** The agent answered the catch-up aloud and the reply played to its end. */
    private fun caughtUp() = mode().apply {
        opened()
        message(spokenReply("Nothing new."))
        playbackEnded()
    }

    @Test fun opening_asks_for_a_catch_up_and_listens_meanwhile() {
        val mode = mode()
        assertEquals(listOf(VoiceAction.SendText("Catch me up.")), mode.opened())
        assertEquals(VoicePhase.Listening, mode.state.phase)
        assertEquals("Calling. You can speak already", voicePhaseLabel(mode.state))
        assertTrue("it is not seen at work yet: nothing says it thinks", mode.stillWorking(false).isEmpty())
        assertEquals("on the line, preparing its first words", listOf(cue(VoiceCue.Working)), mode.stillWorking(true))
        assertEquals("Thinking. You can speak already", voicePhaseLabel(mode.state, calling = false))
        // A sound that was no turn: it listens again, whether or not the catch-up came.
        mode.speechStarted(); mode.speechDropped()
        assertEquals(VoicePhase.Listening, mode.state.phase)
        mode.speechStarted(); mode.turnRecorded(ByteArray(1)); mode.turnSent()
        assertEquals(VoicePhase.Working, mode.state.phase)
        assertEquals(listOf(VoiceAction.Play(audio)), mode.message(spokenReply()))
        assertFalse(mode.state.catchingUp)
    }

    @Test fun a_catch_up_that_never_comes_is_no_longer_waited_for() {
        val mode = mode().apply { opened(); stillWorking(false); stillWorking(false) }
        assertFalse(mode.state.catchingUp)
        assertTrue("a later message is no reply to it", mode.message(textReply("A routine ran.")).isEmpty())
    }

    @Test fun a_spoken_reply_is_played_and_shown_then_the_microphone_listens() {
        val mode = mode().apply { opened() }
        assertEquals(listOf(VoiceAction.Play(audio)), mode.message(spokenReply("Two things wait for you.")))
        assertEquals(VoicePhase.Speaking to "Two things wait for you.", mode.state.phase to mode.state.reply)
        assertTrue(mode.playbackEnded().isEmpty())
        assertEquals(VoicePhase.Listening, mode.state.phase)
    }

    @Test fun a_pause_sends_the_turn_with_a_cue_and_what_was_heard_shows_when_it_comes() {
        val mode = caughtUp()
        assertTrue(mode.speechStarted().isEmpty())
        assertEquals(VoicePhase.Hearing, mode.state.phase)
        val wav = byteArrayOf(1, 2, 3)
        val actions = mode.turnRecorded(wav)
        assertTrue((actions.single() as VoiceAction.SendClip).wav === wav)
        assertEquals(VoicePhase.Working, mode.state.phase)
        // The cue says it was sent: only once it is handed to the host's connection, and once.
        assertEquals(listOf(cue(VoiceCue.Sent)), mode.turnSent())
        assertTrue(mode.turnSent().isEmpty())
        assertEquals(VoicePhase.Working, mode.state.phase)
        assertNull("the reply before is no longer the last word", mode.state.reply)
        val stored = turn()
        assertTrue(mode.message(stored).isEmpty())
        assertTrue(mode.heard(stored.seq, "What is the weather in Paris?").isEmpty())
        assertEquals("What is the weather in Paris?", mode.state.heard)
        assertTrue("what was heard in another message is not this turn's", mode.heard(stored.seq - 5, "old").isEmpty())
        assertEquals("What is the weather in Paris?", mode.state.heard)
    }

    @Test fun speaking_while_the_reply_plays_stops_it() {
        val mode = mode().apply { opened(); message(spokenReply()) }
        assertEquals(listOf(VoiceAction.StopPlaying), mode.speechStarted())
        assertEquals(VoicePhase.Hearing, mode.state.phase)
        // What stopped says nothing more.
        assertTrue(mode.playbackEnded().isEmpty())
        assertEquals(VoicePhase.Hearing, mode.state.phase)
    }

    @Test fun the_centre_control_interrupts_a_reply_and_does_nothing_else() {
        val mode = mode().apply { opened() }
        assertTrue(mode.tapped().isEmpty())
        mode.message(spokenReply())
        assertEquals(listOf(VoiceAction.StopPlaying), mode.tapped())
        assertEquals(VoicePhase.Listening, mode.state.phase)
    }

    @Test fun a_new_turn_while_the_agent_works_goes_and_both_replies_are_taken() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        mode.speechStarted()
        assertEquals(1, mode.turnRecorded(byteArrayOf(2)).size)
        assertEquals(listOf(cue(VoiceCue.Sent)), mode.turnSent())
        assertEquals(VoicePhase.Working, mode.state.phase)
        mode.message(spokenReply("First."))
        mode.playbackEnded()
        assertEquals("the second turn still waits", VoicePhase.Working, mode.state.phase)
        mode.message(spokenReply("Second."))
        mode.playbackEnded()
        assertEquals(VoicePhase.Listening, mode.state.phase)
    }

    @Test fun too_little_speech_goes_back_to_where_the_exchange_was() {
        val mode = caughtUp()
        mode.speechStarted()
        mode.speechDropped()
        assertEquals(VoicePhase.Listening, mode.state.phase)
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        mode.speechStarted()
        mode.speechDropped()
        assertEquals(VoicePhase.Working, mode.state.phase)
    }

    @Test fun a_reply_that_comes_while_the_person_speaks_is_shown_not_played() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        mode.speechStarted()
        assertTrue(mode.message(spokenReply("Late.")).isEmpty())
        assertEquals(VoicePhase.Hearing to "Late.", mode.state.phase to mode.state.reply)
    }

    @Test fun a_reply_with_no_audio_is_a_cue_and_its_text() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertEquals(listOf(cue(VoiceCue.TextReply)), mode.message(textReply("I could not speak this.")))
        assertEquals(VoicePhase.Listening to "I could not speak this.", mode.state.phase to mode.state.reply)
        assertTrue("the view says there is something to read", mode.state.silent)
        // A second message of the agent's that answers no turn makes no sound.
        assertTrue(mode.message(textReply("One more thing.")).isEmpty())
        assertFalse(mode.state.silent)
    }

    @Test fun a_spoken_reply_without_words_takes_them_from_the_message_that_follows() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertEquals(listOf(VoiceAction.Play(audio)), mode.message(spokenReply("")))
        assertNull(mode.state.reply)
        assertTrue("its words: no cue, and it still plays", mode.message(textReply("It is sunny.")).isEmpty())
        assertEquals(VoicePhase.Speaking to "It is sunny.", mode.state.phase to mode.state.reply)
    }

    @Test fun what_the_agent_sends_on_its_own_is_neither_played_nor_a_reply() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertTrue(mode.message(Line(++seq, "agent", "A routine ran.", "notify", 0)).isEmpty())
        assertTrue(mode.message(Line(++seq, "agent", "gateway online", "status", 0)).isEmpty())
        assertTrue(mode.message(Line(++seq, "person", "typed elsewhere", "message", 0)).isEmpty())
        assertEquals(VoicePhase.Working, mode.state.phase)
        assertNull(mode.state.reply)
    }

    @Test fun a_turn_not_sent_is_an_error_cue_and_why() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertEquals(listOf(cue(VoiceCue.Error)), mode.notSent("The agent is not connected: nothing was sent."))
        assertEquals(VoicePhase.Listening to "The agent is not connected: nothing was sent.", mode.state.phase to mode.state.problem)
        // The next turn clears it.
        mode.turnRecorded(byteArrayOf(2)); mode.turnSent()
        assertNull(mode.state.problem)
    }

    @Test fun a_turn_not_sent_before_the_catch_up_came_leaves_the_catch_up_waited_for() {
        val mode = mode().apply { opened() }
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertEquals(listOf(cue(VoiceCue.Error)), mode.notSent("Your last turn may not have reached the agent. Say it again."))
        assertEquals("back to listening, as before the turn", VoicePhase.Listening, mode.state.phase)
        assertTrue("the catch-up is still to come", mode.state.catchingUp)
        assertFalse(mode.replied)
        // Its answer is still taken as the catch-up's.
        assertEquals(listOf(VoiceAction.Play(audio)), mode.message(spokenReply("Nothing new.")))
        assertFalse(mode.state.catchingUp)
        mode.playbackEnded()
        assertEquals(VoicePhase.Listening, mode.state.phase)
    }

    @Test fun a_catch_up_not_sent_is_no_longer_waited_for() {
        val mode = mode().apply { opened() }
        assertEquals(listOf(cue(VoiceCue.Error)), mode.catchUpNotSent("Not sent: not connected."))
        assertEquals(VoicePhase.Listening to "Not sent: not connected.", mode.state.phase to mode.state.problem)
        assertFalse(mode.state.catchingUp)
        assertTrue("a later message is no reply to it", mode.message(textReply("A routine ran.")).isEmpty())
    }

    @Test fun a_reply_that_cannot_be_played_is_an_error_cue_with_its_text_kept() {
        val mode = mode().apply { opened(); message(spokenReply("Here it is.")) }
        assertEquals(listOf(cue(VoiceCue.Error)), mode.playbackEnded(failed = true))
        assertEquals("Here it is.", mode.state.reply)
        assertEquals(VoicePhase.Listening, mode.state.phase)
    }

    @Test fun a_quiet_cue_marks_the_agent_still_working_and_a_turn_it_gave_up_is_not_waited_for() {
        val mode = caughtUp()
        assertTrue("nothing waits: no cue", mode.stillWorking(working = true).isEmpty())
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertEquals(listOf(cue(VoiceCue.Working)), mode.stillWorking(working = true))
        assertTrue(mode.stillWorking(working = false).isEmpty())
        assertEquals("once is not yet the end", VoicePhase.Working, mode.state.phase)
        assertEquals(listOf(cue(VoiceCue.Working)), mode.stillWorking(working = true))
        mode.stillWorking(working = false)
        assertTrue(mode.stillWorking(working = false).isEmpty())
        assertEquals(VoicePhase.Listening, mode.state.phase)
        mode.speechStarted()
        assertTrue("no cue over the person's own words", mode.stillWorking(working = true).isEmpty())
    }

    @Test fun a_question_or_an_approval_is_announced_once_and_left_for_the_screen() {
        val mode = caughtUp()
        assertTrue(mode.waiting(0).isEmpty())
        assertEquals(listOf(cue(VoiceCue.Attention)), mode.waiting(1))
        assertTrue(mode.state.waiting)
        assertTrue("the same one is not announced again", mode.waiting(1).isEmpty())
        assertEquals(listOf(cue(VoiceCue.Attention)), mode.waiting(2))
        assertTrue(mode.waiting(1).isEmpty())
        assertTrue(mode.waiting(0).isEmpty())
        assertFalse(mode.state.waiting)
        // Saying yes decides nothing: a turn is only ever sent as a message.
        mode.waiting(1)
        val stored = turn("yes")
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertTrue(mode.message(stored).isEmpty())
        assertTrue(mode.state.waiting)
    }

    @Test fun stop_as_the_whole_turn_ends_voice_mode() {
        for (said in listOf("stop", "Stop.", " STOP ", "Stop!")) {
            val mode = caughtUp()
            mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
            val stored = turn()
            mode.message(stored)
            assertEquals(said, listOf(VoiceAction.StopPlaying, VoiceAction.End()), mode.heard(stored.seq, said))
        }
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertEquals("heard with the message itself, at a sync", listOf(VoiceAction.StopPlaying, VoiceAction.End()), mode.message(turn("stop")))
        for (said in listOf("stop the build", "don't stop", "stopped", "")) assertFalse(said, asksToStop(said, listOf("stop")))
        assertTrue("another language's word, when the app has one", asksToStop("Arrête.", listOf("stop", "arrête")))
    }

    @Test fun a_call_pauses_it_and_what_comes_meanwhile_waits_on_the_screen() {
        val mode = mode().apply { opened(); message(spokenReply("Listen.")) }
        assertEquals(listOf(VoiceAction.StopPlaying), mode.paused(true))
        assertTrue(mode.state.paused)
        assertEquals(VoicePhase.Listening, mode.state.phase)
        assertTrue(mode.paused(true).isEmpty())
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertTrue("not played over a call", mode.message(spokenReply("Later.")).isEmpty())
        assertEquals("Later.", mode.state.reply)
        assertTrue(mode.paused(false).isEmpty())
        assertFalse(mode.state.paused)
    }

    @Test fun the_connection_ending_is_said_when_a_turn_waited() {
        val mode = caughtUp()
        assertTrue(mode.disconnected().isEmpty())
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        assertEquals(listOf(cue(VoiceCue.Error)), mode.disconnected())
        assertEquals(VoicePhase.Listening, mode.state.phase)
        assertEquals("The connection to the host ended. Your last turn may not have reached the agent.", mode.state.problem)
    }

    @Test fun a_turn_that_waits_to_go_is_not_said_sent_and_outlives_an_idle_agent() {
        val mode = caughtUp()
        mode.speechStarted()
        // The host is busy with another conversation's files: the turn waits, with no sent cue.
        assertEquals(1, mode.turnRecorded(byteArrayOf(1)).size)
        // The agent shows no work, twice: no reply is given up on, as none is waited for yet.
        assertTrue(mode.stillWorking(working = false).isEmpty())
        assertTrue(mode.stillWorking(working = false).isEmpty())
        assertEquals("it still waits to go", VoicePhase.Working, mode.state.phase)
        // The connection ends before it went: said, by a cue and in words.
        assertEquals(listOf(cue(VoiceCue.Error)), mode.disconnected())
        assertEquals("The connection to the host ended. Your last turn was not sent: say it again.", mode.state.problem)
        assertEquals(VoicePhase.Listening, mode.state.phase)
        assertTrue("said once", mode.disconnected().isEmpty())
    }

    @Test fun the_connection_ending_gives_a_cue_for_each_turn_it_drops() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        mode.turnRecorded(byteArrayOf(2))
        mode.turnRecorded(byteArrayOf(3))
        // One for the turn that went and may not have arrived, one for each that never went.
        assertEquals(List(3) { cue(VoiceCue.Error) }, mode.disconnected())
        assertEquals("The connection to the host ended. 2 turns were not sent: say them again.", mode.state.problem)
    }

    @Test fun a_turn_that_could_not_start_to_go_is_an_error_and_never_a_sent_cue() {
        val mode = caughtUp()
        mode.speechStarted()
        mode.turnRecorded(byteArrayOf(1))
        assertEquals(listOf(cue(VoiceCue.Error)), mode.turnDropped("The phone holds too many files to send."))
        assertEquals(VoicePhase.Listening to "The phone holds too many files to send.", mode.state.phase to mode.state.problem)
        assertTrue("nothing waits to be said sent", mode.turnSent().isEmpty())
    }

    @Test fun a_microphone_that_fails_ends_voice_mode_saying_why() {
        val mode = mode().apply { opened(); message(spokenReply()) }
        val why = "The call ended: the microphone could not be used."
        assertEquals(listOf(VoiceAction.StopPlaying, cue(VoiceCue.Error), VoiceAction.End(why)), mode.failed(why))
        assertEquals(why, mode.state.problem)
    }

    @Test fun a_reply_that_comes_while_another_plays_plays_after_it() {
        val mode = mode().apply { opened() }
        val second = Attachment("a3", "audio/mpeg", "more.mp3", 30_000)
        val third = Attachment("a4", "audio/mpeg", "last.mp3", 10_000)
        assertEquals(listOf(VoiceAction.Play(audio)), mode.message(spokenReply("First.")))
        assertTrue("the one playing is not cut", mode.message(spokenReply("Second.").copy(attachments = listOf(second))).isEmpty())
        assertTrue(mode.message(spokenReply("Third.").copy(attachments = listOf(third))).isEmpty())
        assertEquals("the words of what plays", VoicePhase.Speaking to "First.", mode.state.phase to mode.state.reply)
        assertEquals(listOf(VoiceAction.Play(second)), mode.playbackEnded())
        assertEquals(VoicePhase.Speaking to "Second.", mode.state.phase to mode.state.reply)
        // One that cannot be played is said, and the next still plays.
        assertEquals(listOf(cue(VoiceCue.Error), VoiceAction.Play(third)), mode.playbackEnded(failed = true))
        assertEquals(VoicePhase.Speaking to "Third.", mode.state.phase to mode.state.reply)
        assertTrue(mode.playbackEnded().isEmpty())
        assertEquals(VoicePhase.Listening, mode.state.phase)
    }

    @Test fun interrupting_a_reply_drops_those_that_waited_behind_it() {
        val second = Attachment("a3", "audio/mpeg", "more.mp3", 30_000)
        fun speaking() = mode().apply {
            opened()
            message(spokenReply("First."))
            message(spokenReply("Second.").copy(attachments = listOf(second)))
        }
        val spoken = speaking()
        assertEquals(listOf(VoiceAction.StopPlaying), spoken.speechStarted())
        assertTrue("what stopped starts nothing", spoken.playbackEnded().isEmpty())
        assertEquals(VoicePhase.Hearing, spoken.state.phase)
        val tapped = speaking()
        assertEquals(listOf(VoiceAction.StopPlaying), tapped.tapped())
        assertTrue(tapped.playbackEnded().isEmpty())
        assertEquals(VoicePhase.Listening, tapped.state.phase)
        val called = speaking()
        assertEquals(listOf(VoiceAction.StopPlaying), called.paused(true))
        assertTrue(called.playbackEnded().isEmpty())
        assertTrue(called.paused(false).isEmpty())
        assertEquals(VoicePhase.Listening, called.state.phase)
    }

    @Test fun a_waiting_reply_without_words_takes_them_and_shows_them_when_it_plays() {
        val mode = mode().apply { opened() }
        val second = Attachment("a3", "audio/mpeg", "more.mp3", 30_000)
        mode.message(spokenReply("First."))
        assertTrue(mode.message(spokenReply("").copy(attachments = listOf(second))).isEmpty())
        assertTrue("its words: no cue", mode.message(textReply("Second.")).isEmpty())
        assertEquals("not shown over the reply that plays", "First.", mode.state.reply)
        assertEquals(listOf(VoiceAction.Play(second)), mode.playbackEnded())
        assertEquals("Second.", mode.state.reply)
    }

    @Test fun a_turn_with_no_room_to_wait_is_said_and_is_not_waited_for() {
        val mode = caughtUp()
        mode.speechStarted()
        assertEquals(listOf(cue(VoiceCue.Error)), mode.turnRecorded(byteArrayOf(1), room = false))
        assertEquals(VoicePhase.Listening to VoiceMode.TOO_MANY_TURNS, mode.state.phase to mode.state.problem)
        // Nothing was sent: no reply is waited for, and no working cue marks one.
        assertTrue(mode.stillWorking(working = true).isEmpty())
        mode.turnRecorded(byteArrayOf(2)); mode.turnSent()
        mode.speechStarted()
        mode.turnRecorded(byteArrayOf(3), room = false)
        assertEquals("the turn before still waits for its reply", VoicePhase.Working, mode.state.phase)
        mode.message(spokenReply())
        mode.playbackEnded()
        assertEquals(VoicePhase.Listening, mode.state.phase)
    }

    @Test fun no_working_cue_sounds_over_a_call() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        mode.paused(true)
        assertEquals(VoicePhase.Working, mode.state.phase)
        assertTrue(mode.stillWorking(working = true).isEmpty())
        mode.paused(false)
        assertEquals(listOf(cue(VoiceCue.Working)), mode.stillWorking(working = true))
    }

    @Test fun a_spoken_message_of_another_device_is_not_this_conversations_turn() {
        val mode = caughtUp()
        mode.turnRecorded(byteArrayOf(1)); mode.turnSent()
        val theirs = turn("stop")
        assertTrue("it ends nothing here", mode.message(theirs, own = false).isEmpty())
        assertTrue(mode.heard(theirs.seq, "stop").isEmpty())
        assertNull(mode.state.heard)
        val mine = turn()
        mode.message(mine, own = true)
        mode.heard(mine.seq, "What is the weather?")
        assertEquals("What is the weather?", mode.state.heard)
    }

    @Test fun a_spoken_message_shows_what_was_heard_and_never_its_audio_as_a_file() {
        val waiting = turn()
        assertEquals(SPOKEN_PLACEHOLDER, waiting.shownText)
        assertEquals("Hello there", waiting.copy(heard = "Hello there").shownText)
        assertTrue(waiting.shownAttachments.isEmpty())
        assertFalse(waiting.unshown)
        // The catch-up the app asked for: its own words.
        assertEquals("Catch me up.", Line(1, "person", "Catch me up.", "message", 0, spoken = true).shownText)
        val reply = spokenReply("It is sunny.")
        assertEquals("It is sunny.", reply.shownText)
        assertTrue(reply.shownAttachments.isEmpty())
        assertFalse(reply.unshown)
        val wordless = spokenReply("")
        assertTrue("no bubble", wordless.unshown)
        assertTrue("never unread, nor the inbox's preview", wordless.quiet)
        assertEquals(audio, wordless.spokenAudio)
        assertNull("a file that is not sound is not played", reply.copy(attachments = listOf(audio.copy(mime = "text/html"))).spokenAudio)
        val typed = textReply("hello").copy(attachments = listOf(audio))
        assertEquals("an ordinary message keeps its files", listOf(audio), typed.shownAttachments)
        assertNull(typed.spokenAudio)
    }

    @Test fun voice_is_offered_for_an_agent_that_takes_spoken_turns_outside_groups() {
        assertTrue(voiceAvailable(group = false, bridge = true, agent = true))
        assertFalse(voiceAvailable(group = true, bridge = true, agent = true))
        assertFalse(voiceAvailable(group = false, bridge = false, agent = true))
        assertFalse(voiceAvailable(group = false, bridge = true, agent = false))
    }
}
