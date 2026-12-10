package io.github.victorbonnet.enclos

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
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
    /** Sends a spoken turn's words; the id of its frame, or none when it did not go. */
    fun sendText(c: Conversation, text: String): String?
    /** Sends a spoken turn's voice clip as a message with one file; why it did not start, or `null`. */
    fun sendClip(c: Conversation, wav: ByteArray): String?
    /** The conversation's one message with files, which a voice clip is while it goes. */
    fun clip(c: Conversation): FilePhase
    fun dismissClip(c: Conversation, id: String)
    fun fetch(host: String, audio: Attachment)
    fun file(id: String): FileState?
    /** Whether the conversation's agent shows at work. */
    fun working(conversation: String): Boolean
    /** How many questions and runtime approvals of the conversation wait for the person. */
    fun waiting(c: Conversation): Int
    fun agentLabel(c: Conversation): String
}

/**
 * Voice mode on the phone: at most one spoken conversation, with its open
 * microphone ([VoiceCapture]), what it plays ([VoiceAudio]) and the service
 * that keeps it on with the screen off ([VoiceService]). What to do on each
 * event is [VoiceMode]'s; this does it. Everything here runs on the main
 * thread; the microphone's thread only reads whether something plays.
 *
 * A turn is sent as any message with a file, so its receipt, refusals and
 * unknown delivery are those of [SendingFiles]. Voice mode retries none
 * itself: a turn refused or of unknown delivery is said by a cue and on
 * the screen, dropped, and said again by the person, so none is sent twice.
 */
internal class VoiceSession(private val app: Application, private val scope: CoroutineScope, private val host: VoiceHost) {
    /** The conversation in voice mode; none while it is off. */
    var active by mutableStateOf<ConversationKey?>(null)
        private set

    /** What its screen shows. */
    var state by mutableStateOf(VoiceState())
        private set

    private var mode: VoiceMode? = null
    private var capture: VoiceCapture? = null
    private val audio by lazy { VoiceAudio(app) }
    private var jobs: Job? = null
    private var playing: Job? = null
    /** The ids of the spoken words sent (the catch-up asked for), to know their refusal. */
    private val texts = mutableSetOf<String>()
    /** The ids of the voice clips sent, and of those whose failure was said already. */
    private val clips = mutableSetOf<String>()
    private val told = mutableSetOf<String>()
    /** A turn recorded while the one before was still going to the bridge: it goes next. */
    private var queued: ByteArray? = null

    private fun conversation(): Conversation? = active?.let(host::conversation)

    /**
     * Opens voice mode for [c]: the microphone, at once, and the request for
     * a catch-up. The person granted the microphone just before, and the app
     * is on screen (a tap), which the service needs to start. Why it did not
     * open, or `null`.
     */
    fun start(c: Conversation): String? {
        if (!host.offersVoice(c)) return "This agent takes no spoken turns."
        if (!host.connected(c.host)) return "Not connected to ${c.host}."
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return MICROPHONE_REFUSED
        stop()
        if (!VoiceService.start(app, host.agentLabel(c), ::stop)) return "Voice mode could not start."
        val machine = VoiceMode(app.getString(R.string.voice_catch_up), app.resources.getStringArray(R.array.voice_stop_words).toList())
        mode = machine
        active = ConversationKey(c.host, c.id)
        capture = VoiceCapture(
            app,
            playing = { audio.loud },
            onEvent = { event ->
                when (event) {
                    TurnEvent.Started -> step { speechStarted() }
                    TurnEvent.Dropped -> step { speechDropped() }
                    is TurnEvent.Turn -> step { turnRecorded(wav(event.pcm)) }
                }
            },
            onPaused = { on -> step { paused(on) } },
            onFailed = { step { failed("The microphone could not be opened.") } },
        ).also { it.start() }
        step { opened() }
        jobs = scope.launch {
            // The conversation left the phone (deleted, its host forgotten): nothing to talk in.
            launch { snapshotFlow { active?.let(host::conversation) == null }.first { it }; stop() }
            launch { snapshotFlow { conversation()?.let(host::waiting) ?: 0 }.collect { count -> step { waiting(count) } } }
            while (true) {
                delay(WORKING_CUE_MS)
                settled()
                step { stillWorking(active?.let { host.working(it.id) } == true) }
            }
        }
        return null
    }

    /** Ends voice mode: the microphone closes, what plays stops, the notification goes. A turn already going to the bridge still goes. */
    fun stop() {
        if (active == null && mode == null) return
        jobs?.cancel()
        jobs = null
        playing?.cancel()
        playing = null
        capture?.stop()
        capture = null
        audio.stop()
        VoiceService.stop()
        mode = null
        active = null
        queued = null
        texts.clear()
        clips.clear()
        told.clear()
        state = VoiceState()
    }

    /** The ViewModel ends. */
    fun close() = stop()

    /** The centre control was tapped. */
    fun tapped() = step { tapped() }

    /** A message of [conversation] came from [from]'s bridge. */
    fun received(from: String, conversation: String, line: Line) {
        if (active == ConversationKey(from, conversation)) step { message(line) }
    }

    /** The runtime said what it heard in the spoken message [seq]. */
    fun heard(from: String, conversation: String, seq: Long, text: String) {
        if (active == ConversationKey(from, conversation)) step { heard(seq, text) }
    }

    /**
     * The bridge's `error` about the frame [of]. A voice clip's is said here and left to
     * [SendingFiles] to settle; the spoken words' (the catch-up asked for) is said here only,
     * and this returns true: they are put in no field.
     */
    fun refused(from: String, of: String, code: String, reason: String): Boolean {
        if (active?.host != from) return false
        if (texts.remove(of)) {
            step { notSent(refusal(code, reason)) }
            return true
        }
        if (of in clips && told.add(of)) step { notSent(refusal(code, reason)) }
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
        if (id != null && id in clips && (phase is FilePhase.Failed || phase is FilePhase.Unknown)) {
            if (told.add(id)) step { notSent(if (phase is FilePhase.Failed) phase.reason else "Your last turn may not have reached the agent. Say it again.") }
            host.dismissClip(c, id)
        }
        val next = queued ?: return
        if (host.clip(c) == FilePhase.Draft) {
            queued = null
            sendClip(next)
        }
    }

    /** [from]'s connection ended: what went over it may not have arrived. */
    fun ended(from: String) {
        if (active?.host != from) return
        // Said once, for all of them.
        told += clips
        step { disconnected() }
        settled()
    }

    private fun refusal(code: String, reason: String) = when (code) {
        "agent_unavailable" -> "The agent is not connected: nothing was sent."
        "unsupported" -> "This agent takes no spoken turns now."
        else -> reason
    }

    private fun sendClip(wav: ByteArray) {
        val c = conversation() ?: return
        // One message with files goes at a time: this turn goes once the one before is settled.
        if (host.clip(c) is FilePhase.Sending || host.clip(c) is FilePhase.AwaitingAck) {
            queued = wav
            return
        }
        val why = host.sendClip(c, wav)
        if (why != null) return step { notSent(why) }
        host.clip(c).send()?.takeIf { it.spoken }?.let { clips += it.id }
    }

    private fun play(reply: Attachment) {
        val c = conversation() ?: return
        playing?.cancel()
        if (reply.size > Attachments.MOST_SIZE) return step { playbackEnded(failed = true) }
        host.fetch(c.host, reply)
        playing = scope.launch {
            val fetched = withTimeoutOrNull(FETCH_MS) {
                snapshotFlow { host.file(reply.id) }.first { it is FileState.Ready || it is FileState.Failed }
            }
            val file = (fetched as? FileState.Ready)?.file
            if (file == null) step { playbackEnded(failed = true) }
            else audio.play(file) { played -> step { playbackEnded(failed = !played) } }
        }
    }

    /** Has [VoiceMode] take one event, then does what it asks and shows its state. */
    private fun step(event: VoiceMode.() -> List<VoiceAction>) {
        val machine = mode ?: return
        val actions = machine.event()
        state = machine.state
        for (action in actions) {
            if (mode !== machine) return
            when (action) {
                is VoiceAction.SendText -> {
                    val id = conversation()?.let { host.sendText(it, action.text) }
                    if (id != null) texts += id else step { notSent("Not sent: not connected.") }
                }
                is VoiceAction.SendClip -> sendClip(action.wav)
                is VoiceAction.Play -> play(action.audio)
                VoiceAction.StopPlaying -> {
                    playing?.cancel()
                    audio.stop()
                }
                is VoiceAction.Cue -> audio.cue(action.cue)
                VoiceAction.End -> stop()
            }
        }
    }

    companion object {
        const val MICROPHONE_REFUSED = "Voice mode needs the microphone. Allow it in the app's settings."
        private const val WORKING_CUE_MS = 8_000L
        private const val FETCH_MS = 60_000L
    }
}
