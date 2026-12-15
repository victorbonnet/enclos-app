package io.github.victorbonnet.enclos

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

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

/** Whether the host is connected and freshly synced for [request], so its controls may be enabled. */
private fun AppModel.policyLive(request: PolicyRequest) = connected(request.host) && approvalsFresh[request.host] == true

/**
 * Whether [PolicyDecisions] would enable a decision control (Deny, and Approve once reviewed) for [request]: it is
 * pending, its host is [live], and no operation of this phone is in flight. Only such a request is gated on the
 * window fitting its consent details and decisions whole ([PolicyRequestLayout]).
 */
internal fun policyDecisionEnabled(request: PolicyRequest, operation: PolicyRequestAction?, live: Boolean) =
    request.pending && live && operation == null

@Composable
private fun PolicyDecisionButtons(model: AppModel, request: PolicyRequest, consentReviewed: Boolean, answerable: Boolean, onCloseStarted: () -> Unit) {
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
        live = model.policyLive(request),
        closable = model.hostSupports(request.host, "approval.close"),
        error = model.approvalErrors[request.key],
        decide = decide,
        consentReviewed = consentReviewed,
        answerable = answerable,
    ) { if (model.closeApproval(request)) onCloseStarted() }
}

/**
 * The decisions of [request], as the page shows them under its details: Approve and Deny while it is pending (or
 * a decision is being saved), else its outcome; Close request with its explanation while it is pending or failed;
 * why a control is unavailable; then [error]. [operation] is the one this phone has in flight, [live] whether its
 * host is connected and freshly synced, [closable] whether that host can close requests. [decide] and [close] are
 * only called from an enabled control. Without [answerable] (the window cannot show the consent details and these
 * decisions whole at once), Approve and Deny are not composed at all; Close request and its explanations stay.
 */
@Composable
internal fun PolicyDecisions(
    request: PolicyRequest,
    operation: PolicyRequestAction?,
    live: Boolean,
    closable: Boolean,
    error: String?,
    decide: (approve: Boolean) -> Unit,
    consentReviewed: Boolean = false,
    answerable: Boolean = true,
    close: () -> Unit,
) {
    val p = palette
    val closing = operation == PolicyRequestAction.Close
    val busy = operation != null || request.state == "applying"
    val deciding = busy && !closing
    if (!answerable) {
        // Nothing decides here: the layout states why above the details ([POLICY_TALLER_NOTICE]).
    } else if (request.pending || deciding) {
        val canApprove = live && !busy && request.available && consentReviewed
        val reviewReason = POLICY_REVIEW_REQUIRED.takeIf { live && !busy && request.available && !consentReviewed }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                PrimaryButton(if (deciding) "Saving decision…" else if (request.restart) "Approve & restart" else "Approve",
                    enabled = canApprove,
                    modifier = Modifier.semantics { if (reviewReason != null) stateDescription = reviewReason }) {
                    if (canApprove) decide(true)
                }
            }
            PolicyOutlineButton("Deny", live && !busy, Modifier.weight(1f)) { decide(false) }
        }
        if (reviewReason != null) {
            // The button exposes this same explanation as its accessible state.
            Text(reviewReason, style = Type.small, color = p.textMuted,
                modifier = Modifier.padding(top = 8.dp))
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

internal const val POLICY_REVIEW_REQUIRED = "Read all request details before approving. Scroll back to the start if you skipped any."

/** What the page says above the details when the window cannot show them and the decisions whole at once. */
internal const val POLICY_TALLER_NOTICE = "Make the window taller to answer this request."

/** A conversation link is supplemental. The rendered requester label is part of consent. */
internal fun policyConsentKey(request: PolicyRequest, requesterLabel: String?) =
    request.copy(conversation = null) to requesterLabel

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
        val requesterLabel = request.agent.takeIf { it.isNotBlank() }?.let { model.agentLabel("${request.host}/$it") }
        PolicyRequestLayout(back, insets, consentKey = policyConsentKey(request, requesterLabel),
            decidable = policyDecisionEnabled(request, operation, model.policyLive(request)),
            decisions = { reviewed, answerable -> PolicyDecisionButtons(model, request, reviewed, answerable) { closing = true } },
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
            PolicyConsentDetails(request) { requesterLabel.orEmpty() }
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

/** The request and all of its consequences, shown before the decisions. */
@Composable
internal fun PolicyConsentDetails(request: PolicyRequest, agentLabel: (String) -> String) {
    val p = palette
    Text(request.title, style = Type.heading, color = p.text, modifier = Modifier.testTag(PolicyRequestTags.TITLE))
    Gap(12.dp)
    Text("${request.host}/${request.sandbox}", style = Type.code, color = p.textFaint)
    if (request.agent.isNotBlank()) Text("Requested by ${agentLabel("${request.host}/${request.agent}")}", style = Type.small, color = p.textMuted)
    else Text("The proxy records this for the sandbox; it cannot identify which agent tried it.", style = Type.small, color = p.textMuted)
    Gap(24.dp)
    Text("Attempted action", style = Type.name, color = p.text)
    Gap(8.dp)
    SelectionContainer { Text(Visible.stripped(request.action), style = Type.small, color = p.textMuted) }
    Gap(12.dp)
    // The scope approval writes leads; the agent's own text is only the request.
    SelectionContainer { Text(request.shown, style = Type.code, color = p.accent) }
    if (request.retargeted) {
        Text("Requested as ${Visible.revealed(request.target)}, a link to the folder above: approval grants that folder, not the link.",
            style = Type.small, color = p.text, modifier = Modifier.padding(top = 8.dp))
    } else if (request.scope.isNotBlank() && request.scope != request.target) {
        Text("Requested as ${Visible.revealed(request.target)}.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    }
    Gap(24.dp)
    Text("What approval changes", style = Type.name, color = p.text)
    Gap(8.dp)
    Text(request.change.ifBlank { "This scope cannot be approved from the phone." }, style = Type.small, color = p.textMuted)
    if (request.privateAddress) Text("Includes private network addresses for this destination.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    if (request.restart) Text("All running work in this sandbox will stop. Its services restart under the updated policy.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    Gap(12.dp)
    Text("Approval is saved for the whole sandbox. Every agent learns its active policy for later work. The attempted action is not replayed automatically.", style = Type.small, color = p.textMuted)
    request.reason?.let { Gap(12.dp); Text(it, style = Type.small, color = p.textMuted) }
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
        Text("Ask ${agentLabel(asking.address)} why →", style = Type.name, color = p.accent, modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { ask(asking.address) }.padding(vertical = 12.dp))
        if (request.agent.isBlank()) {
            val hint = if (askedWrote) "This asks the agent of ${request.sandbox} with the newest message here; you can pick another before sending."
            else "No agent of ${request.sandbox} has a message here yet: this asks the first listed; you can pick another before sending."
            Text(hint, style = Type.small, color = p.textFaint)
        }
    } else if (offered) {
        Gap(16.dp)
        val missing = if (request.agent.isNotBlank()) "To ask ${agentLabel("${request.host}/${request.agent}")} why, this phone needs to list it: it was removed, or its host has not listed it yet."
        else "To ask why, this phone needs to list an agent of ${request.sandbox}."
        Text(missing, style = Type.small, color = p.textFaint)
    }
    if (openConversation != null) {
        Gap(if (asking != null) 4.dp else 16.dp)
        Text("Open conversation →", style = Type.name, color = p.accent, modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button, onClick = openConversation).padding(vertical = 12.dp))
    }
}

/** The consent details' padding, around their text. */
private val PolicyDetailsPadding = 20.dp

/** The decisions' padding, around their controls and notes. */
private val PolicyDecisionsPadding = 16.dp

/** The slots of [PolicyRequestLayout]'s page: the never-placed measuring copies, and the page itself. */
private enum class PolicySlot { Measure, Notice, Page }

/** The least height the scrolling details keep beside a pinned [POLICY_TALLER_NOTICE]. */
private val PolicyLeastDetails = 72.dp

/** [POLICY_TALLER_NOTICE], full width on the bar's surface, announced politely when it appears. */
@Composable
private fun PolicyTallerNotice() {
    val p = palette
    Text(POLICY_TALLER_NOTICE, style = Type.label, color = p.text,
        modifier = Modifier.fillMaxWidth().background(p.surface).testTag(PolicyRequestTags.NOTICE)
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = PolicyDetailsPadding, vertical = 12.dp))
}

/**
 * One accessible scroll region for the request, its decisions or outcome, and supplemental links.
 * The viewport starts below the top bar and ends above the navigation bar, so obscured pixels
 * cannot contribute to consent review.
 *
 * When [decidable] (a decision control would be enabled: [policyDecisionEnabled]), Approve and Deny are composed
 * only while the viewport holds, whole and at once, the consent [details] and the complete [decisions] block as
 * they draw before review (the review explanation included). Each layout pass measures a copy of both, never
 * placed and with its semantics cleared, at the viewport's width and the phone's font scale. [supplemental] is
 * excluded from that measurement, as before. Otherwise the page is answerable = false: [POLICY_TALLER_NOTICE] stays
 * above the scrolling details (a polite live region), the details, Close request and its explanations, and the
 * supplemental links still scroll, a scroll cue marks the viewport's place, and [decisions] receives
 * `answerable = false` so it composes neither Approve nor Deny. Scrolling there earns no review: review restarts
 * from the top once the decisions fit again. Changing size decides, closes or confirms nothing.
 *
 * A request no control could decide (offline, applying, closing, decided) keeps the one scroll region unchanged.
 */
@Composable
internal fun PolicyRequestLayout(
    back: () -> Unit,
    insets: WindowInsets = WindowInsets.navigationBars,
    consentKey: Any? = null,
    decidable: Boolean = false,
    decisions: (@Composable ColumnScope.(reviewed: Boolean, answerable: Boolean) -> Unit)? = null,
    supplemental: (@Composable ColumnScope.() -> Unit)? = null,
    details: @Composable ColumnScope.() -> Unit,
) = key(consentKey) {
    // Start at the top after a consent change or activity recreation. A restored scroll offset
    // alone would say nothing about which parts of this request were visible.
    val page = remember { ScrollState(0) }
    var consentSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var reviewed by remember { mutableStateOf(false) }
    // Whether the page shows Approve and Deny: the layout pass decides it ([PolicySlot.Page]).
    var answerable by remember { mutableStateOf(true) }
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    LaunchedEffect(page, density, direction, answerable) {
        // While the decisions cannot fit with the consent, scrolling through it earns nothing.
        if (consentKey == null || reviewed || !answerable) return@LaunchedEffect
        val topPadding = with(density) { 20.dp.roundToPx() }
        var geometry = IntSize.Zero to IntSize.Zero
        var coveredThrough = 0
        snapshotFlow { Triple(viewport, consentSize, page.value) }.first { (size, consent, offset) ->
            val current = size to consent
            if (current != geometry) {
                geometry = current
                coveredThrough = 0
            }
            // A disjoint jump (for example accessibility focus moving straight to Deny)
            // earns no credit. After relayout, only an actual view from the top can seed
            // coverage again. A whole block visible from the top needs no scrolling.
            val measured = size.width > 0 && size.height > 0 && consent.width > 0 && consent.height > 0
            if (measured && offset <= coveredThrough) {
                coveredThrough = maxOf(coveredThrough, offset + size.height)
            }
            measured && coveredThrough >= topPadding + consent.height
        }
        reviewed = true
    }

    val p = palette
    val sides = WindowInsets.safeDrawing.union(insets).only(WindowInsetsSides.Horizontal)
    val bars = WindowInsets.statusBars.union(insets.only(WindowInsetsSides.Bottom))
    val cue = p.textMuted
    // The same nodes on both sides of the fit threshold: only the notice, the cue and the decisions change.
    val content: @Composable (fits: Boolean, noticeScrolls: Boolean) -> Unit = { fits, noticeScrolls ->
        SideEffect {
            answerable = fits
            if (!fits) reviewed = false
        }
        Column(Modifier.fillMaxSize()) {
            if (!fits && !noticeScrolls) PolicyTallerNotice()
            Column(Modifier.weight(1f).fillMaxWidth().testTag(PolicyRequestTags.PAGE).onSizeChanged { viewport = it }
                .then(if (fits) Modifier else Modifier.drawWithContent {
                    drawContent()
                    // A quiet scroll cue in the viewport's end gutter; it says where the view is, not what was read.
                    val extent = page.maxValue
                    if (extent > 0 && extent < Int.MAX_VALUE && size.height > 0) {
                        val thumb = size.height * (size.height / (size.height + extent))
                        val top = (size.height - thumb) * (page.value.toFloat() / extent)
                        drawRect(cue, Offset(size.width - 6.dp.toPx(), top), Size(2.dp.toPx(), thumb))
                    }
                })
                .verticalScroll(page)) {
                if (noticeScrolls) PolicyTallerNotice()
                Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DETAILS)
                    .padding(PolicyDetailsPadding).onSizeChanged { consentSize = it }, content = details)
                if (decisions != null) {
                    Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DECISIONS).padding(PolicyDecisionsPadding)) {
                        decisions(reviewed && fits, fits)
                    }
                }
                if (supplemental != null) {
                    Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.SUPPLEMENTAL)
                        .padding(start = PolicyDetailsPadding, end = PolicyDetailsPadding, bottom = PolicyDetailsPadding), content = supplemental)
                }
            }
        }
    }
    val body: @Composable (Modifier) -> Unit = { modifier ->
        SubcomposeLayout(modifier) { constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val fits = decisions == null || !decidable || run {
                // The consent details and the whole decisions block, as drawn before review, at this width. The copy
                // is never placed, and its cleared semantics keep it out of the tree accessibility services read.
                val copy = subcompose(PolicySlot.Measure) {
                    Column(Modifier.fillMaxWidth().clearAndSetSemantics { }) {
                        Column(Modifier.fillMaxWidth().padding(PolicyDetailsPadding), content = details)
                        Column(Modifier.fillMaxWidth().padding(PolicyDecisionsPadding)) { decisions(false, true) }
                    }
                }
                copy.sumOf { it.measure(Constraints(minWidth = width, maxWidth = width)).height } <= height
            }
            // In a viewport so short the pinned notice would crowd out the details, it scrolls with them instead.
            val noticeScrolls = !fits && run {
                val notice = subcompose(PolicySlot.Notice) { Box(Modifier.clearAndSetSemantics { }) { PolicyTallerNotice() } }
                height - notice.sumOf { it.measure(Constraints(minWidth = width, maxWidth = width)).height } < PolicyLeastDetails.roundToPx()
            }
            val placeables = subcompose(PolicySlot.Page) { content(fits, noticeScrolls) }.map { it.measure(Constraints.fixed(width, height)) }
            layout(width, height) { placeables.forEach { it.place(0, 0) } }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(p.bg)) {
        val safeHeight = maxHeight - with(density) { (bars.getTop(this) + bars.getBottom(this)).toDp() }
        if (safeHeight < 120.dp) {
            // In a short landscape or split-screen window, keep Back beside the scroll viewport.
            Row(Modifier.fillMaxSize().background(p.bg).windowInsetsPadding(bars).windowInsetsPadding(sides)
                .testTag(PolicyRequestTags.TOP_BAR)) {
                IconButton(Glyphs.back, "Back", back)
                body(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            GlassScaffold(insets = insets, top = {
                Box(Modifier.testTag(PolicyRequestTags.TOP_BAR).windowInsetsPadding(sides)) {
                    AppBar {
                        IconButton(Glyphs.back, "Back", back)
                        Text("Sandbox policy", style = Type.name, color = p.text)
                    }
                }
            }) { room ->
                body(Modifier.fillMaxSize().windowInsetsPadding(sides).padding(room))
            }
        }
    }
}
