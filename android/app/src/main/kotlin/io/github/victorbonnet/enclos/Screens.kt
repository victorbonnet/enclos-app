package io.github.victorbonnet.enclos

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import io.github.victorbonnet.enclos.ui.ThemeChoice
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.DpOffset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.google.zxing.client.android.Intents
import io.github.victorbonnet.enclos.core.coreVersion
import io.github.victorbonnet.enclos.ui.AgentAvatar
import io.github.victorbonnet.enclos.ui.AgentInitial
import io.github.victorbonnet.enclos.ui.SandboxMark
import io.github.victorbonnet.enclos.ui.AppBar
import io.github.victorbonnet.enclos.ui.GlassScaffold
import io.github.victorbonnet.enclos.ui.ActionButton
import io.github.victorbonnet.enclos.ui.AppSwitch
import io.github.victorbonnet.enclos.ui.Bubble
import io.github.victorbonnet.enclos.ui.Composer
import io.github.victorbonnet.enclos.ui.ConnectionDot
import io.github.victorbonnet.enclos.ui.Corners
import io.github.victorbonnet.enclos.ui.DaySeparator
import io.github.victorbonnet.enclos.ui.Fab
import io.github.victorbonnet.enclos.ui.FormField
import io.github.victorbonnet.enclos.ui.Gap
import io.github.victorbonnet.enclos.ui.Glyph
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.Hairline
import io.github.victorbonnet.enclos.ui.IconButton
import io.github.victorbonnet.enclos.ui.LargeTitle
import io.github.victorbonnet.enclos.ui.Markdown
import io.github.victorbonnet.enclos.ui.PrimaryButton
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.StatusLine
import io.github.victorbonnet.enclos.ui.statusText
import io.github.victorbonnet.enclos.ui.SystemLine
import io.github.victorbonnet.enclos.ui.TextLink
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.Motion
import io.github.victorbonnet.enclos.ui.UnreadBadge
import io.github.victorbonnet.enclos.ui.UsageNote
import io.github.victorbonnet.enclos.ui.Files
import io.github.victorbonnet.enclos.ui.TaskCard
import io.github.victorbonnet.enclos.ui.TaskEventLine
import io.github.victorbonnet.enclos.ui.ToolSteps
import io.github.victorbonnet.enclos.ui.WorkingBubble
import io.github.victorbonnet.enclos.ui.WorkingWave
import io.github.victorbonnet.enclos.ui.palette
import kotlinx.coroutines.delay

/** The header of a message an agent sent on its own, such as a cron job's: the protocol does not say which job. */
private const val ON_ITS_OWN = "on its own"


// ---------- Settings: sections and rows ----------

/**
 * One section of Settings: its name, small and faint above a hairline,
 * then its rows, each ending with a hairline of its own.
 */
@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(
            title.uppercase(),
            style = Type.meta.copy(letterSpacing = 0.08.em),
            color = palette.textFaint,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 8.dp).semantics { heading() },
        )
        Hairline()
        content()
    }
}

/** A row of a section: its content padded as every row is, then a hairline. */
@Composable
internal fun SettingRow(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().then(modifier)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), content = content)
        Hairline()
    }
}

/**
 * The theme, in Settings: the system's light or dark (the default), or the
 * one the person chose, which the app then keeps; and the way back to the
 * system's.
 */
@Composable
private fun ThemeSetting(model: AppModel) {
    val p = palette
    val choice = model.theme.value
    SettingRow {
        Text("Theme", style = Type.name, color = p.text)
        Gap(10.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeChoice.entries.forEach { option ->
                Choice(option.name, option == choice) { model.chooseTheme(option) }
            }
        }
        Gap(8.dp)
        Text(
            when (choice) {
                ThemeChoice.System -> "Follows the system's light or dark setting."
                else -> "${choice.name} on this phone, whatever the system's setting."
            },
            style = Type.small,
            color = p.textMuted,
        )
    }
}

/**
 * The app lock, in Settings: a switch beside what it does. Either way
 * asks the person to unlock first: on, so a lock that cannot be opened is
 * never set; off, so someone who picks the phone up in the minute after it
 * was put down cannot turn it off. It needs a screen lock on the phone,
 * and says so when there is none. [ask] shows the prompt.
 */
@Composable
private fun LockSetting(lock: LockState, ask: Ask) {
    val p = palette
    val context = androidx.compose.ui.platform.LocalContext.current
    val on = lock.on.value
    var said by remember { mutableStateOf<String?>(null) }
    val turn = { want: Boolean ->
        when {
            want == on -> Unit
            !want -> ask("Turn off the app lock") { ok, why ->
                if (ok) lock.set(false)
                said = if (ok) null else why ?: "Not turned off."
            }
            !AppLock.available(context) -> said = "Set a screen lock on this phone first: a PIN, a pattern or a password."
            else -> ask("Turn on the app lock") { ok, why ->
                if (ok) lock.set(true)
                said = if (ok) null else why ?: "Not turned on."
            }
        }
    }
    SettingRow(Modifier.toggleable(value = on, role = Role.Switch, onValueChange = { turn(it) })) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) {
                Text("App lock", style = Type.name, color = p.text)
                Gap(4.dp)
                Text(
                    said ?: if (on) {
                        "Asks for your fingerprint, face or the phone's screen lock when the app opens, and when it comes back after a minute away."
                    } else if (lock.dropped.value) {
                        "Turned off: this phone no longer has a screen lock. Set one, then turn the lock on again."
                    } else {
                        "Ask for your fingerprint, face or the phone's screen lock when the app opens."
                    },
                    style = Type.small,
                    color = p.textMuted,
                )
            }
            // The row is the switch: this one only shows it.
            AppSwitch(checked = on, onCheckedChange = null)
        }
    }
}

/**
 * All the app shows while it is locked: the mark, what to do, and Unlock,
 * which asks again (the prompt shows on its own as the app starts or comes
 * back). Nothing else of the app is composed meanwhile, and Back leaves
 * the app.
 */
@Composable
fun LockScreen(lock: LockState, unlock: () -> Unit, leave: () -> Unit) {
    val p = palette
    androidx.activity.compose.BackHandler(onBack = leave)
    Box(
        Modifier.fillMaxSize().background(p.bg).padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                Corners(p.accent, Modifier.size(72.dp), stroke = 3.dp)
                Box(Modifier.size(14.dp).background(p.accent))
            }
            Gap(24.dp)
            Text("Enclos is locked", style = Type.heading, color = p.text)
            Gap(8.dp)
            Text(
                lock.said.value ?: "Unlock with your fingerprint, your face or the phone's screen lock.",
                style = Type.small,
                color = p.textMuted,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Gap(24.dp)
            PrimaryButton("Unlock", onClick = unlock)
        }
    }
}

// ---------- Inbox ----------

/**
 * Every agent of every host, the one with the newest conversation first:
 * its row opens its Home; under it, its conversations with something
 * unread, or all of them once unfolded, newest first. One with no message
 * yet is not listed.
 */
@Composable
fun InboxScreen(
    model: AppModel,
    query: String,
    unreadOnly: Boolean,
    archivedOnly: Boolean,
    open: (String) -> Unit,
    start: (Agent) -> Unit,
    openAgent: (String) -> Unit,
    openRoutines: (Agent) -> Unit,
    pair: () -> Unit,
    openApproval: (String) -> Unit,
    state: LazyListState = rememberLazyListState(),
    /** What the bars over the list take (`GlassScaffold`): the list scrolls under them. */
    room: PaddingValues = PaddingValues(),
) {
    // "5 min ago" stays true while the screen shows.
    val now by produceState(System.currentTimeMillis() / 1000) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis() / 1000
        }
    }
    val sorted = inboxConversations(model.conversations.filter(model::listed), archivedOnly)
        .sortedByDescending { c -> model.lines[c.id]?.lastOrNull()?.time ?: 0L }
    val filter = if (unreadOnly) InboxFilter.Unread else InboxFilter.All
    // What search reads, taken here on the main thread: lists that are
    // replaced, never changed, when a message arrives.
    val said = sorted.associate { it.id to model.lines[it.id].orEmpty() }
    val unread = sorted.associate { it.id to model.unread(it.id) }
    // The agents' names as shown (display names too), found by search.
    val names = sorted.associate { c ->
        c.id to if (c.group) c.members.joinToString(" ") { model.agentLabel("${c.host}/$it") } else model.agentLabel("${c.host}/${c.agent}")
    }
    val listed = remember(sorted, said, unread, filter, archivedOnly) {
        search(sorted, { said[it].orEmpty() }, { unread[it] ?: 0 }, "", filter, archived = archivedOnly, agentNames = { names[it.id].orEmpty() })
    }
    // A query reads every message: searched off the main thread, each
    // message folded once (model.folds). Keep previous matches while it runs,
    // filtering them against the conversations still eligible for this view.
    var searched by remember { mutableStateOf<List<Found>?>(null) }
    LaunchedEffect(sorted, said, unread, names, query, filter, archivedOnly) {
        searched = if (query.isBlank()) {
            null
        } else {
            withContext(Dispatchers.Default) {
                search(sorted, { said[it].orEmpty() }, { unread[it] ?: 0 }, query, filter, model.folds::of, archived = archivedOnly, agentNames = { names[it.id].orEmpty() })
            }
        }
    }
    val found = inboxSearchResults(query, listed, searched)
    // A search reads every message, off the main thread. Until its first pass
    // after the tabs come back is done there is no row at all: a row here
    // would move a place restored on Back (#66), because a list that has rows
    // lays them out and takes the clamped result as the new place. An empty
    // list keeps the place it was handed until the rows it belongs to arrive.
    val searching = query.isNotBlank() && searched == null
    val requests = model.attentionItems().filter { query.isBlank() || "${it.summary} ${it.agent.orEmpty()} ${it.host}".contains(query, ignoreCase = true) }
    val narrowed = archivedOnly || query.isNotBlank() || filter != InboxFilter.All
    // Groups have their own section; the agents' trees hold one-to-one conversations.
    val groupsFound = found.filter { it.conversation.group }
    val direct = sorted.filter { !it.group }
    val raised = if (query.isNotBlank()) Raised.None else raisedBy(direct.map { "${it.host}/${it.agent}" }.distinct(), model::raisingTasks)
    val agents = byAgent(
        direct,
        found.filter { !it.conversation.group },
        model.unfolded.toSet(),
        model::unread,
        narrowed,
        raised = raised,
        lastAt = { model.lines[it.id]?.lastOrNull()?.time ?: 0L },
    )
    // A section folded away stays so, except under a search: that shows all it finds.
    val shown = { s: InboxSection -> query.isNotBlank() || s.name !in model.folded }
    val unreadIn = { group: Boolean -> sorted.filter { it.group == group }.sumOf { model.unread(it.id) } }
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            when {
                model.paired.isEmpty() -> Empty(
                    "No host yet.",
                    "On a host, run enclos app serve, then enclos app pair, and scan its code.",
                    "Pair a host →",
                    pair,
                    room = room,
                )
                sorted.isEmpty() && requests.isEmpty() && model.needsYou.staleHosts.isEmpty() && model.reminderDismissals.errors.isEmpty() -> Empty(
                    if (archivedOnly) "No archived conversation." else "No active conversation yet.",
                    if (archivedOnly) "Archived conversations stay here until you unarchive them." else "Start one below, or find archived conversations with the archive filter above.",
                    room = room,
                )
                else -> {
                    LazyColumn(Modifier.weight(1f), state = state, contentPadding = PaddingValues(top = room.calculateTopPadding(), bottom = room.calculateBottomPadding())) {
                        if (searching) return@LazyColumn
                        if (archivedOnly) item(key = "archive-view") {
                            Text("Archived conversations", style = Type.meta, color = palette.accent, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
                        }
                        if (requests.isNotEmpty() || model.needsYou.staleHosts.isNotEmpty() || model.reminderDismissals.errors.isNotEmpty()) {
                            item(key = "needs-you") { FoldHeading("Needs you", true, requests.size, false) {} }
                            if (model.needsYou.staleHosts.isNotEmpty()) item(key = "requests-unavailable") {
                                Text("Requests could not be refreshed on ${model.needsYou.staleHosts.keys.joinToString()}. Showing the last known requests.", style = Type.small, color = palette.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                            if (model.reminderDismissals.errors.isNotEmpty()) item(key = "dismiss-errors") {
                                Text("Some reminders could not be dismissed. Open a request to check.", style = Type.small, color = palette.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                            items(requests, key = { "request:${it.key}" }) { request ->
                                val assignee = request.agent?.takeIf { request.kind == "held_task" }?.let { model.heldTasks.cards[HeldTaskKey(request.host, it, request.id)]?.assignee }
                                Arriving { NeedsYouRow(request, request.agent?.let { model.agentLabel("${request.host}/$it") } ?: "Policy request", model.connected(request.host), request.agent?.let { PhotoKey(request.host, it) }, now = now, assignee = assignee) {
                                    model.focusedRequest = request
                                } }
                            }
                            item(key = "needs-you-gap") { Gap(8.dp) }
                        }
                        val groupsShown = shown(InboxSection.Groups)
                        val agentsShown = shown(InboxSection.Agents)
                        if (groupsFound.isNotEmpty()) {
                            item(key = "groups") {
                                FoldHeading("Groups", groupsShown, if (groupsShown) 0 else unreadIn(true), query.isBlank()) { model.fold(InboxSection.Groups.name) }
                            }
                            if (groupsShown) {
                                items(groupsFound, key = { "group:${it.conversation.id}" }) { f ->
                                    Arriving { GroupRow(model, f.conversation, f.match, query, now) { open(f.conversation.id) } }
                                }
                                item(key = "groups-gap") { Gap(if (agents.isEmpty()) 14.dp else 6.dp) }
                            }
                        }
                        if (agents.isNotEmpty()) {
                            item(key = "agents") {
                                FoldHeading("Agents", agentsShown, if (agentsShown) 0 else unreadIn(false), query.isBlank()) { model.fold(InboxSection.Agents.name) }
                            }
                        }
                        if (found.isEmpty()) {
                            item {
                                Text(
                                    if (filter == InboxFilter.Unread && query.isBlank()) "Nothing unread." else "No conversation matches.",
                                    style = Type.small,
                                    color = palette.textMuted,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        }
                        // An agent that moves to the top slides there, its conversations with it.
                        if (agentsShown) agents.forEach { entry ->
                            val expanded = entry.address in model.unfolded
                            val rows = entry.under
                            val task = if (!narrowed) model.activeTask(entry.address) else null
                            // Searching shows everything found: no "more" then.
                            val hidden = entry.others - rows.size
                            val more = !narrowed && (hidden > 0 || (expanded && entry.others > RECENT))
                            val toggle: () -> Unit = { if (expanded) model.unfolded.remove(entry.address) else model.unfolded.add(entry.address) }
                            val agent = model.agents.firstOrNull { it.address == entry.address }
                            item(key = "agent:${entry.address}") {
                                Arriving {
                                    AgentHead(
                                        model,
                                        entry,
                                        query,
                                        now,
                                        archivedOnly,
                                        branches = task != null || rows.isNotEmpty() || more,
                                        taskShown = task != null,
                                        menu = AgentMenu(
                                            start = agent?.let { { start(it) } },
                                            all = if (more) toggle else null,
                                            expanded = expanded,
                                            // Its page says when its host no longer lists it, and offers Forget once it is removed.
                                            about = { openAgent(entry.address) },
                                            routines = agent?.takeIf { it.offersRoutines }?.let { { openRoutines(it) } },
                                        ),
                                        onOpen = entry.home?.let { home -> { open(home.id) } } ?: if (more) toggle else null,
                                    )
                                }
                            }
                            if (task != null) {
                                item(key = "active-task:${entry.address}") {
                                    Arriving {
                                        TaskBranch(task, now, last = rows.isEmpty() && !more) { model.taskDetails.show(task.key) }
                                    }
                                }
                            }
                            items(rows.size, key = { rows[it].conversation.id }) { i ->
                                val f = rows[i]
                                Arriving {
                                    TreeRow(model, f.conversation, f.match, query, now, last = i == rows.lastIndex && !more) { open(f.conversation.id) }
                                }
                            }
                            if (more) {
                                item(key = "more:${entry.address}") {
                                    Arriving {
                                        MoreBranch(if (expanded) "Show less" else "$hidden more ${if (hidden == 1) "conversation" else "conversations"}", expanded, toggle)
                                    }
                                }
                            }
                            item(key = "gap:${entry.address}") { Gap(14.dp) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * A group in the conversations view: its members' avatars, its name, the
 * wave while a member answers or how long ago its last message was, and
 * a chevron; under the name, its last message with who said it (or the
 * message a search found), and its unread count.
 */
@Composable
private fun GroupRow(model: AppModel, c: Conversation, match: Line?, query: String, now: Long, onClick: () -> Unit) {
    val p = palette
    val handles = c.members.map { it.substringAfterLast('/') }
    val all = model.lines[c.id].orEmpty()
    val last = match ?: previewOf(all)
    val unread = model.unread(c.id)
    val working = model.groups[c.id]?.state == "working"
    ConversationActions(model, c, onClick) { action ->
        Row(
            Modifier.fillMaxWidth().then(action).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            MemberStack(handles, side = 32.dp, label = { model.agentLabel("${c.host}/${c.agent}/$it") }) { PhotoKey(c.host, "${c.agent}/$it") }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(c.title ?: c.members.joinToString(", ") { model.agentLabel("${c.host}/$it") }, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    when {
                        working -> WorkingWave(square = 4.dp, lift = 3.dp)
                        last != null -> Text(Times.ago(last.time, now), style = Type.small, color = if (unread > 0) p.accent else p.textFaint)
                    }
                    Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
                }
                Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val text = when {
                        last == null -> "${handles.size} agents: ${handles.joinToString(" ") { "@$it" }}"
                        last.from != "agent" -> "You: ${last.text}"
                        else -> (last.agent?.let { "${model.agentLabel(it)}: " } ?: "") + remember(last.text) { words(last) }
                    }
                    Text(
                        if (match != null) highlighted(text, query, p.accent) else AnnotatedString(text),
                        style = Type.small,
                        color = if (unread > 0) p.text else p.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (unread > 0) UnreadBadge(unread)
                }
            }
        }
    }
}

/** Where the tree's trunk runs, under the agent's initial (16dp in, 32dp wide), and where its branches end. */
private val TRUNK = 32.dp
private val BRANCH = 18.dp

/** Draws the tree beside a conversation: the trunk down (to the middle on the [last] one) and a branch to it. */
private fun Modifier.branch(color: Color, last: Boolean) = drawBehind {
    val x = TRUNK.toPx()
    val mid = size.height / 2
    val w = 1.dp.toPx()
    drawLine(color, Offset(x, 0f), Offset(x, if (last) mid else size.height), w)
    drawLine(color, Offset(x, mid), Offset(x + BRANCH.toPx(), mid), w)
}

/**
 * An agent in the inbox: its initial (pulsing while it works), its name,
 * then working (the wave) or how long ago it last said something, and a
 * chevron; under the name, its Home's last message on one line (or, while
 * it works, what it does unless its task has a branch), and Home's unread
 * count. Tapping it opens its Home; a long press opens its [menu]. With
 * conversations under it, the tree's trunk starts below the initial.
 */
@Composable
private fun AgentHead(model: AppModel, entry: AgentEntry, query: String, now: Long, archived: Boolean, branches: Boolean, taskShown: Boolean, menu: AgentMenu, onOpen: (() -> Unit)?) {
    val p = palette
    val name = model.agentLabel(entry.address)
    val haptics = LocalHapticFeedback.current
    var menuOpen by remember { mutableStateOf(false) }
    val working = model.workingOn(entry.address).filter { it.archived == archived }
    // What its runtime says it is doing, a task say, when no conversation shows it at work.
    val activity = model.activityOf(entry.address)
    val busy = working.isNotEmpty() || activity != null
    val home = entry.home
    val homeLines = home?.let { model.lines[it.id] }.orEmpty()
    val last = previewOf(homeLines)
    val unread = home?.let { model.unread(it.id) } ?: 0
    val newest = model.lastAt(entry.address, archived)
    val line = p.lineStrong
    val hasMenu = home != null || menu.start != null || menu.all != null || menu.about != null || menu.routines != null
    val showMenu: () -> Unit = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menuOpen = true }
    val actions = when {
        onOpen != null -> Modifier.combinedClickable(
            onClickLabel = if (home != null) "Open $name's Home" else "Show more or fewer conversations",
            onLongClickLabel = if (hasMenu) "More for $name" else null,
            onLongClick = if (hasMenu) showMenu else null,
            onClick = onOpen,
        )
        hasMenu -> Modifier.pointerInput(entry.address) { detectTapGestures(onLongPress = { showMenu() }) }
            .semantics { heading(); onLongClick("More for $name") { showMenu(); true } }
        else -> Modifier.semantics { heading() }
    }
    Row(
        Modifier.fillMaxWidth()
            .then(actions)
            .then(
                if (branches) {
                    Modifier.drawBehind {
                        // The trunk, from under the initial down into the first conversation.
                        val x = TRUNK.toPx()
                        drawLine(line, Offset(x, (12.dp + 32.dp + 4.dp).toPx()), Offset(x, size.height), 1.dp.toPx())
                    }
                } else {
                    Modifier
                },
            )
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AgentInitial(name, busy, side = 32.dp, photo = entry.photo)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (busy) {
                    WorkingWave(square = 4.dp, lift = 3.dp)
                    Text("working", style = Type.small, color = p.accent)
                } else if (newest != null) {
                    Text(Times.ago(newest, now), style = Type.small, color = if (unread > 0) p.accent else p.textFaint)
                }
                if (onOpen != null) Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val at = working.firstOrNull()
                val shown = entry.homeMatch ?: last
                val text = when {
                    at != null && entry.homeMatch == null -> model.doing(at.id) ?: "working"
                    activity != null && entry.homeMatch == null && !taskShown -> activity.label ?: "working"
                    shown == null -> if (home != null) "Cron jobs and the agent's notices come here." else ""
                    shown.from == "agent" -> remember(shown.text) { words(shown) }
                    else -> "You: ${shown.text}"
                }
                Text(
                    if (entry.homeMatch != null) highlighted(text, query, p.accent) else AnnotatedString(text),
                    style = Type.small,
                    color = if (unread > 0) p.text else p.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (unread > 0) UnreadBadge(unread)
            }
            // Under the name, as the row's own options; here, it takes no room in the row.
            DropdownMenu(menuOpen, { menuOpen = false }, offset = DpOffset((-8).dp, (-4).dp), modifier = Modifier.background(p.bg)) {
                val pick = { action: () -> Unit ->
                    menuOpen = false
                    action()
                }
                menu.start?.let { MenuRow(Glyphs.compose, "New conversation") { pick(it) } }
                menu.all?.let { MenuRow(Glyphs.inbox, if (menu.expanded) "Fewer conversations" else "All conversations") { pick(it) } }
                menu.routines?.let { MenuRow(Glyphs.clock, "Routines") { pick(it) } }
                home?.let { ArchiveMenuItem(model, it) { menuOpen = false } }
                menu.about?.let {
                    Hairline()
                    MenuRow(Glyphs.agents, "About $name") { pick(it) }
                }
            }
            home?.let { ArchiveFeedback(model, it, Modifier.padding(top = 4.dp)) }
        }
    }
}

/**
 * What a long press on an agent in the inbox offers: a new conversation
 * with it ([start]; none while its host does not list it), all its
 * conversations or fewer ([all], when some are folded away), and its page
 * ([about]), and routines when the runtime supports them ([routines]).
 */
class AgentMenu(val start: (() -> Unit)?, val all: (() -> Unit)?, val expanded: Boolean, val about: (() -> Unit)?, val routines: (() -> Unit)? = null)

@Composable
private fun MenuRow(glyph: ImageVector, text: String, onClick: () -> Unit) {
    val p = palette
    DropdownMenuItem(
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Glyph(glyph, p.text, size = 20.dp) }
                Text(text, style = Type.name, color = p.text)
            }
        },
        onClick = onClick,
    )
}

/** Home stays active; a Home archived by an older version can still be restored. */
@Composable
private fun ArchiveMenuItem(model: AppModel, c: Conversation, dismiss: () -> Unit) {
    if (c.home && !c.archived) return
    val p = palette
    val unavailable = model.archiveUnavailable(c)
    DropdownMenuItem(
        enabled = unavailable == null,
        leadingIcon = { Glyph(Glyphs.archive, if (unavailable == null) p.text else p.textFaint, size = 20.dp) },
        text = {
            Column {
                Text(if (c.archived) "Unarchive" else "Archive", style = Type.name, color = if (unavailable == null) p.text else p.textFaint)
                unavailable?.let { Text(it, style = Type.small, color = p.textFaint) }
                model.archiveError(c)?.let { Text(it, style = Type.small, color = p.textMuted) }
            }
        },
        onClick = { if (model.archive(c, !c.archived)) dismiss() },
    )
}

@Composable
private fun ArchiveFeedback(model: AppModel, c: Conversation, modifier: Modifier = Modifier) {
    val text = if (model.archiving(c)) "Saving archive state…" else model.archiveError(c)
    text?.let { Text(it, style = Type.small, color = palette.textMuted, modifier = modifier) }
}

/** Delete uses the same confirmation from a row's long press and the conversation menu. */
@Composable
private fun DeleteMenuItem(model: AppModel, c: Conversation, request: () -> Unit) {
    if (c.home) return
    val unavailable = model.deletion.unavailable(c)
    DropdownMenuItem(
        enabled = unavailable == null,
        leadingIcon = { Glyph(Glyphs.delete, if (unavailable == null) palette.text else palette.textFaint, size = 20.dp) },
        text = { Column {
            Text("Delete", style = Type.name, color = if (unavailable == null) palette.text else palette.textFaint)
            unavailable?.let { Text(it, style = Type.small, color = palette.textFaint) }
        } },
        onClick = request,
    )
}

@Composable
private fun DeleteConfirmation(model: AppModel, c: Conversation, dismiss: () -> Unit) {
    val problem = model.deletion.unavailable(c) ?: model.deletion.errors[ConversationKey(c.host, c.id)]
    ConfirmDialog(
        title = if (c.group) "Delete group conversation?" else "Delete conversation?",
        text = "This permanently deletes this conversation, its history and files from the host and your paired phones. Running work in it is stopped. The agents stay available." + problem?.let { "\n\n$it" }.orEmpty(),
        confirm = "Delete",
        enabled = model.deletion.unavailable(c) == null,
        onDismiss = dismiss,
    ) { if (model.deletion.delete(c)) dismiss() }
}

@Composable
private fun DeleteFeedback(model: AppModel, c: Conversation, modifier: Modifier = Modifier) {
    val key = ConversationKey(c.host, c.id)
    val text = if (key in model.deletion.pending) "Deleting conversation…" else model.deletion.errors[key]
    text?.let { Text(it, style = Type.small, color = palette.textMuted, modifier = modifier) }
}

/** A long press offers conversation actions without changing what a normal tap opens. */
@Composable
private fun ConversationActions(model: AppModel, c: Conversation, open: () -> Unit, content: @Composable (Modifier) -> Unit) {
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (deleting) DeleteConfirmation(model, c) { deleting = false }
    Column {
        Box {
            content(Modifier.combinedClickable(
                onClick = open,
                onLongClickLabel = "Conversation actions",
                onLongClick = { haptics.performHapticFeedback(HapticFeedbackType.LongPress); menu = true },
            ))
            DropdownMenu(menu, { menu = false }, modifier = Modifier.background(palette.bg)) {
                ArchiveMenuItem(model, c) { menu = false }
                DeleteMenuItem(model, c) { menu = false; deleting = true }
            }
        }
        ArchiveFeedback(model, c, Modifier.padding(start = 60.dp, end = 16.dp, bottom = 8.dp))
        DeleteFeedback(model, c, Modifier.padding(start = 60.dp, end = 16.dp, bottom = 8.dp))
    }
}

/**
 * A section's heading in the conversations view (or a host's, in the
 * agents view), which folds it away or back: what it leads with ([lead],
 * such as a host's connection), its name, the unread count of what it
 * folds away, and a chevron
 * pointing down while open; no line under it. Under a search ([foldable]
 * false) it only names the section.
 */
@Composable
internal fun FoldHeading(
    text: String,
    open: Boolean,
    unread: Int,
    foldable: Boolean,
    lead: (@Composable () -> Unit)? = null,
    toggle: () -> Unit,
) {
    val p = palette
    val turn by animateFloatAsState(if (open) 90f else 0f, Motion.change(Motion.MEDIUM), label = "fold")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .then(
                    if (foldable) {
                        Modifier.clickable(onClickLabel = if (open) "Fold $text away" else "Show $text", role = Role.Button, onClick = toggle)
                    } else {
                        Modifier
                    },
                )
                .padding(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 8.dp)
                .semantics(mergeDescendants = true) {
                    heading()
                    stateDescription = if (open) "Shown" else "Folded"
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            lead?.invoke()
            Text(text, style = Type.meta.copy(letterSpacing = 0.04.em), color = p.textMuted, maxLines = 1, modifier = Modifier.weight(1f))
            if (unread > 0) UnreadBadge(unread)
            if (foldable) Box(Modifier.rotate(turn)) { Glyph(Glyphs.chevron, p.textMuted, size = 16.dp) }
        }
    }
}

/**
 * A conversation on the agent's tree, on one line: a small square in
 * `accent` while it has something unread, its name ("No name yet" while it
 * has none), the wave while the agent works on it or how long ago its last
 * message was, and a chevron. Found by a message, that message shows under
 * it, its words in `accent`.
 */
@Composable
private fun TreeRow(model: AppModel, c: Conversation, match: Line?, query: String, now: Long, last: Boolean, onClick: () -> Unit) {
    val p = palette
    val unread = model.unread(c.id)
    val latest = model.lines[c.id]?.lastOrNull()
    ConversationActions(model, c, onClick) { action ->
        Column(
            Modifier.fillMaxWidth().then(action).branch(p.lineStrong, last)
                .padding(start = 60.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (unread > 0) Box(Modifier.size(7.dp).background(p.accent).semantics { contentDescription = "$unread unread" })
                Text(
                    c.title?.let { highlighted(it, query, p.accent) } ?: AnnotatedString("No name yet"),
                    style = Type.name.copy(fontSize = 15.sp, fontWeight = if (unread > 0) FontWeight.SemiBold else FontWeight.Normal),
                    color = if (c.title != null) p.text else p.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when {
                    model.working(c.id) -> WorkingWave(square = 4.dp, lift = 3.dp)
                    latest != null -> Text(Times.ago(latest.time, now), style = Type.small, color = if (unread > 0) p.accent else p.textFaint, maxLines = 1)
                }
                Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
            }
            if (match != null) Preview(match, true, query, false, "", model.statusSource(c), Modifier.padding(top = 2.dp))
        }
    }
}

/** The task the agent is working on, as a branch before its conversations; tapping opens its sheet. */
@Composable
private fun TaskBranch(task: AgentTask, now: Long, last: Boolean, open: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = "Open task: ${task.title}", role = Role.Button, onClick = open)
            .branch(p.lineStrong, last)
            .padding(start = 60.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            task.title,
            style = Type.name.copy(fontSize = 15.sp, fontWeight = FontWeight.Normal),
            color = p.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text("Task · ${taskStatus(task, now)}", style = Type.small, color = p.accent, maxLines = 1)
        Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
    }
}

/** The tree's last branch when more is folded away: "2 more conversations", or Show less, and a chevron. */
@Composable
private fun MoreBranch(text: String, expanded: Boolean, onClick: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = text, role = Role.Button, onClick = onClick).branch(p.lineStrong, last = true)
            .padding(start = 60.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text, style = Type.small, color = p.textMuted)
        Box(Modifier.rotate(if (expanded) -90f else 0f)) { Glyph(Glyphs.chevron, p.textMuted, size = 14.dp) }
    }
}

@Composable
private fun ColumnScope.Empty(title: String, text: String, action: String? = null, onAction: () -> Unit = {}, room: PaddingValues = PaddingValues()) {
    Column(Modifier.weight(1f).padding(room).padding(horizontal = 16.dp)) {
        Gap(24.dp)
        Text(title, style = Type.name, color = palette.text)
        Gap(4.dp)
        Text(text, style = Type.small, color = palette.textMuted)
        if (action != null) TextLink(action, onAction)
    }
}

/** The inbox's search: agents, names and what was said. */
@Composable
private fun SearchField(query: String, onQuery: (String) -> Unit) {
    val p = palette
    BasicTextField(
        value = query,
        onValueChange = onQuery,
        singleLine = true,
        textStyle = Type.message.copy(color = p.text),
        cursorBrush = SolidColor(p.accent),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 12.dp)
            .semantics { contentDescription = "Search conversations" },
        decorationBox = { field ->
            Row(
                Modifier.fillMaxWidth().height(44.dp).clip(Shapes.control).background(p.surface).padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Glyph(Glyphs.search, p.textFaint, size = 20.dp)
                Box(Modifier.weight(1f)) {
                    if (query.isEmpty()) Text("Search conversations", style = Type.message, color = p.textFaint)
                    field()
                }
                AnimatedVisibility(query.isNotEmpty(), enter = fadeIn(Motion.enter(Motion.SHORT)), exit = fadeOut(Motion.exit())) {
                    IconButton(Glyphs.clear, "Clear the search", { onQuery("") }, tint = p.textMuted)
                }
            }
        },
    )
}


/** A choice among a few, outlined in `accent` when chosen (filters, the theme). */
@Composable
internal fun Choice(label: String, on: Boolean, enabled: Boolean = true, multiple: Boolean = false, wrap: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val p = palette
    val edge by animateColorAsState(if (!enabled) p.line else if (on) p.accent else p.lineStrong, Motion.change(), label = "edge")
    val text by animateColorAsState(if (!enabled) p.textFaint else if (on) p.accent else p.textMuted, Motion.change(), label = "text")
    val select = if (multiple) Modifier.toggleable(value = on, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() })
        else Modifier.selectable(selected = on, enabled = enabled, role = Role.RadioButton, onClick = onClick)
    Box(
        modifier.then(if (wrap) Modifier.defaultMinSize(minHeight = 44.dp) else Modifier.height(44.dp)).clip(Shapes.control).border(1.dp, edge, Shapes.control)
            .then(select)
            .padding(horizontal = 14.dp, vertical = if (wrap) 10.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = Type.label, color = text, maxLines = if (wrap) Int.MAX_VALUE else 1) }
}

/** [text] with the words of [query] in `accent`, where search found them: its own rules (case, accents, spaces). */
internal fun highlighted(text: String, query: String, accent: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    matches(text, query).forEach { range ->
        addStyle(SpanStyle(color = accent, fontWeight = FontWeight.SemiBold), range.first, range.last + 1)
    }
}

/**
 * A conversation under its agent in the inbox, starting where the agent's
 * name does: its name ("No name yet" while it has none), the time, the
 * last message or the one the search found (or, while the agent works on
 * it, the wave and what it does), and the unread count.
 */
@Composable
private fun ConversationRow(model: AppModel, c: Conversation, match: Line?, query: String, onClick: () -> Unit) {
    val p = palette
    // The last message, not a status line (gateway online) or a task line when there is anything else.
    val all = model.lines[c.id].orEmpty()
    val last = previewOf(all)
    val unread = model.unread(c.id)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.fillMaxWidth().padding(start = 74.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        c.title?.let { highlighted(it, query, p.accent) } ?: AnnotatedString("No name yet"),
                        style = Type.name,
                        color = if (c.title != null) p.text else p.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (last != null) {
                        Text(Times.inList(last.time), style = Type.code, color = if (unread > 0) p.accent else p.textFaint, modifier = Modifier.padding(bottom = 2.dp))
                    }
                }
                if (last?.kind == "notify" && match == null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Glyph(Glyphs.clock, p.accent, size = 14.dp)
                        Text(ON_ITS_OWN, style = Type.meta, color = p.accent)
                    }
                }
                Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (match == null && model.working(c.id)) {
                        Doing(model.doing(c.id) ?: "working", Modifier.weight(1f))
                    } else {
                        // The message the search found, else the last; the words, without markdown.
                        Preview(match ?: last, match != null, query, unread > 0, "No message yet", model.statusSource(c), Modifier.weight(1f))
                    }
                    AnimatedVisibility(
                        visible = unread > 0,
                        enter = fadeIn(Motion.enter(Motion.SHORT)) + scaleIn(Motion.enter(Motion.SHORT), initialScale = 0.6f),
                        exit = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.6f),
                    ) { UnreadBadge(unread.coerceAtLeast(1)) }
                }
            }
        }
        Hairline()
    }
}

/** A message in a list: its words without markdown on two lines at most, the person's prefixed "You:"; [found] words in `accent`. */
@Composable
private fun Preview(shown: Line?, found: Boolean, query: String, unread: Boolean, none: String, statusFrom: String, modifier: Modifier) {
    val p = palette
    val words = when {
        shown == null -> none
        shown.status -> statusText(statusFrom, shown.text)
        shown.from == "agent" -> remember(shown.text) { words(shown) }
        else -> "You: ${shown.text}"
    }
    Text(
        if (found) highlighted(words, query, p.accent) else AnnotatedString(words),
        style = Type.small,
        color = if (unread) p.text else p.textMuted,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier,
    )
}

/** The agent at work, in a list: the wave, then what it does, in `accent`. */
@Composable
private fun Doing(text: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        WorkingWave(square = 4.dp, lift = 3.dp)
        Text(text, style = Type.small, color = palette.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * An agent in the inbox: its avatar (pulsing while it works), its name,
 * the time of its newest message, its Home's last message (or the one a
 * search found) or, while it works, the wave and what it does and where,
 * and its Home's unread count. Tapping it opens its Home; its other
 * conversations unfold from the [MoreRow] that ends its group.
 */
@Composable
private fun AgentRow(model: AppModel, entry: AgentEntry, query: String, onOpen: () -> Unit) {
    val p = palette
    val host = entry.address.substringBefore('/')
    val name = model.agentLabel(entry.address)
    val home = entry.home
    val all = home?.let { model.lines[it.id] }.orEmpty()
    val last = previewOf(all)
    val unread = home?.let { model.unread(it.id) } ?: 0
    val working = model.workingOn(entry.address)
    val newest = model.lastAt(entry.address)
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = if (home != null) "Open $name's Home" else null, onClick = onOpen)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            AgentAvatar(name, live = model.connected(host), working = working.isNotEmpty(), photo = entry.photo)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(name, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (newest != null) {
                        Text(Times.inList(newest), style = Type.code, color = if (unread > 0) p.accent else p.textFaint, modifier = Modifier.padding(bottom = 2.dp))
                    }
                }
                Row(Modifier.padding(top = 3.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val at = working.firstOrNull()
                    if (at != null && entry.homeMatch == null) {
                        val where = when {
                            working.size > 1 -> " · in ${working.size} conversations"
                            at.home -> ""
                            else -> " · in ${at.title ?: "a new conversation"}"
                        }
                        Doing((model.doing(at.id) ?: "working") + where, Modifier.weight(1f))
                    } else {
                        Preview(
                            entry.homeMatch ?: last,
                            entry.homeMatch != null,
                            query,
                            unread > 0,
                            if (home != null) "Cron jobs and the agent's notices come here." else "${entry.others} conversations",
                            home?.let(model::statusSource).orEmpty(),
                            Modifier.weight(1f),
                        )
                    }
                    AnimatedVisibility(
                        visible = unread > 0,
                        enter = fadeIn(Motion.enter(Motion.SHORT)) + scaleIn(Motion.enter(Motion.SHORT), initialScale = 0.6f),
                        exit = fadeOut(Motion.exit()) + scaleOut(Motion.exit(), targetScale = 0.6f),
                    ) { UnreadBadge(unread.coerceAtLeast(1)) }
                }
            }
        }
        Hairline()
    }
}

/**
 * The end of an agent's group, starting where its conversations do, in
 * `accent`: what is folded away and a chevron pointing down (`17
 * conversations`, `15 more conversations` when some show already), or
 * `Show less` and the chevron pointing up once unfolded. Tapping it unfolds
 * or folds them.
 */
@Composable
private fun MoreRow(name: String, hidden: Int, shown: Int, unfolded: Boolean, onClick: () -> Unit) {
    val p = palette
    val turn by animateFloatAsState(if (unfolded) -90f else 90f, Motion.change(), label = "chevron")
    val text = when {
        unfolded -> "Show less"
        shown > 0 -> "$hidden more ${if (hidden == 1) "conversation" else "conversations"}"
        else -> "$hidden ${if (hidden == 1) "conversation" else "conversations"}"
    }
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(
                    onClickLabel = if (unfolded) "Fold $name's conversations" else "Show $name's conversations",
                    role = Role.Button,
                    onClick = onClick,
                )
                .padding(start = 74.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(text, style = Type.label, color = p.accent)
            Box(Modifier.rotate(turn)) { Glyph(Glyphs.chevron, p.accent, size = 18.dp) }
        }
        Hairline()
    }
}

// ---------- Agents ----------

/**
 * Every agent, under its host's heading (its connection and name, which
 * folds the host away and back, kept across starts), then its sandbox's
 * (the Enclos mark, the sandbox, its runtime), each as the conversations view shows it, without
 * its conversations: its initial (pulsing while it works), its name, and
 * working or when it was last active. Tapping one opens its page; tapping
 * a heading, its sandbox's page (`host/sandbox`). [query] keeps those
 * whose address or runtime has every word of it.
 */
@Composable
fun AgentsScreen(model: AppModel, query: String, openAgent: (String) -> Unit, openSandbox: (String) -> Unit, pair: () -> Unit, createSandbox: (String) -> Unit, openHost: (String) -> Unit, state: LazyListState = rememberLazyListState(), room: PaddingValues = PaddingValues()) {
    // "5 min ago" stays true while the screen shows.
    val now by produceState(System.currentTimeMillis() / 1000) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis() / 1000
        }
    }
    val workingOnly by model.agentsWorkingOnly
    if (model.paired.isEmpty()) {
        // Clear of the glass bars: the header below the top one, the action above the bottom one.
        Column(Modifier.fillMaxSize().padding(room)) {
            // Nothing listed yet: the total says so, with no Working only to choose.
            AgentsHeader(0, workingOnly = null, onWorkingOnly = {})
            Empty("No host yet.", "On a host, run enclos app serve, then enclos app pair, and scan its code.", "Pair a host →", pair)
        }
        return
    }
    RecentUsageRefresh(model, model.paired.map { it.name })
    val view = agentsView(
        paired = model.paired.map { it.name },
        agents = model.agents,
        query = query,
        workingOnly = workingOnly,
        folded = { model.hostFold(it) in model.folded },
        sandboxesOf = model::sandboxesOf,
        canManage = model::canManageSandboxes,
        working = model::showsWorking,
    )
    // Show all agents goes with Working only: focus goes back to the switch, now off.
    val toggleFocus = remember { FocusRequester() }
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(refocus) {
        if (refocus) {
            runCatching { toggleFocus.requestFocus() }
            refocus = false
        }
    }
    LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(top = room.calculateTopPadding(), bottom = room.calculateBottomPadding())) {
        // The total and the switch scroll with the list, so large text reaches every row.
        item(key = "agents-header") {
            AgentsHeader(view.total, workingOnly, { model.agentsWorkingOnly.value = it }, Modifier.focusRequester(toggleFocus))
        }
        view.hosts.forEach { group ->
            val host = group.host
            val live = model.connected(host)
            val key = model.hostFold(host)
            item(key = key) {
                FoldHeading(host, group.open, 0, group.foldable, lead = { ConnectionDot(live) }) { model.fold(key) }
            }
            if (!group.open) return@forEach
            item(key = "$key-details") {
                Text(
                    "Host details →",
                    style = Type.label,
                    color = palette.accent,
                    modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = "Open $host") { openHost(host) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                )
            }
            val clash = model.clashNotice(host)
            if (clash != null) {
                item(key = "$key-clash") {
                    Text(clash, style = Type.small, color = palette.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                }
            }
            if (group.create) {
                item(key = "$key-create") {
                    Text("Create sandbox →", style = Type.label, color = palette.accent,
                        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button) { createSandbox(host) }.padding(horizontal = 16.dp, vertical = 14.dp))
                }
            }
            if (group.sandboxes.isEmpty()) {
                item(key = "$key-none") {
                    Text(if (model.canManageSandboxes(host)) "No sandbox yet. Create one to install a runtime." else "No agent yet: the host lists them once connected.", style = Type.small, color = palette.textMuted, modifier = Modifier.padding(16.dp))
                }
            }
            group.sandboxes.forEach { (sandbox, agents) ->
                item(key = "sandbox-${sandbox.address}") {
                    Arriving {
                        val runtime = runtimeLine(sandbox)
                            ?.let { if (sandbox.update != null) "$it · update available" else it }
                            ?: "No runtime installed"
                        ListHeading(sandbox.name, runtime, open = { openSandbox(sandbox.address) }, top = 12.dp) { SandboxMark(live, side = 16.dp) }
                    }
                }
                items(agents, key = { "agent-${it.address}" }) { agent ->
                    Arriving { AgentListRow(model, agent, now) { openAgent(agent.address) } }
                }
            }
            item(key = "$key-gap") { Gap(8.dp) }
        }
        when (view.empty) {
            AgentsEmpty.NoMatch -> item(key = "agents-empty") {
                Text("No sandbox or agent matches.", style = Type.small, color = palette.textMuted, modifier = Modifier.padding(16.dp))
            }
            AgentsEmpty.NoneWorking, AgentsEmpty.NoWorkingMatch -> item(key = "agents-empty") {
                WorkingOnlyEmpty(view.empty == AgentsEmpty.NoWorkingMatch) {
                    model.agentsWorkingOnly.value = false
                    refocus = true
                }
            }
            null -> Unit
        }
    }
}

/**
 * The top of the agents view: [total], the agents this phone lists, and the
 * labelled Working only switch (none when [workingOnly] is null, before a
 * host is paired), with what it cannot see once on. The switch and its label
 * are one control; they share a line where they fit, else stack.
 */
@Composable
internal fun AgentsHeader(total: Int, workingOnly: Boolean?, onWorkingOnly: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val p = palette
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        SideBySideOrStacked(Modifier.fillMaxWidth().padding(horizontal = 16.dp), gap = 16.dp) {
            Text(
                agentCount(total),
                style = Type.name,
                color = p.text,
                modifier = Modifier.padding(vertical = 12.dp).clearAndSetSemantics { contentDescription = "${agentCount(total)} total" },
            )
            if (workingOnly != null) {
                Row(
                    modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .toggleable(value = workingOnly, role = Role.Switch, onValueChange = onWorkingOnly),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End),
                ) {
                    Text("Working only", style = Type.label, color = p.text, modifier = Modifier.weight(1f))
                    // Drawn only: the row is the one control, its label its name.
                    AppSwitch(workingOnly, null, Modifier.clearAndSetSemantics {})
                }
            }
        }
        if (workingOnly == true) {
            Text(
                "Shows work reported to this app. Offline or unreported work may not appear.",
                style = Type.small,
                color = p.textMuted,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp),
            )
        }
    }
}

/**
 * Two parts on one line, the second at its end, when both fit at their full
 * width; else one above the other, the second as wide as the line. Measured,
 * so large text stacks wherever it no longer fits.
 */
@Composable
private fun SideBySideOrStacked(modifier: Modifier, gap: androidx.compose.ui.unit.Dp, content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content, modifier) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        if (measurables.size < 2) {
            val only = measurables.map { it.measure(loose) }
            return@Layout layout(constraints.maxWidth, only.maxOfOrNull { it.height } ?: 0) { only.forEach { it.place(0, 0) } }
        }
        val (first, second) = measurables
        val firstWidth = first.maxIntrinsicWidth(constraints.maxHeight)
        val secondWidth = second.maxIntrinsicWidth(constraints.maxHeight)
        if (firstWidth + gap.roundToPx() + secondWidth <= constraints.maxWidth) {
            val a = first.measure(loose)
            val b = second.measure(loose.copy(maxWidth = secondWidth))
            val height = maxOf(a.height, b.height)
            layout(constraints.maxWidth, height) {
                a.place(0, (height - a.height) / 2)
                b.place(constraints.maxWidth - b.width, (height - b.height) / 2)
            }
        } else {
            val a = first.measure(loose)
            val b = second.measure(loose.copy(minWidth = constraints.maxWidth))
            layout(constraints.maxWidth, a.height + b.height) {
                a.place(0, 0)
                b.place(0, a.height)
            }
        }
    }
}

/**
 * Working only left no agent: none shows at work, or none at work matches
 * the search ([searching]). Not a claim that every agent is idle: the line
 * above it says what the app cannot see. [showAll] turns Working only off
 * and leaves the search as it is.
 */
@Composable
private fun WorkingOnlyEmpty(searching: Boolean, showAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(if (searching) "No working agents match your search" else "No agents working", style = Type.name, color = palette.text)
        Gap(8.dp)
        Text(
            "Show all agents",
            style = Type.label,
            color = palette.accent,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = showAll)
                .padding(vertical = 14.dp),
        )
    }
}

/**
 * Keeps [hosts]' last 24 hours by agent fresh while the screen calling it shows: asked again
 * once older than [RECENT_USAGE_FRESH_SECONDS].
 */
@Composable
internal fun RecentUsageRefresh(model: AppModel, hosts: List<String>) {
    LaunchedEffect(hosts) {
        while (true) {
            hosts.forEach(model::refreshRecentUsage)
            delay(30_000)
        }
    }
}

/** The Agents list and sandbox pages share current activity, attention and usage. */
@Composable
internal fun AgentListRow(model: AppModel, agent: Agent, now: Long, onClick: () -> Unit) {
    val working = model.workingOn(agent)
    val activity = model.activityOf(agent.address)
    // The same decision as Working only's ([showsWorking]).
    val busy = showsWorking(working, activity)
    val last = model.lastActive(agent)
    AgentListRow(
        agent = agent, busy = busy,
        status = if (busy) working.firstOrNull()?.let { model.doing(it.id) } ?: activity?.label ?: "working"
            else if (last != null) "active ${Times.ago(last, now)}" else "no message yet",
        usage = model.recentUsage[agent.host]?.of(agent.name)?.total?.let(::recentUsageText),
        needsYou = model.attentionCount(agent.address),
        onClick = onClick,
    )
}

/**
 * A heading of a list, small and faint with no line under it, with what
 * it leads with ([lead], such as a sandbox's mark) and a note at its end;
 * with [open], a chevron after the note, and tapping it opens what it
 * names. [top] is the room above it.
 */
@Composable
internal fun ListHeading(
    text: String,
    note: String? = null,
    open: (() -> Unit)? = null,
    top: androidx.compose.ui.unit.Dp = 28.dp,
    lead: (@Composable () -> Unit)? = null,
) {
    val p = palette
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth()
                .then(if (open != null) Modifier.clickable(onClickLabel = "Open $text", onClick = open) else Modifier)
                .padding(start = 16.dp, end = 16.dp, top = top, bottom = 8.dp).semantics(mergeDescendants = true) { heading() },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            lead?.invoke()
            Text(text, style = Type.meta.copy(letterSpacing = 0.04.em), color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (note != null) {
                Text(
                    note,
                    style = Type.meta,
                    color = p.textFaint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.End,
                )
            }
            if (open != null) {
                if (note == null) Spacer(Modifier.weight(1f))
                Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
            }
        }
    }
}

// ---------- Settings ----------

/**
 * The app's settings, in sections: the paired hosts (each connection,
 * Reconnect, Forget, and pairing another), security (the app lock),
 * appearance (the theme), what is kept on this phone (Clear cache), and
 * the versions. Nothing here acts on a sandbox. [core] gives the core's
 * version (a JVM test, where the native core does not load, passes its own).
 */
@Composable
fun SettingsScreen(model: AppModel, back: () -> Unit, pair: () -> Unit, ask: Ask, openHost: (String) -> Unit, core: () -> String = { coreVersion() }) {
    val p = palette
    var forgetting by remember { mutableStateOf<String?>(null) }
    // A host forgotten without being told: the dialog said it would be.
    var notTold by remember { mutableStateOf<String?>(null) }
    var clearing by remember { mutableStateOf(false) }
    forgetting?.let { name ->
        val live = model.connected(name)
        ConfirmDialog(
            title = "Forget $name?",
            text = if (live) {
                "This phone is unpaired on $name, and its conversations and files here are deleted. They stay on the host. To use it again, pair again."
            } else {
                "Its conversations and files here are deleted. Not connected: $name keeps this phone listed until you run enclos app unpair there. To use it again, pair again."
            },
            confirm = "Forget",
            onDismiss = { forgetting = null },
        ) {
            // The dialog's words were chosen when it opened: the connection
            // may have ended since. What happened is what counts.
            if (!model.forgetHost(name) && live) notTold = name
            forgetting = null
        }
    }
    notTold?.let { name ->
        AlertDialog(
            onDismissRequest = { notTold = null },
            containerColor = p.surface,
            shape = Shapes.bubble,
            title = { Text("$name was not told", style = Type.heading, color = p.text) },
            text = {
                Text(
                    "The connection ended before Forget. This phone is forgotten here, but $name keeps it listed until you run enclos app unpair there.",
                    style = Type.small,
                    color = p.textMuted,
                )
            },
            confirmButton = { DialogButton("OK", onClick = { notTold = null }) },
        )
    }
    if (clearing) {
        ConfirmDialog(
            title = "Clear the cache?",
            text = "The conversations and files kept on this phone are deleted, then synced again from each host. Pairings stay.",
            confirm = "Clear",
            onDismiss = { clearing = false },
        ) {
            model.clearCache()
            clearing = false
        }
    }
    GlassScaffold(insets = WindowInsets.navigationBars, top = {
        // Back, then the title under it: one bar of two rows.
        Column {
            AppBar { IconButton(Glyphs.back, "Back", back) }
            LargeTitle("Settings")
        }
    }) { room ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
            Section("Hosts") {
                model.paired.forEach { host ->
                    val live = model.connected(host.name)
                    SettingRow {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            ConnectionDot(live)
                            Text(host.name, style = Type.code.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = p.text,
                                modifier = Modifier.weight(1f).clickable(role = Role.Button) { openHost(host.name) }.padding(vertical = 10.dp))
                            IconButton(Glyphs.chevron, "Open ${host.name}", { openHost(host.name) })
                        }
                        Gap(6.dp)
                        Text(model.links[host.name].shown(), style = Type.small, color = p.textMuted)
                        model.said[host.name]?.let { Text("The bridge said: $it", style = Type.small, color = p.textMuted) }
                        model.unreadable[host.name]?.let { Text(unreadableNotice(it), style = Type.small, color = p.textMuted) }
                        Text(host.url.removePrefix("https://"), style = Type.code, color = p.textFaint)
                        Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                            if (!live) TextLink("Reconnect") { model.reconnect(host.name) }
                            TextLink("Forget this host") { forgetting = host.name }
                        }
                    }
                }
                // Another host: the row is the action.
                SettingRow(Modifier.clickable(onClickLabel = "Pair a host", onClick = pair)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Glyph(Glyphs.qr, p.accent, size = 20.dp)
                        Text("Pair a host", style = Type.label, color = p.accent)
                    }
                }
            }
            Section("Security") { LockSetting(model.lock, ask) }
            Section("Appearance") { ThemeSetting(model) }
            // What the phone keeps: synced again from the hosts when cleared.
            Section("On this phone") {
                SettingRow {
                    val count = model.conversations.size
                    Text(
                        "$count ${if (count == 1) "conversation" else "conversations"} and the files shown in them, kept to open at once.",
                        style = Type.small,
                        color = p.textMuted,
                    )
                    if (model.keptUnreadable.value) {
                        Text(
                            "The conversations kept here could not be read (a newer version of the app may have written them): they show from the hosts only, and nothing more is kept until the app that wrote them is installed again.",
                            style = Type.small,
                            color = p.textMuted,
                        )
                    }
                    TextLink("Clear cache") { clearing = true }
                }
            }
            Section("About") {
                SettingRow {
                    val context = androidx.compose.ui.platform.LocalContext.current
                    val app = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
                    Text("Enclos ${app.orEmpty()}".trim(), style = Type.name, color = p.text)
                    Gap(2.dp)
                    Text("core ${core()}", style = Type.code, color = p.textFaint)
                }
            }
            Gap(24.dp)
        }
    }
}

// ---------- Conversation ----------

/** How a conversation draws a line of its history. */
internal enum class Drawn { Status, TaskLine, Bubble }

/**
 * How [line] is drawn in its conversation: the runtime about itself as a
 * status line (one with files as a message, so they show); the runtime about
 * one of its tasks as a task line (enclos ADR 0071), never a bubble; anything
 * else as a bubble, a `task_event` the app could not read, kept as a
 * `notify`, included.
 */
internal fun drawnAs(line: Line): Drawn = when {
    line.status && line.attachments.isEmpty() -> Drawn.Status
    line.taskEvent != null -> Drawn.TaskLine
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
        val own = drawnAs(line) != Drawn.Status || i in status || i in open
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
            status == null -> if (drawnAs(line) != Drawn.Status) add(HistoryItem.Entry(i, line.seq, null))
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

/**
 * A task line of [host]'s conversation: [event]'s words, its assignee by the
 * name [label] gives its `host/sandbox/agent`, at [line]'s time, with Open
 * task ([open]) when the phone keeps the task ([kept], see [taskOpenedBy]);
 * then [files] when [line] carries any.
 */
@Composable
internal fun TaskLineItem(
    host: String,
    line: Line,
    event: TaskEvent,
    label: (String) -> String,
    kept: (TaskKey) -> AgentTask?,
    open: (TaskKey) -> Unit,
    files: @Composable () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val opens = taskOpenedBy(host, event, kept)
        TaskEventLine(
            taskEventSubject(event),
            taskEventWhat(event, event.assignee?.let { label("$host/$it") }),
            Times.clock(line.time),
            opens?.let { key -> { open(key) } },
        )
        if (line.attachments.isNotEmpty()) files()
    }
}

/** One conversation with one agent: messages both ways, and what the agent sent on its own. */
@Composable
fun ConversationScreen(model: AppModel, id: String, back: () -> Unit) {
    val savedOwner = rememberSaveable(id) { ArrayList(model.draftOwner(id).orEmpty()) }
    // Restore once on entry to this model, before mounting the result launchers.
    if (model.ready) remember(model, id) { model.restoreDraftOwner(savedOwner); true }
    val p = palette
    val conversation = model.conversations.firstOrNull { it.id == id }
    if (conversation == null) {
        // A group the bridge would not start: gone, saying why.
        model.refusedGroups[id]?.let { GroupRefused(it, back) }
        return
    }
    val lines = model.lines[id].orEmpty()
    // Which runs of status lines are open, by their key (statusRuns).
    val statusExpanded = remember(id) { mutableStateMapOf<Long, Boolean>() }
    // Where each held task's card is drawn: the newest message that introduced it.
    val introductions = remember(lines) { heldTaskIntroductions(lines) }
    val scope = "${conversation.host}/${conversation.agent}"
    val agent = if (conversation.group) conversation.members.joinToString(", ") { model.agentLabel("${conversation.host}/$it") } else model.agentLabel(scope)
    val live = model.connected(conversation.host)
    // A group's members by handle, and where its discussion is.
    val handles = conversation.members.map { it.substringAfterLast('/') }
    val status = model.groups[id]
    val turnOf = status?.turns?.firstOrNull { it.second == "working" }?.first?.substringAfterLast('/')?.let { h ->
        val name = model.agentLabel("$scope/$h")
        if (name == h) "@$h" else "$name (@$h)"
    }
    val working = if (conversation.group) status?.state == "working" else model.working(id)
    // What the agent is doing anywhere, as its runtime reports it (a task, say): shown in the bar.
    val activity = if (conversation.group) null else model.activityOf(scope)
    // The tasks asked for here, each a live card among the messages; "running 12 min" stays true while shown.
    val cards = model.taskCards(conversation)
    val now by produceState(System.currentTimeMillis() / 1000) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis() / 1000
        }
    }
    val cardsAfter = remember(lines, cards) { placedAfter(lines.map { it.time }, cards) }
    // What each line draws of its status lines, and which days have a separator: only those with something shown.
    val openRuns = statusExpanded.filterValues { it }.keys
    // Days are the phone's calendar dates (Times.localDate): a change of its time zone moves them at the next composition.
    val zone = java.time.ZoneId.systemDefault()
    val cardAfter: (Int) -> Long? = { cardsAfter[it]?.firstOrNull()?.placed }
    val plan = remember(lines, cardsAfter, openRuns, zone) { historyPlan(lines, openRuns, cardAfter) }
    // A status line shown in an open run, one that joined it since it was
    // opened too, keeps it open: a line a later sync brings inside the run
    // splits it, and each part, with a line of it shown, stays open.
    SideEffect {
        for (item in plan.status.values) if (item.open) for (seq in item.members) if (statusExpanded[seq] != true) statusExpanded[seq] = true
    }
    // Each run's key in the list, and its separator's, kept as lines arrive (runKeys, dayKeys).
    val runKey = rememberRunKeys(id, plan, zone, lines)
    // The history's items, in the list's order: what it draws, and where each is.
    val history = remember(lines, cardsAfter, plan, runKey) {
        historyItems(
            lines, plan, cardsAfter,
            key = { runKey.runs.getValue(it.run) },
            day = { runKey.days.getValue(it.run) },
            // Each separator above a line of no run's item (a status line folded away showing a card of its day too) is given with the runs'.
            lineDay = { runKey.lines[it.seq] ?: "day-${it.seq}" },
        )
    }
    // Where the list and what folding keeps of each run's item are drawn, for the reading position saved.
    val runPlaces = remember(id) { RunPlaces() }
    // What the person writes, kept when they leave and come back.
    val draft = model.unsent[id].orEmpty()
    // Why the last message could not go (too long, say): the draft stays.
    var unsent by remember { mutableStateOf<String?>(null) }
    // The reading position, saved as the list's own is (its first visible
    // item and offset), but as a restored screen draws the history: with
    // every run folded, since which are open is not saved, and what of an
    // open run folding keeps where it was on the screen.
    val list = rememberSaveable(
        saver = listSaver<LazyListState, Int>(
            save = { state ->
                val index = state.firstVisibleItemIndex
                val offset = state.firstVisibleItemScrollOffset
                val (restored, from) = if (openRuns.isEmpty()) index to offset else {
                    val layout = state.layoutInfo
                    val key = layout.visibleItemsInfo.firstOrNull { it.index == index }?.key
                    val folded = historyItems(lines, historyPlan(lines, emptySet(), cardAfter), cardsAfter)
                    val (marks, height) = runPlaces.marks(key, layout)
                    restoredPlace(index, offset, key, history, folded, lines, marks, height)
                }
                listOf(restored, from)
            },
            restore = { LazyListState(it[0], it[1]) },
        ),
    ) { LazyListState() }
    // Whether the person is at the newest: the first item (the list is
    // reversed) at its very end. Read when a scroll ends, theirs or the
    // list's own, not when a message arrives, which shifts the first
    // visible item; within a long message, the offset says they scrolled up.
    // A screen restored reading older starts where it was, not at the newest.
    var atNewest by remember {
        mutableStateOf(Snapshot.withoutReadObservation { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= 4 })
    }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collect { scrolling ->
            if (!scrolling) atNewest = list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset <= 4
        }
    }
    // A scroll with no motion (the list's own scrollToItem, which an
    // accessibility service's scroll to an item uses) starts and ends with no
    // scroll in progress seen: read where the list is when it moves with the
    // same items too. What arrives changes them, and moves the first visible
    // item with no scroll: that is not the person leaving the newest.
    LaunchedEffect(list) {
        var items = -1
        snapshotFlow { Triple(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset, list.layoutInfo.totalItemsCount) }
            .collect { (index, offset, count) ->
                if (count == items && !list.isScrollInProgress) atNewest = index == 0 && offset <= 4
                items = count
            }
    }
    LaunchedEffect(lines.size, working) {
        model.markRead(id)
        // The list is anchored at the newest: follow what arrives, unless
        // the person scrolled up to read.
        if (atNewest) list.animateScrollToItem(0)
    }
    var renaming by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    if (deleting) DeleteConfirmation(model, conversation) { deleting = false }
    var showingUsage by remember { mutableStateOf(false) }
    if (showingUsage) UsageDialog(model.usage[id], model.connected(conversation.host), model.hostSupports(conversation.host, "usage")) { showingUsage = false }
    // Which answers' steps are open.
    val opened = remember { mutableStateMapOf<Long, Boolean>() }
    if (renaming) {
        RenameDialog(conversation.title, live, conversation.host, onDismiss = { renaming = false }) {
            model.rename(conversation, it).also { sent -> if (sent) renaming = false }
        }
    }
    GlassScaffold(
        insets = WindowInsets.ime.union(WindowInsets.navigationBars),
        scrolling = { list.isScrollInProgress },
        top = {
            Column {
            AppBar {
                IconButton(Glyphs.back, "Back", back)
                if (conversation.group) MemberStack(handles, side = 30.dp, label = { model.agentLabel("$scope/$it") }) { PhotoKey(conversation.host, "${conversation.agent}/$it") } else AgentAvatar(agent, live, small = true, working = activity != null, photo = PhotoKey(conversation.host, conversation.agent))
                // Its name, and the agent under it; tap to rename.
                Column(Modifier.weight(1f).clickable(onClickLabel = "Rename the conversation") { renaming = true }) {
                    Text(
                        conversation.title ?: agent,
                        style = Type.heading.copy(fontSize = 18.sp, lineHeight = 22.sp),
                        color = p.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val doing = activity?.label
                    if (doing != null) {
                        // The agent at work, wherever: the wave and what it does, in place of its address;
                        // working on a task the phone keeps, tapping it opens the task's sheet.
                        val task = model.activeTask(scope)
                        val open = if (task != null) Modifier.clickable(onClickLabel = "Open the task") { model.taskDetails.show(task.key) } else Modifier
                        // Frame 2: a `surface` chip, the live wave and the words in `accent`.
                        Row(
                            Modifier.clip(Shapes.pill).background(p.surface).then(open).padding(horizontal = 10.dp, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            WorkingWave(square = 4.dp, lift = 3.dp)
                            Text(
                                if (conversation.title != null) "$agent · $doing" else doing,
                                style = Type.small,
                                color = p.accent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Text(
                            when {
                                conversation.group -> handles.joinToString(" ") { "@$it" } + " · ${conversation.host}/${conversation.agent}"
                                conversation.title != null -> "$agent · ${conversation.host}/${conversation.agent}"
                                else -> "${conversation.host}/${conversation.agent}"
                            },
                            style = Type.code,
                            color = p.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Box {
                    IconButton(Glyphs.more, "Conversation actions", { options = true })
                    DropdownMenu(options, { options = false }, modifier = Modifier.background(p.bg)) {
                        MenuRow(Glyphs.compose, "Rename") { options = false; renaming = true }
                        MenuRow(Glyphs.usage, "Usage") { options = false; showingUsage = true }
                        ArchiveMenuItem(model, conversation) { options = false }
                        DeleteMenuItem(model, conversation) { options = false; deleting = true }
                    }
                }
            }
            if (conversation.archived) SystemLine("Archived · kept out of Active conversations.")
            if (model.archiving(conversation)) SystemLine("Saving archive state…")
            model.archiveError(conversation)?.let { SystemLine(it) }
            DeleteFeedback(model, conversation, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            }
        },
        bottom = {
            Column {
            if (conversation.group) {
                // Members to address, as the person types `@`.
                val labels = handles.associateWith { model.agentLabel("$scope/$it") }
                val members = remember(handles, draft, labels) { mentionsFor(handles, draft) { labels[it] ?: it } }
                MentionSuggestions(members, { PhotoKey(conversation.host, "${conversation.agent}/$it") }, label = { labels[it] ?: it }) { model.unsent[id] = mentioned(draft, it) }
                if (status != null) GroupStrip(status, turnOf) { model.stopGroup(conversation) }
            } else {
                // The agent's commands that match what is typed after `/`; picking one puts it in the field.
                val known = model.commands["${conversation.host}/${conversation.agent}"].orEmpty()
                val offered = remember(known, draft) { suggest(known, draft) }
                CommandSuggestions(offered, draft.drop(1)) { model.unsent[id] = picked(it) }
            }
            // Not connected: write, but nothing goes until the host is back. A
            // message the bridge did not get is back in the field, saying so; one
            // that could not go (too long) stays, saying why.
            val notSent = model.outgoing.notSent[id]?.let { "Not sent: $it." }
            val away = if (live) null else "Not connected to ${conversation.host}: send once it's back."
            FileComposer(model, conversation) { attach, filesReady ->
            Composer(
                draft,
                {
                    unsent = null
                    model.outgoing.write(id, it)
                },
                if (conversation.group) "Message the group, @ to address" else "Message $agent",
                canSend = live && filesReady,
                hasFiles = model.outgoing.files.draft(FileKey(conversation.host, id)).isNotEmpty(),
                attachment = attach,
                notice = listOfNotNull(unsent, notSent, model.outgoing.notes[id], away).joinToString(" ").ifEmpty { null },
            ) {
                // Cleared once handed to the connection; else it stays, to send again.
                unsent = model.send(conversation, draft.trim())
                // What the person just sent shows, wherever they had scrolled.
                if (unsent == null) atNewest = true
            }
            }
            }
        },
    ) { room ->
        // Newest first, drawn from the bottom up: the conversation stays
        // anchored at its last message when the keyboard opens or a message
        // arrives. What arrives fades in while the rest slides up.
        LazyColumn(
            Modifier.fillMaxSize().onPlaced { runPlaces.list = it },
            state = list,
            reverseLayout = true,
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp + room.calculateTopPadding(), bottom = 12.dp + room.calculateBottomPadding()),
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.Bottom),
        ) {
            model.said[conversation.host]?.let { item(key = "said") { Arriving { SystemLine("The bridge said: $it") } } }
            model.unreadable[conversation.host]?.let { item(key = "unreadable") { Arriving { SystemLine(unreadableNotice(it)) } } }
            if (!live) item(key = "status") { Arriving { SystemLine(model.links[conversation.host].shown()) } }
            // The working bubble, and under it what the turn used so far: in
            // one item, so the line shows where the bubble is, never past the
            // end of the list.
            if (working) item(key = "working") {
                Arriving {
                    Column {
                        WorkingBubble(turnOf ?: agent)
                        model.turnUsage[id]?.let { so -> UsageNote("So far: ${usageLine(so)}", Modifier.padding(top = 4.dp)) }
                    }
                }
            }
            // The tools it runs now, above the working bubble; a turn that
            // ended with no answer shows none.
            val running = model.steps[id].orEmpty()
            if (working && running.isNotEmpty()) item(key = "steps-live") { Arriving { ToolSteps(running, live = true, expanded = true) {} } }
            // Held tasks no loaded message introduces (one held before this phone kept the
            // link, say), below the history; newest lowest, as the list is drawn bottom-up.
            model.heldTasks.unlinked(conversation, introductions.keys).asReversed().forEach { card ->
                item(key = "held-${card.agent}/${card.task}") {
                    Arriving {
                        Bubble(text = "", time = Times.clock(card.since), outgoing = false, content = { HeldTaskCard(model.heldTasks, card, onViewTask = { model.taskDetails.showHeld(card) }) })
                    }
                }
            }
            val runtime = model.statusSource(conversation)
            // A line's own item. The runtime about itself: a quiet line, not a
            // bubble. One with files is drawn as a message, so they show.
            fun lineItem(entry: HistoryItem.Entry) {
                val line = lines[entry.line]
                val drawn = drawnAs(line)
                val statusItem = entry.status
                // A run's item, folded or open, is one, keyed as the run, and
                // keeps its key as lines arrive: opening or closing it, the
                // list keeps what is below it in place, as it keeps any item
                // that grows, and its control stays the same node.
                item(key = entry.key) {
                    if (statusItem != null) {
                        // Where what folding keeps of it is drawn, read when the screen is saved (RunPlaces).
                        val marks = rememberRunMarks(runPlaces, entry.key)
                        val last = statusItem.members.last()
                        Arriving {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                entry.parts.forEachIndexed { n, part ->
                                    when (part) {
                                        is RunPart.Notices -> Column {
                                            if (n == 0 && statusItem.control) MarkedBox(marks, RunMark.Control) {
                                                TextLink("${statusItem.count} runtime updates") {
                                                    // Open, each of its lines keeps it open: one arriving in it, or splitting it in two (a
                                                    // sync filling a gap), leaves what is shown open. Closed, none does, whichever opened it.
                                                    if (statusItem.open) statusItem.members.forEach { statusExpanded.remove(it) } else statusItem.members.forEach { statusExpanded[it] = true }
                                                }
                                            }
                                            part.lines.forEach { notice ->
                                                MarkedBox(marks, RunMark.Last.takeIf { notice.seq == last }) { StatusLine(runtime, notice.text, Times.clock(notice.time)) }
                                            }
                                        }
                                        is RunPart.Day -> MarkedBox(marks, RunMark.Part(part)) { DaySeparator(Times.day(lines[part.line].time)) }
                                        is RunPart.Steps -> MarkedBox(marks, RunMark.Part(part)) {
                                            val stepped = lines[part.line]
                                            ToolSteps(stepped.steps, live = false, expanded = opened[stepped.seq] == true) {
                                                opened[stepped.seq] = opened[stepped.seq] != true
                                            }
                                        }
                                        is RunPart.Usage -> lines[part.line].usage?.let { used -> MarkedBox(marks, RunMark.Part(part)) { UsageNote(usageLine(used)) } }
                                        is RunPart.Card -> MarkedBox(marks, RunMark.Part(part)) {
                                            TaskCard(part.task, model.agentLabel(part.task.assigneeAddress), now) { model.taskDetails.show(part.task.key) }
                                        }
                                    }
                                }
                            }
                        }
                        return@item
                    }
                    // The runtime about one of its tasks: a task line, never a bubble (enclos ADR 0071),
                    // with Open task when this phone keeps the task. Its files, if any, still show.
                    val event = line.taskEvent
                    if (drawn == Drawn.TaskLine && event != null) {
                        Arriving {
                            TaskLineItem(conversation.host, line, event, { model.agentLabel(it) }, { model.tasks[it] }, { model.taskDetails.show(it) }) {
                                Files(line.attachments, model.files) { model.fetch(conversation.host, it) }
                            }
                        }
                        return@item
                    }
                    Arriving {
                        val question = if (line.from == "agent") model.questions.current(conversation, line.question)?.takeIf { it.matchesMessageKind(line.kind) } else null
                        // A held task's card, at the newest message that introduced it, in its current state.
                        val held = line.heldTask?.takeIf { question == null && introductions[it] == line.seq }
                            ?.let { model.heldTasks.current(conversation, it) }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Bubble(
                            text = line.text,
                            time = Times.clock(line.time),
                            outgoing = line.from != "agent",
                            header = if (line.kind == "notify" && !conversation.group) ON_ITS_OWN else null,
                            speaker = line.agent?.let(model::agentLabel),
                            // `host/sandbox/agent`, its host known here: the rest is the member.
                            speakerPhoto = line.agent?.let { PhotoKey(conversation.host, it.removePrefix("${conversation.host}/")) },
                            files = line.attachments.takeIf { it.isNotEmpty() }?.let { attached ->
                                { Files(attached, model.files) { model.fetch(conversation.host, it) } }
                            },
                            content = question?.let { known -> {
                                if (known.approval != null) RuntimeApprovalCard(model.questions, known) else QuestionCard(model.questions, known)
                            } } ?: held?.let { card -> { HeldTaskCard(model.heldTasks, card, onViewTask = { model.taskDetails.showHeld(card) }) } },
                        )
                        SuggestedReplyButtons(model, conversation, line, lines)
                        }
                    }
                }
            }
            // The history, newest lowest, as the list is drawn bottom-up (historyItems).
            for (entry in history) when (entry) {
                // A task card after the message it follows in time.
                is HistoryItem.Card -> item(key = entry.key) {
                    val task = entry.task
                    Arriving { TaskCard(task, model.agentLabel(task.assigneeAddress), now) { model.taskDetails.show(task.key) } }
                }
                is HistoryItem.Usage -> lines[entry.line].usage?.let { used -> item(key = entry.key) { Arriving { UsageNote(usageLine(used)) } } }
                is HistoryItem.Entry -> lineItem(entry)
                // The steps that led to an answer, folded above it.
                is HistoryItem.Steps -> {
                    val line = lines[entry.line]
                    item(key = entry.key) {
                        Arriving {
                            ToolSteps(line.steps, live = false, expanded = opened[line.seq] == true) {
                                opened[line.seq] = opened[line.seq] != true
                            }
                        }
                    }
                }
                // A day's separator heads the first thing of that day shown, never a line folded away.
                is HistoryItem.Day -> {
                    val time = lines[entry.line].time
                    item(key = entry.key) { Arriving { DaySeparator(Times.day(time)) } }
                }
            }
        }
    }
}

/** A group's members' avatars, overlapping, at most three. */
@Composable
internal fun MemberStack(handles: List<String>, side: androidx.compose.ui.unit.Dp = 32.dp, label: (String) -> String = { it }, photoOf: ((String) -> PhotoKey)? = null) {
    val shown = handles.take(3)
    val step = side * 0.55f
    Box(Modifier.size(width = side + step * (shown.size - 1).coerceAtLeast(0), height = side)) {
        shown.forEachIndexed { i, h ->
            Box(
                Modifier.padding(start = step * i).size(side).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(palette.bg).padding(1.5.dp),
            ) { AgentInitial(label(h), side = side - 3.dp, photo = photoOf?.invoke(h)) }
        }
    }
}

/**
 * The members to address, over the field, as the person types `@` in a
 * group: each with its avatar and `@handle`, `@all` last; picking one puts
 * it in the field.
 */
@Composable
private fun MentionSuggestions(offered: List<String>, photoOf: (String) -> PhotoKey, label: (String) -> String, onPick: (String) -> Unit) {
    val p = palette
    AnimatedVisibility(
        offered.isNotEmpty(),
        enter = fadeIn(Motion.enter(Motion.SHORT)) + expandVertically(Motion.enter(Motion.SHORT), expandFrom = Alignment.Bottom),
        exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit(), shrinkTowards = Alignment.Bottom),
    ) {
        Column(Modifier.fillMaxWidth().background(p.surface)) {
            offered.forEach { h ->
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Address @$h") { onPick(h) }.padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (h == "all") {
                        Box(Modifier.size(26.dp), contentAlignment = Alignment.Center) { Glyph(Glyphs.inbox, p.textMuted, size = 20.dp) }
                    } else {
                        AgentInitial(label(h), side = 26.dp, photo = photoOf(h))
                    }
                    val named = h != "all" && !namesReadAlike(label(h), h)
                    if (named) Text(label(h), style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text("@$h", style = Type.code.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = if (named) Modifier.widthIn(max = 160.dp) else Modifier)
                    if (h == "all") Text("everyone answers", style = Type.small, color = p.textMuted)
                }
            }
        }
    }
}

/**
 * Where a group's discussion is, over the field: who works now (the wave)
 * and Stop; settled; bounded and why; stopped; failed.
 */
@Composable
private fun GroupStrip(status: GroupStatus, turnOf: String?, onStop: () -> Unit) {
    val p = palette
    val text = status.label(turnOf) ?: return
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (status.state == "working") WorkingWave(square = 4.dp, lift = 3.dp)
            Text(
                text,
                style = Type.small,
                color = if (status.state == "working") p.text else p.textMuted,
                maxLines = if (status.state == "stopped") Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (status.state == "working") ActionButton("Stop", onGlass = true, onClick = onStop) else Spacer(Modifier.height(48.dp))
        }
    }
}

/**
 * The agent's commands to pick from as the person types `/`, over the
 * field, on `surface`: each `/name` in mono with the part [typed] in
 * `accent`, what follows it faint, and what it does on one line. At most
 * about four and a half rows show; the rest scroll. It opens and closes
 * with the list.
 */
@Composable
private fun CommandSuggestions(offered: List<AgentCommand>, typed: String, onPick: (AgentCommand) -> Unit) {
    val p = palette
    // Kept while it closes, so the rows do not vanish before it does.
    var shown by remember { mutableStateOf(offered) }
    if (offered.isNotEmpty()) shown = offered
    AnimatedVisibility(
        offered.isNotEmpty(),
        enter = fadeIn(Motion.enter(Motion.SHORT)) + expandVertically(Motion.enter(Motion.SHORT), expandFrom = Alignment.Bottom),
        exit = fadeOut(Motion.exit()) + shrinkVertically(Motion.exit(), shrinkTowards = Alignment.Bottom),
    ) {
        Column(Modifier.fillMaxWidth().background(p.surface)) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 240.dp)) {
                items(shown, key = { it.name }) { c ->
                    Column(
                        Modifier.fillMaxWidth().clickable(onClickLabel = "Use /${c.name}") { onPick(c) }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                highlighted("/${c.name}", typed, p.accent),
                                style = Type.code.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                                color = p.text,
                                maxLines = 1,
                            )
                            c.args?.let {
                                Text(it, style = Type.code, color = p.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (c.description.isNotBlank()) {
                            Text(c.description, style = Type.small, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Names the conversation: the person's name replaces the agent's, which
 * then names it no more; clearing it lets the agent name it again. The
 * bridge keeps the name, so it is saved only while [host] is connected
 * ([live]); [onSave] says whether it was.
 */
@Composable
private fun RenameDialog(current: String?, live: Boolean, host: String, onDismiss: () -> Unit, onSave: (String) -> Boolean) {
    val p = palette
    var name by remember { mutableStateOf(current.orEmpty()) }
    var refused by remember { mutableStateOf(false) }
    val save = { title: String -> refused = !onSave(title) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        shape = Shapes.bubble,
        title = { Text("Name the conversation", style = Type.heading, color = p.text) },
        text = {
            Column {
                FormField(
                    value = name,
                    onValueChange = { name = it.take(100) },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    placeholder = "Weather in Lyon",
                )
                Gap(8.dp)
                Text(
                    if (!live || refused) "Not connected to $host: the name can be saved once it is." else "The agent names a conversation until you do.",
                    style = Type.small,
                    color = p.textMuted,
                )
            }
        },
        confirmButton = { DialogButton("Save", enabled = live && name.isNotBlank()) { save(name) } },
        dismissButton = {
            Row {
                if (current != null) DialogButton("Clear name", enabled = live) { save("") }
                DialogButton("Cancel", onClick = onDismiss)
            }
        },
    )
}

/** A question before something that cannot be undone: [confirm] does it, Cancel does not. */
@Composable
internal fun ConfirmDialog(title: String, text: String, confirm: String, onDismiss: () -> Unit, enabled: Boolean = true, dismissLabel: String = "Cancel", onConfirm: () -> Unit) {
    val p = palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        shape = Shapes.bubble,
        title = { Text(title, style = Type.heading, color = p.text) },
        text = { Text(text, style = Type.small, color = p.textMuted) },
        confirmButton = { DialogButton(confirm, enabled = enabled, onClick = onConfirm) },
        dismissButton = { DialogButton(dismissLabel, onClick = onDismiss) },
    )
}

/**
 * What a conversation used in all, each count labelled, as its bridge summed what the agent's
 * runtime reported (docs/spec.md, Usage). [total] is null before the first report, or from a
 * bridge or runtime that reports none.
 */
@Composable
private fun UsageDialog(total: UsageTotal?, live: Boolean, supported: Boolean, onDismiss: () -> Unit) {
    val p = palette
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = p.surface,
        shape = Shapes.bubble,
        title = { Text("Usage", style = Type.heading, color = p.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (total == null) {
                    Text(
                        when {
                            !live -> "Not connected: a conversation's usage comes from its host with the next sync."
                            !supported -> "This host does not report usage. Update its enclos."
                            else -> "No usage reported yet: the agent's runtime reports it as it works."
                        },
                        style = Type.small,
                        color = p.textMuted,
                    )
                } else {
                    usageDetails(total).forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = Type.small, color = p.textMuted)
                            Text(value, style = Type.code, color = p.text)
                        }
                    }
                    Gap(4.dp)
                    Text(
                        "Tokens as the agent's runtime counted them, inside its sandbox: a guide to what it used, not a bill.",
                        style = Type.small,
                        color = p.textFaint,
                    )
                }
            }
        },
        confirmButton = { DialogButton("Close", onClick = onDismiss) },
    )
}

@Composable
private fun DialogButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    ActionButton(text, enabled = enabled, onClick = onClick)
}

/**
 * An item of a lazy list that fades in when it arrives, slides to its new
 * place when others arrive, and fades out when it goes.
 */
@Composable
internal fun LazyItemScope.Arriving(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth().animateItem(
            fadeInSpec = Motion.enter(),
            placementSpec = Motion.enter(),
            fadeOutSpec = Motion.exit(),
        ),
    ) { content() }
}

// ---------- Pairing ----------

/** Pairs the phone with one host: scan the code `enclos app pair` shows, then accept in the terminal. */
@Composable
fun PairScreen(model: AppModel, back: () -> Unit, done: () -> Unit) {
    val p = palette
    val pairing = model.pairing.value
    var typed by remember { mutableStateOf(false) }
    var link by remember { mutableStateOf("") }
    val scan = rememberLauncherForActivityResult(ScanContract()) { result ->
        result.contents?.let { model.pair(it) }
    }
    val launch = {
        scan.launch(
            ScanOptions()
                .setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setPrompt("The code of enclos app pair")
                .setBeepEnabled(false)
                // Portrait, as the app (the manifest)
                .setOrientationLocked(true)
                // A terminal with a dark theme draws the code light on
                // dark: read it either way round.
                .addExtra(Intents.Scan.SCAN_TYPE, Intents.Scan.MIXED_SCAN),
        )
    }
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    // The countdown ticks while a pairing goes on, and while an opened link waits.
    val waiting = model.openedLink.value != null
    LaunchedEffect(pairing, waiting) {
        while ((pairing != null && !pairing.paired && pairing.stopped == null) || (pairing == null && waiting)) {
            now = System.currentTimeMillis() / 1000
            delay(1000)
        }
    }
    // Opaque, as before: a live viewfinder is no backdrop for glass. With the status bar's room taken here, as the root no longer does.
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.ime).union(WindowInsets.navigationBars))) {
        AppBar {
            IconButton(Glyphs.back, "Back", back)
            Text("Pair a host", style = Type.heading, color = p.text, modifier = Modifier.weight(1f))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            // The viewfinder is the logo: the Home base corners frame the code.
            Box(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(300.dp).background(p.panelDeep)
                    .clickable(enabled = pairing == null, onClickLabel = "Scan the code", role = Role.Button, onClick = launch),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
                    Corners(p.lime, Modifier.size(180.dp), stroke = 3.dp, arm = 0.22f)
                    Box(Modifier.size(17.dp).background(p.lime))
                }
                Text(
                    if (pairing == null) "Tap to scan the code from enclos app pair" else "Code read",
                    style = Type.code,
                    color = p.panelMuted,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 14.dp),
                )
            }
            Column(Modifier.padding(horizontal = 16.dp)) {
                Gap(16.dp)
                // Opened from a link: what it names, and nothing done until the person says so.
                val opened = model.openedLink.value
                if (pairing == null && opened != null) {
                    OpenedLink(opened, now, pair = { model.pair(opened) }, dismiss = { model.clearPairing() })
                    Gap(8.dp)
                }
                val host = pairing?.host ?: "the host"
                Step(
                    1,
                    if (pairing != null) StepState.Done else StepState.Now,
                    "Code read",
                    pairing?.let {
                        val left = (it.expires - now).coerceAtLeast(0)
                        "${it.host} · ${it.address} · " + if (left > 0) "expires in ${left / 60}:${"%02d".format(left % 60)}" else "expired"
                    } ?: "Scan the code enclos app pair shows",
                )
                Step(
                    2,
                    when {
                        pairing?.keyMade == true -> StepState.Done
                        // Made off the main thread: StrongBox can take seconds.
                        pairing != null && pairing.stopped == null -> StepState.Now
                        else -> StepState.Next
                    },
                    "Device key made",
                    "Kept in this phone's Android Keystore",
                )
                Step(
                    3,
                    when {
                        pairing?.paired == true -> StepState.Done
                        pairing?.keyMade == true && pairing.stopped == null -> StepState.Now
                        else -> StepState.Next
                    },
                    "Accept on $host",
                    if (pairing?.paired == true) "Paired." else "Your terminal asks:",
                )
                if (pairing != null && !pairing.paired && pairing.stopped == null) {
                    // The terminal's question, with what only the host knows left as a placeholder.
                    Text(
                        "${Build.MODEL} (tailscale login: <your login>) wants to pair. Accept? [y/N]",
                        style = Type.meta.copy(fontSize = 11.5.sp, lineHeight = 18.sp),
                        color = p.panelMuted,
                        modifier = Modifier.padding(top = 12.dp).fillMaxWidth().background(p.panelDeep).padding(12.dp),
                    )
                }
                pairing?.stopped?.let {
                    Gap(12.dp)
                    SystemLine(it)
                    TextLink("Scan another code →") { model.clearPairing() }
                }
                if (pairing?.paired == true) {
                    Gap(16.dp)
                    PrimaryButton("Done") {
                        model.clearPairing()
                        done()
                    }
                }
                model.replacing.value?.let { Replace(it, model::replace, model::keep) }
                if (pairing == null) {
                    if (!typed) {
                        TextLink("Type the code instead →") { typed = true }
                    } else {
                        Gap(12.dp)
                        BasicTextField(
                            value = link,
                            onValueChange = { link = it },
                            textStyle = Type.code.copy(color = p.text, fontSize = 13.sp),
                            cursorBrush = SolidColor(p.accent),
                            modifier = Modifier.fillMaxWidth(),
                            decorationBox = { field ->
                                Box(
                                    Modifier.fillMaxWidth().border(1.dp, p.lineStrong, Shapes.control).padding(12.dp)
                                        .semantics { contentDescription = "Pairing link" },
                                ) {
                                    if (link.isEmpty()) Text("https://…/pair#… or enclos://pair?…", style = Type.code.copy(fontSize = 13.sp), color = p.textFaint)
                                    field()
                                }
                            },
                        )
                        Gap(8.dp)
                        PrimaryButton("Pair", enabled = link.isNotBlank()) { model.pair(link) }
                    }
                    model.pairLinkError.value?.let { Gap(8.dp); Text(it, style = Type.small, color = p.textMuted) }
                }
                Gap(24.dp)
            }
        }
    }
}

/**
 * A link names a host already paired with another bridge: the person sees
 * both addresses and chooses. Nothing connects, and no key is made, before
 * Replace.
 */
@Composable
private fun Replace(r: Replacing, replace: () -> Unit, keep: () -> Unit) {
    val p = palette
    val name = r.old.name
    Column(
        Modifier.padding(top = 12.dp).fillMaxWidth().border(1.dp, p.lineStrong, Shapes.control).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Replace $name?", style = Type.name, color = p.text)
        Text("This phone is already paired with $name, at ${shownAddress(r.old.url)}.", style = Type.small, color = p.textMuted)
        Text("This link pairs with another bridge under the same name, at ${shownAddress(r.link.url)}.", style = Type.small, color = p.textMuted)
        Text("Replacing ends the pairing with ${shownAddress(r.old.url)} on this phone, and what it shows of it.", style = Type.small, color = p.textMuted)
        PrimaryButton("Replace", onClick = replace)
        TextLink("Keep $name", keep)
    }
}

/**
 * A pairing link the app was opened with: the host and address it names and
 * when it expires, then Pair or Not now. Any page or message can hold such
 * a link, so nothing connects before Pair.
 */
@Composable
private fun OpenedLink(link: String, now: Long, pair: () -> Unit, dismiss: () -> Unit) {
    val p = palette
    // Read as the pairing reads it: the same checks, the same address.
    val read = remember(link) { readPairLink(link) }
    Column(Modifier.fillMaxWidth().border(1.dp, p.lineStrong, Shapes.control).padding(14.dp)) {
        val ok = read.getOrNull()
        if (ok == null) {
            Text("Not an enclos pairing link", style = Type.name, color = p.text)
            // The app's own reason: never the link's text.
            Text(read.exceptionOrNull()?.message.orEmpty(), style = Type.small, color = p.textMuted)
            TextLink("Dismiss", dismiss)
            return@Column
        }
        val parsed = ok.link
        val left = (parsed.expires.toLong() - now).coerceAtLeast(0)
        Text("Pair with ${parsed.host}?", style = Type.name, color = p.text)
        Gap(2.dp)
        Text(
            ok.address + " · " + if (left > 0) "expires in ${left / 60}:${"%02d".format(left % 60)}" else "expired",
            style = Type.code,
            color = p.textFaint,
        )
        Gap(8.dp)
        Text(
            "From a link you opened. Pair only with a host of yours: its agents will reach this phone. The host asks you to accept in its terminal too.",
            style = Type.small,
            color = p.textMuted,
        )
        Gap(12.dp)
        PrimaryButton("Pair", enabled = left > 0, onClick = pair)
        TextLink("Not now", dismiss)
    }
}

private enum class StepState { Done, Now, Next }

/** A pairing step: done in a filled `accent` square, current outlined in `accent`, next in `line-strong`. */
@Composable
private fun Step(n: Int, state: StepState, title: String, detail: String) {
    val p = palette
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // A step fills in as it is done, rather than switching.
            val fill by animateColorAsState(if (state == StepState.Done) p.accent else p.accent.copy(alpha = 0f), Motion.change(Motion.MEDIUM), label = "fill")
            val edge by animateColorAsState(if (state == StepState.Next) p.lineStrong else p.accent, Motion.change(), label = "edge")
            val width by animateDpAsState(if (state == StepState.Now) 2.dp else 1.dp, Motion.change(), label = "width")
            Box(Modifier.size(24.dp).background(fill).border(width, edge), contentAlignment = Alignment.Center) {
                Crossfade(state == StepState.Done, animationSpec = Motion.change(), label = "mark") { done ->
                    if (done) {
                        Glyph(Glyphs.check, p.bg, size = 16.dp)
                    } else {
                        Text("$n", style = Type.code.copy(fontWeight = FontWeight.SemiBold), color = if (state == StepState.Now) p.accent else p.textMuted)
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.name.copy(fontSize = 15.sp), color = p.text)
                Text(detail, style = Type.small, color = p.textMuted)
            }
        }
        Hairline()
    }
}

// ---------- Times ----------

/** Times as the screens write them, in the phone's zone. */
object Times {
    private val zone get() = java.time.ZoneId.systemDefault()
    private fun date(seconds: Long) = java.time.Instant.ofEpochSecond(seconds).atZone(zone)
    private val hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
    private val weekday = java.time.format.DateTimeFormatter.ofPattern("EEE")
    private val dayMonth = java.time.format.DateTimeFormatter.ofPattern("d MMM")
    private val full = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM")

    /** `07:12`. */
    fun clock(seconds: Long): String = date(seconds).format(hm)

    /** The calendar day of [seconds] in the phone's zone: what [day] labels, and what tells two days apart. */
    fun localDate(seconds: Long): java.time.LocalDate = date(seconds).toLocalDate()

    /** In a list: the time today, the weekday this week, else the date. */
    fun inList(seconds: Long): String {
        val d = date(seconds).toLocalDate()
        val today = java.time.LocalDate.now(zone)
        return when {
            d == today -> clock(seconds)
            d.isAfter(today.minusDays(7)) -> date(seconds).format(weekday)
            else -> date(seconds).format(dayMonth)
        }
    }

    /**
     * How long ago [seconds] was at [now], in the largest whole unit:
     * `just now`, `5 min ago`, `3 hours ago`, `yesterday`, `2 days ago`,
     * `3 weeks ago`, `4 months ago`, `2 years ago`.
     */
    fun ago(seconds: Long, now: Long): String {
        val s = (now - seconds).coerceAtLeast(0)
        fun n(count: Long, unit: String) = "$count $unit${if (count == 1L) "" else "s"} ago"
        val day = 86_400L
        return when {
            s < 60 -> "just now"
            s < 3_600 -> "${s / 60} min ago"
            s < day -> n(s / 3_600, "hour")
            s < 2 * day -> "yesterday"
            s < 7 * day -> n(s / day, "day")
            s < 30 * day -> n(s / (7 * day), "week")
            s < 365 * day -> n(s / (30 * day), "month")
            else -> n(s / (365 * day), "year")
        }
    }

    /** Between messages, in lowercase: `today`, `yesterday`, `mon 3 nov`. */
    fun day(seconds: Long): String {
        val d = date(seconds).toLocalDate()
        val today = java.time.LocalDate.now(zone)
        return when (d) {
            today -> "today"
            today.minusDays(1) -> "yesterday"
            else -> date(seconds).format(full).lowercase()
        }
    }
}
