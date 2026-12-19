package io.github.victorbonnet.enclos

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What voice mode needs of the app: its conversations, their connection, sending and files. [AppModel] gives it. */
internal interface VoiceHost {
    /** The conversation, while the phone holds it. */
    fun conversation(key: ConversationKey): Conversation?
    fun offersVoice(c: Conversation): Boolean
    fun connected(host: String): Boolean
    /** Whether a message with files of any conversation is going over [host]'s connection, which takes one at a time. */
    fun busy(host: String): Boolean
    /** Voice mode ended, which kept [host]'s connection up with the app off the screen: it need not stay for it. */
    fun closed(host: String)
    /** Voice mode opens in [c]: the id of its new voice conversation, or none on a bridge that keeps none. */
    fun opened(c: Conversation): String?
    /** Sends a spoken turn's words, part of [voice]; the id of its frame, or none when it did not go. */
    fun sendText(c: Conversation, text: String, voice: String?): String?
    /** Sends a spoken turn's voice clip as a message with one file, part of [voice]; why it did not start, or `null`. */
    fun sendClip(c: Conversation, wav: ByteArray, voice: String?): String?
    /** The conversation's one message with files, which a voice clip is while it goes. */
    fun clip(c: Conversation): FilePhase
    fun dismissClip(c: Conversation, id: String)
    fun fetch(host: String, audio: Attachment)
    fun file(host: String, id: String): FileState?
    /** Asks [host]'s bridge for its agents again (`agents`): what they can do may have changed since the connection opened. */
    fun askAgents(host: String)
    /** Whether the conversation's agent shows at work. */
    fun working(conversation: String): Boolean
    /** Evidence from the runtime, excluding the phone waiting for its own send. */
    fun runtimeWorking(conversation: String): Boolean
    /** How many questions and runtime approvals of the conversation wait for the person. */
    fun waiting(c: Conversation): Int
    fun agentLabel(c: Conversation): String
}

/** Voice mode ended by itself in the conversation [key], and [why], in words safe to show. */
internal data class VoiceEnded(val key: ConversationKey, val why: String)

/**
 * Voice mode on the phone: at most one spoken conversation, with its open
 * microphone, what it plays and the service that keeps it on with the
 * screen off (all three the [phone]'s). What to do on each event is
 * [VoiceMode]'s; this does it. Everything here runs on the main thread.
 *
 * A turn is sent as any message with a file, so its receipt, refusals and
 * unknown delivery are those of [SendingFiles]. One goes at a time: a turn
 * recorded meanwhile waits here ([turns], a few at most) and goes when the
 * one before is settled, and is said to be sent (the cue) only once it is
 * handed to the host's connection. Voice mode retries none itself: a turn
 * refused or of unknown delivery is said by a cue and on the screen,
 * dropped, and said again by the person, so none is sent twice.
 *
 * While another app holds the audio (a call) no cue sounds, whatever it is
 * for: the screen still changes, and the most pressing one kept silent
 * sounds once the audio is back ([missed]).
 */
internal class VoiceSession(
    private val scope: CoroutineScope,
    private val host: VoiceHost,
    /** The phone's audio and service; a test gives another, before voice mode opens. */
    internal var phone: VoicePhone,
    private val clock: () -> Long = SystemClock::elapsedRealtime,
) {
    /** The conversation in voice mode; none while it is off. */
    var active by mutableStateOf<ConversationKey?>(null)
        private set

    /** What its screen shows. */
    var state by mutableStateOf(VoiceState())
        private set

    /** Voice mode ended by itself (the microphone failed, the agent takes no spoken turn any more): said in its conversation until it opens again or the person leaves. */
    var ended by mutableStateOf<VoiceEnded?>(null)
        private set

    private var mode: VoiceMode? = null
    /** This voice conversation's id, which each of its turns names; none on a bridge that keeps none. */
    private var voice: String? = null
    private var jobs: Job? = null
    private var playing: Job? = null
    /** Counts what was asked to play or to stop: what an earlier reply's fetch or player says later is not this one's. */
    private var plays = 0
    /** The ids of the spoken words sent (the catch-up asked for), to know their refusal. */
    private val texts = mutableSetOf<String>()
    /** The ids of the voice clips sent, and of those whose failure was said already. */
    private val clips = mutableSetOf<String>()
    private val told = mutableSetOf<String>()
    /**
     * The `seq` of each stored message that is a clip sent here: the bridge says so to the device
     * that sent it alone (`message.stored`, whose `of` is the clip's id). A person's spoken
     * message is this voice conversation's turn only when its `seq` is one of these: one spoken
     * on another device, whatever its length, is not.
     */
    private val own = mutableSetOf<Long>()
    /**
     * The person's spoken messages that came before any `message.stored` named them, newest last,
     * each with what was heard in it since: the bridge sends `message.stored` first, but one that
     * comes after its message still makes it this conversation's turn.
     */
    private val unclaimed = LinkedHashMap<Long, Line>()
    /** The most pressing cue kept silent while another app held the audio. */
    private var missed: VoiceCue? = null
    /** Turns recorded while a message with files was going to the bridge, oldest first: each goes in its turn. */
    private val turns = ArrayDeque<ByteArray>()

    /** The person closed the microphone for a while: nothing is heard until they open it again. Replies still play. */
    var muted by mutableStateOf(false)
        private set

    /** How loud the microphone hears now, from 0 to 1: what the voice view moves with. */
    val level: Float get() = if (muted) 0f else phone.level

    /** The microphone is open and gives no sound at all: the phone, or another app, keeps it closed to this one. */
    val silent: Boolean get() = !muted && phone.silent

    /** Where the agent is heard, and the change to the other. */
    val output: VoiceOutput get() = phone.output
    fun switchOutput() = phone.switchOutput()

    /**
     * When the agent came on the line: it showed at work on the catch-up asked for, or answered
     * it, or the person's first turn was sent. In [clock]'s milliseconds.
     */
    private var answered by mutableStateOf<Long?>(null)
    /**
     * The id of the clip whose handover alone took the call ([answered]), until the agent shows
     * at work or answers. Accepted for upload is not reached: dropped (refused, or of unknown
     * delivery, its upload perhaps never begun), the call was not taken: it is calling again.
     */
    private var takenBy: String? = null
    /** Whether the phone was asked to ring: it does until the agent is on the line, while nobody speaks and no other app holds the audio. */
    private var ringing = false

    /** How long the agent has been on the line, in seconds; none before it is. */
    val seconds: Long? get() = answered?.let { (clock() - it) / 1000 }

    /** Closes the microphone ([on]) or opens it again; what was being said when it closes is dropped. */
    fun mute(on: Boolean) {
        if (mode == null || on == muted) return
        muted = on
        if (on) {
            phone.stopListening()
            step { speechDropped() }
        } else listen()
    }

    private fun listen() {
        phone.listen(
            onEvent = { event ->
                when (event) {
                    TurnEvent.Started -> step { speechStarted() }
                    TurnEvent.Dropped -> step { speechDropped() }
                    is TurnEvent.Turn -> {
                        val room = turns.size < MOST_WAITING
                        step { turnRecorded(wav(louder(event.pcm)), room) }
                    }
                }
            },
            onFailed = { step { failed(MICROPHONE_FAILED) } },
        )
    }

    private fun conversation(): Conversation? = active?.let(host::conversation)

    /** Has the phone ring, or stop, as the call now stands. */
    private fun ring() {
        val on = mode != null && answered == null && state.phase == VoicePhase.Listening && !state.paused
        if (on == ringing) return
        ringing = on
        phone.ring(on)
    }

    /** The agent shows at work on the catch-up asked for: it took the call, which lasts from now. */
    private fun pickedUp() {
        if (mode == null) return
        // Runtime evidence: a call a turn's handover took is the agent's now.
        takenBy = null
        if (answered != null) return
        answered = clock()
        ring()
        if (!state.paused) phone.cue(VoiceCue.Answered)
    }

    /**
     * Opens voice mode for [c]: the microphone, at once, and the request for
     * a catch-up. The person granted the microphone just before, and the app
     * is on screen (a tap), which the service needs to start. Why it did not
     * open, or `null`; already open for [c] (a second tap), it stays as it is.
     */
    fun start(c: Conversation): String? {
        val key = ConversationKey(c.host, c.id)
        if (active == key) return null
        if (!host.offersVoice(c)) return "This agent takes no calls."
        if (!host.connected(c.host)) return "Not connected to ${c.host}."
        if (!phone.microphoneGranted()) return MICROPHONE_REFUSED
        // A turn is sent as the conversation's one message with files: one left unsettled would refuse every turn.
        val left = host.clip(c)
        if (left is FilePhase.Failed || left is FilePhase.Unknown) {
            if (!left.spoken()) return FILE_MESSAGE_FIRST
            // A voice clip of an earlier voice conversation: dropped, as it would have been there.
            left.operation()?.let { host.dismissClip(c, it) }
        }
        stop()
        ended = null
        if (!phone.keepOn(host.agentLabel(c), ::stop)) return "The call could not start."
        val machine = VoiceMode(phone.catchUp, phone.stopWords)
        mode = machine
        voice = host.opened(c)
        active = key
        listen()
        step { opened() }
        if (mode !== machine) return null
        // Started once it is held: on the main thread its first lines run at once, and may end voice mode.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            launch { phone.audioHeld.collect { if (it != state.paused) paused(it) } }
            // The conversation left the phone (deleted, its host forgotten): nothing to talk in.
            launch { snapshotFlow { active?.let(host::conversation) == null }.first { it }; stop() }
            launch { snapshotFlow { conversation()?.let(host::waiting) ?: 0 }.collect { count -> step { waiting(count) } } }
            // The conversation's message with files, or the host's connection, became free: a turn that waited goes.
            launch { snapshotFlow { conversation()?.let { host.clip(it) to host.busy(it.host) } }.collect { settled() } }
            // An agent already at work on something else rings once all the same.
            launch { delay(RING_LEAST_MS); snapshotFlow { active?.let { host.runtimeWorking(it.id) } == true }.first { it }; pickedUp() }
            while (true) {
                delay(WORKING_CUE_MS)
                settled()
                agentChecked()
                // What the phone knows of the agent is as old as its last list: asked again, so that an
                // agent that stopped taking spoken turns ends voice mode without a new connection.
                active?.let { if (host.connected(it.host)) host.askAgents(it.host) }
                // Before pickup, neither a working cue for our own send nor an idle timeout
                // settling the catch-up is appropriate. Keep asking for capabilities above.
                if (answered != null) step { stillWorking(active?.let { host.working(it.id) } == true) }
            }
        }
        jobs = job
        job.start()
        return null
    }

    /** Ends voice mode: the microphone closes, what plays stops, the notification goes. A turn already going to the bridge still goes. */
    fun stop() = end(closing = false)

    /** The ViewModel ends. */
    fun close() = end(closing = true)

    private fun end(closing: Boolean) {
        if (active == null && mode == null) return
        val was = active
        jobs?.cancel()
        jobs = null
        plays++
        playing?.cancel()
        playing = null
        phone.stopListening()
        phone.stopPlaying()
        phone.letGo()
        mode = null
        voice = null
        active = null
        turns.clear()
        texts.clear()
        clips.clear()
        told.clear()
        own.clear()
        unclaimed.clear()
        missed = null
        muted = false
        answered = null
        takenBy = null
        state = VoiceState()
        ring()
        if (!closing && was != null) host.closed(was.host)
    }

    /** The person left [conversation]'s screen: why voice mode ended there is no longer said. */
    fun left(conversation: String) {
        if (ended?.key?.id == conversation) ended = null
    }

    /** The centre control was tapped. */
    fun tapped() = step { tapped() }

    /** A message of [conversation] came from [from]'s bridge. */
    fun received(from: String, conversation: String, line: Line) {
        if (active != ConversationKey(from, conversation)) return
        if (line.from != "agent" && line.seq !in own) {
            // Not known to be said here: kept in case its `message.stored` comes after it.
            if (line.spoken) {
                unclaimed[line.seq] = line
                while (unclaimed.size > MOST_UNCLAIMED) unclaimed.remove(unclaimed.keys.first())
            }
            return
        }
        step { message(line, own = true) }
    }

    /**
     * The bridge stored the message this device sent as the frame [of], at [seq] of [conversation]
     * (`message.stored`, sent to this device alone). A clip sent here makes that message this
     * voice conversation's turn, whether its `message` comes after or came before; said again
     * (the same id sent twice), it changes nothing.
     */
    fun stored(from: String, of: String, conversation: String, seq: Long) {
        if (active != ConversationKey(from, conversation) || of !in clips) return
        if (!own.add(seq)) return
        unclaimed.remove(seq)?.let { line -> step { message(line, own = true) } }
    }

    /** The runtime said what it heard in the spoken message [seq]. */
    fun heard(from: String, conversation: String, seq: Long, text: String) {
        if (active != ConversationKey(from, conversation)) return
        unclaimed[seq]?.let { unclaimed[seq] = it.copy(heard = text) }
        step { heard(seq, text) }
    }

    /** Another app took the audio (a call), or gave it back: back, what was kept silent meanwhile sounds once. */
    private fun paused(on: Boolean) {
        step { paused(on) }
        if (on || mode == null || state.paused) return
        missed?.let(phone::cue)
        missed = null
    }

    /** [from]'s list of agents came: the conversation's agent may be gone, or take no spoken turn any more. */
    fun agentsListed(from: String) {
        if (active?.host == from) agentChecked()
    }

    /**
     * Voice mode ends, saying why, once its agent takes no spoken turn: removed, or without
     * `voice`. Only while its host is connected: what the phone knows of a host it lost says
     * nothing of now.
     */
    private fun agentChecked() {
        val c = conversation() ?: return
        if (host.connected(c.host) && !host.offersVoice(c)) step { failed(AGENT_TAKES_NONE) }
    }

    /**
     * The bridge's `error` about the frame [of]. A voice clip's is said here and left to
     * [SendingFiles] to settle; the spoken words' (the catch-up asked for) is said here only,
     * and this returns true: they are put in no field. `unsupported` says the agent takes no
     * spoken turn now, whatever the phone's list of agents still says: voice mode ends, saying
     * so, the refused clip dropped with it (true again: nothing is left to settle).
     */
    fun refused(from: String, of: String, code: String, reason: String): Boolean {
        if (active?.host != from) return false
        val clip = of in clips
        if (code == "unsupported" && (clip || of in texts)) {
            if (clip) conversation()?.let { host.dismissClip(it, of) }
            step { failed(AGENT_TAKES_NONE) }
            return true
        }
        if (texts.remove(of)) {
            step { catchUpNotSent(refusal(code, reason)) }
            return true
        }
        if (clip && told.add(of)) step { notSent(refusal(code, reason)) }
        return false
    }

    /**
     * A message with files was settled, or may have been: a clip of this conversation that was
     * refused, or whose delivery is unknown, is said and dropped, and a turn that waited goes.
     */
    fun settled() {
        val c = conversation() ?: return
        val phase = host.clip(c)
        val id = phase.operation()
        if (id != null && phase.spoken() && (phase is FilePhase.Failed || phase is FilePhase.Unknown)) {
            if (id == takenBy) {
                // The turn that took the call did not reach the agent: it was not taken.
                takenBy = null
                answered = null
                ring()
            }
            if (id in clips && told.add(id)) step { notSent(if (phase is FilePhase.Failed) phase.reason else "Your last turn may not have reached the agent. Say it again.") }
            host.dismissClip(c, id)
        }
        send()
    }

    /**
     * [from]'s connection ended: what went over it may not have arrived, and what waited to go is
     * dropped with it, each turn said by an error cue ([VoiceMode.disconnected]).
     */
    fun disconnected(from: String) {
        if (active?.host != from) return
        // Said once, for all of them.
        told += clips
        turns.clear()
        step { disconnected() }
        settled()
    }

    private fun refusal(code: String, reason: String) = when (code) {
        "agent_unavailable" -> "The agent is not connected: nothing was sent."
        else -> reason
    }

    /**
     * Sends the oldest turn that waits, unless a message with files is going: the host's
     * connection takes one at a time, whichever conversation it is of, and this conversation
     * holds one. It goes once that one is settled ([settled]).
     */
    private fun send() {
        while (mode != null) {
            val c = conversation() ?: return
            val next = turns.firstOrNull() ?: return
            val phase = host.clip(c)
            if (host.busy(c.host) || phase is FilePhase.Sending || phase is FilePhase.AwaitingAck || phase is FilePhase.Preparing) return
            turns.removeFirst()
            val why = host.sendClip(c, next, voice)
            if (why != null) {
                // Never handed over, so never said to be sent: an error cue, and why on the screen.
                step { turnDropped(why) }
                // The agent may be why: voice mode ends once it takes no spoken turn.
                agentChecked()
                continue
            }
            val sent = host.clip(c).send()?.takeIf { it.spoken }?.id
            sent?.let { clips += it }
            // Handed to the host's connection: only now does the sent cue sound and the person's
            // first turn take the call. A recorded or queued clip is not pickup; one dropped
            // before the agent shows anything gives the call back ([settled]).
            if (answered == null) {
                answered = clock()
                takenBy = sent
                ring()
            }
            step { turnSent() }
            return
        }
    }

    private fun play(reply: Attachment) {
        val c = conversation() ?: return
        playing?.cancel()
        playing = null
        val mine = ++plays
        if (reply.size > Attachments.MOST_SIZE) return step { playbackEnded(failed = true) }
        host.fetch(c.host, reply)
        // Started once it is held: with its file already here it runs at once, to the next reply's own job.
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val fetched = withTimeoutOrNull(FETCH_MS) {
                snapshotFlow { host.file(c.host, reply.id) }.first { it is FileState.Ready || it is FileState.Failed }
            }
            if (mine != plays) return@launch
            val file = (fetched as? FileState.Ready)?.file
            if (file == null) step { playbackEnded(failed = true) }
            else phone.play(file) { played -> if (mine == plays) step { playbackEnded(failed = !played) } }
        }
        playing = job
        job.start()
    }

    /** Has [VoiceMode] take one event, then does what it asks and shows its state. */
    private fun step(event: VoiceMode.() -> List<VoiceAction>) {
        val machine = mode ?: return
        val actions = machine.event()
        state = machine.state
        if (machine.replied) {
            takenBy = null
            if (answered == null) answered = clock()
        }
        ring()
        for (action in actions) {
            if (mode !== machine) return
            when (action) {
                is VoiceAction.SendText -> {
                    val id = conversation()?.let { host.sendText(it, action.text, voice) }
                    if (id != null) texts += id else step { catchUpNotSent("Not sent: not connected.") }
                }
                is VoiceAction.SendClip -> {
                    turns.addLast(action.wav)
                    send()
                }
                is VoiceAction.Play -> play(action.audio)
                VoiceAction.StopPlaying -> {
                    plays++
                    playing?.cancel()
                    playing = null
                    phone.stopPlaying()
                }
                // Another app holds the audio (a call): no sound over it, for any cue.
                is VoiceAction.Cue -> if (machine.state.paused) missed = pressing(missed, action.cue) else phone.cue(action.cue)
                is VoiceAction.End -> {
                    val key = active
                    stop()
                    if (action.why != null && key != null) ended = VoiceEnded(key, action.why)
                }
            }
        }
    }

    /**
     * Of two cues kept silent, the one to sound once the audio is back: a failure before something
     * that waits for the person, before a reply in text. That a turn was sent or is worked on is
     * not said late.
     */
    private fun pressing(a: VoiceCue?, b: VoiceCue): VoiceCue? =
        listOf(VoiceCue.Error, VoiceCue.Attention, VoiceCue.TextReply).firstOrNull { it == a || it == b }

    companion object {
        const val MICROPHONE_REFUSED = "A call needs the microphone. Allow it in the app's settings."
        const val MICROPHONE_FAILED = "The call ended: the microphone could not be used."
        const val AGENT_TAKES_NONE = "The call ended: this agent takes no calls now."
        const val FILE_MESSAGE_FIRST = "Retry or discard the original file message first."
        /** Turns that may wait for the one being sent; one more is refused, and said. */
        const val MOST_WAITING = 3
        /** Spoken messages of the person kept in case their `message.stored` comes late. */
        private const val MOST_UNCLAIMED = 8
        private const val WORKING_CUE_MS = 8_000L
        /** A call rings at least this long before the agent is said to have taken it. */
        const val RING_LEAST_MS = 1_200L
        private const val FETCH_MS = 60_000L
    }
}
