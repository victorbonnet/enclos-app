package io.github.victorbonnet.enclos

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import io.github.victorbonnet.enclos.ui.SandboxMark
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.victorbonnet.enclos.ui.AgentInitial
import io.github.victorbonnet.enclos.ui.AppBar
import io.github.victorbonnet.enclos.ui.GlassScaffold
import io.github.victorbonnet.enclos.ui.Composer
import io.github.victorbonnet.enclos.ui.ConversationFilters
import io.github.victorbonnet.enclos.ui.Gap
import io.github.victorbonnet.enclos.ui.Glyph
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.Hairline
import io.github.victorbonnet.enclos.ui.IconButton
import io.github.victorbonnet.enclos.ui.Motion
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.TaskMark
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.WorkingWave
import io.github.victorbonnet.enclos.ui.UsageChart
import io.github.victorbonnet.enclos.ui.UsageMeasureTabs
import io.github.victorbonnet.enclos.ui.UsageWindowTabs
import io.github.victorbonnet.enclos.ui.seriesColor
import kotlinx.coroutines.delay
import io.github.victorbonnet.enclos.ui.palette

/** The two views of the app's first screen. */
enum class View { Conversations, Agents }

/**
 * The app's first screen: at the top, the switch between the conversations
 * and the agents, then conversation filters and Settings; the
 * view, swiped sideways between the two; and over its end, the search and
 * compose button, which starts a conversation with an agent the person picks.
 * The Inbox filters ([unreadOnly], [archivedOnly]) are kept by the caller,
 * outside the routes, so a full screen opened over this one leaves them.
 */
@Composable
fun HomeShell(
    model: AppModel,
    views: PagerState,
    unreadOnly: Boolean,
    archivedOnly: Boolean,
    onUnreadOnly: (Boolean) -> Unit,
    onArchivedOnly: (Boolean) -> Unit,
    onView: (View) -> Unit,
    openChat: (String) -> Unit,
    openAgent: (String) -> Unit,
    openRoutines: (Agent) -> Unit,
    openSandbox: (String) -> Unit,
    openApproval: (String) -> Unit,
    start: (Agent) -> Unit,
    settings: () -> Unit,
    compose: () -> Unit,
    pair: () -> Unit,
    createSandbox: (String) -> Unit,
    openHost: (String) -> Unit,
    openWork: () -> Unit,
) {
    val p = palette
    // The view settled on: the top bar's actions and the search's label
    // change once a swipe ends, not half way through it.
    val view = View.entries[views.settledPage]
    var query by rememberSaveable { mutableStateOf("") }
    // Each view's list keeps its own place (#66), owned here and not by the
    // pager page that shows it: a page that is not showing is dropped from
    // composition, and the pager saves a page's state only while it shows, so
    // the other view's rows and offset would go with it. Held by the shell,
    // the two positions outlive the pages and never share a value.
    val inboxPlace = rememberLazyListState()
    val agentsPlace = rememberLazyListState()
    // The Inbox search's last matches and the search they are for, with its
    // place: back on the Inbox under that search, its rows are there from the
    // first frame, at that place, and the search runs again over them; under
    // another, changed on the agents, they are not shown. Not saved: under a
    // full screen this shell goes, and the place, restored but not laid out,
    // waits for the first pass instead.
    val inboxMatches = remember { mutableStateOf<Matched?>(null) }
    // The lists run the full height, under the switch and under the search (glass both).
    GlassScaffold(
        insets = WindowInsets.ime.union(WindowInsets.navigationBars),
        scrolling = { inboxPlace.isScrollInProgress || agentsPlace.isScrollInProgress },
        top = {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // The switch follows the finger: the view a swipe would settle on.
                ViewSwitch(View.entries[views.targetPage], model.attentionItems().size, onView)
                Spacer(Modifier.weight(1f))
                if (view == View.Conversations && model.paired.isNotEmpty()) {
                    ConversationFilters(
                        unreadOnly = unreadOnly,
                        archivedOnly = archivedOnly,
                        onUnreadChange = onUnreadOnly,
                        onArchivedChange = onArchivedOnly,
                    )
                }
                IconButton(Glyphs.settings, "Settings", settings, tint = p.textMuted)
            }
        },
        bottom = if (model.paired.isEmpty()) null else ({
            BottomBar(
                query,
                { query = it },
                if (view == View.Conversations) {
                    if (archivedOnly) "Search archived conversations" else "Search conversations"
                } else "Search sandboxes and agents",
                compose,
            )
        }),
    ) { room ->
        HorizontalPager(state = views, modifier = Modifier.fillMaxSize()) { page ->
            Box(Modifier.fillMaxSize().background(p.bg)) {
                when (View.entries[page]) {
                    View.Conversations -> InboxScreen(model, query, unreadOnly, archivedOnly, openChat, start, openAgent, openRoutines, pair, openApproval, state = inboxPlace, room = room, matches = inboxMatches)
                    View.Agents -> AgentsScreen(model, query, openAgent, openSandbox, pair, createSandbox, openHost, state = agentsPlace, room = room, openWork = openWork)
                }
            }
        }
    }
}

/**
 * The switch between the two views: a pill with the conversations' bubble
 * and the agents' glyph, the one shown on `surface` in `text`, the other
 * in `text-muted`. The Inbox's half shows how many things need the person,
 * the exact number. Its two halves are the same width, and its size never
 * changes: neither the selection nor that count (none, one digit or many)
 * moves either half.
 */
@Composable
internal fun ViewSwitch(view: View, waiting: Int, onView: (View) -> Unit) {
    val p = palette
    Row(
        Modifier.clip(Shapes.pill).border(1.dp, p.line, Shapes.pill).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(View.Conversations to Glyphs.inbox, View.Agents to Glyphs.agents).forEach { (option, icon) ->
            val on = option == view
            val tint = if (on) p.text else p.textMuted
            Box(
                Modifier.widthIn(min = 52.dp).heightIn(min = 48.dp).clip(Shapes.pill)
                    .background(if (on) p.surface else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { onView(option) }
                    .semantics { contentDescription = if (option == View.Conversations) "Conversations" + if (waiting > 0) ", $waiting needs you" else "" else "Agents" },
                contentAlignment = Alignment.Center,
            ) {
                // The room of three exact digits ("999", keeping the switch ~140 dp wide at default text size;
                // capped at large text sizes so it never crowds the top bar, see COUNT_ROOM_MAX), laid out in
                // both halves whether a count shows or not and never drawn or read: the halves are the same
                // width, and keep it as the count comes, changes and goes. The count shown is the exact
                // number within that room, a longer one in smaller text, never cut; the agents' glyph is
                // centred in its half.
                ViewSwitchContent(icon, tint, COUNT_ROOM, Modifier.alpha(0f).clearAndSetSemantics {})
                val count = if (option == View.Conversations && waiting > 0) waiting.toString() else null
                ViewSwitchContent(icon, tint, count, Modifier.matchParentSize())
            }
        }
    }
}

/**
 * The room [ViewSwitch] keeps for its count, in each half so the two match: three exact digits ("999"),
 * so counts through 999 fit at `small` and the switch stays ~140 dp wide at default text size. At a text
 * size where "999" is wider than [COUNT_ROOM_MAX], the room is that and no more ("999" laid out in it in
 * smaller text), and the count shown fits it the same way.
 */
private const val COUNT_ROOM = "999"

/**
 * The widest the count's room gets, however large the person's text: what keeps the switch, beside the top
 * bar's two 48 dp buttons, within the narrowest phone (320 dp). That line leaves the switch 320 − 24 − 96 =
 * 200 dp; less its 10 dp of padding and gap, 95 dp a half; less the half's 41 dp (padding, glyph, gap, the
 * count's pill), 54 dp. A 50 dp cap leaves room for per-item pixel rounding at fractional densities. Only
 * the count's text grows with text size, so this caps the switch's width at every size.
 */
private val COUNT_ROOM_MAX = 50.dp

/**
 * The count's text size: `small` whenever it fits its room, else the largest that does, half a point at a
 * time, down to a font of 4 dp as drawn (4 sp at 100%, 2 sp at 200%: the room is capped, so a larger text
 * size can leave a long count less room in sp). Tried from the top, so a count that fits is never drawn
 * smaller (a step grid between two sizes can miss its top at some text scales).
 */
private data object CountSize : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        var size = Type.small.fontSize
        val floor = 4.dp.toSp().value
        while (true) {
            val l = performLayout(constraints, text, size)
            if ((!l.didOverflowWidth && !l.didOverflowHeight) || size.value <= floor) return size
            size = maxOf(size.value - 0.5f, floor).sp
        }
    }
}

/**
 * A half of [ViewSwitch]: its glyph, and the Inbox's [count] when there is one, at `small` while it fits
 * the half's room ([COUNT_ROOM], at most [COUNT_ROOM_MAX]) and smaller when not (a count wider than that room),
 * so the whole number always shows.
 */
@Composable
private fun ViewSwitchContent(icon: ImageVector, tint: Color, count: String?, modifier: Modifier = Modifier) {
    val p = palette
    Row(
        modifier.padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterHorizontally),
    ) {
        Glyph(icon, tint, size = 22.dp)
        if (count != null) Text(
            count, style = Type.small, color = p.accent, maxLines = 1, softWrap = false,
            autoSize = CountSize,
            // Compact design B: the count keeps a tight `surface` pill on the unselected half too (so accent
            // text stays on its own fill over glass). On the selected half the pill meets the half's own
            // `surface`, and selecting either half leaves the count and the switch at one size.
            // The room's cap holds for the hidden "999" and the count alike: within it, either is laid out
            // in smaller text (CountSize), never cut.
            modifier = Modifier.clip(Shapes.pill).background(p.surface).padding(horizontal = 2.dp).widthIn(max = COUNT_ROOM_MAX),
        )
    }
}

/**
 * Over the end of the view, on glass (`GlassScaffold`'s bottom bar): the
 * search, a pill on `surface`, and the compose button.
 */
@Composable
private fun BottomBar(query: String, onQuery: (String) -> Unit, placeholder: String, compose: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BasicTextField(
            value = query,
            onValueChange = onQuery,
            singleLine = true,
            textStyle = Type.message.copy(color = p.text),
            cursorBrush = SolidColor(p.accent),
            modifier = Modifier.weight(1f).semantics { contentDescription = placeholder },
            decorationBox = { field ->
                Row(
                    Modifier.fillMaxWidth().height(52.dp).clip(Shapes.pill).background(p.surface)
                        .border(1.dp, p.line, Shapes.pill).padding(start = 18.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Glyph(Glyphs.search, p.textMuted, size = 20.dp)
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text(placeholder, style = Type.message, color = p.textFaint, maxLines = 1)
                        field()
                    }
                    AnimatedVisibility(query.isNotEmpty(), enter = fadeIn(Motion.enter(Motion.SHORT)), exit = fadeOut(Motion.exit())) {
                        IconButton(Glyphs.clear, "Clear the search", { onQuery("") }, tint = p.textMuted)
                    }
                }
            },
        )
        Box(
            Modifier.size(52.dp).clip(Shapes.pill).background(p.buttonBg)
                .clickable(onClickLabel = "New conversation", role = Role.Button, onClick = compose)
                .semantics { contentDescription = "New conversation" },
            contentAlignment = Alignment.Center,
        ) { Glyph(Glyphs.compose, p.buttonText, size = 22.dp) }
    }
}

// ---------- An agent's page ----------

/** What a capability lets the agent do, in the person's words; nothing for those the app does not show. */
private fun can(capability: String): String? = when (capability) {
    "typing" -> "says when it is working"
    "tools" -> "shows the tools it runs"
    "titles" -> "names conversations"
    "commands" -> "lists its commands"
    "activity" -> "says what it is doing"
    "tasks" -> "reports its tasks"
    "task_details" -> "shares its tasks' details"
    "model" -> "lets its model be chosen"
    else -> null
}

/**
 * An agent's page: its initial, name and address, and what its runtime
 * says it is doing; its conversations (Home, a new one, how many); its
 * tasks, when its runtime reports them; what runs it (runtime, sandbox,
 * host and connection, what it can do); its commands and shared photo
 * controls.
 */
@Composable
fun AgentScreen(model: AppModel, address: String, back: () -> Unit, openChat: (String) -> Unit, start: (Agent) -> Unit, openRoutines: () -> Unit, openModel: () -> Unit, openFeatures: () -> Unit = {}) {
    val p = palette
    val agent = model.agents.firstOrNull { it.address == address }
    GlassScaffold(insets = WindowInsets.navigationBars, top = {
        AppBar {
            IconButton(Glyphs.back, "Back", back)
            Text(agent?.label ?: address, style = Type.heading.copy(fontSize = 18.sp, lineHeight = 22.sp), color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
    }) { room ->
        val key = AgentKey.of(address)
        // Closes once this phone forgot it: nothing of it is left to show.
        val forgotten = model.forgetting.forgotten[key] == true
        LaunchedEffect(forgotten) {
            if (forgotten) {
                model.forgetting.closed(key)
                back()
            }
        }
        if (agent == null) {
            // Whether it was removed, as the host says now.
            LaunchedEffect(key) { model.forgetting.refresh(key.host) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
                Text(
                    if (model.forgetting.isRemoved(key)) "This agent was removed from its host: nothing of it is left there."
                    else "This agent is no longer listed by its host.",
                    style = Type.small, color = p.textMuted, modifier = Modifier.padding(16.dp),
                )
                model.forgetting.status(key)?.let {
                    Text(it, style = Type.small, color = p.textMuted, modifier = Modifier.padding(horizontal = 16.dp))
                }
                ForgetAgentSection(model, key, address.substringAfterLast('/'))
            }
            return@GlassScaffold
        }
        val live = model.connected(agent.host)
        val sandboxPause = agentPagePause(
            model.pause.states[agent.host],
            model.sandboxesOf(agent.host).firstOrNull { it.name == agent.sandbox }?.state,
            agent.sandbox,
            live,
        )
        // A paused sandbox runs nothing: no activity held from before the pause shows as work.
        val activity = model.activityOf(agent.address)?.takeIf { sandboxPause.showsWork }
        val working = sandboxPause.showsWork && (model.workingOn(agent).isNotEmpty() || activity != null)
        val conversations = model.conversations.filter { it.host == agent.host && it.agent == agent.name }
        val home = conversations.firstOrNull { it.home }
        val others = conversations.count { !it.home && !it.archived && model.listed(it) }
        val commands = model.commands[agent.address].orEmpty()
        var allCommands by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
            Column(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                EditableAgentPhoto(model, agent, working)
                Gap(14.dp)
                Text(agent.label, style = Type.heading, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(agent.address, style = Type.code, color = p.textFaint)
                activity?.label?.let { doing ->
                    // Working on a task the phone keeps: tapping opens its sheet.
                    val task = model.activeTask(agent.address)
                    val open = if (task != null) Modifier.clickable(onClickLabel = "Open the task") { model.taskDetails.show(task.key) } else Modifier
                    Row(Modifier.padding(top = 6.dp).then(open), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        WorkingWave(square = 4.dp, lift = 3.dp)
                        Text(doing, style = Type.small, color = p.accent)
                    }
                }
            }
            sandboxPause.notice?.let { notice ->
                Text(
                    notice,
                    style = Type.small,
                    color = p.textMuted,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            AgentNameControls(model, agent)
            AgentPhotoControls(model, agent)
            Section("Conversations") {
                model.clashNote(agent)?.let { note ->
                    SettingRow { Text(note, style = Type.small, color = p.textMuted) }
                }
                if (home != null) {
                    SettingRow(Modifier.clickable(onClickLabel = "Open Home") { openChat(home.id) }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(if (home.archived) "Home · Archived" else "Home", style = Type.name, color = p.text)
                                Text("Routines and the agent's notices come here.", style = Type.small, color = p.textMuted)
                            }
                            Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
                        }
                    }
                }
                SettingRow(Modifier.clickable(onClickLabel = "New conversation") { start(agent) }) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Glyph(Glyphs.compose, p.accent, size = 20.dp)
                        Text("New conversation", style = Type.label, color = p.accent)
                    }
                }
                SettingRow {
                    Text("$others other ${if (others == 1) "conversation" else "conversations"}, in the conversations view.", style = Type.small, color = p.textMuted)
                }
            }
            if (model.offersTasks(agent.address)) AgentTasks(model, agent)
            // Only from a host that answers `feature_progress.get` (its person); the runtime may still report none.
            if (model.featureProgress.offered(agent.host)) {
                Section("Feature progress") {
                    SettingRow(Modifier.clickable(onClickLabel = "Open feature progress", onClick = openFeatures)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("Feature progress", style = Type.name, color = p.text)
                                Text("Stages and waits this agent's runtime reports.", style = Type.small, color = p.textMuted)
                            }
                            Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
                        }
                    }
                }
            }
            AgentUsageSection(model, agent)
            if (agent.offersRoutines) {
                Section("Routines") {
                    SettingRow(Modifier.clickable(onClickLabel = "Manage routines", onClick = openRoutines)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Glyph(Glyphs.clock, p.accent, size = 20.dp)
                            Column(Modifier.weight(1f)) {
                                Text("Routines", style = Type.name, color = p.text)
                                Text("Scheduled work this agent runs on its host.", style = Type.small, color = p.textMuted)
                            }
                            Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
                        }
                    }
                }
            }
            if (agent.offersModel) {
                Section("Model") {
                    SettingRow(Modifier.clickable(onClickLabel = "Choose its model", onClick = openModel)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text(model.models.options[agent.address]?.current?.label ?: "Model", style = Type.name, color = p.text)
                                Text("The model provider and model it uses for all its conversations.", style = Type.small, color = p.textMuted)
                            }
                            Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
                        }
                    }
                }
            }
            Section("Runs on") {
                Info("Runtime", runtimeName(agent.runtime))
                Info("Sandbox", agent.sandbox)
                Info("Host", "${agent.host} · ${if (live) "connected" else model.links[agent.host].shown()}")
                sandboxPause.state?.let { Info("State", it) }
                // Choosing the model is the host's person's alone.
                val does = agent.capabilities.filter { it != "model" || agent.offersModel }.mapNotNull(::can)
                Info("Can", if (does.isEmpty()) "known once its host reaches it" else does.joinToString(", "))
            }
            if (commands.isNotEmpty()) {
                Section("Commands · ${commands.size}") {
                    (if (allCommands) commands else commands.take(6)).forEach { c ->
                        SettingRow {
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("/${c.name}", style = Type.code.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold), color = p.text)
                                c.args?.let { Text(it, style = Type.code, color = p.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                            }
                            if (c.description.isNotBlank()) Text(c.description, style = Type.small, color = p.textMuted)
                        }
                    }
                    if (commands.size > 6) {
                        SettingRow(Modifier.clickable { allCommands = !allCommands }) {
                            Text(if (allCommands) "Show fewer" else "Show all ${commands.size}", style = Type.label, color = p.accent)
                        }
                    }
                }
            }
            // Still listed by a bridge started before the agent's removal.
            ForgetAgentSection(model, key, agent.label)
            Text(
                "The shared photo is stored on this agent's host. Other agent settings are managed there.",
                style = Type.small,
                color = p.textFaint,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
        }
    }
}

/**
 * What the agent used over the last 24 hours, on its page: its tokens, how they split, and
 * what is counted (its calls outside the app for the host's person, when its plugin reports
 * them). Asked again while the page shows.
 */
@Composable
private fun AgentUsageSection(model: AppModel, agent: Agent) {
    val p = palette
    RecentUsageRefresh(model, listOf(agent.host))
    val recent = model.recentUsage[agent.host]
    val row = recent?.of(agent.name)
    var expanded by rememberSaveable(agent.address) { mutableStateOf(false) }
    SettingRow(
        Modifier.clickable(
            role = Role.Button,
            onClickLabel = if (expanded) "Hide usage details" else "Show usage details",
        ) { expanded = !expanded }.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text("Usage", style = Type.name, color = p.text)
                if (!expanded) row?.total?.let(::recentUsageText)?.let {
                    Text(it, style = Type.small, color = p.textMuted)
                }
            }
            Box(Modifier.rotate(if (expanded) 90f else 0f)) {
                Glyph(Glyphs.chevron, p.textMuted, size = 16.dp)
            }
        }
    }
    if (!expanded) return
    Section("Usage · last 24 hours") {
        SettingRow {
            when {
                row != null -> {
                    val total = row.total
                    Text(
                        if (total.tokens.counted) "${tokensText(total.tokens.total)} tokens" else if (total.calls == 1L) "1 call" else "${total.calls} calls",
                        style = Type.name, color = p.text,
                    )
                    if (total.calls > 0) Text(usageLine(total), style = Type.small, color = p.textMuted)
                    shownCost(total, row.cost)?.let { Text("Estimated cost: ${costText(it)}", style = Type.small, color = p.textMuted) }
                    Text(
                        when {
                            !recent.outside -> "In your conversations in the app."
                            row.outside -> "All its calls: your conversations in the app, its routines and its other chats."
                            else -> "In the app only: its calls outside the app are not reported."
                        },
                        style = Type.small, color = p.textFaint,
                    )
                }
                !model.connected(agent.host) -> Text("Connect to this agent's host to see its usage.", style = Type.small, color = p.textMuted)
                !model.canReadUsage(agent.host) -> Text("Usage is unavailable. Update the host's enclos.", style = Type.small, color = p.textMuted)
                recent?.at != null && recent.cut -> Text("Not in the host's report, which lists the agents that used the most. See Host details.", style = Type.small, color = p.textMuted)
                recent?.error != null -> Text(recent.error, style = Type.small, color = p.textMuted)
                else -> Text("Loading usage…", style = Type.small, color = p.textMuted)
            }
        }
    }
    ScopedUsageSection(model, agent.host, agent.sandbox, agent.agent, agent.label)
}

/**
 * What a sandbox, or one agent of it, used and cost over time, on its page (docs/spec.md, Usage:
 * Cost): the window's tabs, cost or tokens, the window's total, and a bar a bucket, from a host
 * that estimates cost. Asked when the section opens and from its tabs; cost or tokens only redraws.
 */
@Composable
private fun ScopedUsageSection(model: AppModel, host: String, sandbox: String, agent: String?, label: String) {
    val p = palette
    val key = listOfNotNull(host, sandbox, agent).joinToString("/")
    val available = model.canReadCost(host)
    val usage = model.scopedUsage[key] ?: HostUsage()
    var cost by rememberSaveable(key) { mutableStateOf(true) }
    LaunchedEffect(key, available) { if (available) model.loadScopedUsage(host, sandbox, agent, usage.window) }
    Section("Cost and tokens") {
        SettingRow {
            // As on the host page: the window shown, asked again.
            if (available && usage.request == null) {
                Text(
                    "Refresh",
                    style = Type.label,
                    color = p.accent,
                    modifier = Modifier.clickable(role = Role.Button) { model.loadScopedUsage(host, sandbox, agent, usage.selected) }.padding(vertical = 4.dp),
                )
            }
            when {
                !model.connected(host) -> Text(if (usage.loaded) "Saved in memory. Reconnect to refresh." else "Connect to this host to see its cost over time.", style = Type.small, color = p.textMuted)
                !available -> Text("Cost over time is unavailable. Update the host's enclos.", style = Type.small, color = p.textMuted)
            }
            if (available || usage.loaded) {
                UsageWindowTabs(usage.selected, enabled = available && usage.request == null) { model.loadScopedUsage(host, sandbox, agent, it) }
                Gap(8.dp)
                UsageMeasureTabs(cost, enabled = true) { cost = it }
            }
            usage.error?.let { Text(it, style = Type.small, color = p.textMuted) }
            if (usage.request != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    WorkingWave()
                    Text("Loading usage…", style = Type.small, color = p.textMuted)
                }
            }
            if (usage.rowsShown) {
                // The scope's own total: its agent's row, or its sandbox's.
                val row = agent?.let { a -> usage.agents.firstOrNull { it.agent == "$sandbox/$a" } }
                val total = if (agent != null) row?.let { it.total to shownCost(it.total, it.cost) }
                    else usage.sandboxes.firstOrNull { it.sandbox == sandbox }?.let { it.total to shownCost(it.total, it.cost) }
                if (total == null || (total.first.calls == 0L && !total.first.tokens.counted)) {
                    Text("No usage in the last ${usage.window.label}.", style = Type.small, color = p.textMuted)
                } else {
                    val (used, spent) = total
                    Text(
                        buildString {
                            spent?.let { append(costText(it)).append(" · ") }
                            append(if (used.tokens.counted) "${tokensText(used.tokens.total)} tokens" else "${used.calls} calls")
                            append(" over the last ").append(usage.window.label)
                        },
                        style = Type.name,
                        color = p.text,
                    )
                    // Drawn from when the report was asked and the offset it was asked with.
                    val bars = remember(usage, cost) { sumBars(usage.sum, key, cost, usage.window, usage.at, usage.offset) }
                    if (bars.any { it.tokens > 0 }) {
                        val bucketLabel = { at: Long -> usageBucketLabel(at, usage.window, usage.offset) }
                        // A bucket's cost as the rows write it: at least, included, unknown.
                        val costAt = { at: Long -> usage.sum.firstOrNull { it.at == at }?.cost }
                        UsageChart(
                            bars,
                            mapOf(key to seriesColor(0)),
                            label = { label },
                            bucketLabel = bucketLabel,
                            summary = sumSummary(bars, usage.window, cost, bucketLabel, costAt),
                            amount = if (cost) ::dollarsText else ::tokensText,
                            unit = if (cost) "" else " tokens",
                            split = false,
                            barText = { at: Long -> if (cost) costAt(at)?.let(::costText) else null },
                        )
                    } else if (cost) {
                        Text("Nothing priced in dollars in this window.", style = Type.small, color = p.textMuted)
                    }
                    spent?.let { c ->
                        if (costLeavesOut(c)) Text("Some tokens are of a model the host has no price for: the cost is at least this.", style = Type.small, color = p.textFaint)
                        else if (c.allMicros == 0L && c.unpriced > 0) Text("Its tokens are of a model the host has no price for: the cost is unknown.", style = Type.small, color = p.textFaint)
                        if (c.included > 0) Text(
                            if (c.includedUsdMicros > 0) "Tokens on a subscription count against its limits, not in dollars: they are priced at list price, as if paid, to show how heavy the usage is."
                            else "Tokens on a subscription count against its limits, not in dollars.",
                            style = Type.small,
                            color = p.textFaint,
                        )
                    }
                    // An agent's own: whether its plugin reports its calls outside the app.
                    val outside = usage.outside && (row?.outside ?: true)
                    Text(
                        (if (outside) "All its calls the host counts" else if (usage.outside) "In the app only: its calls outside the app are not reported" else "Your conversations in the app") +
                            ". Cost is the host's estimate from its price list: a guide, not a bill.",
                        style = Type.small,
                        color = p.textFaint,
                    )
                }
            }
        }
    }
}

/** How many ended tasks an agent's page lists before Show all. */
private const val ENDED_SHOWN = 5

/**
 * An agent's tasks, on its page: those still going (queued, running,
 * blocked) first, then those that ended, the five most recent before Show
 * all. Each its mark, its title on one line, where it is and who asked for
 * it, and its summary once ended; each opens its [task sheet][TaskSheet].
 * Every text is the sandbox's, drawn as plain text.
 */
@Composable
private fun AgentTasks(model: AppModel, agent: Agent) {
    val p = palette
    val tasks = model.tasksOf(agent.address)
    val current = tasks.filter { !it.state.ended }
    val ended = tasks.filter { it.state.ended }
    var allEnded by remember { mutableStateOf(false) }
    // "running 12 min" stays true while the page shows.
    val now by produceState(System.currentTimeMillis() / 1000) {
        while (true) {
            delay(30_000)
            value = System.currentTimeMillis() / 1000
        }
    }
    Section(if (current.isEmpty()) "Tasks" else "Tasks · ${current.size} going") {
        if (tasks.isEmpty()) {
            SettingRow {
                Text("No tasks. A task is work its runtime tracks outside a conversation; only the host's person sees them.", style = Type.small, color = p.textMuted)
            }
        }
        (current + if (allEnded) ended else ended.take(ENDED_SHOWN)).forEach { task ->
            SettingRow(Modifier.clickable(onClickLabel = "Open the task") { model.taskDetails.show(task.key) }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) { TaskMark(task.state) }
                    Column(Modifier.weight(1f)) {
                        Text(task.title, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        val by = task.askedBy?.let { " · asked by ${model.agentLabel("${task.host}/$it")}" }.orEmpty()
                        Text(taskStatus(task, now) + by, style = Type.small, color = if (task.state.ended) p.textMuted else p.accent, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        task.summary?.takeIf { task.state.ended }?.let {
                            Text(it, style = Type.small, color = p.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
                }
            }
        }
        if (ended.size > ENDED_SHOWN) {
            SettingRow(Modifier.clickable { allEnded = !allEnded }) {
                Text(if (allEnded) "Show fewer" else "Show all ${ended.size} ended", style = Type.label, color = p.accent)
            }
        }
    }
}

// ---------- A sandbox's page ----------

/**
 * A sandbox's page (`host/sandbox`): its mark (in `accent` while its host
 * is connected), name, runtime and host; its agents, as the agents view
 * shows them, each opening its page; its groups, each opening; what runs
 * it; runtime installation, its active policy and accepted access, with an editor
 * for the host person; and where its sessions show on the host.
 */
@Composable
fun SandboxScreen(model: AppModel, address: String, back: () -> Unit, openAgent: (Agent) -> Unit, openChat: (String) -> Unit, openPolicy: () -> Unit, openWork: () -> Unit) {
    val p = palette
    val host = address.substringBefore('/')
    val sandbox = address.substringAfter('/')
    LaunchedEffect(address) {
        if (model.canManageSandboxes(host)) model.refreshProvisioning(host)
    }
    val agents = model.agents.filter { it.host == host && it.sandbox == sandbox }
    val listed = model.sandboxesOf(host).firstOrNull { it.name == sandbox }
    val operation = model.provisioning[address]
    val now = remember { System.currentTimeMillis() / 1000 }
    GlassScaffold(insets = WindowInsets.navigationBars, top = {
        AppBar {
            IconButton(Glyphs.back, "Back", back)
            Text(sandbox, style = Type.heading.copy(fontSize = 18.sp, lineHeight = 22.sp), color = p.text, maxLines = 1)
        }
    }) { room ->
        if (listed == null && operation == null) {
            Text("This sandbox is no longer listed by its host.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(room).padding(16.dp))
            return@GlassScaffold
        }
        val live = model.connected(host)
        val runtime = (listed?.runtime ?: agents.firstOrNull()?.runtime)?.let(::runtimeName)
        // With the version installed when the host lists it (enclos ADR 0074).
        val runtimeShown = listed?.let(::runtimeLine) ?: runtime
        val groups = model.conversations
            .filter { it.group && !it.archived && it.host == host && it.members.first().substringBefore('/') == sandbox }
            .sortedByDescending { model.lines[it.id]?.lastOrNull()?.time ?: 0L }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room)) {
            Column(Modifier.fillMaxWidth().padding(top = 28.dp, bottom = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                SandboxMark(live, side = 56.dp)
                Gap(14.dp)
                Text(sandbox, style = Type.heading, color = p.text)
                Text("${runtimeShown ?: "No runtime installed"} · $host", style = Type.code, color = p.textFaint)
            }
            TeamWorkLink {
                model.selectWorkSandbox(address)
                openWork()
            }
            SandboxPauseSection(model, host, sandbox, listed, agents.size)
            if (runtime == null) {
                Gap(24.dp)
                RuntimeInstallation(model, host, sandbox)
            } else if (operation != null) {
                Column(Modifier.padding(horizontal = 16.dp)) { ProvisioningStatus(operation) }
            }
            ListHeading("Agents · ${agents.size}")
            if (agents.isEmpty()) {
                Text(
                    if (runtime == null) "Install a runtime to begin setting up an agent." else "No agent listed yet. Complete the runtime's login and app channel setup on the host, then restart the bridge to list the agent.",
                    style = Type.small,
                    color = p.textMuted,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            RecentUsageRefresh(model, listOf(host))
            agents.forEach { a -> AgentListRow(model, a, now) { openAgent(a) } }
            if (runtime != null) ScopedUsageSection(model, host, sandbox, null, sandbox)
            if (groups.isNotEmpty()) {
                ListHeading("Groups · ${groups.size}")
                groups.forEach { g ->
                    val handles = g.members.map { it.substringAfterLast('/') }
                    Row(
                        Modifier.fillMaxWidth().clickable(onClickLabel = "Open the group") { openChat(g.id) }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        MemberStack(handles, side = 32.dp, label = { model.agentLabel("$host/$sandbox/$it") }) { PhotoKey(host, "$sandbox/$it") }
                        Text(g.title ?: g.members.joinToString(", ") { model.agentLabel("$host/$it") }, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
                    }
                }
            }
            // Only the host's person manages a sandbox policy: a person it was shared with sees no row.
            if (address !in model.notPolicyOwner) {
                ListHeading("Policy")
                SandboxPolicySummary(model, address, openPolicy)
            }
            ListHeading("Runs on")
            Info("Runtime", runtimeShown ?: "Not installed")
            listed?.let(::releaseLine)?.let { Info("Latest", it) }
            if (listed != null) {
                val updates = model.runtimeUpdates
                RuntimeUpdateSection(
                    listed, updates.supported(host), updates.states[address],
                    UpdateActions(
                        review = { updates.preview(address) },
                        confirm = { updates.confirm(address) },
                        dismiss = { updates.dismiss(address) },
                        // A new connection asks the host by itself.
                        check = { if (!updates.check(address)) model.reconnect(host) },
                    ),
                )
            }
            Info("Host", "$host · ${if (live) "connected" else model.links[host].shown()}")
            val runsOnState = sandboxStateWord(model.pause.states[host], listed?.state, sandbox, live)
            runsOnState?.let { Info("State", it) }
            Text(
                "Its sessions show on the host: enclos sandbox show $sandbox.",
                style = Type.small,
                color = p.textFaint,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(24.dp),
            )
        }
    }
}

/**
 * Choosing a group's members: a name, then every agent, ticked or not;
 * once one is ticked, only the agents of its sandbox can be. [room] is the
 * bars' room, padded inside the scroll so the list passes under the glass.
 */
@Composable
private fun GroupPicker(
    agents: List<Agent>,
    members: androidx.compose.runtime.snapshots.SnapshotStateList<Agent>,
    name: String,
    onName: (String) -> Unit,
    room: PaddingValues,
    modifier: Modifier,
) {
    val p = palette
    val first = members.firstOrNull()
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(room)) {
        BasicTextField(
            value = name,
            onValueChange = onName,
            singleLine = true,
            textStyle = Type.name.copy(color = p.text),
            cursorBrush = SolidColor(p.accent),
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            decorationBox = { field ->
                Box(
                    Modifier.fillMaxWidth().height(48.dp).clip(Shapes.control).border(1.dp, p.lineStrong, Shapes.control).padding(horizontal = 14.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (name.isEmpty()) Text("Group name (the agents' names if none)", style = Type.name.copy(fontWeight = FontWeight.Normal), color = p.textFaint)
                    field()
                }
            },
        )
        Text(
            "Two to six agents of one sandbox. In the group, @name addresses one, @all asks everyone, and a message naming no one invites them all.",
            style = Type.small,
            color = p.textMuted,
            modifier = Modifier.padding(horizontal = 16.dp),
        )
        Gap(12.dp)
        Hairline()
        agents.forEach { a ->
            val ticked = members.any { it.address == a.address }
            val allowed = first == null || (a.host == first.host && a.sandbox == first.sandbox)
            Row(
                Modifier.fillMaxWidth()
                    .selectable(selected = ticked, enabled = allowed || ticked, role = Role.Checkbox) {
                        if (ticked) members.removeAll { it.address == a.address } else if (members.size < 6) members.add(a)
                    }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                AgentInitial(a.label, side = 32.dp, photo = a.photoKey)
                Column(Modifier.weight(1f)) {
                    Text(a.label, style = Type.name, color = if (allowed || ticked) p.text else p.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("@${a.agent} · ${a.sandbox} · ${a.host}", style = Type.code, color = p.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(
                    Modifier.size(22.dp).clip(Shapes.control).border(1.5.dp, if (ticked) p.accent else p.lineStrong, Shapes.control)
                        .background(if (ticked) p.accent else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) { if (ticked) Glyph(Glyphs.check, p.bg, size = 16.dp) }
            }
            Hairline(Modifier.padding(start = 62.dp))
        }
    }
}

/** A fact on an agent's page: its label, faint, then its value. */
@Composable
private fun Info(label: String, value: String) {
    val p = palette
    SettingRow {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, style = Type.small, color = p.textMuted, modifier = Modifier.width(80.dp))
            Text(value, style = Type.small, color = p.text, modifier = Modifier.weight(1f))
        }
    }
}

// ---------- A new conversation ----------

/** In place of a group the bridge would not start: back, and why. */
@Composable
fun GroupRefused(why: String, back: () -> Unit) {
    val p = palette
    GlassScaffold(insets = WindowInsets.navigationBars, top = {
        AppBar { IconButton(Glyphs.back, "Back", back) }
    }) { room ->
        Text("The group was not started: $why", style = Type.small, color = p.textMuted, modifier = Modifier.padding(room).padding(16.dp))
    }
}

/**
 * What a new conversation's screen made with an earlier tap whose message
 * did not go: the group (by its members and name) or the draft (by its
 * agent), reused by the next tap, so a failed send makes no second group on
 * the host, nor another draft on the phone.
 */
private data class Made(val key: String, val id: String)

/**
 * A new conversation: the agent it is with, picked from a chip at the top
 * (the one most recently active first), its card in the middle, and the
 * field. The first message starts the conversation, which then opens. The
 * chip's list also starts a group: two to six agents of one sandbox,
 * ticked, and a name if the person gives one. Given [startWith] (an
 * address), it starts with that agent, or none when the phone does not
 * list it, never another in its place; and with [initial] in the field.
 */
@Composable
fun NewChatScreen(model: AppModel, back: () -> Unit, opened: (String) -> Unit, startWith: String? = null, initial: String = "") {
    val p = palette
    val agents = model.agents.sortedByDescending { model.lastAt(it.address) ?: 0L }
    var chosen by remember { mutableStateOf(if (startWith != null) agents.firstOrNull { it.address == startWith } else agents.firstOrNull()) }
    var text by remember { mutableStateOf(initial) }
    // Why the last send did not go, until the person writes again.
    var notSent by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    // A group: the agents ticked, of one sandbox of one host.
    var grouping by remember { mutableStateOf(false) }
    val members = remember { androidx.compose.runtime.mutableStateListOf<Agent>() }
    var name by remember { mutableStateOf("") }
    var madeGroup by remember { mutableStateOf<Made?>(null) }
    var madeDraft by remember { mutableStateOf<Made?>(null) }
    // Left without a message sent: the draft goes (a group stays, as the bridge made it).
    val draftNow by androidx.compose.runtime.rememberUpdatedState(madeDraft)
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { draftNow?.let { model.dropDraft(it.id) } } }
    val canGroup = agents.groupBy { it.host to it.sandbox }.values.any { it.size >= 2 }
    GlassScaffold(
        insets = WindowInsets.ime.union(WindowInsets.navigationBars),
        top = {
        AppBar {
            IconButton(Glyphs.clear, "Close", back)
            Box {
                val agent = chosen?.let { selected -> model.agents.firstOrNull { it.address == selected.address } }
                Row(
                    Modifier.clip(Shapes.pill).border(1.dp, p.line, Shapes.pill)
                        .clickable(onClickLabel = "Choose the agent", enabled = agents.size > 1) { picking = true }
                        .padding(start = 6.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (grouping) {
                        MemberStack(members.map { it.agent }.ifEmpty { listOf("?") }, side = 28.dp, label = { h -> members.firstOrNull { it.agent == h }?.let { model.agentLabel(it.address) } ?: h }, photoOf = members.firstOrNull()?.let { m -> { h: String -> PhotoKey(m.host, "${m.sandbox}/$h") } })
                    } else if (agent != null) {
                        AgentInitial(agent.label, side = 28.dp, photo = agent.photoKey)
                    }
                    Text(if (grouping) "New group" else agent?.label ?: "No agent", style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    // Pointing down: a list opens.
                    if (agents.size > 1) Box(Modifier.size(16.dp).rotate(90f), contentAlignment = Alignment.Center) {
                        Glyph(Glyphs.chevron, p.textMuted, size = 16.dp)
                    }
                }
                DropdownMenu(expanded = picking, onDismissRequest = { picking = false }, modifier = Modifier.background(p.bg)) {
                    if (canGroup) {
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) { Glyph(Glyphs.inbox, p.text, size = 20.dp) }
                                    Text("New group", style = Type.name, color = p.text)
                                    if (grouping) Glyph(Glyphs.check, p.accent, size = 18.dp)
                                }
                            },
                            onClick = {
                                grouping = true
                                members.clear()
                                chosen?.let { members.add(it) }
                                picking = false
                            },
                        )
                        Hairline()
                    }
                    agents.forEach { a ->
                        DropdownMenuItem(
                            text = {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    AgentInitial(a.label, side = 24.dp, photo = a.photoKey)
                                    Column(Modifier.weight(1f, fill = false)) {
                                        Text(a.label, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text("@${a.agent} · ${a.sandbox} · ${a.host}", style = Type.code, color = p.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    if (a.address == chosen?.address) Glyph(Glyphs.check, p.accent, size = 18.dp)
                                }
                            },
                            onClick = {
                                chosen = a
                                grouping = false
                                picking = false
                            },
                        )
                    }
                }
            }
        }
        },
        bottom = {
        val agent = if (grouping) members.firstOrNull() else chosen
        val live = agent != null && model.connected(agent.host)
        val enough = !grouping || members.size in 2..6
        Composer(
            text,
            {
                text = it
                notSent = null
            },
            if (grouping) "Message the group, @ to address" else "Message ${agent?.let { model.agentLabel(it.address) } ?: ""}".trim(),
            canSend = live && enough,
            notice = when {
                notSent != null -> notSent
                agent != null && !live -> "Not connected to ${agent.host}: send once it's back."
                !enough -> "Tick two to six agents of one sandbox."
                grouping && madeGroup != null -> model.refusedGroups[madeGroup?.id]?.let { "The group was not started: $it" }
                else -> null
            },
        ) {
            if (agent == null || !model.connected(agent.host)) return@Composer
            if (grouping) {
                val key = members.joinToString(",") { it.address } + "|" + name.trim()
                // The group an earlier tap made, while it stands for the same members and name.
                val id = madeGroup?.takeIf { m -> m.key == key && model.conversations.any { it.id == m.id } }?.id
                    ?: model.newGroup(members.toList(), name)?.also { madeGroup = Made(key, it) }
                    ?: return@Composer
                val group = model.conversations.firstOrNull { it.id == id } ?: return@Composer
                notSent = model.send(group, text.trim())
                if (notSent == null) opened(id)
                return@Composer
            }
            // The draft an earlier tap made, while the agent is the same; another agent's goes.
            val id = madeDraft?.takeIf { m -> m.key == agent.address && model.conversations.any { it.id == m.id } }?.id
                ?: model.newConversation(agent).also { made ->
                    madeDraft?.let { model.dropDraft(it.id) }
                    madeDraft = Made(agent.address, made)
                }
            val started = model.conversations.firstOrNull { it.id == id } ?: return@Composer
            notSent = model.send(started, text.trim())
            if (notSent == null) opened(id)
        }
        },
    ) { room ->
        if (grouping) {
            GroupPicker(agents, members, name, { name = it }, room, Modifier.fillMaxSize())
        } else Box(Modifier.fillMaxSize().padding(room), contentAlignment = Alignment.Center) {
            val agent = chosen?.let { selected -> model.agents.firstOrNull { it.address == selected.address } }
            if (agent == null) {
                Text("No agent yet: pair a host, or wait for it to list its agents.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(24.dp))
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AgentInitial(agent.label, model.workingOn(agent).isNotEmpty() || model.activityOf(agent.address) != null, side = 64.dp, photo = agent.photoKey)
                    Gap(14.dp)
                    Text(agent.label, style = Type.heading, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Gap(4.dp)
                    Text("${agent.sandbox} · ${runtimeName(agent.runtime)} · ${agent.host}", style = Type.small, color = p.textMuted)
                    val count = model.commands[agent.address]?.size ?: 0
                    if (count > 0) Text("$count commands: type / to see them", style = Type.small, color = p.textFaint)
                }
            }
        }
    }
}

/**
 * Forget, for an agent its host confirmed removed (enclos ADR 0067,
 * proposed): its Home and the person's direct conversations with it are
 * deleted, from the host and the person's paired phones. Nothing unless
 * the host lists it in `agents.removed.list`, which only a host that can
 * forget sends, to its own person, or a forget of it is pending or failed.
 */
@Composable
internal fun ForgetAgentSection(model: AppModel, key: AgentKey, label: String) {
    if (!model.forgetting.offers(key)) return
    val p = palette
    Section("Removed agent") {
        SettingRow {
            Text(
                "Its Home and your conversations with it stay until you forget it. Group conversations it was in stay; delete each on its own.",
                style = Type.small, color = p.textMuted,
            )
        }
        ForgetAgentAction(model, key, label)
    }
}

/** One confirmation and action, shared by agent and host pages. */
@Composable
internal fun ForgetAgentAction(model: AppModel, key: AgentKey, label: String) {
    if (!model.forgetting.offers(key)) return
    val p = palette
    var asking by remember(key) { mutableStateOf(false) }
    val unavailable = model.forgetting.unavailable(key)
    SettingRow(Modifier.clickable(enabled = unavailable == null, onClickLabel = "Forget $label") { asking = true }) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Glyph(Glyphs.delete, if (unavailable == null) p.text else p.textFaint, size = 20.dp)
            Column {
                Text("Forget $label", style = Type.label, color = if (unavailable == null) p.text else p.textFaint)
                (if (key in model.forgetting.pending) "Forgetting agent…" else model.forgetting.errors[key] ?: unavailable)
                    ?.let { Text(it, style = Type.small, color = p.textMuted) }
            }
        }
    }
    if (asking) {
        ConfirmDialog(
            title = "Forget $label?",
            text = "This permanently deletes its Home and your conversations with it, their history and files, from the host and your paired phones. A file you saved to Downloads stays on this phone until you delete it there. Group conversations it was in stay. An agent made again under this name starts with a new Home." +
                (unavailable ?: model.forgetting.errors[key])?.let { "\n\n$it" }.orEmpty(),
            confirm = "Forget",
            enabled = unavailable == null,
            onDismiss = { asking = false },
        ) { if (model.forgetting.forget(key)) asking = false }
    }
}
