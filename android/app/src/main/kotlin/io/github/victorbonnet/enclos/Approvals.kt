package io.github.victorbonnet.enclos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import org.json.JSONObject
import kotlin.math.ceil

/** The host owns a request and its state. A cached row never authorizes a decision. */
data class PolicyRequest(val host: String, val id: String, val sandbox: String, val agent: String,
    val conversation: String?, val kind: String, val target: String, val privateAddress: Boolean,
    val action: String, val time: Long, val state: String, val change: String, val restart: Boolean,
    val revision: String, val available: Boolean, val reason: String?, val scope: String = "") {
    val key get() = "$host/$id"
    val pending get() = state == "pending"
    val attention get() = pending || state == "applying" || state == "failed"
    /** What approval writes to the policy, as the host resolved it; the agent's target until the host says. */
    val shown get() = shownScope(target, scope)
    /** The host resolved the agent's path to another place, through a link. */
    val retargeted get() = scopeLeadsElsewhere(kind, target, scope)
    val title get() = when (kind) { "network" -> "Connect to $shown"; "write" -> "Write to $shown"; "read" -> "Read $shown"; else -> Visible.stripped(action) }
    companion object {
        /** The request [m] describes, or null when a field it needs is missing or malformed: such a request is dropped, never shown. */
        fun parse(host: String, m: JSONObject): PolicyRequest? = runCatching { from(host, m) }.getOrNull()

        fun from(host: String, m: JSONObject): PolicyRequest {
            val a = m.getJSONObject("access")
            return PolicyRequest(host, m.getString("request"), m.getString("sandbox"), m.optString("agent"),
                m.optString("conversation").ifBlank { null }, a.getString("kind"), a.getString("target"), a.optBoolean("private"),
                m.optString("action"), m.getLong("time"), m.getString("state"), m.optString("change"), m.optBoolean("restart"),
                m.optString("revision"), m.optBoolean("available"), m.optString("reason").ifBlank { null }, m.optString("scope"))
        }
    }
}

/** The scope to show: the host's (resolved, normalized) one when it sent it, never the agent's text over it. */
fun shownScope(target: String, scope: String): String = Visible.revealed(scope.ifBlank { target })

/** Whether a write scope is another place than the path the agent named (a symlink resolved to elsewhere). */
fun scopeLeadsElsewhere(kind: String, target: String, scope: String): Boolean =
    kind == "write" && scope.isNotBlank() && scope.trimEnd('/') != target.trimEnd('/')

/**
 * Whom to ask why [request] was needed: the agent that asked, else, as the
 * proxy cannot tell which agent tried, the agent of its sandbox with the
 * newest message on this phone ([lastAt]), or the first listed when none
 * has one. Null when the phone lists none of them, or no longer the agent
 * that asked: no other agent is asked in its place.
 */
fun askWhyAgent(request: PolicyRequest, agents: List<Agent>, lastAt: (String) -> Long?): Agent? {
    val ofSandbox = agents.filter { it.host == request.host && it.sandbox == request.sandbox }
    if (request.agent.isNotBlank()) return ofSandbox.firstOrNull { it.name == request.agent }
    return ofSandbox.maxByOrNull { lastAt(it.address) ?: 0L }
}

/**
 * Whether [request] is one to ask about: pending, and one the phone can
 * approve, so that the person still decides once the answer is in. A failed
 * request was decided already, and an unavailable one can only be closed.
 */
fun askWhyOffered(request: PolicyRequest): Boolean = request.pending && request.available

private val utc = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm 'UTC'").withZone(java.time.ZoneOffset.UTC)

/**
 * The question to ask about [request], for the person to read, change and
 * send: what the sandbox's policy does not allow, as the host resolved it
 * (and the path the agent named, when that led elsewhere), when the host
 * recorded the request (in UTC, whatever the phone's time zone), for a
 * proxy refusal who tried it, why it is needed, and that the person
 * decides. It is never sent for them.
 */
fun askWhyQuestion(request: PolicyRequest): String {
    val what = when (request.kind) {
        "network" -> "a connection to ${request.shown}"
        "write" -> "writing to ${request.shown}"
        "read" -> "reading ${request.shown}"
        else -> "\"${Visible.stripped(request.action)}\""
    }
    val named = if (request.retargeted) " You named ${Visible.revealed(request.target)}, which leads there." else ""
    val at = utc.format(java.time.Instant.ofEpochSecond(request.time))
    val asked = if (request.agent.isNotBlank()) {
        "The ${request.sandbox} sandbox's policy does not allow $what, which you asked for; the host recorded the request at $at.$named Why do you need it, and what will you do with it?"
    } else {
        "The ${request.sandbox} sandbox's proxy refused $what; the host recorded it at $at and cannot tell which agent tried it.$named Was it you, or do you know who? Why is it needed, and what would it be used for?"
    }
    return "$asked Don't look for another way around it: I'll decide whether to allow it once I know."
}

/**
 * Puts [question] in the field of [request]'s own conversation and returns
 * its id: the direct, unarchived conversation of the agent that asked, as
 * [conversations] hold it on the request's host. A draft the person wrote
 * there is kept, and the field says the question was not added
 * ([Outgoing.prefill]). Null when there is none, so a new conversation
 * asks: always for a proxy refusal, which has no conversation.
 */
internal fun askInConversation(request: PolicyRequest, question: String, conversations: List<Conversation>, outgoing: Outgoing): String? {
    if (request.agent.isBlank()) return null
    val id = request.conversation ?: return null
    val conversation = conversations.firstOrNull { it.host == request.host && it.id == id } ?: return null
    if (conversation.group || conversation.archived || conversation.agent != request.agent) return null
    outgoing.prefill(id, question)
    return id
}

fun AppModel.askInConversation(request: PolicyRequest, question: String): String? =
    askInConversation(request, question, conversations, outgoing)

@Composable
fun PolicyRequestRow(request: PolicyRequest, agentLabel: (String) -> String = { it.substringAfterLast('/') }, open: () -> Unit) {
    val p = palette
    val agent = request.agent.takeIf { it.isNotBlank() }?.let { agentLabel("${request.host}/$it") }
    val title = when (request.kind) {
        "write" -> "Write to ${request.shown.trimEnd('/').substringAfterLast('/').ifBlank { "/" }}"
        "read" -> "Read ${request.shown.trimEnd('/').substringAfterLast('/').ifBlank { "/" }}"
        else -> request.title
    }
    val status = when {
        request.state == "applying" -> "Saving decision…"
        request.state == "failed" -> "Needs review"
        !request.available -> "Cannot approve"
        else -> null
    }
    val context = listOfNotNull(status, agent ?: "Agent unknown", request.sandbox, request.host).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth()
            .clickable(onClickLabel = "Review attempted action", role = Role.Button, onClick = open)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(32.dp).semantics { contentDescription = agent?.let { "Requested by $it" } ?: "Requesting agent unknown" },
            contentAlignment = Alignment.Center,
        ) {
            if (agent != null) AgentInitial(agent, side = 32.dp, photo = PhotoKey(request.host, request.agent))
            else SandboxMark(live = false, side = 32.dp, tint = p.textFaint)
        }
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
            }
            Text(context, style = Type.small, color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun PolicyDecisionButtons(model: AppModel, request: PolicyRequest, onCloseStarted: () -> Unit) {
    val context = LocalContext.current
    // Each decision asks for the biometric or screen lock first, whatever
    // the app-lock setting; cancelled, nothing is sent.
    val decide = { approve: Boolean ->
        model.approvalErrors.remove(request.key)
        (context as? MainActivity)?.unlocker?.let { unlocker ->
            Confirm.decide(
                if (approve) "Approve the request" else "Deny the request",
                screenLock = AppLock.available(context),
                ask = unlocker::ask,
                send = { model.decideApproval(request, approve) },
                held = { why -> model.approvalErrors[request.key] = listOfNotNull("Nothing was sent.", why).joinToString(" ") },
            )
        }
        Unit
    }
    PolicyDecisions(
        request,
        operation = model.pendingApprovalActions[request.key]?.action,
        live = model.connected(request.host) && model.approvalsFresh[request.host] == true,
        closable = model.hostSupports(request.host, "approval.close"),
        error = model.approvalErrors[request.key],
        decide = decide,
    ) { if (model.closeApproval(request)) onCloseStarted() }
}

/**
 * The decisions of [request], as the page shows them under its details: Approve and Deny while it is pending (or
 * a decision is being saved), else its outcome; Close request with its explanation while it is pending or failed;
 * why a control is unavailable; then [error]. [operation] is the one this phone has in flight, [live] whether its
 * host is connected and freshly synced, [closable] whether that host can close requests. [decide] and [close] are
 * only called from an enabled control.
 */
@Composable
internal fun PolicyDecisions(
    request: PolicyRequest,
    operation: PolicyRequestAction?,
    live: Boolean,
    closable: Boolean,
    error: String?,
    decide: (approve: Boolean) -> Unit,
    close: () -> Unit,
) {
    val p = palette
    val closing = operation == PolicyRequestAction.Close
    val busy = operation != null || request.state == "applying"
    val deciding = busy && !closing
    if (request.pending || deciding) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                PrimaryButton(if (deciding) "Saving decision…" else if (request.restart) "Approve & restart" else "Approve",
                    enabled = live && !busy && request.available) { decide(true) }
            }
            PolicyOutlineButton("Deny", live && !busy, Modifier.weight(1f)) { decide(false) }
        }
    } else {
        Text(when (request.state) { "approved" -> "Approved · policy updated"; "denied" -> "Denied · policy unchanged"; "closed" -> "Closed · no new decision"; "diagnostic" -> "Diagnostic probe · no approval needed"; "failed" -> "Decision needs review on the host"; else -> request.state }, style = Type.name, color = if (request.state == "closed") p.textMuted else p.accent)
    }
    if (request.pending || request.state == "failed" || closing) {
        Gap(12.dp)
        PolicyOutlineButton(if (closing) "Closing request…" else "Close request",
            enabled = live && !busy && closable,
            modifier = Modifier.fillMaxWidth()) {
            close()
        }
        Text("Closing only removes this request from the Inbox. It does not approve or deny access, undo earlier changes, or resume work.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
        val unavailable = when {
            !live -> "Reconnect to ${request.host} and sync to respond."
            !closable -> "This host cannot close requests yet."
            else -> null
        }
        unavailable?.let { Text(it, style = Type.small, color = p.textFaint, modifier = Modifier.padding(top = 8.dp)) }
    } else if (deciding && !live) {
        Text("Reconnect to ${request.host} and sync to check the decision.", style = Type.small, color = p.textFaint, modifier = Modifier.padding(top = 8.dp))
    }
    error?.let { Text(it, style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp)) }
}

@Composable
internal fun PolicyOutlineButton(label: String, enabled: Boolean, modifier: Modifier = Modifier, action: () -> Unit) {
    val p = palette
    // At least 48 dp; a label wrapped by large text makes it taller rather than being cut.
    Box(modifier.heightIn(min = 48.dp).clip(Shapes.control).border(1.dp, p.lineStrong, Shapes.control)
        .clickable(enabled = enabled, role = Role.Button, onClick = action), contentAlignment = Alignment.Center) {
        Text(label, style = Type.label, color = if (enabled) p.text else p.textFaint, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

/** Test tags of the policy request screen's layout regions, for its geometry tests. */
internal object PolicyRequestTags {
    const val TOP_BAR = "policy.top"
    const val SUPPLEMENTAL = "policy.supplemental"
    const val DETAILS = "policy.details"
    const val DECISIONS = "policy.decisions"
    const val TITLE = "policy.title"
    const val PAGE = "policy.page"
    const val NOTICE = "policy.notice"
}

/** What the page says in place of the decisions when the window cannot show them whole with the request. */
internal const val POLICY_TALLER_NOTICE = "Make the window taller to answer this request"

/**
 * Whether [PolicyDecisions] draws a decision control for [request] with [operation] in flight: Approve and Deny
 * while it is pending or a decision is being saved, Close while it is pending, failed or closing. Such a page
 * shows its decisions only when they fit whole with the request ([PolicyRequestLayout]).
 */
internal fun decisionControlsDrawn(request: PolicyRequest, operation: PolicyRequestAction?): Boolean {
    val closing = operation == PolicyRequestAction.Close
    val deciding = (operation != null || request.state == "applying") && !closing
    return request.pending || deciding || request.state == "failed" || closing
}

@Composable
fun PolicyRequestScreen(model: AppModel, key: String, back: () -> Unit, openChat: (String) -> Unit, ask: (agent: String) -> Unit = {},
    insets: WindowInsets = WindowInsets.navigationBars) {
    val p = palette
    val request = model.approvals[key]
    var closing by rememberSaveable(key) { mutableStateOf(false) }
    val operation = model.pendingApprovalActions[key]?.action
    LaunchedEffect(closing, request?.state, operation) {
        if (closing && request?.state == "closed") back()
        else if (closing && operation != PolicyRequestAction.Close) closing = false
    }
    if (request == null) {
        PolicyRequestLayout(back, insets) {
            Text("This request is no longer available. Connect to its host to sync.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(4.dp))
        }
    } else {
        PolicyRequestLayout(back, insets, answers = decisionControlsDrawn(request, operation),
            decisions = { PolicyDecisionButtons(model, request) { closing = true } },
            supplemental = {
                val asked = if (askWhyOffered(request)) askWhyAgent(request, model.agents) { model.lastAt(it) } else null
                val conversation = request.conversation
                PolicyRequestLinks(
                    request,
                    agentLabel = model::agentLabel,
                    asked = asked,
                    askedWrote = asked != null && model.lastAt(asked.address) != null,
                    ask = ask,
                    openConversation = if (conversation != null && model.conversations.any { it.host == request.host && it.id == conversation }) {
                        { openChat(conversation) }
                    } else null,
                )
            }) {
            PolicyConsentDetails(request, model::agentLabel)
        }
    }
}

/** The complete details as a single block for the existing layout probe and fixtures. */
@Composable
internal fun PolicyRequestDetails(
    request: PolicyRequest,
    agentLabel: (String) -> String,
    asked: Agent?,
    askedWrote: Boolean,
    ask: (agent: String) -> Unit,
    openConversation: (() -> Unit)?,
) {
    PolicyConsentDetails(request, agentLabel)
    PolicyRequestLinks(request, agentLabel, asked, askedWrote, ask, openConversation)
}

/** The request and all of its consequences, which must fit above the decisions. */
@Composable
internal fun PolicyConsentDetails(request: PolicyRequest, agentLabel: (String) -> String) {
    val p = palette
    DetailText(request.title, style = Type.heading, color = p.text, modifier = Modifier.testTag(PolicyRequestTags.TITLE))
    Gap(12.dp)
    DetailText("${request.host}/${request.sandbox}", style = Type.code, color = p.textFaint)
    if (request.agent.isNotBlank()) DetailText("Requested by ${agentLabel("${request.host}/${request.agent}")}", style = Type.small, color = p.textMuted)
    else DetailText("The proxy records this for the sandbox; it cannot identify which agent tried it.", style = Type.small, color = p.textMuted)
    Gap(24.dp)
    DetailText("Attempted action", style = Type.name, color = p.text)
    Gap(8.dp)
    SelectionContainer { DetailText(Visible.stripped(request.action), style = Type.small, color = p.textMuted) }
    Gap(12.dp)
    // The scope approval writes leads; the agent's own text is only the request.
    SelectionContainer { DetailText(request.shown, style = Type.code, color = p.accent) }
    if (request.retargeted) {
        DetailText("Requested as ${Visible.revealed(request.target)}, a link to the folder above: approval grants that folder, not the link.",
            style = Type.small, color = p.text, modifier = Modifier.padding(top = 8.dp))
    } else if (request.scope.isNotBlank() && request.scope != request.target) {
        DetailText("Requested as ${Visible.revealed(request.target)}.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    }
    Gap(24.dp)
    DetailText("What approval changes", style = Type.name, color = p.text)
    Gap(8.dp)
    DetailText(request.change.ifBlank { "This scope cannot be approved from the phone." }, style = Type.small, color = p.textMuted)
    if (request.privateAddress) DetailText("Includes private network addresses for this destination.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    if (request.restart) DetailText("All running work in this sandbox will stop. Its services restart under the updated policy.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    Gap(12.dp)
    DetailText("Approval is saved for the whole sandbox. Every agent learns its active policy for later work. The attempted action is not replayed automatically.", style = Type.small, color = p.textMuted)
    request.reason?.let { Gap(12.dp); DetailText(it, style = Type.small, color = p.textMuted) }
}

/** Optional navigation and its explanations. Asking decides nothing. */
@Composable
internal fun PolicyRequestLinks(
    request: PolicyRequest,
    agentLabel: (String) -> String,
    asked: Agent?,
    askedWrote: Boolean,
    ask: (agent: String) -> Unit,
    openConversation: (() -> Unit)?,
) {
    val p = palette
    // Asking decides nothing: the request stays, to approve or deny once the answer is in.
    val offered = askWhyOffered(request)
    val asking = asked.takeIf { offered }
    if (asking != null) {
        Gap(16.dp)
        DetailText("Ask ${agentLabel(asking.address)} why →", style = Type.name, color = p.accent, modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { ask(asking.address) }.padding(vertical = 12.dp))
        if (request.agent.isBlank()) {
            val hint = if (askedWrote) "This asks the agent of ${request.sandbox} with the newest message here; you can pick another before sending."
            else "No agent of ${request.sandbox} has a message here yet: this asks the first listed; you can pick another before sending."
            DetailText(hint, style = Type.small, color = p.textFaint)
        }
    } else if (offered) {
        Gap(16.dp)
        val missing = if (request.agent.isNotBlank()) "To ask ${agentLabel("${request.host}/${request.agent}")} why, this phone needs to list it: it was removed, or its host has not listed it yet."
        else "To ask why, this phone needs to list an agent of ${request.sandbox}."
        DetailText(missing, style = Type.small, color = p.textFaint)
    }
    if (openConversation != null) {
        Gap(if (asking != null) 4.dp else 16.dp)
        DetailText("Open conversation →", style = Type.name, color = p.accent, modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = openConversation).padding(vertical = 12.dp))
    }
}

/**
 * Where the details' own laid-out text lines end, gathered in their measuring copy ([PolicyRequestLayout]): each
 * [DetailText] there marks its top with an alignment line of its own and keeps its last text layout.
 */
private class DetailsLines {
    class Line { val top = HorizontalAlignmentLine { a, b -> minOf(a, b) }; var layout: TextLayoutResult? = null }
    val texts = mutableSetOf<Line>()

    /** The bottom of each laid-out line of the texts in [copy], in its pixels, top to bottom. */
    fun bottoms(copy: Placeable): List<Float> = texts.flatMap { t ->
        val top = copy[t.top]
        val l = t.layout
        if (top == AlignmentLine.Unspecified || l == null) emptyList() else List(l.lineCount) { top + l.getLineBottom(it) }
    }.sorted()
}

private val LocalDetailsLines = staticCompositionLocalOf<DetailsLines?> { null }

/** A text of the details. In their measuring copy it also reports where its lines end ([DetailsLines]); elsewhere, a [Text]. */
@Composable
private fun DetailText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val lines = LocalDetailsLines.current
    if (lines == null) {
        Text(text, style = style, color = color, modifier = modifier)
        return
    }
    val line = remember(lines) { DetailsLines.Line().also { lines.texts += it } }
    DisposableEffect(lines, line) { onDispose { lines.texts -= line } }
    Text(text, style = style, color = color, onTextLayout = { line.layout = it }, modifier = modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height, mapOf<AlignmentLine, Int>(line.top to 0)) { placeable.place(0, 0) }
    })
}

/**
 * The lines of the details' own text, as laid out at the window's width and the phone's font scale, the page keeps in
 * view at rest below the details' top padding beside the decisions: never less room than that many lines of their
 * body text ([Type.small]).
 */
internal const val POLICY_DETAILS_LINES = 4

/** The decisions' padding, around their controls and notes. */
private val DecisionsPadding = 16.dp

/** The details' padding, around their text. */
private val DetailsPadding = 20.dp

/** The page the policy request screen shows for its window ([PolicyRequestLayout]). */
private enum class PolicyPage { Alone, Pinned, Single, Notice, Fallback }

/** The measuring copies' slots. */
private enum class PolicyMeasure { Bar, Details, Decisions, Notice }

/**
 * A copy measured and never placed, so nothing draws, focuses or taps it, its semantics cleared, so the merged tree
 * accessibility services read holds none of it. The unmerged tree still holds its nodes, test tags and actions
 * included: a test reading that tree selects only placed nodes.
 */
@Composable
private fun Unseen(content: @Composable () -> Unit) {
    Box(Modifier.clearAndSetSemantics { }) { content() }
}

/** What the page says, alone, when it cannot show the decisions whole: a heading, announced politely. */
@Composable
private fun TallerNotice() {
    Text(POLICY_TALLER_NOTICE, style = Type.name, color = palette.text,
        modifier = Modifier.testTag(PolicyRequestTags.NOTICE).semantics { heading(); liveRegion = LiveRegionMode.Polite })
}

/**
 * The policy request screen's one layout: the glass top bar, then the request's [details], then its
 * [decisions], one above the other, never one over the other.
 *
 * When [answers] (the decisions draw a control: [decisionControlsDrawn]), the decisions show only when the room
 * between the bars holds, whole, at once and at rest, the details as displayed (from their top padding to the
 * bottom of their last element) and the whole decisions block, and leaves [POLICY_DETAILS_LINES] lines of the
 * details' own text below their top padding ([DetailText] reports them; never less than that many lines of body
 * text). The bars and both blocks are measured each layout pass from copies
 * of the same top bar, [details] and [decisions], at the font scale and the width the page draws them in (the window's,
 * less the sides a navigation bar or a display cutout takes, which the page and Back keep clear), never placed. The details
 * then sit under the top bar at their top, and the decisions below them, above the navigation bar ([insets]), at
 * their own height. [supplemental] is appended in the same scroll region after the consent details and excluded
 * from the fit measurement. A scroll past the details' leading padding hides decision controls until the
 * consent details are back in view. Below the required room no decision control is composed: the page shows only [POLICY_TALLER_NOTICE] (a
 * heading and a polite live region) and the top bar's Back. When the room between the bars cannot hold the notice
 * either, the glass bar goes too: Back sits beside the notice, between the status and navigation bars, and the
 * notice scrolls on its own (Back is whole down to the status bar, 48 dp and the navigation bar). The change is made
 * in the layout pass of the resize: nothing is decided, closed or confirmed by it, and an operation in flight goes
 * on; when the room returns, so do the same details and decisions, the details at their top (from the notice or its
 * fallback alike), the controls enabled as their state allows. What the page displays changing in place (a
 * host's freshness or an error) is measured the same way, in the next layout pass.
 *
 * Decisions that draw no control (an outcome) are never replaced: they are pinned below the details while the
 * room leaves those lines of the details' own text in view, else the page is one scroll, the details then the
 * outcome, keeping the details' place.
 * With no [decisions], the details take the whole height and, scrolled, pass under the navigation bar.
 */
@Composable
internal fun PolicyRequestLayout(
    back: () -> Unit,
    insets: WindowInsets = WindowInsets.navigationBars,
    answers: Boolean = false,
    decisions: (@Composable ColumnScope.() -> Unit)? = null,
    supplemental: (@Composable ColumnScope.() -> Unit)? = null,
    details: @Composable ColumnScope.() -> Unit,
) {
    val p = palette
    // The details' scroll, and the whole page's when it is one: the same state, so the place is kept.
    val page = rememberScrollState()
    val text = rememberTextMeasurer()
    val detailsLines = remember { DetailsLines() }
    // The window's sides a navigation bar or a display cutout takes (landscape): the page's content, and Back in its
    // bar, are measured and drawn between them; the glass and the page's ground still reach the edges.
    val sides = WindowInsets.safeDrawing.union(insets).only(WindowInsetsSides.Horizontal)
    val bar: @Composable () -> Unit = {
        Box(Modifier.testTag(PolicyRequestTags.TOP_BAR)) {
            Box(Modifier.windowInsetsPadding(sides)) {
                AppBar {
                    IconButton(Glyphs.back, "Back", back)
                    Text("Sandbox policy", style = Type.name, color = p.text)
                }
            }
        }
    }
    val scrollContents: @Composable ColumnScope.() -> Unit = {
        details()
        if (supplemental != null) {
            Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.SUPPLEMENTAL), content = supplemental)
        }
    }
    SubcomposeLayout(Modifier.fillMaxSize()) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        // The width the page draws its content in: the window's, less its sides.
        val inner = (width - sides.getLeft(this, layoutDirection) - sides.getRight(this, layoutDirection)).coerceAtLeast(0)
        val loose = Constraints(maxWidth = inner)
        fun measured(slot: PolicyMeasure, at: Constraints = loose, content: @Composable () -> Unit) =
            subcompose(slot) { Unseen(content) }.sumOf { it.measure(at).height }
        var held = 0
        val shown = if (decisions == null) PolicyPage.Alone else {
            // The room between the bars, as GlassScaffold leaves it: below the top bar (the status bar's room, and the
            // veil's fade where the phone cannot blur) and above the navigation bar. The bar spans the whole window.
            val top = measured(PolicyMeasure.Bar, Constraints(maxWidth = width)) { Box(Modifier.windowInsetsPadding(WindowInsets.statusBars)) { bar() } } +
                if (CanFrost) 0 else Glass.fade.roundToPx()
            val between = (height - top - insets.getBottom(this)).coerceAtLeast(0)
            held = measured(PolicyMeasure.Decisions) { Column(Modifier.fillMaxWidth().padding(DecisionsPadding), content = decisions) }
            // The displayed details, from their top padding to the bottom of their last element, and where their own
            // text lines end ([DetailText]).
            val copy = subcompose(PolicyMeasure.Details) {
                CompositionLocalProvider(LocalDetailsLines provides detailsLines) {
                    Unseen { Column(Modifier.fillMaxWidth().padding(start = DetailsPadding, top = DetailsPadding, end = DetailsPadding), content = details) }
                }
            }.map { it.measure(loose) }
            val request = copy.sumOf { it.height }
            // Four lines of the details' own text in view below their top padding: the bottom of their fourth laid-out
            // line (a heading's lines and the gaps between texts included), and never less than the padding and four
            // lines of their body text as text layout lays them out at the phone's font scale (the bottom of the fourth
            // line of a longer paragraph, not four times the style's line height, which large text scales differently).
            val own = copy.firstOrNull()?.let { detailsLines.bottoms(it).getOrNull(POLICY_DETAILS_LINES - 1) }
            val body = text.measure(List(POLICY_DETAILS_LINES + 1) { "Line" }.joinToString("\n"), style = Type.small,
                constraints = loose, layoutDirection = layoutDirection, density = this).getLineBottom(POLICY_DETAILS_LINES - 1)
            val least = maxOf(DetailsPadding.roundToPx() + ceil(body).toInt(), own?.let { ceil(it).toInt() } ?: 0)
            if (answers) {
                val notice = measured(PolicyMeasure.Notice) {
                    Column(Modifier.fillMaxWidth().padding(start = DetailsPadding, top = DetailsPadding, end = DetailsPadding)) { TallerNotice() }
                }
                when {
                    between >= maxOf(request + held, held + least) -> PolicyPage.Pinned
                    between >= notice -> PolicyPage.Notice
                    else -> PolicyPage.Fallback
                }
            } else if (between - least >= held) PolicyPage.Pinned else PolicyPage.Single
        }
        // A scroll beyond the leading padding can put consent text behind the glass bar.
        // Keep the footer's space so hiding its controls cannot move the links during a scroll.
        val controlsVisible = !answers || page.value <= DetailsPadding.roundToPx()
        val footerHeight = held.toDp()
        // One slot per page: the slot left behind is disposed, and with it every decision control it held.
        val placeables = subcompose(shown) {
            // Gated, by the notice or by its fallback, the details' place goes with the page: restored, they are at
            // their top.
            if (shown == PolicyPage.Notice || shown == PolicyPage.Fallback) LaunchedEffect(Unit) { page.scrollTo(0) }
            if (shown == PolicyPage.Fallback) {
                Row(Modifier.fillMaxSize().background(p.bg).testTag(PolicyRequestTags.PAGE).windowInsetsPadding(WindowInsets.statusBars)
                    .windowInsetsPadding(insets.only(WindowInsetsSides.Bottom)).windowInsetsPadding(sides)) {
                    IconButton(Glyphs.back, "Back", back)
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(top = 12.dp, end = 16.dp, bottom = 12.dp)) {
                        TallerNotice()
                    }
                }
                return@subcompose
            }
            GlassScaffold(insets = insets, top = bar) { room ->
                val top = room.calculateTopPadding()
                val bottom = room.calculateBottomPadding()
                // Between the sides, at the width the gate measured.
                val area = Modifier.fillMaxSize().testTag(PolicyRequestTags.PAGE).windowInsetsPadding(sides)
                when (shown) {
                    PolicyPage.Alone -> Column(area) {
                        Column(Modifier.weight(1f).fillMaxWidth().testTag(PolicyRequestTags.DETAILS).verticalScroll(page)
                            .padding(top = top, bottom = bottom).padding(DetailsPadding), content = scrollContents)
                    }
                    PolicyPage.Pinned -> Column(area) {
                        Column(Modifier.weight(1f).fillMaxWidth().testTag(PolicyRequestTags.DETAILS).verticalScroll(page)
                            .padding(top = top).padding(DetailsPadding), content = scrollContents)
                        if (controlsVisible) {
                            Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DECISIONS).padding(DecisionsPadding), content = decisions!!)
                        } else {
                            Spacer(Modifier.height(footerHeight))
                        }
                        Spacer(Modifier.height(bottom))
                    }
                    PolicyPage.Single -> Column(area.verticalScroll(page).padding(top = top, bottom = bottom)) {
                        Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DETAILS).padding(DetailsPadding), content = scrollContents)
                        Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DECISIONS).padding(DecisionsPadding), content = decisions!!)
                    }
                    else -> Column(area.verticalScroll(rememberScrollState())
                        .padding(top = top, bottom = bottom).padding(DetailsPadding)) { TallerNotice() }
                }
            }
        }.map { it.measure(Constraints.fixed(width, height)) }
        layout(width, height) { placeables.forEach { it.place(0, 0) } }
    }
}
