package io.github.victorbonnet.enclos

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.media.AudioManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.io.File

/**
 * What voice mode needs of the phone itself: its microphone, what it plays,
 * the service that keeps it on, and its words. [AndroidVoicePhone] is the
 * phone's; a test gives [VoiceSession] another, with no audio.
 */
internal interface VoicePhone {
    /** The request for a catch-up sent as voice mode opens. */
    val catchUp: String
    /** The words that, as a whole turn, end voice mode. */
    val stopWords: List<String>

    fun microphoneGranted(): Boolean

    /** Keeps voice mode on with the screen off, for a conversation with [agent]; [stop] is what its Stop does. Whether it may. */
    fun keepOn(agent: String, stop: () -> Unit): Boolean
    /** Voice mode ended: nothing keeps it on. */
    fun letGo()

    /** Another call holds the audio. Observed for the whole call, even with the microphone closed. */
    val audioHeld: Flow<Boolean>

    /** Opens the microphone. [onFailed]: it could not be opened, or stopped giving sound. */
    fun listen(onEvent: (TurnEvent) -> Unit, onFailed: () -> Unit)
    /** Closes the microphone; what was being said is dropped. */
    fun stopListening()
    /** How loud the microphone hears now, from 0 to 1; 0 while it is closed. */
    val level: Float get() = 0f
    /** Whether the open microphone has given nothing but zeros for a while: the phone's microphone access is off, or another app holds it. */
    val silent: Boolean get() = false

    /** Where the agent is heard now. */
    val output: VoiceOutput get() = VoiceOutput.Speaker
    /** From the headphones to the phone's speaker, or back. Nothing without headphones. */
    fun switchOutput() {}

    /** Plays [file], then calls [done] once: whether it played, or could not be. */
    fun play(file: File, done: (played: Boolean) -> Unit)
    /** Stops what plays, without calling its `done`. */
    fun stopPlaying()
    fun cue(cue: VoiceCue)
    /** Rings ([on]) as a call not yet answered does, until asked to stop. */
    fun ring(on: Boolean) {}
}

/** Where the agent is heard. [SpeakerChosen]: the phone's speaker, by the person's choice, with headphones connected. */
internal enum class VoiceOutput { Speaker, SpeakerChosen, Headphones, Bluetooth }

/** The phone's own: [VoiceCapture], [VoiceAudio] and [VoiceService]. */
internal class AndroidVoicePhone(private val app: Application) : VoicePhone {
    private val audio by lazy { VoiceAudio(app) }
    private var capture: VoiceCapture? = null

    override val catchUp: String get() = app.getString(R.string.voice_catch_up)
    override val stopWords: List<String> get() = app.resources.getStringArray(R.array.voice_stop_words).toList()

    override fun microphoneGranted() = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun keepOn(agent: String, stop: () -> Unit) = VoiceService.start(app, agent, stop)
    override fun letGo() {
        // The choice was this call's.
        audio.speaker = false
        audio.ring(false)
        VoiceService.stop()
    }

    @Volatile private var held = false
    override val audioHeld = flow {
        val manager = app.getSystemService(AudioManager::class.java)
        while (true) {
            held = manager != null && manager.mode != AudioManager.MODE_NORMAL
            emit(held)
            delay(500)
        }
    }

    @Suppress("MissingPermission") // [VoiceSession.start] opens it only once [microphoneGranted].
    override fun listen(onEvent: (TurnEvent) -> Unit, onFailed: () -> Unit) {
        capture?.stop()
        capture = VoiceCapture(held = { held }, playing = { audio.loud }, echoing = { audio.replying && output.let { it == VoiceOutput.Speaker || it == VoiceOutput.SpeakerChosen } }, onEvent = onEvent, onFailed = onFailed).also { it.start() }
    }

    override val level: Float get() = capture?.level ?: 0f
    override val silent: Boolean get() = capture?.silent ?: false

    @Volatile private var lookedAt = 0L
    @Volatile private var connected = VoiceOutput.Speaker

    /** Headphones, a headset, a hearing aid: the microphone hears none of it. Looked up at most twice a second. */
    override val output: VoiceOutput get() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (lookedAt == 0L || now - lookedAt >= 500) {
            lookedAt = now
            val types = app.getSystemService(android.media.AudioManager::class.java)?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).orEmpty().map { it.type }
            connected = when {
                types.any { it in BLUETOOTH } -> VoiceOutput.Bluetooth
                types.any { it in WIRED } -> VoiceOutput.Headphones
                else -> VoiceOutput.Speaker
            }
        }
        return if (connected != VoiceOutput.Speaker && audio.speaker) VoiceOutput.SpeakerChosen else connected
    }

    override fun switchOutput() {
        if (output != VoiceOutput.Speaker) audio.speaker = !audio.speaker
    }

    private companion object {
        val WIRED = setOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET,
        )
        val BLUETOOTH = setOf(
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            android.media.AudioDeviceInfo.TYPE_BLE_HEADSET, android.media.AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }

    override fun stopListening() {
        capture?.stop()
        capture = null
    }

    override fun play(file: File, done: (played: Boolean) -> Unit) = audio.play(file, done)
    override fun stopPlaying() = audio.stop()
    override fun cue(cue: VoiceCue) = audio.cue(cue)
    override fun ring(on: Boolean) = audio.ring(on)
}
