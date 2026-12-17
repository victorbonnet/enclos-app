package io.github.victorbonnet.enclos

import android.Manifest
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresPermission

/**
 * The open microphone of voice mode: 16 kHz mono 16-bit PCM from the
 * source Android gives speech recognition, whose loudness it defines for
 * every phone ([TurnSettings.minLevel]; the source for calls is tuned for a
 * phone held to the ear, and defines none), with the phone's echo canceller
 * and noise suppressor where it has them, read a frame at a time on a thread
 * of its own and given to a [TurnDetector]. Nothing it records is kept
 * beyond the turn being spoken, which is handed to [onEvent] on the main
 * thread; nothing is written to the phone's storage.
 *
 * While another app holds the audio for a call ([AudioManager.getMode] is
 * not normal), what the microphone gives is not the person talking to the
 * agent: nothing is detected, and [onPaused] says so.
 */
internal class VoiceCapture(
    context: Context,
    /** Whether the phone is playing a reply or a cue now, which the microphone may hear. */
    private val playing: () -> Boolean,
    /**
     * Whether the phone's own speaker plays a reply now. The microphone hears it as loudly as it
     * hears the person, and the phone's echo canceller does not take it out: sent as a turn, the
     * agent would be answering itself. Nothing is detected meanwhile; a tap interrupts the reply.
     * Through headphones the microphone hears none of it, and speaking interrupts.
     */
    private val echoing: () -> Boolean,
    private val onEvent: (TurnEvent) -> Unit,
    private val onPaused: (Boolean) -> Unit,
    /** The microphone could not be opened, or stopped giving sound. */
    private val onFailed: () -> Unit,
) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var running = false

    /** How loud the microphone's last frame was, from 0 (silence) to 1 (loud speech): what the voice view moves with. Never its sound. */
    @Volatile var level = 0f
        private set

    /** Whether the microphone has given nothing but zeros for three seconds: a real one never does, even in silence. */
    @Volatile var silent = false
        private set

    /** The last second's loudest level, the room's and the bar of speech. */
    @Volatile var hearing: String? = null
        private set
    private var thread: Thread? = null

    /** Opens the microphone. The person granted it before ([Manifest.permission.RECORD_AUDIO]). */
    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    fun start() {
        if (running) return
        running = true
        thread = Thread({ record() }, "voice-capture").also { it.start() }
    }

    /** Closes the microphone; what was being said is dropped. */
    fun stop() {
        running = false
        level = 0f
        thread?.interrupt()
        thread = null
    }

    private fun tell(block: () -> Unit) {
        main.post { if (running) block() }
    }

    @RequiresPermission(Manifest.permission.RECORD_AUDIO)
    private fun record() {
        val settings = TurnSettings()
        val samples = settings.frameSamples
        val least = AudioRecord.getMinBufferSize(settings.sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (least <= 0) return tell(onFailed)
        val record = try {
            // Half a second of room, so a slow moment on this thread loses no sound.
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, settings.sampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(least, settings.sampleRate))
        } catch (e: IllegalArgumentException) {
            return tell(onFailed)
        }
        // Each is the phone's own, where it has one; without them the detector's higher bar while a reply plays is what is left.
        var echo: AcousticEchoCanceler? = null
        var noise: NoiseSuppressor? = null
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) return tell(onFailed)
            echo = runCatching { if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(record.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
            noise = runCatching { if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(record.audioSessionId)?.apply { enabled = true } else null }.getOrNull()
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) return tell(onFailed)
            val detector = TurnDetector(settings)
            var paused = false
            var frames = 0
            var peak = 0.0
            var deaf = false
            var zeros = 0
            var loudest = 0.0
            while (running) {
                val frame = ShortArray(samples)
                var got = 0
                while (got < samples && running) {
                    val read = record.read(frame, got, samples - got)
                    if (read < 0) return tell(onFailed)
                    got += read
                }
                if (!running) break
                // Twice a second: whether a call holds the audio.
                if (frames++ % 25 == 0) {
                    val now = audio != null && audio.mode != AudioManager.MODE_NORMAL
                    if (now != paused) {
                        paused = now
                        detector.reset()
                        tell { onPaused(now) }
                    }
                }
                if (paused) {
                    level = 0f
                    continue
                }
                if (echoing()) {
                    // The agent's own voice from the speaker: not the person's turn, and not their level.
                    if (!deaf) {
                        deaf = true
                        detector.reset()
                        android.util.Log.i("enclos", "voice: closed to the reply on the speaker")
                    }
                    level = 0f
                    continue
                }
                deaf = false
                zeros = if (frame.all { it == 0.toShort() }) zeros + 1 else 0
                silent = zeros >= settings.frames(SILENT_MS)
                val event = detector.feed(frame, playing())
                val loud = detector.level
                level = shownLevel(loud)
                loudest = maxOf(loudest, loud)
                if (frames % 50 == 0) {
                    hearing = "mic ${loudest.toInt()} · room ${detector.noise.toInt()} · speech from ${detector.bar.toInt()}"
                    loudest = 0.0
                }
                peak = maxOf(peak, loud)
                // Every five seconds, levels only: whether the microphone gives sound, and the room it is compared with.
                if (frames % 250 == 0) {
                    android.util.Log.i("enclos", "voice: microphone peak ${peak.toInt()} over 5 s, room ${detector.noise.toInt()}")
                    peak = 0.0
                }
                event?.let {
                    android.util.Log.i("enclos", "voice: " + when (event) {
                        TurnEvent.Started -> "speech started"
                        TurnEvent.Dropped -> "speech dropped, too short"
                        is TurnEvent.Turn -> "turn recorded, ${event.pcm.size / settings.sampleRate} s"
                    })
                    tell { onEvent(event) }
                }
            }
        } catch (e: IllegalStateException) {
            tell(onFailed)
        } finally {
            runCatching { echo?.release() }
            runCatching { noise?.release() }
            runCatching { record.stop() }
            record.release()
        }
    }

    private companion object {
        const val SILENT_MS = 3_000
    }
}
