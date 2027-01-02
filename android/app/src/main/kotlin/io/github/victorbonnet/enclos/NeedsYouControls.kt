package io.github.victorbonnet.enclos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import kotlinx.coroutines.flow.first

@Composable
fun NeedsYouRow(item: OpenItem, label: String, online: Boolean, photo: PhotoKey? = null, now: Long = System.currentTimeMillis() / 1000, assignee: String? = null, location: String = item.host, open: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Review request from $label", onClick = open)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AgentInitial(label, false, side = 32.dp, photo = photo)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(label + if (item.expired) " · Expired" else "", style = Type.name, color = p.text,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(Times.ago(item.since, now), style = Type.small, color = p.textFaint, maxLines = 1)
                Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
            }
            // The question itself, wrapped, so the person sees what is asked (approved design, #392).
            Text(
                listOfNotNull(location, "Offline, cached request".takeUnless { online }, requestKindLabel(item, assignee), item.summary).joinToString(" · "),
                style = Type.small, color = p.textMuted, maxLines = 3, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp),
            )
            requestTag(item)?.let { (tag, emphasized) ->
                Box(Modifier.padding(top = 6.dp)) { StatusTag(tag, emphasized) }
            }
        }
    }
}

private const val OWNERSHIP_NOT_REPORTED = "Ownership not reported"

/** A request has one review surface, separate from the conversation history. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun NeedsYouSheet(model: AppModel, openChat: (String) -> Unit, openApproval: (String) -> Unit) {
    val opening = model.focusedRequest ?: return
    // A policy request this phone holds has a page of its own, with the whole consent: no sheet before it.
    val policy = "${opening.host}/${opening.id}".takeIf { opening.kind == "policy_request" && it in model.approvals }
    if (policy != null) {
        LaunchedEffect(policy) {
            model.focusedRequest = null
            openApproval(policy)
        }
        return
    }
    val item = model.attentionItems().firstOrNull { it.key == opening.key }
    val heldKey = opening.agent?.takeIf { opening.kind == "held_task" }?.let { HeldTaskKey(opening.host, it, opening.id) }
    // A held task this phone answered (or whose answer waits or is in doubt) left Needs you; its
    // sheet stays to say what was answered, even when the row goes before `held_task.result`.
    val answeredHere = heldKey != null && model.heldTasks.keepsSheet(heldKey)
    if (item == null && model.needsYou.freshHosts[opening.host] == true && !answeredHere) {
        LaunchedEffect(opening.key) { model.focusedRequest = null }
        return
    }
    val current = item ?: opening
    val heldCard = heldKey?.let { model.heldTasks.cards[it] }
    val live = model.connected(current.host)
    val agentKey = current.agent?.takeIf { current.kind == "held_task" }?.let { AgentKey(current.host, it) }
    val indexFresh = model.needsYou.freshHosts[current.host] == true
    // A bridge that takes answers gets the answer layout (enclos ADR 0073); an older one the layout before it.
    val answerLayout = heldCard != null && model.heldTasks.answersOn(heldCard.host)
    val unknownOwner = current.kind == "held_task" && current.waitsOn == WaitsOn.Unknown
    val sheet = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)
    androidx.compose.material3.ModalBottomSheet(
        onDismissRequest = { model.focusedRequest = null }, sheetState = sheet,
        containerColor = palette.bg, shape = Shapes.bubble, tonalElevation = 0.dp,
    ) {
        if (live && agentKey != null) {
            LaunchedEffect(current.key, current.availability, current.version, current.waitsOn, indexFresh) {
                // A pushed current row can arrive before an earlier status reply. Recheck once
                // that reply settles, while the sheet still shows this row.
                if (indexFresh && current.availability == "current") {
                    snapshotFlow { model.quietDecisions.asking[agentKey] != true }.first { it }
                }
                model.quietDecisions.refresh(agentKey.host, agentKey.name)
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Needs you", style = Type.label, color = palette.accent)
                if (current.kind == "held_task") {
                    heldSheetTag(model.heldTasks, heldCard, current)?.let { (tag, emphasized) ->
                        if (!unknownOwner || tag != OWNERSHIP_NOT_REPORTED) StatusTag(tag, emphasized)
                    }
                }
            }
            val label = current.agent?.let { model.agentLabel("${current.host}/$it") } ?: "Policy request"
            Text(if (answerLayout && heldCard != null) heldTaskHeader(label, heldCard) else label, style = Type.name, color = palette.text)
            if (unknownOwner) {
                val title = heldCard?.title ?: current.summary
                if (answerLayout && heldCard.ask == null) {
                    SelectionContainer { Text(title, style = Type.heading, color = palette.text) }
                } else {
                    Text(title, style = Type.heading, color = palette.text)
                }
                Text(OWNERSHIP_NOT_REPORTED, style = Type.label, color = palette.text)
            }
            val held = heldCard?.state == HeldTaskState.Held
            val rowGate = if (heldCard == null && agentKey != null) {
                model.quietDecisions.gateForRowWithoutCard(current, indexFresh)
            } else null
            val refresh = live && !answeredHere &&
                (rowGate?.refreshSuggested == true || heldCard?.let(model.heldTasks::needsDecisionRefresh) == true)
            val reason = rowGate?.why ?: heldCard?.takeIf { held }?.let(model.heldTasks::quietReason)
            // Keep the explanation and action next to each other in both layouts.
            if (reason != null && (live || !answerLayout || current.waitsOn == WaitsOn.Unknown)) {
                Text(reason, style = Type.small, color = palette.textMuted)
                if (current.waitsOn == WaitsOn.Unknown) {
                    Text("No answer or Resume is available.", style = Type.small, color = palette.textMuted)
                }
            }
            if (refresh) {
                val asking = agentKey?.let { model.quietDecisions.asking[it] } == true
                RequestSecondaryButton(if (asking) "Refreshing…" else "Refresh", enabled = !asking) {
                    model.refreshDecision(current)
                }
            }
            when (current.kind) {
                "held_task" -> {
                    val card = heldCard
                    if (card == null) {
                        if (!unknownOwner) Text(current.summary, style = Type.small, color = palette.text)
                    } else if (answerLayout) {
                        val actions: @Composable ColumnScope.() -> Unit = {
                            RequestSecondaryButton("View task") {
                                model.focusedRequest = null
                                model.taskDetails.showHeld(card)
                            }
                            if (card.state == HeldTaskState.Held && !card.resumable) TaskBoardAction(model, card)
                            RequestFooter(model, current, openChat)
                        }
                        HeldTaskAnswerPanel(
                            model.heldTasks, card, lastChecked = current.observedAt, showQuietReason = false,
                            showTaskTitle = !unknownOwner,
                            attachmentStates = model.files,
                            canFetchAttachments = model.canFetchHeldAttachments(card),
                            fetchAttachment = { attachment, replaceCached ->
                                model.fetchHeldAttachment(card, attachment, replaceCached)
                            },
                            lastKnownPerson = current.availability != null && current.waitsOn == WaitsOn.Person &&
                                current.version == "held:${card.revision}",
                            actions = actions.takeIf { unknownOwner },
                            details = if (unknownOwner) ({}) else actions,
                        )
                    } else {
                        if (!unknownOwner) Text(card.title, style = Type.name, color = palette.text)
                        if (model.heldTasks.notSaved(card)) Text(HELD_NOT_SAVED, style = Type.small, color = palette.text)
                        if (model.heldTasks.showsNoQuestion(card)) {
                            Text(HELD_NO_QUESTION, style = Type.body, color = palette.text)
                        }
                        Text(card.reason, style = Type.small, color = palette.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        if (model.heldTasks.offersResume(card)) {
                            PrimaryButton("Resume task", enabled = model.heldTasks.canResume(card)) { model.heldTasks.resume(card) }
                            model.heldTasks.unavailable(card)?.let { Text(it, style = Type.small, color = palette.textMuted) }
                        } else if (card.state == HeldTaskState.Held && !card.resumable) {
                            val instruction = card.resume.ifBlank { "This task cannot be resumed from the app." }
                            Text(instruction, style = Type.small, color = palette.textMuted)
                            TaskBoardAction(model, card)
                        }
                        RequestSecondaryButton("View task") {
                            model.focusedRequest = null
                            model.taskDetails.showHeld(card)
                        }
                        model.heldTasks.notes[card.key]?.let { Text(it, style = Type.small, color = palette.textMuted) }
                    }
                }
                "question", "runtime_approval" -> {
                    val question = model.questions.questions[QuestionKey(current.host, current.id)]
                    if (question == null) {
                        Text(current.summary, style = Type.small, color = palette.text)
                        Text("Open the conversation to review this request.", style = Type.small, color = palette.textMuted)
                    } else if (question.approval != null) RuntimeApprovalCard(model.questions, question)
                    else QuestionCard(model.questions, question)
                }
                "policy_request" -> {
                    // Listed, but its details are not on this phone yet.
                    Text(current.summary, style = Type.small, color = palette.text)
                    PrimaryButton("Review request") {
                        model.focusedRequest = null
                        openApproval("${current.host}/${current.id}")
                    }
                }
            }
            // The answer layout keeps these under its Details, or above it for an unknown owner.
            if (!(current.kind == "held_task" && answerLayout)) RequestFooter(model, current, openChat)
        }
    }
}

/**
 * The tag beside "Needs you" on a held task's sheet (approved design, #392): an answer in flight,
 * answered, offline (last known state), ownership not reported, or waiting on the person.
 */
internal fun heldSheetTag(client: HeldTaskClient, card: HeldTask?, item: OpenItem): Pair<String, Boolean>? = when {
    card == null -> requestTag(item)
    client.sendingAnswer(card) -> "Sending…" to false
    card.state == HeldTaskState.Answered -> "Answered" to true
    card.state != HeldTaskState.Held -> null
    !client.live(card.host) -> "Offline" to false
    item.waitsOn == WaitsOn.Person && client.quietReason(card) != null -> "Last known state" to false
    else -> requestTag(item)
}

/** A request's View conversation (when its exact conversation is kept) and Dismiss reminder. */
@Composable
private fun RequestFooter(model: AppModel, current: OpenItem, openChat: (String) -> Unit) {
    val conversation = model.conversations.firstOrNull { it.host == current.host && it.id == current.conversation }
    if (conversation != null) RequestSecondaryButton("View conversation") {
        model.focusedRequest = null
        openChat(conversation.id)
    }
    DismissReminder(model, current)
}

/** Dismiss reminder for [current], what it does, and why it is unavailable or failed. */
@Composable
internal fun DismissReminder(model: AppModel, current: OpenItem) {
    RequestSecondaryButton(if (current.key in model.reminderDismissals.pending) "Dismissing…" else "Dismiss reminder", enabled = model.reminderDismissals.unavailable(current) == null) {
        model.reminderDismissals.dismiss(current)
    }
    Text("Dismiss hides this reminder. It leaves the request and work unchanged.", style = Type.small, color = palette.textMuted)
    model.reminderDismissals.unavailable(current)?.let { Text(it, style = Type.small, color = palette.textMuted) }
    model.reminderDismissals.errors[current.key]?.let { Text(it, style = Type.small, color = palette.textMuted) }
}

@Composable
private fun TaskBoardAction(model: AppModel, card: HeldTask) {
    val agent = AgentKey(card.host, card.agent)
    if (model.forgetting.isRemoved(agent) || agent in model.forgetting.forgotten) return
    val connected = model.connected(card.host)
    val saved = model.taskBoardLinks[agent]
    when (val route = taskBoardRoute(connected, model.hostSupports(card.host, HELD_TASK_BOARD), saved)) {
        is TaskBoardRoute.Saved -> {
            SavedTaskBoardAction(model, card, agent, route.link, primary = true)
            return
        }
        TaskBoardRoute.UpdateHost -> {
            Text("Update enclos on ${card.host} to open the task board here.", style = Type.small, color = palette.textMuted)
            return
        }
        TaskBoardRoute.Bridge -> Unit
    }
    val context = LocalContext.current
    val opening = model.taskBoard.isOpening(card.key)
    DisposableEffect(card.key, card.revision) {
        onDispose { model.taskBoard.cancel(card.key) }
    }
    PrimaryButton(if (opening) "Opening task board…" else "Open task board", enabled = connected && !opening) {
        model.openHeldTaskBoard(card) { url -> openWebLink(context, url) }
    }
    model.taskBoard.error(card.key)?.let { Text(it, style = Type.small, color = palette.textMuted) }
    if (!connected) Text("Connect to ${card.host} to open the task board.", style = Type.small, color = palette.textMuted)
    if (!opening && saved != null) SavedTaskBoardAction(model, card, agent, saved, primary = false)
}

/** A dashboard address the person previously saved. */
@Composable
private fun SavedTaskBoardAction(model: AppModel, card: HeldTask, agent: AgentKey, link: LinkDestination, primary: Boolean) {
    val context = LocalContext.current
    var editing by rememberSaveable(card.host, card.agent) { mutableStateOf(false) }
    if (primary) {
        PrimaryButton("Open task board") { openWebLink(context, link.address) }
        Text("Opens ${link.host}", style = Type.small, color = palette.textMuted)
    } else {
        RequestSecondaryButton("Open saved board at ${link.host}") { openWebLink(context, link.address) }
    }
    TextLink("Edit task board link") { editing = true }
    if (!editing) return

    var draft by rememberSaveable(card.host, card.agent, link.address) { mutableStateOf(link.address) }
    val destination = taskBoardDestination(draft)
    val p = palette
    AlertDialog(
        onDismissRequest = { editing = false },
        containerColor = p.surface,
        shape = Shapes.bubble,
        title = { Text("Task board link", style = Type.heading, color = p.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FormField(draft, { draft = it }, label = "HTTPS address", placeholder = "https://")
                Text("Enter the board address for ${model.agentLabel("${card.host}/${card.agent}")} on ${card.host}.", style = Type.small, color = p.textMuted)
                if (draft.isNotBlank() && destination == null) {
                    Text("Enter a valid HTTPS address without a username or password.", style = Type.small, color = p.textMuted)
                }
                destination?.let { Text("Opens ${it.host}", style = Type.small, color = p.textMuted) }
            }
        },
        confirmButton = {
            ActionButton("Save and open", enabled = destination != null) {
                destination?.let {
                    model.taskBoardLinks.set(agent, it)
                    editing = false
                    openWebLink(context, it.address)
                }
            }
        },
        dismissButton = {
            Row {
                ActionButton("Remove link") {
                    model.taskBoardLinks.forget(agent)
                    editing = false
                }
                ActionButton("Cancel") { editing = false }
            }
        },
    )
}

@Composable
fun RequestSecondaryButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    // Approved design (#392): an enabled outline in `textFaint` clears 3:1; a disabled one stays faint.
    ActionButton(text, modifier = Modifier.fillMaxWidth().border(1.dp, if (enabled) palette.textFaint else palette.line, Shapes.control), enabled = enabled, wrap = true, onClick = onClick)
}

/** A framed notice: a stale, offline, in-flight or uncertain state, never color alone. */
@Composable
fun RequestNotice(title: String, body: String, emphasized: Boolean = false) {
    val p = palette
    Column(
        Modifier.fillMaxWidth().clip(Shapes.control).background(p.surface)
            .border(1.dp, if (emphasized) p.accent else p.lineStrong, Shapes.control)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, style = Type.label, color = if (emphasized) p.accent else p.text)
        Text(body, style = Type.small, color = p.textMuted)
    }
}

/** A request's state as a bordered tag, so it never relies on color alone. */
@Composable
fun StatusTag(text: String, emphasized: Boolean = false) {
    val p = palette
    Box(
        Modifier.clip(Shapes.control).background(p.surface)
            .border(1.dp, if (emphasized) p.accent else p.lineStrong, Shapes.control)
            .padding(horizontal = 8.dp, vertical = 4.dp),
    ) {
        Text(text, style = Type.meta.copy(fontWeight = FontWeight.SemiBold), color = if (emphasized) p.accent else p.textMuted)
    }
}

/**
 * The tag of a Needs you row (approved design, #392): what kind of request it is, and for a held
 * task who it waits on as the host reports it. Null for none.
 */
internal fun requestTag(item: OpenItem): Pair<String, Boolean>? = when (item.kind) {
    "held_task" -> when (item.waitsOn) {
        WaitsOn.Unknown -> OWNERSHIP_NOT_REPORTED to false
        else -> "Waiting on you" to true
    }
    "question" -> "Question" to false
    "runtime_approval" -> "Runtime approval" to true
    else -> null
}

/** What a Needs you row's second line names before the summary: the request's kind, or whose task a held one is. */
internal fun requestKindLabel(item: OpenItem, assignee: String?): String? = when (item.kind) {
    "held_task" -> assignee?.let { "$it's task" } ?: "Held task"
    "question" -> "Question"
    "runtime_approval" -> "Runtime approval"
    else -> null
}

@Composable
fun SuggestedReplyButtons(model: AppModel, conversation: Conversation, line: Line, history: List<Line>) {
    val replies = offeredReplies(line, history)
    if (replies.isEmpty()) return
    var error by remember(line.seq) { mutableStateOf<String?>(null) }
    val enabled = model.connected(conversation.host) && !model.outgoing.waiting(conversation.id)
    ReplyChoices(replies, enabled) { reply ->
        val why = model.sendSuggested(conversation, line, reply)
        // One refusal, in one place: when the restoration put it above the field, it is not said
        // again here. A refusal that leaves the field alone (this reply is gone) is said here.
        error = why?.takeIf { it != model.outgoing.notSent[conversation.id] }
    }
    error?.let { Text(it, style = Type.small, color = palette.textMuted) }
}

@Composable
fun ReplyChoices(replies: List<String>, enabled: Boolean, send: (String) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        replies.forEach { reply -> ActionButton(reply, modifier = Modifier.fillMaxWidth(), enabled = enabled, wrap = true) { send(reply) } }
    }
}

/** Consecutive runtime notices are grouped without hiding an agent's actual messages. */
fun statusRuns(lines: List<Line>): Map<Long, List<Line>> {
    val groups = mutableMapOf<Long, List<Line>>()
    var pending = mutableListOf<Line>()
    fun flush() {
        if (pending.isNotEmpty()) {
            groups[pending.last().seq] = pending.toList()
            pending = mutableListOf()
        }
    }
    for (line in lines) {
        if (line.status && line.attachments.isEmpty()) pending += line
        else flush()
    }
    flush()
    return groups
}
