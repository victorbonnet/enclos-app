package io.github.victorbonnet.enclos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*

/** The sheet's header line for a held task: its agent and, when another agent does the work, whose task it is. */
internal fun heldTaskHeader(agentLabel: String, card: HeldTask): String =
    card.assignee?.let { "$agentLabel · $it's task" } ?: agentLabel

/** What the sheet says is blocked: the agent's words, else the runtime's reason, in full. */
internal fun heldTaskBlocked(card: HeldTask): String = card.ask?.blocked?.takeIf { it.isNotBlank() } ?: card.reason

/** What a card no agent wrote says its one button does. */
internal const val HELD_NO_QUESTION = "The agent has not given you a question yet."
internal const val ASK_AGENT = "Ask the agent to look into this"
internal const val ASK_AGENT_HINT = "Sends a message and marks this task answered. It does not resume the task."

/**
 * A held task in a Needs you sheet, from a bridge that takes the person's answer (enclos ADR
 * 0073), laid out so the person decides without opening anything: the decision, what is blocked
 * in full, then the answers. Each choice of the agent's ask is one tap: the recommended one first,
 * filled and marked, the others outlined. A typed answer is folded behind **Answer in your own
 * words** (open at once when the ask has no choices, or text is kept). The client keeps the typed
 * text for this exact card and connection ([HeldTaskClient.draftFor]); text typed before
 * the request or the connection changed shows apart, read-only, to be used or discarded
 * ([HeldTaskClient.earlier]). A card no agent wrote
 * shows the runtime's title and its whole reason, and offers **Ask the agent to look into this** and,
 * where the runtime allows it, Resume. **Details** folds the rest: the task's id and title, the
 * runtime's reason unless it is shown above, then [details] (View task, View
 * conversation, Open task board, Dismiss reminder). A tap sends one `held_task.answer` at the
 * card's revision and waits for its result; nothing is sent again on its own. An answered card
 * says what the person answered.
 */
@Composable
fun HeldTaskAnswerPanel(
    client: HeldTaskClient,
    card: HeldTask,
    /** When the host's source last observed this hold, if it says (a quiet snapshot item's `observed_at`). */
    lastChecked: Long? = null,
    now: Long = System.currentTimeMillis() / 1000,
    /** The matching cached snapshot last reported this as a person-directed hold. */
    lastKnownPerson: Boolean = false,
    showQuietReason: Boolean = true,
    showTaskTitle: Boolean = true,
    /** Actions shown above Details, in view: those of a hold the person can neither answer nor resume. */
    actions: (@Composable ColumnScope.() -> Unit)? = null,
    attachmentStates: Map<AttachmentKey, FileState> = emptyMap(),
    canFetchAttachments: Boolean = false,
    fetchAttachment: (Attachment, Boolean) -> Unit = { _, _ -> },
    details: @Composable ColumnScope.() -> Unit,
) {
    val p = palette
    var open by rememberSaveable(card.host, card.agent, card.task) { mutableStateOf(false) }
    // The typed text lives in the client, which keeps it on the phone: never in saved state.
    val draft = client.draftFor(card)
    var writing by rememberSaveable(card.host, card.agent, card.task) { mutableStateOf(false) }
    val ask = card.ask
    val offline = card.state == HeldTaskState.Held && !client.live(card.host)
    val showingCachedAnswers = offline && lastKnownPerson && client.answersOn(card.host)
    val answering = client.offersAnswer(card) || showingCachedAnswers
    val unavailable = client.answerUnavailable(card)
    val enabled = answering && !offline && unavailable == null
    // Text typed before this request or connection changed: reviewed before it is reused.
    val kept = if (answering) client.earlier(card) else null
    val sending = client.sendingAnswer(card)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (offline) {
            RequestNotice(
                lastChecked?.let { "Last known state · checked ${Times.ago(it, now)}" } ?: "Last known state",
                "Live answers are disabled until ${card.host} reconnects; nothing is queued.",
                emphasized = true,
            )
        }
        if (client.notSaved(card)) Text(HELD_NOT_SAVED, style = Type.small, color = p.text)
        // The agent wrote the decision and what is blocked; a card no agent wrote shows the runtime's title and reason.
        if (ask != null || showTaskTitle) {
            SelectionContainer { Text(ask?.decision ?: card.title, style = Type.heading, color = p.text) }
        }
        if (card.state == HeldTaskState.Answered) {
            Text(answeredLine(card), style = Type.body, color = p.text)
        } else {
            val noQuestion = client.showsNoQuestion(card)
            if (noQuestion) Text(HELD_NO_QUESTION, style = Type.body, color = p.text)
            // Everything the person needs to decide, never cut: what is blocked is at most 400
            // characters, the runtime's reason at most 1,000.
            val blocked = heldTaskBlocked(card)
            SelectionContainer {
                Text(
                    when {
                        sending -> "Last known blocker before send: $blocked"
                        offline -> "Last known blocker: $blocked Current host state may have changed while offline."
                        else -> blocked
                    },
                    style = if (noQuestion) Type.small else Type.body,
                    color = if (noQuestion) p.textMuted else p.text,
                )
            }
            if (card.state == HeldTaskState.Held && ask != null && ask.attachments.isNotEmpty()) {
                key(card.key, card.revision, ask) {
                    HeldQuestionAttachments(
                        card.host, ask.attachments, attachmentStates, offline, canFetchAttachments, fetchAttachment,
                    )
                }
            }
            if (sending) {
                RequestNotice("Waiting for ${card.host}", "Your answer is in flight to ${card.host}. Actions are paused until ${card.host} responds.")
            }
            if (answering) {
                if (ask != null) {
                    ask.shown().forEach { (index, label) ->
                        HeldChoiceButton(label, recommended = index == ask.recommended, enabled = enabled) {
                            client.answer(card, HeldTaskAnswer.Choice(index))
                        }
                    }
                } else {
                    PrimaryButton(ASK_AGENT, enabled = enabled) { client.answer(card, HeldTaskAnswer.Agent) }
                    Text(ASK_AGENT_HINT, style = Type.small, color = p.textMuted)
                }
                if (ask == null && client.offersResume(card)) {
                    RequestSecondaryButton("Resume task", enabled = client.canResume(card)) { client.resume(card) }
                }
                if (writing || draft.isNotEmpty() || kept != null || ask?.choices?.isEmpty() == true) {
                    kept?.let {
                        Text(
                            when (it.why) {
                                HeldTaskEarlierReason.RequestChanged -> "This request changed. Your earlier text has not been added to it."
                                HeldTaskEarlierReason.ConnectionChanged -> "The connection changed. Review this request before reusing your earlier text."
                            },
                            style = Type.small, color = p.text,
                        )
                    }
                    FormField(
                        draft, { client.edit(card, it) },
                        label = "Your answer",
                        placeholder = "Write your answer",
                        enabled = enabled,
                        singleLine = false,
                        minLines = 2,
                        keyboardOptions = MessageKeyboard,
                    )
                    val typed = heldAnswerText(draft)
                    if (draft.isNotBlank() && typed == null) {
                        Text("Remove tabs or hidden characters, or shorten the answer, to send it.", style = Type.small, color = p.textMuted)
                    }
                    if (draft.isNotEmpty()) {
                        // "Not sent." only before any send of this text: after one, the notes say it may have arrived.
                        Text(
                            if (client.draftAttempted(card)) "Kept on this phone." else "Not sent. Kept on this phone.",
                            style = Type.small, color = p.textMuted,
                        )
                    }
                    RequestSecondaryButton("Send", enabled = enabled && typed != null) {
                        typed?.let { client.answer(card, HeldTaskAnswer.Text(it)) }
                    }
                    kept?.let {
                        Text("Earlier text · read-only", style = Type.small, color = p.textMuted)
                        if (it.mayNotHaveArrived) Text(
                            "This answer may not have arrived: the app closed before ${card.host} confirmed it. It was not sent again.",
                            style = Type.small, color = p.text,
                        )
                        SelectionContainer {
                            Text(
                                it.text, style = Type.message, color = p.text,
                                modifier = Modifier.fillMaxWidth().clip(Shapes.control).background(p.surface)
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                        Text(
                            "Review the current decision, blocker and choices first. Using earlier text fills Your answer; it does not send it.",
                            style = Type.small, color = p.textMuted,
                        )
                        RequestSecondaryButton("Use text in Your answer", enabled = client.canAnswer(card) && draft.isEmpty()) {
                            client.useEarlier(card)
                        }
                        RequestSecondaryButton("Discard earlier text") { client.discardEarlier(card) }
                    }
                } else {
                    // The only way to type an answer: a full 48dp target that wraps at large text.
                    ActionButton("Answer in your own words", Modifier.fillMaxWidth(), enabled = !sending, wrap = true) { writing = true }
                }
                // The framed notices explain in-flight and cached snapshot controls.
                if (!sending && !showingCachedAnswers && unavailable != null &&
                    (showQuietReason || unavailable != client.quietReason(card))
                ) {
                    Text(unavailable, style = Type.small, color = p.textMuted)
                }
            } else {
                Text(client.status(card), style = Type.small, color = p.textMuted)
                // A quiet snapshot hold: why nothing can be sent from here (ownership, freshness, source).
                if (showQuietReason && card.state == HeldTaskState.Held) client.quietReason(card)?.let { Text(it, style = Type.small, color = p.textMuted) }
            }
        }
        client.notes[card.key]?.let { Text(it, style = Type.small, color = p.textMuted) }
        actions?.invoke(this)
        TextLink(if (open) "Hide details" else "Details") { open = !open }
        if (open) {
            Text("Task ${card.task}", style = Type.small, color = p.textMuted)
            SelectionContainer { Text(card.title, style = Type.name, color = p.text) }
            // Unless it is shown above already: on a held card no agent wrote, or whose ask says nothing is blocked.
            if (card.state == HeldTaskState.Answered || heldTaskBlocked(card) != card.reason) {
                SelectionContainer { Text(card.reason, style = Type.small, color = p.text) }
            }
            // A card the agent wrote keeps Resume here, where the runtime allows it.
            if (ask != null && client.offersResume(card) && card.state == HeldTaskState.Held) {
                RequestSecondaryButton("Resume task", enabled = client.canResume(card)) { client.resume(card) }
                client.unavailable(card)?.let { Text(it, style = Type.small, color = p.textMuted) }
            }
            details()
        }
    }
}

/**
 * One choice of the agent's ask, one tap: the whole line wraps. The recommended one is filled
 * like the app's primary button and says so; the others are outlined.
 */
@Composable
private fun HeldChoiceButton(label: String, recommended: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val p = palette
    val text = when {
        !enabled -> p.textFaint
        recommended -> p.buttonText
        else -> p.text
    }
    Column(
        Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).clip(Shapes.control)
            .then(
                if (recommended) Modifier.background(if (enabled) p.buttonBg else p.surface)
                // Approved design (#392): an enabled outline in `textFaint` clears 3:1 on both themes.
                else Modifier.border(1.dp, if (enabled) p.textFaint else p.line, Shapes.control),
            )
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (recommended) Text("Recommended", style = Type.small, color = text)
        Text(label, style = Type.label, color = text)
    }
}
