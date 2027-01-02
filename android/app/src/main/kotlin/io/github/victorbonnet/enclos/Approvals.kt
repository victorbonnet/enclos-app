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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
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
 * The conversation Ask why puts its question in: [request]'s own, the
 * direct, unarchived conversation of the agent that asked, as
 * [conversations] hold it on the request's host. Null when there is none,
 * so a new conversation asks: always for a proxy refusal, which has no
 * conversation. Reads only; [askInConversation] fills the field.
 */
internal fun askWhyConversation(request: PolicyRequest, conversations: List<Conversation>): String? {
    if (request.agent.isBlank()) return null
    val id = request.conversation ?: return null
    val conversation = conversations.firstOrNull { it.host == request.host && it.id == id } ?: return null
    if (conversation.group || conversation.archived || conversation.agent != request.agent) return null
    return id
}

/**
 * Puts [question] in the field of [request]'s own conversation
 * ([askWhyConversation]) and returns its id. A draft the person wrote
 * there is kept, and the field says the question was not added
 * ([Outgoing.prefill]). Null when there is none, so a new conversation
 * asks.
 */
internal fun askInConversation(request: PolicyRequest, question: String, conversations: List<Conversation>, outgoing: Outgoing): String? {
    val id = askWhyConversation(request, conversations) ?: return null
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
 * Whether a decision control (Approve or Deny) could be enabled for [request]: it is pending, its host is [live],
 * and no operation of this phone is in flight. The reduced page shows Approve and Deny only for such a request,
 * and only while they fit with the consent ([PolicyRequestPage]).
 */
internal fun policyDecisionEnabled(request: PolicyRequest, operation: PolicyRequestAction?, live: Boolean) =
    request.pending && live && operation == null

internal class PolicyPrompt(val screenLock: Boolean, val ask: (String, (Boolean, String?) -> Unit) -> Unit)

internal fun MainActivity.devicePolicyPrompt() = PolicyPrompt(AppLock.available(this), unlocker::ask)

/** A decision of [request]: the biometric or screen lock first, whatever the app-lock setting; cancelled, nothing is sent. */
@Composable
private fun policyDecide(model: AppModel, request: PolicyRequest): (approve: Boolean) -> Unit {
    val context = LocalContext.current
    return { approve: Boolean ->
        model.approvalErrors.remove(request.key)
        context.policyPrompt()?.let { prompt ->
            Confirm.decide(
                if (approve) "Approve the request" else "Deny the request",
                screenLock = prompt.screenLock,
                ask = prompt.ask,
                send = { model.decideApproval(request, approve) },
                held = { why -> model.approvalErrors[request.key] = listOfNotNull("Nothing was sent.", why).joinToString(" ") },
            )
        }
    }
}

@Composable
private fun PolicyDecisionButtons(model: AppModel, request: PolicyRequest, consentReviewed: Boolean, answerable: Boolean, onCloseStarted: () -> Unit) {
    val decide = policyDecide(model, request)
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
 * only called from an enabled control. Without [answerable] (the viewport cannot show the consent and these
 * decisions whole at once, unscrolled: [PolicyRequestLayout]), neither Approve nor Deny is composed, enabled or
 * not; a decision being saved still says so, and Close request and the explanations stay.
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
    if (!answerable && (request.pending || deciding)) {
        // No decision control here, enabled or not; the status a disabled Approve would have shown stays.
        if (deciding) Text("Saving decision…", style = Type.name, color = p.textMuted)
    } else if (request.pending || deciding) {
        val canApprove = live && !busy && request.available && consentReviewed
        val reviewReason = POLICY_REVIEW_REQUIRED.takeIf { live && !busy && request.available && !consentReviewed }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (request.available || deciding) Box(Modifier.weight(1f)) {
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
        Text(policyOutcome(request.state), style = Type.name, color = if (request.state == "closed") p.textMuted else p.accent)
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

/** What a request that is no longer pending came to, as its page says it. */
internal fun policyOutcome(state: String) = when (state) {
    "approved" -> "Approved · policy updated"
    "denied" -> "Denied · policy unchanged"
    "closed" -> "Closed · no new decision"
    "diagnostic" -> "Diagnostic probe · no approval needed"
    "failed" -> "Decision needs review on the host"
    else -> state
}

/** Test tags of the policy request screen's layout regions, for its geometry tests. */
internal object PolicyRequestTags {
    const val TOP_BAR = "policy.top"
    const val SUPPLEMENTAL = "policy.supplemental"
    const val DETAILS = "policy.details"
    const val DECISIONS = "policy.decisions"
    const val TITLE = "policy.title"
    const val PAGE = "policy.page"
    const val HEADER = "policy.header"
    const val STATUS = "policy.status"
    const val FOOTER = "policy.footer"
    const val TOP_BACK = "policy.back.top"
    const val BOTTOM_BACK = "policy.back.bottom"
}

internal const val POLICY_REVIEW_REQUIRED = "Read all request details before approving. Scroll back to the start if you skipped any."

/** Under Ask why on the reduced page: asking sends nothing, and keeps a draft already written. */
internal const val POLICY_ASK_NOTE = "Nothing is sent until you send it. A draft you wrote there is kept, and the question is not added to it."

/** The explanation shown when the host says this scope cannot be approved from the phone. */
internal const val POLICY_CANNOT_APPROVE = "This scope cannot be approved from the phone."

/** Under the disabled links and Close request of the reduced page while a decision is being saved ([policySaving]). */
internal const val POLICY_SAVING_WAIT = "Wait for the host to finish saving the decision."

/** Under Ask why on the reduced page when asking opens a new conversation with [agent] ([askWhyConversation]). */
internal fun policyNewConversationNote(agent: String) = "Open a new conversation with $agent"

/**
 * Whether a decision of [request] is being saved: its host is applying one (from this phone or another), or this
 * phone has Approve or Deny in flight while the host still says pending. Closing is not a decision.
 */
internal fun policySaving(request: PolicyRequest, operation: PolicyRequestAction?) =
    request.state == "applying" || (operation != null && operation != PolicyRequestAction.Close)

/**
 * Below this window height (Material's compact height class) a request whose host is not live
 * keeps the page as it looked before the reduced design ([PolicyRequestLayout]): its redesign is a separate
 * follow-up. That page offers neither Approve nor Deny there, at any fit, scroll position or size.
 */
internal val PolicyShortWindow = 480.dp

/** Whether the request keeps the earlier page in a window [height] tall ([PolicyShortWindow]). */
internal fun policyKeepsEarlierPage(live: Boolean, height: Dp) =
    height < PolicyShortWindow && !live

/** What the reduced page's header says of [request], from the host's state and this phone's. */
internal fun policyStatus(request: PolicyRequest, operation: PolicyRequestAction?, connected: Boolean, live: Boolean) = when {
    operation == PolicyRequestAction.Close -> "Closing request"
    operation != null || request.state == "applying" -> "Saving decision"
    !request.pending -> policyOutcome(request.state)
    !connected -> "Offline · cached details may be stale"
    !live -> "Waiting for a fresh sync · cached details may be stale"
    else -> "Pending · connected and freshly synced"
}

/** A conversation link is supplemental. The rendered requester label is part of consent. */
internal fun policyConsentKey(request: PolicyRequest, requesterLabel: String?) =
    // Host status is not consent content. Keep the viewport's scroll position when it changes, while
    // all fields that describe the decision still invalidate consent review and restart at the top.
    request.copy(conversation = null, state = "pending") to requesterLabel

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
        PolicyRequestPage(back, insets, status = "Not on this phone") {
            Text("This request is no longer available. Connect to its host to sync.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(4.dp))
        }
        return
    }
    val requesterLabel = request.agent.takeIf { it.isNotBlank() }?.let { model.agentLabel("${request.host}/$it") }
    val asked = if (askWhyOffered(request)) askWhyAgent(request, model.agents) { model.lastAt(it) } else null
    val askedWrote = asked != null && model.lastAt(asked.address) != null
    val conversation = request.conversation
    val openConversation: (() -> Unit)? = if (conversation != null && model.conversations.any { it.host == request.host && it.id == conversation }) {
        { openChat(conversation) }
    } else null
    val live = model.policyLive(request)
    val saving = policySaving(request, operation)
    val closingOperation = operation == PolicyRequestAction.Close
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (policyKeepsEarlierPage(live, maxHeight)) {
            // An offline request in a short window: the earlier page (follow-up of the reduced design), never
            // with Approve or Deny, whatever its fit, scroll or size; Close request, the outcome and explanations stay.
            PolicyRequestLayout(back, insets, consentKey = policyConsentKey(request, requesterLabel),
                decisions = { _, _ -> PolicyDecisionButtons(model, request, consentReviewed = false, answerable = false) { closing = true } },
                supplemental = { PolicyRequestLinks(request, model::agentLabel, asked, askedWrote, ask, openConversation, enabled = !saving && !closingOperation) }) {
                PolicyConsentDetails(request) { requesterLabel.orEmpty() }
            }
        } else {
            val decide = policyDecide(model, request)
            val decidable = policyDecisionEnabled(request, operation, live)
            // While a decision is saved, Ask why stays on the page, disabled, where it was offered.
            val savingAsked = if (saving && asked == null && request.available) askWhyAgent(request, model.agents) { model.lastAt(it) } else asked
            PolicyRequestPage(back, insets, consentKey = policyConsentKey(request, requesterLabel),
                status = policyStatus(request, operation, model.connected(request.host), live),
                error = model.approvalErrors[request.key],
                backEnabled = !saving,
                decidable = decidable,
                decisions = { reviewed -> PolicyDecisionActions(request, decidable, reviewed, decide) },
                after = {
                    PolicyRequestRoutes(request, model::agentLabel, savingAsked, askedWrote, ask, openConversation,
                        saving = saving, closing = closingOperation,
                        opensNew = askWhyConversation(request, model.conversations) == null)
                    PolicyCloseControl(request, operation, live, closable = model.hostSupports(request.host, "approval.close")) {
                        if (model.closeApproval(request)) closing = true
                    }
                    // The reminder's row opens this page directly, so it is dismissed here; none where the host lists no reminder.
                    model.attentionItems().firstOrNull { it.kind == "policy_request" && it.host == request.host && it.id == request.id && it.version.isNotEmpty() }?.let {
                        Gap(12.dp)
                        DismissReminder(model, it)
                    }
                }) {
                PolicyConsentFields(request) { requesterLabel.orEmpty() }
            }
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
    PolicyApprovalAvailability(request)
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
    if (request.change.isNotBlank() || !request.pending || request.available) {
        Gap(24.dp)
        Text("What approval changes", style = Type.name, color = p.text)
        Gap(8.dp)
        Text(request.change.ifBlank { POLICY_CANNOT_APPROVE }, style = Type.small, color = p.textMuted)
    }
    if (request.privateAddress) Text("Includes private network addresses for this destination.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    if (request.restart) Text("All running work in this sandbox will stop. Its services restart under the updated policy.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(top = 8.dp))
    Gap(12.dp)
    Text("Approval is saved for the whole sandbox. Every agent learns its active policy for later work. The attempted action is not replayed automatically.", style = Type.small, color = p.textMuted)
    if (!request.pending || request.available) {
        request.reason?.let { Gap(12.dp); Text(it, style = Type.small, color = p.textMuted) }
    }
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
    enabled: Boolean = true,
) {
    val p = palette
    // Asking decides nothing: the request stays, to approve or deny once the answer is in.
    val offered = askWhyOffered(request)
    val asking = asked.takeIf { offered }
    if (asking != null) {
        Gap(16.dp)
        Text("Ask ${agentLabel(asking.address)} why →", style = Type.name, color = if (enabled) p.accent else p.textFaint,
            modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button) { if (enabled) ask(asking.address) }.padding(vertical = 12.dp))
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
        Text("Open conversation →", style = Type.name, color = if (enabled) p.accent else p.textFaint,
            modifier = Modifier.heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button) { if (enabled) openConversation() }.padding(vertical = 12.dp))
    }
}

/** The slots of [PolicyRequestLayout]'s region: a never-placed measuring copy, and the region itself. */
private enum class PolicyLayoutSlot { Whole, Region }

/**
 * The earlier policy request page, kept for an offline request in a short window ([PolicyShortWindow]):
 * one accessible region for the request, its decisions or outcome, and supplemental links. The viewport starts below
 * the top bar and ends above the navigation bar, so obscured pixels never count.
 *
 * Each layout pass first measures a never-placed copy of the whole region (the consent [details], the [decisions] as
 * they draw before review, and [supplemental]; its semantics cleared) at the viewport's actual width, with the
 * composition's text size and theme. When it fits the viewport's height, the region is laid out unscrolled with
 * nothing to scroll, and [decisions] get `answerable = true`: whenever Approve or Deny is composed, the whole consent
 * is on screen above them, from its start. Otherwise [decisions] get `answerable = false`, so they compose neither
 * Approve nor Deny, enabled or not, and the region scrolls as it always did, without a notice. The choice is made in
 * the same pass that places the region, so no kept scroll position, scroll action or resize shows a decision for
 * even one frame beside consent out of view; scrolling never brings one.
 *
 * Approve is also enabled only once the complete consent has been measured inside that unscrolled viewport
 * ([decisions]' `reviewed`). A change of [consentKey] resets this and returns to the start.
 */
@Composable
internal fun PolicyRequestLayout(
    back: () -> Unit,
    insets: WindowInsets = WindowInsets.navigationBars,
    consentKey: Any? = null,
    decisions: (@Composable ColumnScope.(reviewed: Boolean, answerable: Boolean) -> Unit)? = null,
    supplemental: (@Composable ColumnScope.() -> Unit)? = null,
    details: @Composable ColumnScope.() -> Unit,
) = key(consentKey) {
    // Start at the top after a consent change or activity recreation.
    val page = remember { ScrollState(0) }
    var consentSize by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var reviewed by remember { mutableStateOf(false) }
    // Whether the last layout pass composed the decisions beside the whole, unscrolled consent ([PolicyLayoutSlot]).
    var answerable by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    LaunchedEffect(answerable, density) {
        if (consentKey == null || !answerable) return@LaunchedEffect
        val topPadding = with(density) { 20.dp.roundToPx() }
        // Nothing scrolls while answerable: the consent is in view, from its start, once it fits the viewport.
        snapshotFlow { viewport to consentSize }.first { (size, consent) ->
            size.width > 0 && size.height > 0 && consent.width > 0 && consent.height > 0 &&
                topPadding + consent.height <= size.height
        }
        reviewed = true
    }

    val p = palette
    val sides = WindowInsets.safeDrawing.union(insets).only(WindowInsetsSides.Horizontal)
    val bars = WindowInsets.statusBars.union(insets.only(WindowInsetsSides.Bottom))
    // The region's content; the measuring [copy] reports no size and decides nothing.
    val content: @Composable ColumnScope.(fits: Boolean, copy: Boolean) -> Unit = { fits, copy ->
        Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DETAILS).padding(20.dp)
            .then(if (copy) Modifier else Modifier.onSizeChanged { consentSize = it }), content = details)
        if (decisions != null) {
            Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DECISIONS).padding(16.dp)) {
                decisions(!copy && fits && reviewed, fits)
            }
        }
        if (supplemental != null) {
            Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.SUPPLEMENTAL)
                .padding(start = 20.dp, end = 20.dp, bottom = 20.dp), content = supplemental)
        }
    }
    val body: @Composable (Modifier) -> Unit = { modifier ->
        SubcomposeLayout(modifier) { constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val fits = decisions != null && constraints.hasBoundedHeight && height > 0 && subcompose(PolicyLayoutSlot.Whole) {
                // A copy measured, never placed, and out of the tree accessibility services read.
                Column(Modifier.fillMaxWidth().clearAndSetSemantics { hideFromAccessibility() }) { content(true, true) }
            }.sumOf { it.measure(Constraints(minWidth = width, maxWidth = width)).height } <= height
            val region = subcompose(PolicyLayoutSlot.Region) {
                SideEffect {
                    answerable = fits
                    if (!fits) reviewed = false
                }
                // Fitting, nothing scrolls: no kept or later offset can move the consent out of view.
                Column(Modifier.fillMaxSize().testTag(PolicyRequestTags.PAGE).onSizeChanged { viewport = it }
                    .then(if (fits) Modifier else Modifier.verticalScroll(page))) { content(fits, false) }
            }.map { it.measure(Constraints.fixed(width, height)) }
            layout(width, height) { region.forEach { it.place(0, 0) } }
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

/** One labelled consent field of the reduced page: its label above its value. */
@Composable
private fun PolicyField(label: String, value: String, code: Boolean = false, selectable: Boolean = false) {
    val p = palette
    Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, style = Type.meta, color = p.textMuted)
        val text = @Composable { Text(value, style = if (code) Type.code else Type.small, color = if (code) p.accent else p.text) }
        if (selectable) SelectionContainer { text() } else text()
    }
}

/** A note under a field of the reduced page. */
@Composable
private fun PolicyNote(text: String) =
    Text(text, style = Type.small, color = palette.textMuted, modifier = Modifier.padding(top = 6.dp))

@Composable
private fun PolicyApprovalAvailability(request: PolicyRequest) {
    if (request.pending && !request.available) {
        val reason = request.reason
        if (reason.isNullOrBlank()) PolicyNote(POLICY_CANNOT_APPROVE)
        else PolicyField(POLICY_CANNOT_APPROVE, reason)
    }
}

/**
 * The request and all of its consequences on the reduced page, each under its label: the consent. It says what
 * [PolicyConsentDetails] says, in the approved order (requester, attempted action, scope, policy change, reason,
 * restart, persistence).
 */
@Composable
internal fun PolicyConsentFields(request: PolicyRequest, agentLabel: (String) -> String) {
    val p = palette
    Text(request.title, style = Type.heading, color = p.text, modifier = Modifier.testTag(PolicyRequestTags.TITLE).semantics { heading() })
    PolicyApprovalAvailability(request)
    val requester = if (request.agent.isNotBlank()) agentLabel("${request.host}/${request.agent}") else "Agent unknown"
    PolicyField("Requester", "$requester · ${request.sandbox} sandbox · ${request.host}")
    if (request.agent.isBlank()) PolicyNote("The proxy records this for the sandbox; it cannot identify which agent tried it.")
    PolicyField("Attempted action", Visible.stripped(request.action), selectable = true)
    // The scope approval writes leads; the agent's own text is only the request.
    PolicyField(if (request.scope.isBlank()) "Requested target" else "Host-resolved scope", request.shown, code = true, selectable = true)
    if (request.retargeted) {
        PolicyField("Original path", Visible.revealed(request.target), code = true, selectable = true)
        PolicyNote("A link led to the folder above: approval grants that folder, not the link.")
    } else if (request.scope.isNotBlank() && request.scope != request.target) {
        PolicyField("Requested as", Visible.revealed(request.target), code = true, selectable = true)
    }
    if (request.change.isNotBlank() || !request.pending || request.available) {
        PolicyField("Policy change", request.change.ifBlank { POLICY_CANNOT_APPROVE })
    }
    if (request.privateAddress) PolicyField("Private address", "Includes private network addresses for this destination.")
    if (!request.pending || request.available) request.reason?.let { PolicyField("Reason", it) }
    if (request.restart) PolicyField("Restart consequence", "All running work in this sandbox will stop. Its services restart under the updated policy.")
    PolicyField("Persistent effect", "Approval is saved for the whole sandbox. Every agent learns its active policy for later work.")
    Text("The attempted action is not replayed automatically.", style = Type.small, color = p.text, modifier = Modifier.padding(top = 10.dp))
}

/**
 * Ask why and Open conversation on the reduced page, after the consent. Asking decides nothing. When [opensNew]
 * ([askWhyConversation] finds no conversation of the request's own), Ask why says it opens a new conversation with
 * the agent it asks. While [saving] ([policySaving]) or [closing] both stay where they were, disabled: Ask why where
 * the request could be asked about, so for an approvable scope with a listed agent to ask.
 */
@Composable
internal fun PolicyRequestRoutes(
    request: PolicyRequest,
    agentLabel: (String) -> String,
    asked: Agent?,
    askedWrote: Boolean,
    ask: (agent: String) -> Unit,
    openConversation: (() -> Unit)?,
    saving: Boolean = false,
    closing: Boolean = false,
    opensNew: Boolean = false,
) {
    val p = palette
    val offered = askWhyOffered(request)
    val asking = asked.takeIf { offered || (saving && request.available) }
    val enabled = !saving && !closing
    if (asking != null) {
        Gap(12.dp)
        ActionButton("Ask ${agentLabel(asking.address)} why", enabled = enabled, wrap = true) { if (enabled) ask(asking.address) }
        Text(POLICY_ASK_NOTE, style = Type.small, color = p.textMuted)
        if (enabled && opensNew) Text(policyNewConversationNote(agentLabel(asking.address)), style = Type.small, color = p.textMuted)
        if (enabled && request.agent.isBlank()) {
            val hint = if (askedWrote) "This asks the agent of ${request.sandbox} with the newest message here; you can pick another before sending."
            else "No agent of ${request.sandbox} has a message here yet: this asks the first listed; you can pick another before sending."
            Text(hint, style = Type.small, color = p.textFaint, modifier = Modifier.padding(top = 4.dp))
        }
    } else if (offered && enabled) {
        Gap(12.dp)
        val missing = if (request.agent.isNotBlank()) "To ask ${agentLabel("${request.host}/${request.agent}")} why, this phone needs to list it: it was removed, or its host has not listed it yet."
        else "To ask why, this phone needs to list an agent of ${request.sandbox}."
        Text(missing, style = Type.small, color = p.textFaint)
    }
    if (openConversation != null) {
        Gap(if (asking != null) 4.dp else 12.dp)
        ActionButton("Open conversation", enabled = enabled, wrap = true) { if (enabled) openConversation() }
    }
}

/**
 * Close request on the reduced page, with its explanation, while [request] is pending or failed or this phone is
 * closing it. While a decision is being saved ([policySaving]: the host applying one, or this phone's Approve or Deny
 * in flight), Close request stays, disabled, with [POLICY_SAVING_WAIT] in place of its explanation, and offline how
 * to check the decision.
 */
@Composable
internal fun PolicyCloseControl(request: PolicyRequest, operation: PolicyRequestAction?, live: Boolean, closable: Boolean, close: () -> Unit) {
    val p = palette
    val closing = operation == PolicyRequestAction.Close
    val busy = operation != null || request.state == "applying"
    if (!closing && policySaving(request, operation)) {
        Gap(12.dp)
        ActionButton("Close request", enabled = false, wrap = true) {}
        Text(POLICY_SAVING_WAIT, style = Type.small, color = p.textMuted)
        if (!live) Text("Reconnect to ${request.host} and sync to check the decision.", style = Type.small, color = p.textFaint, modifier = Modifier.padding(top = 4.dp))
    } else if (request.pending || request.state == "failed" || closing) {
        Gap(12.dp)
        val enabled = live && !busy && closable
        ActionButton(if (closing) "Closing request…" else "Close request", enabled = enabled, wrap = true) { if (enabled) close() }
        Text("Closing only removes this request from the Inbox. It does not approve or deny access, undo earlier changes, or resume work.", style = Type.small, color = p.textMuted)
        val unavailable = when {
            !live -> "Reconnect to ${request.host} and sync to respond."
            !closable -> "This host cannot close requests yet."
            else -> null
        }
        unavailable?.let { Text(it, style = Type.small, color = p.textFaint, modifier = Modifier.padding(top = 4.dp)) }
    }
}

/** Denying grants nothing. Only approval requires review of all the consent details. */
@Composable
internal fun PolicyDecisionActions(request: PolicyRequest, enabled: Boolean, reviewed: Boolean, decide: (approve: Boolean) -> Unit) {
    if (request.available) {
        val canApprove = enabled && reviewed
        PrimaryButton(if (request.restart) "Approve & restart" else "Approve", enabled = canApprove,
            modifier = Modifier.semantics { if (!reviewed) stateDescription = POLICY_REVIEW_REQUIRED }) {
            if (canApprove) decide(true)
        }
        if (!reviewed) Text(POLICY_REVIEW_REQUIRED, style = Type.small, color = palette.textMuted)
    }
    ActionButton("Deny", Modifier.fillMaxWidth(), enabled = enabled, wrap = true) { if (enabled) decide(false) }
}

/** A Back control of the reduced page: [label] drawn, "Back" read. */
@Composable
private fun PolicyBack(label: String, tag: String, enabled: Boolean, back: () -> Unit) {
    ActionButton(label, Modifier.clearAndSetSemantics {
        testTag = tag
        contentDescription = "Back"
        role = Role.Button
        if (enabled) onClick { back(); true } else disabled()
    }, enabled = enabled, wrap = true, onClick = { if (enabled) back() })
}

/**
 * The reduced page's header on the bar's surface: Back and the page's name, then [status] (announced politely when
 * it changes), and [error]. [back] is null where Back stands beside the
 * page instead; [statusBar] pads it below the status bar.
 */
@Composable
private fun PolicyPageHeader(back: (() -> Unit)?, status: String, error: String?, backEnabled: Boolean = true, statusBar: Boolean = true) {
    val p = palette
    Column(Modifier.fillMaxWidth().background(p.surface).testTag(PolicyRequestTags.HEADER)
        .then(if (statusBar) Modifier.windowInsetsPadding(WindowInsets.statusBars) else Modifier)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            if (back != null) PolicyBack("‹ Back", PolicyRequestTags.TOP_BACK, backEnabled, back) else Gap(12.dp)
            Text("Policy request", style = Type.name, color = p.text, modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { heading() })
        }
        Column(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(status, style = Type.small, color = p.textMuted,
                modifier = Modifier.testTag(PolicyRequestTags.STATUS).semantics { liveRegion = LiveRegionMode.Polite })
            error?.let { Text(it, style = Type.small, color = p.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
        }
    }
}

/** The reduced page's persistent footer: Back, above the navigation bar. */
@Composable
private fun PolicyPageFooter(back: () -> Unit, insets: WindowInsets, backEnabled: Boolean) {
    Box(Modifier.fillMaxWidth().background(palette.surface).testTag(PolicyRequestTags.FOOTER)
        .windowInsetsPadding(insets.only(WindowInsetsSides.Bottom)).padding(horizontal = 8.dp, vertical = 4.dp)) {
        PolicyBack("Back", PolicyRequestTags.BOTTOM_BACK, backEnabled, back)
    }
}

/** A quiet scroll cue in the viewport's end gutter; it says where the view is, not what was read. */
private fun Modifier.policyScrollCue(scroll: ScrollState, color: Color) = drawWithContent {
    drawContent()
    val extent = scroll.maxValue
    if (extent > 0 && extent < Int.MAX_VALUE && size.height > 0) {
        val thumb = size.height * (size.height / (size.height + extent))
        val top = (size.height - thumb) * (scroll.value.toFloat() / extent)
        drawRect(color, Offset(size.width - 6.dp.toPx(), top), Size(2.dp.toPx(), thumb))
    }
}

/** The slots of [PolicyRequestPage]: two never-placed measuring copies, and the page itself. */
private enum class PolicySlot { Whole, Chrome, Page }

/** The least height the scrolling details keep between the header and the footer; shorter, Back stands beside them. */
private val PolicyLeastDetails = 72.dp

/**
 * The reduced page, top to bottom: [header], [body], [decisions] when given, and [footer] at the bottom.
 *
 * With [decisions], every part is measured at its natural height and nothing scrolls; [decisions] are placed only
 * when that whole column fits, so whenever they are on screen the whole [body] is too, from its start. Without,
 * [body] fills the room between the header and the footer, where it scrolls.
 */
@Composable
private fun PolicyPageColumn(
    header: @Composable () -> Unit,
    body: @Composable () -> Unit,
    decisions: (@Composable () -> Unit)?,
    footer: @Composable () -> Unit,
) {
    val none: @Composable () -> Unit = {}
    Layout(contents = listOf(header, body, decisions ?: none, footer), modifier = Modifier.fillMaxSize()) { (heads, bodies, actions, feet), constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val natural = Constraints(minWidth = width, maxWidth = width)
        val top = heads.map { it.measure(natural) }
        val bottom = feet.map { it.measure(natural) }
        val topHeight = top.sumOf { it.height }
        val bottomHeight = bottom.sumOf { it.height }
        val room = (height - topHeight - bottomHeight).coerceAtLeast(0)
        val fits = decisions != null
        val middle = bodies.map { it.measure(if (fits) natural else Constraints(width, width, room, room)) }
        val placedActions = actions.map { it.measure(natural) }
        // Whatever the page's measuring copy said, decisions go on screen only beside the whole body.
        val whole = fits && topHeight + middle.sumOf { it.height } + placedActions.sumOf { it.height } + bottomHeight <= height
        layout(width, height) {
            var y = 0
            top.forEach { it.place(0, y); y += it.height }
            middle.forEach { it.place(0, y); y += it.height }
            if (whole) placedActions.forEach { it.place(0, y); y += it.height }
            var footerTop = height - bottomHeight
            bottom.forEach { it.place(0, footerTop); footerTop += it.height }
        }
    }
}

/** Track the unbroken prefix of consent displayed in the actual clipped viewport, excluding links and actions. */
private class ConsentViewportReview {
    private var size = IntSize.Zero
    private var through = 0f
    var complete by mutableStateOf(false)
        private set

    fun observe(coordinates: LayoutCoordinates) {
        if (complete) return
        if (coordinates.size != size) {
            size = coordinates.size
            through = 0f
        }
        val visible = coordinates.boundsInRoot()
        if (visible.isEmpty || visible.width < size.width) return
        val top = coordinates.positionInRoot().y
        if (visible.top - top <= through) {
            through = maxOf(through, visible.bottom - top)
            complete = through >= size.height
        }
    }
}

/**
 * Keep the unscrolled layout when everything fits. Otherwise put the same stacked actions at the end of the
 * scrolling body. The measuring copy never contributes to review, nor does scrolling while disconnected.
 */
@Composable
internal fun PolicyRequestPage(
    back: () -> Unit,
    insets: WindowInsets = WindowInsets.navigationBars,
    consentKey: Any? = null,
    status: String,
    error: String? = null,
    backEnabled: Boolean = true,
    decidable: Boolean = false,
    decisions: (@Composable ColumnScope.(reviewed: Boolean) -> Unit)? = null,
    after: (@Composable ColumnScope.() -> Unit)? = null,
    details: @Composable ColumnScope.() -> Unit,
) = key(consentKey) {
    // Start at the top after a consent change or activity recreation.
    val scroll = remember { ScrollState(0) }
    val p = palette
    val sides = WindowInsets.safeDrawing.union(insets).only(WindowInsetsSides.Horizontal)
    val bars = WindowInsets.statusBars.union(insets.only(WindowInsetsSides.Bottom))
    val cue = p.textMuted
    val content: @Composable ColumnScope.(Modifier) -> Unit = { review ->
        Column(Modifier.fillMaxWidth().then(review).testTag(PolicyRequestTags.DETAILS).padding(start = 20.dp, end = 20.dp, top = 16.dp), content = details)
        if (after != null) Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.SUPPLEMENTAL)
            .padding(start = 20.dp, end = 20.dp, bottom = 12.dp), content = after)
    }
    val actions: @Composable (Boolean) -> Unit = { reviewed ->
        if (decisions != null) Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.DECISIONS).padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) { decisions(reviewed) }
    }
    SubcomposeLayout(Modifier.fillMaxSize().background(p.bg).windowInsetsPadding(sides)) { constraints ->
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val natural = Constraints(minWidth = width, maxWidth = width)
        // A copy measured, never placed, and out of the tree accessibility services read.
        fun measured(slot: PolicySlot, copy: @Composable ColumnScope.() -> Unit) = subcompose(slot) {
            Column(Modifier.fillMaxWidth().clearAndSetSemantics { hideFromAccessibility() }, content = copy)
        }.sumOf { it.measure(natural).height }
        val answerable = decidable && decisions != null
        val fits = answerable && measured(PolicySlot.Whole) {
            PolicyPageHeader(back, status, error, backEnabled = backEnabled)
            Column(Modifier.fillMaxWidth()) { content(Modifier) }
            actions(true)
            PolicyPageFooter(back, insets, backEnabled)
        } <= height
        val beside = !fits && height - measured(PolicySlot.Chrome) {
            PolicyPageHeader(back, status, error, backEnabled = backEnabled)
            PolicyPageFooter(back, insets, backEnabled)
        } < PolicyLeastDetails.roundToPx()
        val page = subcompose(PolicySlot.Page) {
            val review = remember(answerable, fits, beside, LocalDensity.current) { ConsentViewportReview() }
            val scrollingBody: @Composable ColumnScope.() -> Unit = {
                content(if (answerable) Modifier.onGloballyPositioned(review::observe) else Modifier)
                if (answerable) actions(review.complete)
            }
            if (beside) {
                Row(Modifier.fillMaxSize().windowInsetsPadding(bars)) {
                    Box(Modifier.padding(top = 4.dp)) { PolicyBack("‹ Back", PolicyRequestTags.TOP_BACK, backEnabled, back) }
                    Column(Modifier.weight(1f).fillMaxHeight().testTag(PolicyRequestTags.PAGE).policyScrollCue(scroll, cue).verticalScroll(scroll)) {
                        PolicyPageHeader(null, status, error, statusBar = false)
                        scrollingBody()
                    }
                }
            } else {
                PolicyPageColumn(
                    header = { PolicyPageHeader(back, status, error, backEnabled = backEnabled) },
                    body = {
                        Column(Modifier.fillMaxWidth().testTag(PolicyRequestTags.PAGE)
                            .then(if (fits) Modifier else Modifier.policyScrollCue(scroll, cue).verticalScroll(scroll))) {
                            if (fits) content(Modifier) else scrollingBody()
                        }
                    },
                    decisions = if (fits) ({ actions(true) }) else null,
                    footer = { PolicyPageFooter(back, insets, backEnabled) },
                )
            }
        }.map { it.measure(Constraints.fixed(width, height)) }
        layout(width, height) { page.forEach { it.place(0, 0) } }
    }
}
