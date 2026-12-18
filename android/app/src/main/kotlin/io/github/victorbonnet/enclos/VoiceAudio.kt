package io.github.victorbonnet.enclos

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File

/**
 * What voice mode plays: the agent's spoken reply, a file the runtime
 * synthesized and the app fetched as any attachment, and the cues, short
 * tones made here ([notesOf]), with the ring of a call not yet answered
 * ([RING]). All play as the assistant's sound, which
 * Android routes as it routes media: to the car or a Bluetooth speaker
 * when one is connected, else the phone's; or to the phone's [speaker],
 * when the person asks for it.
 *
 * A reply asks for the audio focus while it plays, letting others lower
 * their sound rather than stop. It is lowered itself while another app
 * speaks over it (a navigation prompt), and stops when one takes the audio
 * (a call).
 */
internal class VoiceAudio(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private var player: MediaPlayer? = null
    private var focus: AudioFocusRequest? = null
    /** The reply being played: a callback of an earlier one does nothing. */
    private var current: Any? = null
    @Volatile private var speaking = false
    @Volatile private var cueUntil = 0L
    private val tones = mutableMapOf<VoiceCue, ShortArray>()

    @Volatile private var replyUntil = 0L
    /** The ring of a call not yet answered, while it sounds. */
    private var ringTrack: AudioTrack? = null
    @Volatile private var ringing = false

    /** Whether the phone's own speaker plays, whatever is connected. Changes what plays at once. */
    @Volatile var speaker = false
        set(value) {
            field = value
            runCatching { player?.preferredDevice = chosen() }
            runCatching { ringTrack?.preferredDevice = chosen() }
        }

    /** The device to play on; none leaves it to Android. */
    private fun chosen(): AudioDeviceInfo? = if (!speaker) null
    else manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    /** Whether a reply, a cue or the ring sounds now: the microphone may hear it. Read from the capture's thread. */
    val loud: Boolean get() = replying || ringing || SystemClock.elapsedRealtime() < cueUntil

    /** Whether a reply sounds now, or stopped a moment ago and still rings in the room. Read from the capture's thread. */
    val replying: Boolean get() = speaking || SystemClock.elapsedRealtime() < replyUntil

    private fun attributes(content: Int) = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(content).build()

    /** Plays [file], then calls [done] once: whether it played to its end or was taken over, or could not be played. */
    fun play(file: File, done: (played: Boolean) -> Unit) {
        stop()
        val mine = Any()
        current = mine
        fun finish(played: Boolean) {
            if (current !== mine) return
            stop()
            done(played)
        }
        val speech = attributes(AudioAttributes.CONTENT_TYPE_SPEECH)
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(speech)
            .setOnAudioFocusChangeListener({ change ->
                if (current === mine) when (change) {
                    AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> runCatching { player?.setVolume(0.3f, 0.3f) }
                    AudioManager.AUDIOFOCUS_GAIN -> runCatching { player?.setVolume(1f, 1f) }
                    // A call, or another app playing: the reply stops; its text stays on the screen.
                    AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> finish(true)
                }
            }, main)
            .build()
        if (manager == null || manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return finish(false)
        focus = request
        try {
            // Held before anything that may throw, so that [stop] releases it then too.
            val made = MediaPlayer()
            player = made
            made.apply {
                setAudioAttributes(speech)
                setDataSource(file.path)
                setOnPreparedListener {
                    if (current === mine) {
                        speaking = true
                        it.preferredDevice = chosen()
                        it.start()
                    }
                }
                setOnCompletionListener { finish(true) }
                setOnErrorListener { _, _, _ -> finish(false); true }
                prepareAsync()
            }
        } catch (e: Exception) {
            // Not a sound file this phone plays, or gone from the cache.
            finish(false)
        }
    }

    /** Stops the reply being played, if any, without calling its `done`. */
    fun stop() {
        current = null
        if (speaking) replyUntil = SystemClock.elapsedRealtime() + REPLY_TAIL_MS
        speaking = false
        player?.let { runCatching { it.release() } }
        player = null
        focus?.let { manager?.abandonAudioFocusRequest(it) }
        focus = null
    }

    /** [pcm] ready to play as a sound of the app's own; it holds the samples itself. */
    private fun track(pcm: ShortArray): AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(attributes(AudioAttributes.CONTENT_TYPE_SONIFICATION))
        .setAudioFormat(AudioFormat.Builder().setSampleRate(CUE_RATE).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
        .setTransferMode(AudioTrack.MODE_STATIC)
        .setBufferSizeInBytes(pcm.size * 2)
        .build()
        .also { it.write(pcm, 0, pcm.size) }

    /** Rings ([on]), again and again, or stops at once. A phone that cannot make the sound stays quiet: the view still says it calls. */
    fun ring(on: Boolean) {
        if (on == (ringTrack != null)) return
        if (!on) {
            ringTrack?.let { runCatching { it.pause() }; runCatching { it.release() } }
            ringTrack = null
            ringing = false
            // The microphone hears it a little longer than it lasts.
            cueUntil = maxOf(cueUntil, SystemClock.elapsedRealtime() + 200)
            return
        }
        try {
            val pcm = tone(RING, CUE_RATE)
            val made = track(pcm)
            ringTrack = made
            made.setLoopPoints(0, pcm.size, -1)
            made.preferredDevice = chosen()
            made.play()
            ringing = true
        } catch (e: Exception) {
            ringTrack?.let { runCatching { it.release() } }
            ringTrack = null
            android.util.Log.w("enclos", "the ring could not be played: ${e.javaClass.simpleName}")
        }
    }

    /** Plays [cue]: a few soft notes, over whatever else sounds. */
    fun cue(cue: VoiceCue) {
        val pcm = tones.getOrPut(cue) { tone(notesOf(cue), CUE_RATE) }
        val ms = pcm.size * 1000L / CUE_RATE
        try {
            val track = track(pcm)
            track.preferredDevice = chosen()
            track.play()
            // The microphone hears it a little longer than it lasts.
            cueUntil = SystemClock.elapsedRealtime() + ms + 200
            main.postDelayed({ runCatching { track.release() } }, ms + 300)
        } catch (e: Exception) {
            // No sound can be made now: the screen still says what happened.
            android.util.Log.w("enclos", "a voice cue could not be played: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val CUE_RATE = 44_100
        /** How long after a reply stops the microphone still hears it in the room. */
        const val REPLY_TAIL_MS = 400L
    }
}
