package io.github.victorbonnet.enclos

// Voice mode's rules, apart from Android so they are tested on the JVM: which
// conversation offers it, how a spoken message shows, and what the mode does
// on each thing that happens ([VoiceMode]). Speech is the runtime's (ADR 0020,
// enclos ADR 0085): the app records a voice clip and plays one, and uses no
// speech recognition or synthesis of its own.

/** A voice clip as the protocol takes one (enclos-protocol's `VOICE_TYPES`): 16 kHz mono 16-bit PCM in a WAV file. */
internal const val VOICE_MIME = "audio/wav"
internal const val VOICE_NAME = "turn.wav"
internal const val VOICE_SAMPLE_RATE = 16_000

/**
 * Whether a conversation offers voice mode: its agent takes spoken turns
 * (`voice`), it is not a [group], and the [bridge] takes a message with a
 * file (`message.begin`), which a voice clip is sent as.
 */
internal fun voiceAvailable(group: Boolean, bridge: Boolean, agent: Boolean) = !group && bridge && agent

internal fun validVoiceClip(name: String, mime: String, size: Int): Boolean =
    size in 1..MAX_SEND_FILE_BYTES && validSendFileName(name) && name.endsWith(".wav") && mime == VOICE_MIME

/** What a person's spoken message shows until the runtime says what it heard. */
internal const val SPOKEN_PLACEHOLDER = "Spoken message"

/** The words a message shows: for a person's spoken one, what the runtime heard in it, or the words it was sent with. */
val Line.shownText: String get() = if (spoken && from != "agent") heard ?: text.ifEmpty { SPOKEN_PLACEHOLDER } else text

/** A spoken message's one file is its audio, played in voice mode: it is not shown as a file. */
val Line.shownAttachments: List<Attachment> get() = if (spoken) emptyList() else attachments

/** An agent's spoken message with no words (they come in a message of their own): nothing to show. */
val Line.unshown: Boolean get() = spoken && from == "agent" && text.isBlank()

/** The audio of an agent's spoken reply: its one `audio/…` file. */
internal val Line.spokenAudio: Attachment? get() =
    if (spoken && from == "agent") attachments.singleOrNull()?.takeIf { it.mediaType.startsWith("audio/") } else null

/**
 * Whether what the runtime heard is the person asking to end voice mode:
 * one of [words] as the whole turn, whatever its case, with or without a
 * final full stop or exclamation mark.
 */
internal fun asksToStop(heard: String, words: Collection<String>): Boolean {
    val said = heard.trim().trimEnd('.', '!').trim().lowercase()
    return said.isNotEmpty() && words.any { it.trim().lowercase() == said }
}

/** Where a voice conversation is. */
enum class VoicePhase {
    /** The microphone is open and nobody speaks. */
    Listening,
    /** The person is speaking. */
    Hearing,
    /** A turn was sent and the agent has not answered it. */
    Working,
    /** The agent's reply is playing. */
    Speaking,
}

/** The sounds voice mode makes, so that nothing needs looking at. */
enum class VoiceCue {
    /** A turn was sent. */
    Sent,
    /** The agent is still working. */
    Working,
    /** A reply came as text, with nothing to play. */
    TextReply,
    /** A question or a runtime approval waits on the screen. */
    Attention,
    /** A turn was not sent, or a reply could not be played. */
    Error,
    /** The agent took the call. */
    Answered,
}

/** What voice mode shows. */
data class VoiceState(
    val phase: VoicePhase = VoicePhase.Listening,
    /** The catch-up asked for as voice mode opened has not come: the person may speak without waiting for it. */
    val catchingUp: Boolean = false,
    /** What the runtime heard in the person's last turn. */
    val heard: String? = null,
    /** The agent's last reply, as text. */
    val reply: String? = null,
    /** That reply answered a spoken turn with no audio: the person has to read it. */
    val silent: Boolean = false,
    /** A question or a runtime approval of this conversation waits to be answered on the screen. */
    val waiting: Boolean = false,
    /** Why the last turn was not sent or the last reply not played. */
    val problem: String? = null,
    /** Another app holds the audio (a call): nothing is recorded or played until it ends. */
    val paused: Boolean = false,
)

/** What voice mode asks of the phone. */
sealed interface VoiceAction {
    /** Words to send as a spoken turn (`message.send` with `spoken`): the request for a catch-up. */
    data class SendText(val text: String) : VoiceAction
    /** A voice clip to send as a spoken turn (`message.begin` with `spoken`). */
    class SendClip(val wav: ByteArray) : VoiceAction
    data class Play(val audio: Attachment) : VoiceAction
    data object StopPlaying : VoiceAction
    data class Cue(val cue: VoiceCue) : VoiceAction
    /** Voice mode ends: the person said so, or, with [why] in words safe to show, the phone cannot go on. */
    data class End(val why: String? = null) : VoiceAction
}

/**
 * One voice conversation: what to do on each thing the person, the bridge
 * and the phone's audio do, and what to show ([state]). It holds no audio
 * and sends nothing itself: every method returns what the phone is to do.
 *
 * A turn is the person's clip, sent when they pause; the agent's reply
 * comes as a spoken message whose audio plays, or as text alone when the
 * runtime could not synthesize it. Replies play in the order they come, one
 * after the other. Speaking while a reply plays stops it, and drops those
 * that waited behind it.
 * A runtime approval or a question is announced and left for the screen:
 * the words of a spoken turn decide nothing (enclos ADR 0085).
 */
class VoiceMode(private val catchUp: String, private val stopWords: Collection<String>) {
    var state = VoiceState()
        private set

    /**
     * A reply of the agent came. The catch-up stops being waited for on a refusal, a failed send or
     * a disconnection too: only this says that the agent answered.
     */
    var replied = false
        private set

    /** Turns handed to the host's connection whose reply has not come. */
    private var pending = 0
    /** Turns recorded that wait to go to the host's connection ([VoiceAction.SendClip] asked, [turnSent] not yet said). */
    private var queued = 0
    /** A spoken reply came without words: the next text reply is its words, not a reply of its own. */
    private var wordsToCome = false
    /** The `seq` of the person's newest spoken message, whose words [heard] shows. */
    private var lastTurn = -1L
    /** How many [stillWorking] in a row found the agent not working. */
    private var idle = 0
    private var waitingFor = 0
    /** Spoken replies that came while another played, in the order they came: each plays after the one before. */
    private val toPlay = ArrayDeque<Waiting>()

    /** A reply waiting to be played: its audio, and its words once known. */
    private class Waiting(val audio: Attachment, var text: String?)

    /**
     * Voice mode opened: the agent is asked for a catch-up, to answer aloud. It may take a
     * while, and the person need not wait for it: meanwhile voice mode listens.
     */
    fun opened(): List<VoiceAction> {
        pending = 1
        idle = 0
        state = state.copy(phase = VoicePhase.Listening, catchingUp = true)
        return listOf(VoiceAction.SendText(catchUp))
    }

    /** The person started to speak: a reply that plays stops, and those waiting behind it are not played. */
    fun speechStarted(): List<VoiceAction> {
        val playing = state.phase == VoicePhase.Speaking
        toPlay.clear()
        state = state.copy(phase = VoicePhase.Hearing)
        return if (playing) listOf(VoiceAction.StopPlaying) else emptyList()
    }

    /** What was heard held too little speech to be a turn. */
    fun speechDropped(): List<VoiceAction> {
        if (state.phase == VoicePhase.Hearing) rest()
        return emptyList()
    }

    /**
     * The person paused: their turn goes, whether or not the agent is still working on the one
     * before. It may wait behind another message with files: the phone says [turnSent] once it is
     * handed to the host's connection, or [turnDropped]. Without [room] (too many turns already
     * wait to go to the bridge) it is not taken: said, and for the person to say again.
     */
    fun turnRecorded(wav: ByteArray, room: Boolean = true): List<VoiceAction> {
        if (!room) {
            state = state.copy(problem = TOO_MANY_TURNS)
            if (state.phase == VoicePhase.Hearing) rest()
            return listOf(VoiceAction.Cue(VoiceCue.Error))
        }
        queued++
        wordsToCome = false
        state = state.copy(phase = VoicePhase.Working, heard = null, reply = null, silent = false, problem = null)
        return listOf(VoiceAction.SendClip(wav))
    }

    /** The oldest turn that waited was handed to the host's connection: only now is it said to be sent. */
    fun turnSent(): List<VoiceAction> {
        if (queued == 0) return emptyList()
        queued--
        pending++
        idle = 0
        return listOf(VoiceAction.Cue(VoiceCue.Sent))
    }

    /** A turn that waited could not start to go: [why], in words safe to show. It was never said to be sent. */
    fun turnDropped(why: String): List<VoiceAction> {
        queued = (queued - 1).coerceAtLeast(0)
        state = state.copy(problem = why)
        if (state.phase == VoicePhase.Working) rest()
        return listOf(VoiceAction.Cue(VoiceCue.Error))
    }

    /**
     * A turn handed to the connection did not reach the agent, or may not have: [why], in words
     * safe to show. Only the turn is settled: a catch-up not yet answered is still waited for.
     */
    fun notSent(why: String): List<VoiceAction> {
        pending = (pending - 1).coerceAtLeast(if (state.catchingUp) 1 else 0)
        return said(why)
    }

    /** The catch-up asked for did not reach the agent, or may not have: [why], in words safe to show. It is no longer waited for. */
    fun catchUpNotSent(why: String): List<VoiceAction> {
        settledOne()
        return said(why)
    }

    private fun said(why: String): List<VoiceAction> {
        state = state.copy(problem = why)
        if (state.phase == VoicePhase.Working) rest()
        return listOf(VoiceAction.Cue(VoiceCue.Error))
    }

    /**
     * Voice mode cannot go on (the microphone would not open or stopped giving sound, the agent
     * takes no spoken turn any more): [why], in words safe to show. It ends, saying so: a voice
     * view left listening with no microphone would hear nothing and say nothing of it.
     */
    fun failed(why: String): List<VoiceAction> {
        toPlay.clear()
        state = state.copy(problem = why)
        return listOf(VoiceAction.StopPlaying, VoiceAction.Cue(VoiceCue.Error), VoiceAction.End(why))
    }

    /**
     * A message of the conversation came from the bridge. A person's spoken one is this voice
     * conversation's turn only when [own]: one spoken on another device is not what was said here.
     */
    fun message(line: Line, own: Boolean = true): List<VoiceAction> {
        if (line.from != "agent") {
            // The person's own spoken turn, as the bridge stored it.
            if (!own || !line.spoken || line.attachments.isEmpty() || line.seq < lastTurn) return emptyList()
            lastTurn = line.seq
            return line.heard?.let { heard(line.seq, it) } ?: emptyList()
        }
        if (line.kind != "reply") return emptyList()
        val audio = line.spokenAudio
        if (audio != null) {
            replied = true
            settledOne()
            wordsToCome = line.text.isBlank()
            // One plays already: this one plays after it, and shows its words then.
            if (state.phase == VoicePhase.Speaking) {
                toPlay.addLast(Waiting(audio, line.text.ifBlank { null }))
                return emptyList()
            }
            state = state.copy(reply = line.text.ifBlank { null }, silent = false, problem = null)
            // The person is speaking: what they interrupt before it starts is shown, not played.
            if (state.phase == VoicePhase.Hearing || state.paused) return emptyList()
            state = state.copy(phase = VoicePhase.Speaking)
            return listOf(VoiceAction.Play(audio))
        }
        if (line.text.isBlank()) return emptyList()
        replied = true
        if (wordsToCome) {
            wordsToCome = false
            // The words of a reply that still waits to be played: shown when it plays.
            val waits = toPlay.lastOrNull()
            if (waits != null && waits.text == null) waits.text = line.text
            else state = state.copy(reply = line.text, problem = null)
            return emptyList()
        }
        state = state.copy(reply = line.text, silent = pending > 0, problem = null)
        if (pending == 0) return emptyList()
        // The reply to a spoken turn, with nothing to play: a cue, and its text on the screen.
        settledOne()
        if (state.phase == VoicePhase.Working) rest()
        return listOf(VoiceAction.Cue(VoiceCue.TextReply))
    }

    /** The runtime said what it heard in the spoken message [seq]. */
    fun heard(seq: Long, text: String): List<VoiceAction> {
        if (seq != lastTurn) return emptyList()
        state = state.copy(heard = text)
        return if (asksToStop(text, stopWords)) listOf(VoiceAction.StopPlaying, VoiceAction.End()) else emptyList()
    }

    /**
     * Every few seconds: while a turn or the catch-up waits and the agent
     * [working] on it, a quiet cue. A turn the agent stopped working on without a reply is
     * no longer waited for; one that still waits to go to the host is.
     */
    fun stillWorking(working: Boolean): List<VoiceAction> {
        if (state.phase == VoicePhase.Listening && state.catchingUp) {
            // An agent that stopped without it sends none.
            if (!working) {
                if (++idle >= 2) settledOne()
                return emptyList()
            }
            idle = 0
            // It is on the line and prepares its first words: the quiet cue says so, as for any turn.
            return if (state.paused) emptyList() else listOf(VoiceAction.Cue(VoiceCue.Working))
        }
        if (state.phase != VoicePhase.Working) return emptyList()
        if (working) {
            idle = 0
            // Another app holds the audio (a call): no sound over it.
            return if (state.paused) emptyList() else listOf(VoiceAction.Cue(VoiceCue.Working))
        }
        if (++idle < 2) return emptyList()
        pending = 0
        state = state.copy(catchingUp = false)
        rest()
        return emptyList()
    }

    /**
     * The reply stopped playing: at its end, or because it could not be played ([failed]). One
     * that waited behind it plays next.
     */
    fun playbackEnded(failed: Boolean = false): List<VoiceAction> {
        val actions = mutableListOf<VoiceAction>()
        if (failed) {
            state = state.copy(problem = "The reply could not be played. Its text is in the conversation.")
            actions += VoiceAction.Cue(VoiceCue.Error)
        }
        if (state.phase != VoicePhase.Speaking) return actions
        val next = toPlay.removeFirstOrNull()
        if (next == null) {
            rest()
            return actions
        }
        // Its words; one without them yet shows the reply before until they come.
        if (next.text != null) state = state.copy(reply = next.text)
        actions += VoiceAction.Play(next.audio)
        return actions
    }

    /** The centre control was tapped: a reply that plays stops, and those waiting behind it are not played. */
    fun tapped(): List<VoiceAction> {
        if (state.phase != VoicePhase.Speaking) return emptyList()
        toPlay.clear()
        rest()
        return listOf(VoiceAction.StopPlaying)
    }

    /** [count] questions and runtime approvals of the conversation wait for the person: one more is announced. */
    fun waiting(count: Int): List<VoiceAction> {
        val more = count > waitingFor
        waitingFor = count
        state = state.copy(waiting = count > 0)
        return if (more) listOf(VoiceAction.Cue(VoiceCue.Attention)) else emptyList()
    }

    /** Another app took the audio (a call), or gave it back. */
    fun paused(on: Boolean): List<VoiceAction> {
        if (on == state.paused) return emptyList()
        val playing = state.phase == VoicePhase.Speaking
        if (on) toPlay.clear()
        state = state.copy(paused = on)
        if (on && (playing || state.phase == VoicePhase.Hearing)) rest()
        return if (on && playing) listOf(VoiceAction.StopPlaying) else emptyList()
    }

    /**
     * The host's connection ended. A turn that waited to go is dropped with it, each said by a
     * cue of its own and counted in the problem shown; turns already handed over may not have
     * reached the agent, said once for all of them.
     */
    fun disconnected(): List<VoiceAction> {
        val dropped = queued
        val doubted = pending > 0
        queued = 0
        pending = 0
        state = state.copy(catchingUp = false, problem = when {
            dropped == 1 -> "$DISCONNECTED Your last turn was not sent: say it again."
            dropped > 1 -> "$DISCONNECTED $dropped turns were not sent: say them again."
            doubted -> "$DISCONNECTED Your last turn may not have reached the agent."
            else -> DISCONNECTED
        })
        if (state.phase == VoicePhase.Working) rest()
        return List(dropped + if (doubted) 1 else 0) { VoiceAction.Cue(VoiceCue.Error) }
    }

    /** One of what was asked is answered, or will not be: the catch-up first, as it was asked first. */
    private fun settledOne() {
        pending = (pending - 1).coerceAtLeast(0)
        state = state.copy(catchingUp = false)
    }

    /** Back to waiting for a turn still to go or a reply still to come, else to listening. The catch-up is not waited for. */
    private fun rest() {
        state = state.copy(phase = if (pending > (if (state.catchingUp) 1 else 0) || queued > 0) VoicePhase.Working else VoicePhase.Listening)
    }

    companion object {
        const val DISCONNECTED = "The connection to the host ended."
        const val TOO_MANY_TURNS = "Too many turns wait to be sent: this one was not. Say it again in a moment."
    }
}
