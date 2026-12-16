package io.github.victorbonnet.enclos

import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

// Finding a turn in what the microphone hears, writing it as a WAV file, and
// the tones of the cues: plain arithmetic on samples, tested on the JVM.

/** How [TurnDetector] tells speech from the room. Times in milliseconds, levels in 16-bit amplitude (RMS). */
internal data class TurnSettings(
    val sampleRate: Int = VOICE_SAMPLE_RATE,
    val frameMs: Int = 20,
    /** Speech this long starts a turn. */
    val startMs: Int = 300,
    /** While a reply plays, what the microphone still hears of it must not start one: longer, and louder. */
    val startWhilePlayingMs: Int = 450,
    /** Silence this long ends the turn. */
    val endSilenceMs: Int = 1_200,
    /** What is kept from before the speech started, so its first sound is not cut. */
    val preRollMs: Int = 300,
    /** A turn is sent at this length even if the person still speaks. */
    val maxTurnMs: Int = 60_000,
    /** A clip with less speech than this is dropped. */
    val minSpeechMs: Int = 400,
    /** Silence kept after the last speech. */
    val tailMs: Int = 200,
    /**
     * Speech is this many times louder than the room's noise, and never quieter than [minLevel].
     * Android has its recognition microphone give an RMS of 2,500 for 90 dB of sound: speech at
     * arm's length, 60 to 70 dB, is 80 to 250, and a quiet room under 10.
     */
    val overNoise: Double = 3.0,
    val minLevel: Double = 60.0,
    val overNoiseWhilePlaying: Double = 5.0,
    val minLevelWhilePlaying: Double = 1_500.0,
) {
    val frameSamples: Int get() = sampleRate * frameMs / 1000
    fun frames(ms: Int): Int = (ms + frameMs - 1) / frameMs
}

/** What a frame of sound made of the turn. */
internal sealed interface TurnEvent {
    /** The person started to speak. */
    data object Started : TurnEvent
    /** What followed [Started] held too little speech. */
    data object Dropped : TurnEvent
    /** The person paused, or spoke for the longest a turn may be: their turn, pre-roll included. */
    class Turn(val pcm: ShortArray) : TurnEvent
}

/**
 * Finds the person's turns in the microphone's sound by its energy, a
 * frame ([TurnSettings.frameSamples] samples) at a time. The room's noise
 * is the quietest the last two seconds were: speech dips to it between
 * words, a car's steady noise never goes below itself. Speech is what
 * stays well above it: long enough, it starts a turn, and a long enough
 * silence ends it. A room that only got louder (an engine starting) may
 * start one, which is dropped once the room is known: it held no speech.
 */
internal class TurnDetector(private val settings: TurnSettings = TurnSettings()) {
    /** The room's noise, as followed so far. */
    var noise = 100.0
        private set
    /** The levels of the last frames heard with nothing playing, the room's noise being their lowest. */
    private val recent = ArrayDeque<Double>()
    private var speaking = false
    /** Frames kept, each with its level: before a turn, the pre-roll and what may be its start; in a turn, all of it. */
    private val kept = ArrayDeque<ShortArray>()
    private val levels = ArrayDeque<Double>()
    /** Before a turn: frames of speech in what may be its start, and of quiet since the last one. */
    private var onset = 0
    private var gap = 0
    /** In a turn: frames of silence since the last speech. */
    private var silent = 0

    /** Forgets what was being said: the microphone's sound was not the person's to send. What is known of the room stays. */
    fun reset() {
        speaking = false
        kept.clear()
        levels.clear()
        onset = 0; gap = 0; silent = 0
    }

    /** What speech must be louder than now, with nothing playing. */
    val bar: Double get() = bar(playing = false)

    /** What speech must be louder than, in the room as it is known. */
    private fun bar(playing: Boolean) =
        if (playing) maxOf(settings.minLevelWhilePlaying, noise * settings.overNoiseWhilePlaying)
        else maxOf(settings.minLevel, noise * settings.overNoise)

    /**
     * Takes one frame. While a reply is [playing] the microphone may still
     * hear some of it, so speech must be louder and longer to start a turn,
     * and the room's noise is not followed.
     */
    fun feed(frame: ShortArray, playing: Boolean = false): TurnEvent? {
        val level = rms(frame)
        if (!playing) follow(level)
        val over = bar(playing)
        kept.addLast(frame)
        levels.addLast(level)
        if (!speaking) {
            if (level > over) { onset++; gap = 0 } else if (onset > 0 && ++gap > settings.frames(100)) { onset = 0; gap = 0 }
            // Only the pre-roll is kept while nothing may be starting.
            if (onset == 0) while (kept.size > settings.frames(settings.preRollMs)) { kept.removeFirst(); levels.removeFirst() }
            if (onset < settings.frames(if (playing) settings.startWhilePlayingMs else settings.startMs)) return null
            speaking = true
            silent = 0
            onset = 0; gap = 0
            return TurnEvent.Started
        }
        // Once speaking, a softer syllable still counts: the end is a real silence.
        if (level > over * 0.6) silent = 0 else silent++
        val long = kept.size >= settings.frames(settings.maxTurnMs)
        if (silent < settings.frames(settings.endSilenceMs) && !long) return null
        // Counted against the room as it is known now: what only seemed speech when it began is none.
        val speech = bar(playing = false) * 0.6
        val enough = levels.count { it > speech } >= settings.frames(settings.minSpeechMs)
        // The closing silence goes, but for a short tail.
        repeat((silent - settings.frames(settings.tailMs)).coerceAtLeast(0)) { kept.removeLast() }
        val pcm = ShortArray(kept.sumOf { it.size })
        var at = 0
        kept.forEach { it.copyInto(pcm, at); at += it.size }
        reset()
        return if (enough) TurnEvent.Turn(pcm) else TurnEvent.Dropped
    }

    private fun follow(level: Double) {
        recent.addLast(level)
        if (recent.size > settings.frames(NOISE_WINDOW_MS)) recent.removeFirst()
        noise = (noise * 0.9 + recent.min() * 0.1).coerceIn(20.0, 4_000.0)
    }

    private companion object {
        const val NOISE_WINDOW_MS = 2_000
    }
}

/** A frame's level: the root of the mean of its samples' squares. */
internal fun rms(frame: ShortArray): Double {
    if (frame.isEmpty()) return 0.0
    var sum = 0.0
    for (s in frame) sum += s.toDouble() * s
    return sqrt(sum / frame.size)
}

/** How loud [level] (a frame's [rms]) shows, from 0 to 1, as the ear has it: a quiet room is 0, speech at arm's length near a half, a raised voice 1. */
internal fun shownLevel(level: Double): Float =
    if (level <= QUIET) 0f else (kotlin.math.ln(level / QUIET) / kotlin.math.ln(LOUD / QUIET)).coerceIn(0.0, 1.0).toFloat()

private const val QUIET = 20.0
private const val LOUD = 2_000.0

/** [pcm] made louder, so that speech from arm's length is heard by a speech-to-text: its peak near half of full scale, at most 20 times louder, never quieter. */
internal fun louder(pcm: ShortArray): ShortArray {
    val peak = pcm.maxOfOrNull { kotlin.math.abs(it.toInt()) } ?: 0
    if (peak == 0) return pcm
    val gain = (16_000.0 / peak).coerceAtMost(20.0)
    return if (gain <= 1.0) pcm else ShortArray(pcm.size) { (pcm[it] * gain).toInt().toShort() }
}

/** [pcm] (mono, 16-bit) as a WAV file's bytes: the 44-byte header, then the samples, least significant byte first. */
internal fun wav(pcm: ShortArray, sampleRate: Int = VOICE_SAMPLE_RATE): ByteArray {
    val data = pcm.size * 2
    val out = java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    out.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + data).put("WAVE".toByteArray(Charsets.US_ASCII))
    // The format: PCM, one channel, the rate, bytes a second, bytes a sample frame, bits a sample.
    out.put("fmt ".toByteArray(Charsets.US_ASCII)).putInt(16).putShort(1).putShort(1)
        .putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
    out.put("data".toByteArray(Charsets.US_ASCII)).putInt(data)
    pcm.forEach { out.putShort(it) }
    return out.array()
}

/** One note of a cue: [hz] for [ms], at [level] of full scale. */
internal data class Note(val hz: Double, val ms: Int, val level: Double)

/**
 * The notes of each cue: short, soft and unlike one another, made here
 * rather than read from sound files. Each is shorter than the speech that
 * starts a turn ([TurnSettings.startMs]), so the microphone hearing one
 * starts none.
 */
internal fun notesOf(cue: VoiceCue): List<Note> = when (cue) {
    VoiceCue.Sent -> listOf(Note(660.0, 70, 0.20), Note(880.0, 90, 0.20))
    VoiceCue.Working -> listOf(Note(440.0, 90, 0.07))
    VoiceCue.TextReply -> listOf(Note(587.0, 80, 0.20), Note(0.0, 50, 0.0), Note(587.0, 80, 0.20))
    VoiceCue.Attention -> listOf(Note(784.0, 80, 0.25), Note(988.0, 80, 0.25), Note(1175.0, 110, 0.25))
    VoiceCue.Error -> listOf(Note(440.0, 100, 0.22), Note(311.0, 150, 0.22))
}

/** [notes] as samples: sines, each rising and falling over 8 ms so none clicks. */
internal fun tone(notes: List<Note>, sampleRate: Int = 44_100): ShortArray {
    val out = ShortArray(notes.sumOf { sampleRate * it.ms / 1000 })
    var at = 0
    val ramp = sampleRate * 8 / 1000
    for (note in notes) {
        val n = sampleRate * note.ms / 1000
        for (i in 0 until n) {
            val edge = minOf(i, n - 1 - i, ramp).toDouble() / ramp
            out[at + i] = (sin(2 * PI * note.hz * i / sampleRate) * note.level * edge * Short.MAX_VALUE).toInt().toShort()
        }
        at += n
    }
    return out
}
