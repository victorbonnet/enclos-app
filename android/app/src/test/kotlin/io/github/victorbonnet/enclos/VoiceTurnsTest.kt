package io.github.victorbonnet.enclos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

/** Finding a turn in synthetic sound, the WAV file it is sent as, and the cues' tones. */
class VoiceTurnsTest {
    private val settings = TurnSettings()
    private val random = java.util.Random(7)

    /** [ms] of a room: noise of about [level]. */
    private fun room(ms: Int, level: Int = 60): List<ShortArray> = List(ms / settings.frameMs) {
        ShortArray(settings.frameSamples) { (random.nextGaussian() * level).toInt().toShort() }
    }

    /** [ms] of an unbroken sound: a 220 Hz tone of [peak]. */
    private fun sound(ms: Int, peak: Int = 6_000): List<ShortArray> = List(ms / settings.frameMs) { f ->
        ShortArray(settings.frameSamples) { i -> (sin(2 * PI * 220 * (f * settings.frameSamples + i) / settings.sampleRate) * peak).toInt().toShort() }
    }

    /** [ms] of a voice: syllables of that tone, 160 ms each, the room for 60 ms between them. */
    private fun voice(ms: Int, peak: Int = 6_000, room: Int = 60): List<ShortArray> =
        sound(ms, peak).mapIndexed { f, frame -> if (f % 11 < 8) frame else room(settings.frameMs, room).single() }

    private fun TurnDetector.hear(frames: List<ShortArray>, playing: Boolean = false): List<TurnEvent> = frames.mapNotNull { feed(it, playing) }
    private fun ms(pcm: ShortArray) = pcm.size * 1000 / settings.sampleRate

    @Test fun a_room_with_nobody_speaking_is_no_turn_and_its_noise_is_followed() {
        val detector = TurnDetector(settings)
        assertTrue(detector.hear(room(5_000)).isEmpty())
        assertTrue("the noise settles near the room's", detector.noise in 30.0..120.0)
    }

    @Test fun sound_starts_a_turn_after_300_ms() {
        val detector = TurnDetector(settings)
        detector.hear(room(1_000))
        assertTrue("not yet", detector.hear(sound(280)).isEmpty())
        assertEquals(listOf(TurnEvent.Started), detector.hear(sound(20)))
    }

    @Test fun a_pause_of_1200_ms_ends_the_turn_and_a_shorter_one_does_not() {
        val detector = TurnDetector(settings)
        detector.hear(room(1_000))
        assertEquals(listOf(TurnEvent.Started), detector.hear(voice(2_000)))
        assertTrue("a pause between sentences ends nothing", detector.hear(room(1_000)).isEmpty())
        assertTrue(detector.hear(voice(500)).isEmpty())
        assertTrue(detector.hear(room(1_100)).isEmpty())
        val turn = detector.hear(room(300)).single() as TurnEvent.Turn
        // The pre-roll, both stretches of speech and the pause between, and a short tail: not the closing silence.
        assertTrue("${ms(turn.pcm)} ms", ms(turn.pcm) in 3_800..4_200)
        assertTrue("the turn starts with the room before the speech", rms(turn.pcm.copyOfRange(0, settings.frameSamples * 10)) < 200)
        assertTrue("and holds the speech", rms(turn.pcm) > 1_000)
        assertTrue("then it listens again", detector.hear(room(2_000)).isEmpty())
    }

    @Test fun speech_at_arms_length_in_a_quiet_room_is_a_turn() {
        val detector = TurnDetector(settings)
        // Android's recognition microphone gives 2,500 for 90 dB: a quiet room is under 10, a calm voice at arm's length about 100.
        detector.hear(room(2_000, level = 8))
        assertEquals(listOf(TurnEvent.Started), detector.hear(voice(2_000, peak = 150, room = 8)))
        val turn = detector.hear(room(1_400, level = 8)).single() as TurnEvent.Turn
        assertTrue("${ms(turn.pcm)} ms", ms(turn.pcm) in 2_300..2_700)
        assertTrue("the room alone starts nothing", detector.hear(room(10_000, level = 8)).isEmpty())
    }

    /** [ms] of a hum, as of an engine or a phone buzzing on a table: low, steady, and as loud as a voice. */
    private fun hum(ms: Int, level: Int): List<ShortArray> = List(ms / settings.frameMs) { f ->
        ShortArray(settings.frameSamples) { i -> (sin(2 * PI * 89 * (f * settings.frameSamples + i) / settings.sampleRate) * level * 1.414).toInt().toShort() }
    }

    private fun List<ShortArray>.over(other: List<ShortArray>) = zip(other) { a, b -> ShortArray(a.size) { (a[it] + b[it]).toShort() } }

    @Test fun a_hum_under_the_voice_is_no_turn_and_does_not_hold_one_open() {
        val detector = TurnDetector(settings)
        // Levels heard on a phone: a room rumbling at 100, speech about 400, and a hum of 250 for a second.
        detector.hear(room(2_000, level = 15).over(hum(2_000, 100)))
        assertTrue(detector.hear(room(1_500, level = 15).over(hum(1_500, 250))).isEmpty())
        assertEquals(listOf(TurnEvent.Started), detector.hear(voice(1_500, peak = 600, room = 15).over(hum(1_500, 100))))
        val turn = detector.hear(room(1_400, level = 15).over(hum(1_400, 100))).single() as TurnEvent.Turn
        assertTrue("${ms(turn.pcm)} ms", ms(turn.pcm) in 1_800..2_200)
    }

    @Test fun an_uneven_room_does_not_hold_a_turn_open() {
        val detector = TurnDetector(settings)
        detector.hear(room(2_000, level = 20))
        assertEquals(listOf(TurnEvent.Started), detector.hear(voice(1_500, peak = 1_500, room = 20)))
        // After the speech the room knocks every 200 ms, louder than what may start a turn.
        val after = room(1_600, level = 20).mapIndexed { f, frame -> if (f % 10 == 5) room(20, level = 200).single() else frame }
        assertTrue(detector.hear(after).single() is TurnEvent.Turn)
    }

    @Test fun noise_with_no_voice_in_it_is_never_sent() {
        val detector = TurnDetector(settings)
        detector.hear(room(2_000, level = 15))
        assertEquals(listOf(TurnEvent.Started, TurnEvent.Dropped), detector.hear(room(1_000, level = 400) + room(1_500, level = 15)))
        assertEquals(0, voicedWindows(Rumble(settings.sampleRate).without(room(1_000, level = 400).reduce { a, b -> a + b })))
    }

    @Test fun a_quiet_clip_is_sent_louder_and_a_loud_one_as_it_is() {
        val quiet = louder(shortArrayOf(0, 1_000, -2_000))
        assertEquals(listOf<Short>(0, 8_000, -16_000), quiet.toList())
        assertEquals("at most 20 times", listOf<Short>(200, -200), louder(shortArrayOf(10, -10)).toList())
        val loud = shortArrayOf(20_000, Short.MIN_VALUE)
        assertEquals(loud.toList(), louder(loud).toList())
        assertEquals(listOf<Short>(0, 0), louder(ShortArray(2)).toList())
    }

    @Test fun the_view_moves_with_speech_at_arms_length() {
        assertEquals(0f, shownLevel(10.0), 0f)
        assertTrue(shownLevel(150.0) in 0.3f..0.6f)
        assertEquals(1f, shownLevel(5_000.0), 0f)
    }

    @Test fun a_click_or_a_cough_starts_nothing() {
        val detector = TurnDetector(settings)
        detector.hear(room(1_000))
        assertTrue(detector.hear(sound(200) + room(2_000)).isEmpty())
        // Two short sounds far apart are not one start.
        assertTrue(detector.hear(sound(160) + room(400) + sound(160) + room(2_000)).isEmpty())
    }

    @Test fun too_little_speech_after_a_start_is_dropped() {
        val detector = TurnDetector(settings)
        detector.hear(room(1_000))
        assertEquals(listOf(TurnEvent.Started, TurnEvent.Dropped), detector.hear(sound(320) + room(1_300)))
    }

    @Test fun a_turn_is_cut_at_its_longest_and_the_person_goes_on() {
        val short = settings.copy(maxTurnMs = 3_000)
        val detector = TurnDetector(short)
        val events = detector.hear(room(500) + voice(4_000))
        assertEquals(TurnEvent.Started, events.first())
        val turn = events.filterIsInstance<TurnEvent.Turn>().single()
        assertEquals(3_000, ms(turn.pcm))
        assertEquals("what follows starts the next turn", TurnEvent.Started, events.last())
    }

    @Test fun a_room_that_gets_loud_is_not_a_turn_and_speech_over_it_is() {
        val detector = TurnDetector(settings)
        detector.hear(room(2_000))
        // An engine starts: far louder than the least level speech must have. It may seem a start; nothing is sent.
        val engine = detector.hear(room(8_000, level = 900))
        assertTrue(engine.toString(), engine.none { it is TurnEvent.Turn })
        assertTrue("it is the room now", detector.noise > 500)
        assertTrue(detector.hear(room(3_000, level = 900)).isEmpty())
        assertEquals(listOf(TurnEvent.Started), detector.hear(voice(1_000, peak = 12_000, room = 900)))
        val turn = detector.hear(room(1_300, level = 900)).single() as TurnEvent.Turn
        assertTrue("${ms(turn.pcm)} ms", ms(turn.pcm) in 1_300..1_700)
    }

    @Test fun while_a_reply_plays_its_echo_starts_nothing_and_a_voice_over_it_does() {
        val detector = TurnDetector(settings)
        detector.hear(room(1_000))
        // What the microphone still hears of the reply through headphones: loud enough to start a turn in a quiet room.
        assertTrue(detector.hear(voice(3_000, peak = 500), playing = true).isEmpty())
        assertTrue("the echo is not taken for the room", detector.noise < 200)
        // The person speaks over it, for long enough.
        assertTrue(detector.hear(sound(440), playing = true).isEmpty())
        assertEquals(listOf(TurnEvent.Started), detector.hear(sound(100), playing = true))
    }

    @Test fun reset_forgets_what_was_being_said() {
        val detector = TurnDetector(settings)
        detector.hear(room(500))
        assertEquals(listOf(TurnEvent.Started), detector.hear(sound(600)))
        detector.reset()
        assertTrue(detector.hear(room(3_000)).isEmpty())
    }

    @Test fun a_wav_file_is_its_header_then_the_samples() {
        val pcm = shortArrayOf(0, 1, -1, Short.MAX_VALUE, Short.MIN_VALUE)
        val bytes = wav(pcm)
        assertEquals(44 + 10, bytes.size)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun tag() = String(ByteArray(4).also { b.get(it) }, Charsets.US_ASCII)
        assertEquals("RIFF", tag())
        assertEquals(bytes.size - 8, b.int)
        assertEquals("WAVE", tag())
        assertEquals("fmt ", tag())
        assertEquals(16, b.int)
        assertEquals("PCM", 1, b.short.toInt())
        assertEquals("mono", 1, b.short.toInt())
        assertEquals(16_000, b.int)
        assertEquals("bytes a second", 32_000, b.int)
        assertEquals("bytes a sample", 2, b.short.toInt())
        assertEquals("bits a sample", 16, b.short.toInt())
        assertEquals("data", tag())
        assertEquals(10, b.int)
        assertEquals(pcm.toList(), List(5) { b.short })
        // Three seconds of sound are the size the protocol's fixture declares: 96,044 bytes.
        assertEquals(96_044, wav(ShortArray(3 * 16_000)).size)
        assertTrue("the longest turn fits one voice clip", wav(ShortArray(settings.maxTurnMs / 1000 * settings.sampleRate)).size <= MAX_SEND_FILE_BYTES)
    }

    @Test fun the_protocol_takes_the_clip_the_app_names() {
        assertTrue(validVoiceClip(VOICE_NAME, VOICE_MIME, 96_044))
        assertTrue(!validVoiceClip(VOICE_NAME, VOICE_MIME, 0))
        assertTrue(!validVoiceClip(VOICE_NAME, VOICE_MIME, MAX_SEND_FILE_BYTES + 1))
        assertTrue(!validVoiceClip("turn.mp3", VOICE_MIME, 10))
        assertTrue(!validVoiceClip(VOICE_NAME, "audio/x-wav", 10))
        assertNull("a voice clip is no file a person attaches", sendFileType(VOICE_NAME))
    }

    @Test fun each_cue_is_soft_distinct_and_shorter_than_what_starts_a_turn() {
        val tones = VoiceCue.entries.associateWith { tone(notesOf(it), 44_100) }
        assertEquals("no two cues sound alike", VoiceCue.entries.size, VoiceCue.entries.map { notesOf(it) }.toSet().size)
        for ((cue, pcm) in tones) {
            val ms = pcm.size * 1000 / 44_100
            assertTrue("$cue lasts $ms ms", ms in 50 until settings.startMs)
            assertTrue("$cue is soft", pcm.maxOf { kotlin.math.abs(it.toInt()) } < Short.MAX_VALUE / 3)
            assertEquals("$cue starts and ends at silence", 0 to 0, pcm.first().toInt() to pcm.last().toInt())
        }
        assertTrue("the working cue is the quietest", rms(tones.getValue(VoiceCue.Working)) < tones.filterKeys { it != VoiceCue.Working }.values.minOf { rms(it) })
    }
}
