package io.github.victorbonnet.enclos

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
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

    /** Opens the microphone. [onFailed]: it could not be opened, or stopped giving sound. */
    fun listen(onEvent: (TurnEvent) -> Unit, onPaused: (Boolean) -> Unit, onFailed: () -> Unit)
    /** Closes the microphone; what was being said is dropped. */
    fun stopListening()
    /** How loud the microphone hears now, from 0 to 1; 0 while it is closed. */
    val level: Float get() = 0f
    /** Whether the open microphone has given nothing but zeros for a while: the phone's microphone access is off, or another app holds it. */
    val silent: Boolean get() = false
    /** The microphone's loudest level of the last second, the room's, and what counts as speech: levels only, for a test build. */
    val hearing: String? get() = null

    /** Plays [file], then calls [done] once: whether it played, or could not be. */
    fun play(file: File, done: (played: Boolean) -> Unit)
    /** Stops what plays, without calling its `done`. */
    fun stopPlaying()
    fun cue(cue: VoiceCue)
}

/** The phone's own: [VoiceCapture], [VoiceAudio] and [VoiceService]. */
internal class AndroidVoicePhone(private val app: Application) : VoicePhone {
    private val audio by lazy { VoiceAudio(app) }
    private var capture: VoiceCapture? = null

    override val catchUp: String get() = app.getString(R.string.voice_catch_up)
    override val stopWords: List<String> get() = app.resources.getStringArray(R.array.voice_stop_words).toList()

    override fun microphoneGranted() = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    override fun keepOn(agent: String, stop: () -> Unit) = VoiceService.start(app, agent, stop)
    override fun letGo() = VoiceService.stop()

    @Suppress("MissingPermission") // [VoiceSession.start] opens it only once [microphoneGranted].
    override fun listen(onEvent: (TurnEvent) -> Unit, onPaused: (Boolean) -> Unit, onFailed: () -> Unit) {
        capture?.stop()
        capture = VoiceCapture(app, playing = { audio.loud }, echoing = { audio.replying && !private() }, onEvent = onEvent, onPaused = onPaused, onFailed = onFailed).also { it.start() }
    }

    override val level: Float get() = capture?.level ?: 0f
    override val silent: Boolean get() = capture?.silent ?: false
    override val hearing: String? get() = capture?.hearing

    @Volatile private var privateAt = 0L
    @Volatile private var privateNow = false

    /** Whether sound goes to the person's ears alone (headphones, a headset, a hearing aid), so that the microphone hears none of it. Looked up at most twice a second. */
    private fun private(): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - privateAt < 500) return privateNow
        privateAt = now
        val outputs = app.getSystemService(android.media.AudioManager::class.java)?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
        privateNow = outputs.any { it.type in PRIVATE_OUTPUTS }
        return privateNow
    }

    private companion object {
        val PRIVATE_OUTPUTS = setOf(
            android.media.AudioDeviceInfo.TYPE_WIRED_HEADSET, android.media.AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            android.media.AudioDeviceInfo.TYPE_USB_HEADSET, android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO, android.media.AudioDeviceInfo.TYPE_BLE_HEADSET,
            android.media.AudioDeviceInfo.TYPE_HEARING_AID,
        )
    }

    override fun stopListening() {
        capture?.stop()
        capture = null
    }

    override fun play(file: File, done: (played: Boolean) -> Unit) = audio.play(file, done)
    override fun stopPlaying() = audio.stop()
    override fun cue(cue: VoiceCue) = audio.cue(cue)
}
