/** The conversation's history: how its lines, status runs, day separators and reading-position anchors are planned and drawn. */
package io.github.victorbonnet.enclos

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import kotlin.math.roundToInt

/** Only a confirmed completion can join runtime notices. Unknown events, requests,
 * contradictory states and files keep their own place in the conversation. */
internal val Line.foldableActivity: Boolean
    get() = attachments.isEmpty() && question == null && heldTask == null &&
        (status || (taskEvent?.event == TaskEventKind.Done &&
            (taskEvent.state == null || taskEvent.state == TaskState.Done)))

/** How a conversation draws a line of its history. */
internal enum class Drawn { Status, TaskLine, Voice, Bubble }

/**
 * How [line] is drawn in its conversation: the runtime about itself as a
 * status line (one with files as a message, so they show); the runtime about
 * one of its tasks as a task line (enclos ADR 0071), never a bubble; a whole
 * voice conversation as its one line ([chatLines]); anything
 * else as a bubble, a `task_event` the app could not read, kept as a
 * `notify`, included.
 */
internal fun drawnAs(line: Line): Drawn = when {
    line.status && line.attachments.isEmpty() -> Drawn.Status
    line.taskEvent != null -> Drawn.TaskLine
    line.voiceLine -> Drawn.Voice
    else -> Drawn.Bubble
}

/**
 * The status lines a run of them ([statusRuns]) draws in its one item, at its
 * last line: [notices], in order, of the run whose lines are [members] (by
 * seq), [open] when expanded. Folded, its last line; open, all of them, in
 * the same item, as before #122: the run grows and shrinks in place in the
 * list, which keeps what is below it where it was (the list is anchored at
 * the newest), and its control stays the same node.
 */
internal data class StatusItem(val notices: List<Line>, val members: List<Long>, val open: Boolean) {
    /** The run, by its first line's seq: what a line arriving after it leaves as it is, so the run stays open. */
    val run: Long get() = members.first()
    val count: Int get() = members.size
    val control: Boolean get() = count > 1

    /** Its key in the list, the run's, folded or open, kept as lines arrive. */
    val key: String get() = "run-$run"
}

/**
 * How a conversation's history is drawn, by the index of each line in it:
 * [status], the status lines each run's item draws, at the run's last line
 * (a status line missing from it is folded away, or drawn in its open run's
 * item); [separators], the lines that start their day: the separator is
 * above the first of what the line shows (inside its open run's item when
 * the line is one of that run's, but its first).
 */
internal data class HistoryPlan(val status: Map<Int, StatusItem>, val separators: Set<Int>)

/**
 * Where [lines] draw their status lines and their day separators (issue #122).
 *
 * A run of status lines ([statusRuns]) folded shows its last line under the
 * count; one open, any of its lines' seqs in [expanded] (the screen puts all
 * of them there, and each line that joins it while open, so a line arriving
 * in the run, or before it, leaves it open, and one that splits it in two
 * leaves both open), shows every line, the control above the first, in one
 * item, with what the list draws between its lines when it is folded (a
 * day's separator, steps above a line, its usage or a task card after it,
 * [cardAfter] the time the first of them was placed, null for none) in that
 * item too, in the same order ([historyItems]). The run stays one fold, with
 * one count and one control.
 *
 * A day has a separator only when something of that day is shown: a bubble,
 * a task line, a status line drawn, a line's steps or usage, or the task
 * cards after a line when the first was placed on that line's day. It heads
 * the first of them; a line folded away with nothing of its own shown
 * establishes no day, a task card placed on another day than the line it
 * follows gives that line's day none (and keeps its place, with no day of
 * its own), and task cards before the first line give none either.
 *
 * Days are calendar dates ([date], the phone's), not their labels: two days
 * years apart read the same (`mon 4 mar`) and are still two days.
 */
internal fun historyPlan(
    lines: List<Line>,
    expanded: Set<Long>,
    cardAfter: (Int) -> Long? = { null },
    date: (Long) -> java.time.LocalDate = Times::localDate,
): HistoryPlan {
    val index = lines.withIndex().associate { (i, line) -> line.seq to i }
    val dates = lines.map { date(it.time) }
    val status = mutableMapOf<Int, StatusItem>()
    // The lines of open runs: each drawn, in its run's item.
    val open = mutableSetOf<Int>()
    for ((key, run) in statusRuns(lines)) {
        val end = index.getValue(key)
        val members = run.map { it.seq }
        val opened = members.any { it in expanded }
        status[end] = StatusItem(if (opened) run else listOf(lines[end]), members, opened)
        if (opened) open += (end - run.size + 1)..end
    }
    val separators = mutableSetOf<Int>()
    var shown: java.time.LocalDate? = null
    lines.forEachIndexed { i, line ->
        val d = dates[i]
        // Whether this line shows anything: its own item or its open run's,
        // its steps, its usage, or the cards after it placed on its day.
        // Cards placed on another day keep their place but date nothing: the
        // line's day is not theirs.
        val own = !line.foldableActivity || i in status || i in open
        val dayCard = cardAfter(i)?.let { date(it) == d } == true
        if (!own && line.steps.isEmpty() && line.usage == null && !dayCard) return@forEachIndexed
        if (d != shown) {
            separators += i
            shown = d
        }
    }
    return HistoryPlan(status, separators)
}

/**
 * One item of a conversation's history in its list, in the list's order,
 * newest first (it is drawn bottom-up): its [key] in the list, and [line],
 * the index of the line it is about (-1: task cards placed before the first).
 */
internal sealed interface HistoryItem {
    val key: Any
    val line: Int

    /** A live task card, after the line it follows in time. */
    data class Card(override val line: Int, val task: AgentTask) : HistoryItem {
        override val key: Any get() = "task-${task.sandbox}/${task.id}"
    }

    /** What the line's answer used. */
    data class Usage(override val line: Int, val seq: Long) : HistoryItem {
        override val key: Any get() = "usage-$seq"
    }

    /**
     * The line itself: a bubble, a task line, or the status lines its run
     * draws ([status]), with [parts], what that run's item draws, top to bottom.
     */
    data class Entry(override val line: Int, override val key: Any, val status: StatusItem?, val parts: List<RunPart> = emptyList()) : HistoryItem

    /** The steps that led to the line's answer, folded above it. */
    data class Steps(override val line: Int, val seq: Long) : HistoryItem {
        override val key: Any get() = "steps-$seq"
    }

    /** The day's separator, above the first thing of that day shown. */
    data class Day(override val line: Int, override val key: Any) : HistoryItem
}

/**
 * What a run's item draws, top to bottom: its status lines, and, open, what
 * the list draws as items of their own between its lines when it is folded,
 * each by the index of the line it is about.
 */
internal sealed interface RunPart {
    /** Lines of the run, one after the other; the first part, the run's control above them. */
    data class Notices(val lines: List<Line>) : RunPart

    /** A day's separator, above the run's line that starts it. */
    data class Day(val line: Int) : RunPart

    /** The steps that led to a line's answer, above it. */
    data class Steps(val line: Int) : RunPart

    /** What a line's answer used, after it. */
    data class Usage(val line: Int) : RunPart

    /** A live task card after the line it follows in time. */
    data class Card(val line: Int, val task: AgentTask) : RunPart
}

/**
 * The items [lines] are drawn in, as [plan] says, with the task cards after
 * each line ([cardsAfter], by its index; -1, before the first), in the list's
 * order: what the list draws, and where each of them is, by its index. An
 * open run is one item, at its last line ([RunPart]); above it, its first
 * line's steps and separator, below it, its last line's usage and cards.
 * [key]: each run's key in the list ([StatusItem.key], or as the screen
 * keeps them, [runKeys]); [day], the key of the separator above it, when
 * it has one (`day-` and its key, or as the screen keeps them, [dayKeys]);
 * [lineDay], the key of the separator above a line of no run (`day-` and
 * its seq, or as the screen keeps them, [runKeysOf]).
 */
internal fun historyItems(
    lines: List<Line>,
    plan: HistoryPlan,
    cardsAfter: Map<Int, List<AgentTask>>,
    key: (StatusItem) -> Any = { it.key },
    day: (StatusItem) -> Any = { "day-${key(it)}" },
    lineDay: (Line) -> Any = { "day-${it.seq}" },
): List<HistoryItem> = buildList {
    // Newest lowest, as the list is drawn bottom-up.
    fun cardsAt(index: Int) = cardsAfter[index].orEmpty().reversed().forEach { add(HistoryItem.Card(index, it)) }
    // An open run's item, from its first line to its last, in reading order.
    fun parts(start: Int, end: Int): List<RunPart> = buildList {
        var notices = mutableListOf<Line>()
        fun part(next: RunPart?) {
            if (notices.isNotEmpty()) add(RunPart.Notices(notices))
            notices = mutableListOf()
            next?.let(::add)
        }
        for (j in start..end) {
            if (j > start && j in plan.separators) part(RunPart.Day(j))
            if (j > start && lines[j].steps.isNotEmpty()) part(RunPart.Steps(j))
            notices += lines[j]
            if (j == end) continue
            if (lines[j].usage != null) part(RunPart.Usage(j))
            cardsAfter[j].orEmpty().forEach { part(RunPart.Card(j, it)) }
        }
        part(null)
    }
    var i = lines.lastIndex
    while (i >= 0) {
        val line = lines[i]
        cardsAt(i)
        if (line.usage != null) add(HistoryItem.Usage(i, line.seq))
        // A status line folded away, or drawn in its open run's item, has none.
        val status = plan.status[i]
        val start = if (status?.open == true) i - status.count + 1 else i
        when {
            status == null -> if (!line.foldableActivity) add(HistoryItem.Entry(i, line.seq, null))
            status.open -> add(HistoryItem.Entry(i, key(status), status, parts(start, i)))
            else -> add(HistoryItem.Entry(i, key(status), status, listOf(RunPart.Notices(status.notices))))
        }
        val first = lines[start]
        if (first.steps.isNotEmpty()) add(HistoryItem.Steps(start, first.seq))
        // Keyed as the item it heads, so a line arriving in that item keeps it (a run split under it too: dayKeys).
        if (start in plan.separators) add(HistoryItem.Day(start, status?.let(day) ?: lineDay(first)))
        i = start - 1
    }
    cardsAt(-1)
}

/**
 * The keys of a conversation's runs of status lines in its list, kept as
 * lines arrive: [runs], each run's lines by seq, oldest first, and
 * [before], each key given before with the newest line its run had then.
 * A run that still holds that line keeps the key: one a line joins, or an
 * older line comes back to, keeps it; one a line a sync brings inside splits
 * in two leaves it to its newer part, the one whose edge below the list keeps
 * in place, so the lines being read there stay where they were (#122). A
 * new run is keyed by its first line ([StatusItem.key], what a restored
 * screen gives it too), or by its first and last when that key is taken.
 * Returns each run's key, in [runs]' order.
 */
internal fun runKeys(runs: List<List<Long>>, before: Map<String, Long>): List<String> {
    val run = HashMap<Long, Int>()
    runs.forEachIndexed { r, members -> members.forEach { run[it] = r } }
    val keys = arrayOfNulls<String>(runs.size)
    val taken = mutableSetOf<String>()
    // A run holding two such lines (two runs joined) keeps the newer's key.
    for ((key, newest) in before.entries.sortedByDescending { it.value }) {
        val r = run[newest] ?: continue
        if (keys[r] == null && taken.add(key)) keys[r] = key
    }
    return runs.mapIndexed { r, members ->
        keys[r] ?: run {
            val first = "run-${members.first()}"
            val base = if (first in taken) "run-${members.first()}-${members.last()}" else first
            var key = base
            var n = 2
            while (key in taken) key = "$base-${n++}"
            taken += key
            key
        }
    }
}

/**
 * The keys of the separators above [runs] (each run's lines by seq, oldest
 * first, keyed [keys], [runKeys]; [separated], whether each has a separator
 * now, and [dates], the date it shows, when known), kept as lines arrive:
 * [before], each key given before with the lines of the run it was above,
 * the one it headed first (the run's first open, its last, the one it
 * shows, folded), then the others oldest first, and [shown], the date each
 * key's separator showed, drawn. A key goes to the run holding the first of
 * those lines whose separator shows the same date: the separator being read
 * keeps its day, its key and its place (#122), whichever part of a split
 * run that day is now above. When a sync splits a run of one day, that is
 * the older part, though the run's key goes to the newer part ([runKeys]),
 * and so it is when the same sync brings an older line into that part too,
 * or its first line is gone; when it splits a folded run over two days, the
 * part whose shown line is that day's, older or newer. A key whose date no
 * run of its lines shows, while one of its lines is still of that date
 * ([on], a line's date by its seq, null when unknown or gone), goes to the
 * separator that shows that date, whatever it heads now: the day being
 * read keeps its separator when what heads it changes, a sync bringing a
 * line of that day before its run, say, which then moves to a later day
 * ([runKeysOf] gives the separators above a line of no run their keys
 * here too, each as a run of that line, keyed by its seq). Any other key
 * whose date no run of its lines shows (no date known, a line joining the
 * run moving its separator to a later day, a change of time zone) goes, as
 * its lines do, to the run holding the first of them still in a run, one
 * with a separator before one without. A run holding such lines of two
 * (runs joined) keeps the key whose separator shows its day, the one whose
 * line is oldest when both do or neither, the separator above the others.
 * A new one is `day-` and its run's key, or that with a count when taken.
 * Returns each run's, in [runs]' order.
 */
internal fun dayKeys(
    runs: List<List<Long>>,
    keys: List<String>,
    before: Map<String, List<Long>>,
    separated: List<Boolean> = runs.map { true },
    dates: List<java.time.LocalDate?> = runs.map { null },
    shown: Map<String, java.time.LocalDate> = emptyMap(),
    on: (Long) -> java.time.LocalDate? = { null },
): List<String> {
    val run = HashMap<Long, Int>()
    runs.forEachIndexed { r, members -> members.forEach { run[it] = r } }
    val days = arrayOfNulls<String>(runs.size)
    val taken = mutableSetOf<String>()
    // Each key with the first of its lines in a run [fits], by that line, oldest first, to that run when it has none yet.
    fun give(fits: (key: String, run: Int) -> Boolean) {
        val held = before.mapNotNull { (key, lines) ->
            lines.firstOrNull { line -> run[line]?.let { fits(key, it) } == true }?.let { key to it }
        }
        for ((key, line) in held.sortedBy { it.second }) {
            val r = run.getValue(line)
            if (days[r] == null && key !in taken) {
                days[r] = key
                taken += key
            }
        }
    }
    // To the run whose separator shows the date the key's did, then to the (oldest) separator showing that
    // date when one of the key's lines is still of it, then to runs with a separator, then to any.
    give { key, r -> separated[r] && shown[key]?.let { it == dates[r] } == true }
    for ((key, lines) in before.entries.sortedBy { (_, lines) -> lines.minOrNull() ?: Long.MAX_VALUE }) {
        val day = shown[key]
        if (key in taken || day == null || lines.none { on(it) == day }) continue
        val r = runs.indices.firstOrNull { days[it] == null && separated[it] && dates[it] == day } ?: continue
        days[r] = key
        taken += key
    }
    give { _, r -> separated[r] }
    give { _, _ -> true }
    return runs.indices.map { r ->
        days[r] ?: run {
            val base = "day-${keys[r]}"
            var key = base
            var n = 2
            while (key in taken) key = "$base-${n++}"
            taken += key
            key
        }
    }
}

/**
 * What the next keys of runs and their separators are given from: [runs],
 * each run's key with its newest line ([runKeys]); [days], each
 * separator's with the run's lines, the one it heads first, and [dates],
 * the date each separator drawn showed ([dayKeys]).
 */
internal data class KeysKept(
    val runs: Map<String, Long> = emptyMap(),
    val days: Map<String, List<Long>> = emptyMap(),
    val dates: Map<String, java.time.LocalDate> = emptyMap(),
)

/**
 * Each run's key in the list ([runKeys]) and its separator's ([dayKeys]),
 * by the run's first line's seq ([StatusItem.run]); [lines], the key of the
 * separator above a line of no run's item (a bubble, a task line, a status
 * line folded away showing its steps, usage or a card), by its seq;
 * [kept], what the next keys are given from.
 */
internal data class RunKeys(
    val runs: Map<Long, String>,
    val days: Map<Long, String>,
    val kept: KeysKept,
    val lines: Map<Long, String> = emptyMap(),
)

/**
 * The keys of [plan]'s runs and their separators, given from [kept], those
 * of the last composition applied ([RunKeys.kept]); [date], the phone's
 * calendar date of a time, as [historyPlan] dates the separators. Given
 * [lines], the plan's, the separators above a line of no run are given
 * their keys with the runs' ([dayKeys]), so a separator keeps its key when
 * what it heads changes from a run to such a line, or back; without them,
 * only the runs' are.
 */
internal fun runKeysOf(
    plan: HistoryPlan,
    kept: KeysKept,
    date: (Long) -> java.time.LocalDate = Times::localDate,
    lines: List<Line> = emptyList(),
): RunKeys {
    val items = plan.status.toSortedMap().entries.map { it.key to it.value }
    val runs = items.map { it.second.members }
    // The line each separator heads, as historyItems places it: the run's first open, its last folded (the one it shows).
    val heads = items.map { (end, item) -> if (item.open) end - item.count + 1 else end }
    val separated = heads.map { it in plan.separators }
    // The date each separator shows, its line's: the first the open run draws, the one the folded run does.
    val dates = items.mapIndexed { r, (_, item) ->
        if (!separated[r]) null else (if (item.open) item.notices.firstOrNull() else item.notices.lastOrNull())?.let { date(it.time) }
    }
    val keys = runKeys(runs, kept.runs)
    val headed = items.map { (_, item) -> if (item.open) item.members else listOf(item.members.last()) + item.members.dropLast(1) }
    // The separators above a line of no run's item (a bubble, a task line, a status line folded away showing its
    // steps, usage or a card of its day), each as a run of that line, its seq the base of a new key ("day-" and it):
    // every one historyItems draws but those heading a run's item, or inside an open one's.
    val inRuns = items.flatMap { (end, item) -> if (item.open) (end - item.count + 1)..end else end..end }.toSet()
    val own = plan.separators.filter { i -> i !in inRuns && lines.getOrNull(i) != null }.sorted()
    val seqs = own.map { lines[it].seq }
    // The runs (0 until runs.size) and those lines (after), in the history's order: their separators' keys given together.
    val order = (heads.mapIndexed { r, at -> at to r } + own.mapIndexed { l, at -> at to runs.size + l }).sortedBy { it.first }.map { it.second }
    fun <T> both(run: List<T>, line: List<T>) = order.map { if (it < runs.size) run[it] else line[it - runs.size] }
    val dated = lines.associate { it.seq to date(it.time) }
    val given = dayKeys(
        both(runs, seqs.map(::listOf)),
        both(keys, seqs.map { "$it" }),
        kept.days,
        both(separated, own.map { true }),
        both(dates, own.map { date(lines[it].time) }),
        kept.dates,
        dated::get,
    )
    // Each separator's key and what the next are given from, by run, then by line.
    val byUnit = order.indices.associateBy { order[it] }.mapValues { (_, u) -> given[u] }
    val days = runs.indices.map { byUnit.getValue(it) }
    val lineDays = own.indices.map { byUnit.getValue(runs.size + it) }
    return RunKeys(
        runs.indices.associate { runs[it].first() to keys[it] },
        runs.indices.associate { runs[it].first() to days[it] },
        KeysKept(
            runs.indices.associate { keys[it] to runs[it].last() },
            runs.indices.associate { days[it] to headed[it] } + seqs.indices.associate { lineDays[it] to listOf(seqs[it]) },
            runs.indices.mapNotNull { r -> dates[r]?.let { days[r] to it } }.toMap() +
                own.indices.associate { lineDays[it] to date(lines[own[it]].time) },
        ),
        seqs.indices.associate { seqs[it] to lineDays[it] },
    )
}

/** The keys given last, by a composition applied ([rememberRunKeys]). Not state: written only once it is applied. */
private class KeptKeys {
    var kept = KeysKept()
}

/**
 * The keys of [plan]'s runs and their separators in conversation [id]'s
 * list, kept as lines arrive. Given from the keys of the last composition
 * applied, and kept only once this one is: one Compose drops, never
 * applied, leaves them as they were. [zone], the phone's time zone, which
 * dates the separators ([runKeysOf]): a change of it, the plan the same,
 * gives them again, with the dates they show now. [lines], the plan's:
 * the separators above a line of no run are given their keys with the
 * runs' ([runKeysOf]).
 */
@Composable
internal fun rememberRunKeys(
    id: String,
    plan: HistoryPlan,
    zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
    lines: List<Line> = emptyList(),
): RunKeys {
    val last = remember(id) { KeptKeys() }
    val keys = remember(last, plan, zone, lines) { runKeysOf(plan, last.kept, lines = lines) }
    SideEffect { last.kept = keys.kept }
    return keys
}

/**
 * What of a run's item folding keeps, by its mark, and where each is drawn
 * ([RunPlaces]): only what the item draws now, each mark kept while the
 * node drawing it is ([MarkedBox]).
 */
internal class RunMarks {
    val placed = mutableMapOf<RunMark, MarkAt>()
}

/** Where a node of a run's item was last placed, whichever mark it draws now. */
internal class MarkAt {
    var coordinates: LayoutCoordinates? = null
}

/** The marks of the run keyed [key], kept in [places] while its item is composed. */
@Composable
internal fun rememberRunMarks(places: RunPlaces, key: Any): RunMarks {
    val marks = remember { RunMarks() }
    DisposableEffect(places, key) {
        places.runs[key] = marks
        onDispose { if (places.runs[key] === marks) places.runs.remove(key) }
    }
    return marks
}

/**
 * [content], in a box whose place is kept in [marks] as [mark]'s, when it
 * is one. The place is the box's own, kept as it is placed: a mark that
 * changes on it (a task card's task, a line's index, a notice becoming the
 * last) is where the box is, placed again or not. The mark is kept once
 * the composition is applied, and goes with the box or when it changes.
 */
@Composable
internal fun MarkedBox(marks: RunMarks, mark: RunMark?, content: @Composable () -> Unit) {
    val at = remember { MarkAt() }
    DisposableEffect(marks, mark) {
        if (mark != null) marks.placed[mark] = at
        onDispose { if (mark != null && marks.placed[mark] === at) marks.placed.remove(mark) }
    }
    Box(remember(at) { Modifier.onPlaced { at.coordinates = it } }) { content() }
}

/** What of an open run's item a restored screen, the run folded, still draws ([restoredPlace]). */
internal sealed interface RunMark {
    /** A day's separator, steps, usage or a task card: folded, an item of its own, the same height. */
    data class Part(val part: RunPart) : RunMark

    /** The run's control: folded, at the top of the run's item, above its last line. */
    data object Control : RunMark

    /** The run's last line: folded, at the bottom of the run's item, as open. */
    data object Last : RunMark
}

/**
 * Where [mark] is drawn: its [top] and [bottom] edges, in pixels down from
 * the bottom edge of the list's content (where its first visible item's
 * bottom is at offset 0: the list is drawn bottom-up).
 */
internal data class MarkPlace(val mark: RunMark, val top: Float, val bottom: Float)

/**
 * Where a restored screen shows what the list shows now, its first visible
 * item at [index] and [offset], keyed [key]: in [folded], the history as a
 * restored screen draws it (every run folded: which are open is not saved,
 * and each run keyed by its first line), rather than in [history], as it is
 * drawn now. Folded, an open run's days, cards, steps and usage between its
 * lines are items of their own above the run's item, so the index of what
 * is older than it changes. The same thing keeps its place: a line's own
 * item (a run's, by its last line), a day's separator (by its date, not its
 * key: the separator keyed as a run heads its first day open, its last
 * folded), the same card, steps or usage. The separator above an open run
 * that, folded, heads nothing (the run's day is shown by something folded
 * above it) gives its place to the run's topmost item folded, so what is
 * older stays in place. Anything not of the history is below it, where no
 * run changes it.
 *
 * An open run's own item, the first visible, keeps in place the lowest of
 * what folding leaves of it on the screen, [marks] (where each is drawn, in
 * a list [height] pixels high): a separator or card it still shows, or its
 * control, or its last line, the run folding from its edge below as the
 * list keeps it (as before #122). With none of them on the screen (the
 * reading among its lines alone), the nearest comes to the screen's edge,
 * so the reading stays at the run rather than moving into what is older.
 */
internal fun restoredPlace(
    index: Int,
    offset: Int,
    key: Any?,
    history: List<HistoryItem>,
    folded: List<HistoryItem>,
    lines: List<Line>,
    marks: List<MarkPlace> = emptyList(),
    height: Float = 0f,
    date: (Long) -> java.time.LocalDate = Times::localDate,
): Pair<Int, Int> {
    val now = history.indexOfFirst { it.key == key }
    if (key == null || now < 0) return index to offset
    val start = index - now
    val item = history[now]
    fun dayOf(line: Int) = lines.getOrNull(line)?.let { date(it.time) }
    // The separator of that day folded (the nearest, should lines out of time order show a day twice).
    fun day(line: Int): Int = folded.withIndex()
        .filter { (_, it) -> it is HistoryItem.Day && dayOf(it.line) == dayOf(line) }
        .minByOrNull { (_, it) -> kotlin.math.abs(it.line - line) }?.index ?: -1
    val same = when (item) {
        is HistoryItem.Entry -> folded.indexOfFirst { it is HistoryItem.Entry && it.line == item.line }
        is HistoryItem.Day -> day(item.line)
        else -> folded.indexOfFirst { it.key == key }
    }
    if (same >= 0 && item is HistoryItem.Entry && item.status?.open == true) {
        val last = marks.firstOrNull { it.mark == RunMark.Last }
        // Each mark folded: its item, and where that item's bottom edge goes for the mark to stay where it is.
        val folds = marks.mapNotNull { m ->
            when (val mark = m.mark) {
                RunMark.Last -> same to offset.toFloat()
                RunMark.Control -> last?.let { same to m.bottom - it.top + offset }
                is RunMark.Part -> when (val part = mark.part) {
                    is RunPart.Day -> day(part.line)
                    is RunPart.Card -> HistoryItem.Card(part.line, part.task).key.let { card -> folded.indexOfFirst { it.key == card } }
                    is RunPart.Steps -> folded.indexOfFirst { it is HistoryItem.Steps && it.line == part.line }
                    is RunPart.Usage -> folded.indexOfFirst { it is HistoryItem.Usage && it.line == part.line }
                    is RunPart.Notices -> -1
                }.takeIf { it >= 0 }?.let { it to m.bottom }
            }?.let { (at, bottom) -> Triple(m, at, bottom) }
        }
        if (folds.isEmpty()) return start + same to offset
        val shown = folds.filter { (m) -> m.bottom > -height && m.top < 0f }
        val kept = shown.maxByOrNull { (m) -> m.bottom }
        if (kept != null) return start + kept.second to kept.third.roundToInt()
        val (m, at, bottom) = folds.minBy { (m) -> if (m.top >= 0f) m.top else -height - m.bottom }
        // Below the screen: its bottom at the screen's; above it: its top at the screen's.
        val shift = if (m.top >= 0f) -m.bottom else -height - m.top
        return start + at to (bottom + shift).roundToInt()
    }
    if (same >= 0) return start + same to offset
    val seq = lines.getOrNull(item.line)?.seq ?: return index to offset
    val run = folded.firstNotNullOfOrNull { entry -> (entry as? HistoryItem.Entry)?.takeIf { it.status?.members?.contains(seq) == true } }
        ?: return index to offset
    val count = run.status?.count ?: return index to offset
    val span = (run.line - count + 1)..run.line
    return start + folded.indexOfLast { it.line in span } to offset
}

/**
 * Where a conversation's list was last placed, and, by each run's key in
 * it, what of the run's item folding keeps ([RunMark]): what the reading
 * position a saved screen keeps reads ([restoredPlace]). Not state: read
 * only when the screen is saved.
 */
internal class RunPlaces {
    var list: LayoutCoordinates? = null
    val runs = mutableMapOf<Any, RunMarks>()

    fun marks(key: Any?, layout: LazyListLayoutInfo): Pair<List<MarkPlace>, Float> {
        // Use the padding of the measured list, including the glass bars and their insets.
        // In the reversed conversation list, "before" is the physical bottom.
        return marks(key, layout.afterContentPadding.toFloat(), layout.beforeContentPadding.toFloat())
    }

    /**
     * Where the marks of the run keyed [key] are drawn ([MarkPlace]), and the
     * height of the list's content: the list less its padding, [top] and
     * [bottom], in pixels.
     */
    fun marks(key: Any?, top: Float, bottom: Float): Pair<List<MarkPlace>, Float> {
        val list = list?.takeIf { it.isAttached } ?: return emptyList<MarkPlace>() to 0f
        val edge = list.size.height - bottom
        val marks = runs[key]?.placed.orEmpty().mapNotNull { (mark, placed) ->
            val at = placed.coordinates?.takeIf { it.isAttached } ?: return@mapNotNull null
            val drawn = list.localBoundingBoxOf(at, clipBounds = false)
            MarkPlace(mark, drawn.top - edge, drawn.bottom - edge)
        }
        return marks to edge - top
    }
}
