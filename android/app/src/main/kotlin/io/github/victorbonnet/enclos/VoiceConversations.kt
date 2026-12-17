package io.github.victorbonnet.enclos

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

// Voice conversations (GLOSSARY.md of enclos; enclos ADR 0085): the spoken turns between opening
// voice mode and ending it. They are part of their conversation, whose agent knows both; the app
// shows each there as one line with its summary, which opens all of it ([VoiceTranscriptScreen]).

/** A bridge that keeps which voice conversation a message is part of names it in `authenticated`. */
internal const val VOICE_CONVERSATIONS = "voice.conversations"

/** The voice conversation a message is part of; with [summary], the request for its summary or the agent's reply to it. */
data class VoiceRef(val id: String, val summary: Boolean = false)

/** The [Line.kind] of the line a conversation shows for a whole voice conversation: the app's own, never a bridge's message. */
internal const val VOICE_LINE = "voice_conversation"

/** This line stands for a whole voice conversation ([chatLines]). */
val Line.voiceLine: Boolean get() = kind == VOICE_LINE && voice != null

/**
 * This message is shown with its voice conversation, not in the chat. A question, a runtime approval
 * or a held task's card never is: it waits for the person where they look for it.
 */
val Line.inVoice: Boolean get() = voice != null && !voiceLine && question == null && heldTask == null && taskEvent == null

/** A whole voice conversation, from the [messages] of it this phone holds, in order. */
internal class VoiceTalk(val id: String, private val messages: List<Line>) {
    /** What the agent summed it up as; none before it did. */
    val summary: String? = messages.filter { it.voice?.summary == true && it.from == "agent" && it.kind == "reply" }
        .joinToString("\n\n") { it.text }.trim().ifEmpty { null }

    /** The summary was asked for. */
    val asked: Boolean = messages.any { it.voice?.summary == true }

    /** What was said, in order: without the app's own requests (the catch-up, the summary) and the audio sent apart from its words. */
    val said: List<Line> = messages.filter { it.voice?.summary != true && !it.unshown && (it.from == "agent" || it.attachments.isNotEmpty()) }

    /** When it last had a message. */
    val time: Long = messages.last().time

    private val seconds: Long = messages.filter { it.voice?.summary != true }.map { it.time }.filter { it > 0 }
        .let { if (it.isEmpty()) 0 else it.max() - it.min() }

    /** How long it was, in words. */
    val length: String = if (seconds < 60) "under a minute" else "${(seconds + 30) / 60} min"

    /**
     * Whether the person said something in it: words the runtime heard, other than one of [stopWords];
     * or, from a runtime that does not say what it heard, a turn the agent answered.
     */
    fun spokenTo(stopWords: Collection<String>): Boolean = said.any { turn ->
        turn.from != "agent" && (turn.heard?.let { !asksToStop(it, stopWords) }
            ?: said.any { it.from == "agent" && it.kind == "reply" && it.seq > turn.seq })
    }

    /** What its line shows while there is no summary: the first words the person said, else the agent's first. */
    val firstWords: String? = said.firstOrNull { it.from != "agent" && it.heard != null }?.heard
        ?: said.firstOrNull { it.from == "agent" && it.kind == "reply" }?.let(::words)
}

/** The voice conversations among [lines], by id. */
internal fun voiceTalks(lines: List<Line>): Map<String, VoiceTalk> =
    if (lines.none { it.inVoice }) emptyMap()
    else lines.filter { it.inVoice }.groupBy { it.voice!!.id }.mapValues { (id, its) -> VoiceTalk(id, its) }

/**
 * What a conversation shows of [lines]: the messages of a voice conversation are one line, where the
 * last of them is, whose text is its summary or, without one, "Voice conversation".
 */
internal fun chatLines(lines: List<Line>, talks: Map<String, VoiceTalk> = voiceTalks(lines)): List<Line> {
    if (talks.isEmpty()) return lines
    val last = HashMap<String, Long>()
    for (line in lines) if (line.inVoice) last[line.voice!!.id] = line.seq
    return lines.mapNotNull { line ->
        if (!line.inVoice) return@mapNotNull line
        val id = line.voice!!.id
        if (last[id] != line.seq) return@mapNotNull null
        Line(line.seq, "agent", talks.getValue(id).summary ?: "Voice conversation", VOICE_LINE, line.time, voice = VoiceRef(id))
    }
}

/** A voice conversation this phone opened, whose summary it has yet to ask for; [since] in milliseconds. */
internal data class OwedSummary(val key: ConversationKey, val voice: String, val since: Long) {
    /** As saved: no part holds a line break (the bridge's ids take no control character). */
    fun save(): String = listOf(since.toString(), key.host, key.id, voice).joinToString("\n")

    companion object {
        fun restore(saved: String): OwedSummary? = saved.split("\n").takeIf { it.size == 4 }
            ?.let { (since, host, id, voice) -> since.toLongOrNull()?.let { OwedSummary(ConversationKey(host, id), voice, it) } }
    }
}

/** What asking for summaries needs of the app. [AppModel] gives it. */
internal interface SummaryHost {
    /** Whether the summary of a voice conversation of [key] may be asked for now: its agent is reached and idle, and nobody talks with it. */
    fun free(key: ConversationKey): Boolean
    fun lines(conversation: String): List<Line>
    /** Asks for the summary of [voice]; whether the request went. */
    fun ask(key: ConversationKey, voice: String): Boolean
    val stopWords: Collection<String>
}

/**
 * Asks the agent to sum up each voice conversation this phone opened, once it ended and the agent is
 * idle: a runtime may stop what it is doing for a new message, the answer to the last spoken turn or
 * typed work alike. One with nothing said in it is not summed up. What is owed is [saved], since voice
 * mode often ends with the screen off, where the app's connection closes: it is asked for when the
 * app is back, for a day. A request goes once; lost or refused, the line shows the first words said.
 */
internal class VoiceSummaries(
    private val scope: CoroutineScope,
    private val host: SummaryHost,
    private val saved: SharedPreferences,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val owed = mutableStateListOf<OwedSummary>()
    private var watch: Job? = null
    /** Counts the syncs: each may bring what was said in a voice conversation looked at before it. */
    private var syncs by mutableIntStateOf(0)

    init {
        owed += saved.getStringSet(OWED, null).orEmpty().mapNotNull(OwedSummary::restore).filter { now() - it.since < KEPT_MS }
        watch()
    }

    /** Voice mode opened in [key] as the voice conversation [voice]. */
    fun opened(key: ConversationKey, voice: String) {
        owed += OwedSummary(key, voice, now())
        save()
        watch()
    }

    /** A host sent what this phone had missed. */
    fun synced() {
        syncs++
        watch()
    }

    /** Whether the summary of [voice] is still to be asked for. */
    fun owes(voice: String): Boolean = owed.any { it.voice == voice }

    private fun save() = saved.edit().putStringSet(OWED, owed.mapTo(HashSet()) { it.save() }).apply()

    private fun watch() {
        if (owed.isEmpty() || watch?.isActive == true) return
        watch = scope.launch {
            snapshotFlow { syncs to owed.filter { host.free(it.key) } }.collectLatest { (_, due) ->
                if (due.isEmpty()) return@collectLatest
                // An agent between two steps of its work shows idle for a moment: asked only once it stays so.
                delay(IDLE_MS)
                due.forEach(::settle)
            }
        }
    }

    private fun settle(one: OwedSummary) {
        if (one !in owed || !host.free(one.key)) return
        val talk = voiceTalks(host.lines(one.key.id))[one.voice]
        val over = now() - one.since >= KEPT_MS || talk?.asked == true
        // Nothing said in it, as far as this phone knows: a sync may still bring it.
        if (!over && (talk == null || !talk.spokenTo(host.stopWords))) return
        if (!over && !host.ask(one.key, one.voice)) return
        owed -= one
        save()
    }

    private companion object {
        const val OWED = "owed"
        const val IDLE_MS = 3_000L
        const val KEPT_MS = 24 * 60 * 60 * 1000L
    }
}
