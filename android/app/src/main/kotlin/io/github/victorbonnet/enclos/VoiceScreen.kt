package io.github.victorbonnet.enclos

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.victorbonnet.enclos.ui.Gap
import io.github.victorbonnet.enclos.ui.Glyph
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.Markdown
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.WorkingWave
import io.github.victorbonnet.enclos.ui.palette

/** What the voice view says of each phase, and what its centre control is called. */
internal fun voicePhaseLabel(state: VoiceState): String = when {
    state.paused -> "Paused while another app uses the audio"
    state.phase == VoicePhase.Listening -> "Listening"
    state.phase == VoicePhase.Hearing -> "Hearing you"
    state.phase == VoicePhase.Working -> "Working"
    else -> "Speaking · tap or speak to interrupt"
}

/**
 * Voice mode's view, in place of the conversation's while it is on: who
 * the person talks with, where the exchange is, what was heard and what
 * the agent answered, large, and Stop. Nothing on it has to be read or
 * touched: each change is also a sound ([VoiceCue]) or the reply itself.
 * It keeps the screen on while it shows; voice mode goes on without it.
 * When voice mode ends, however it ends, the view gives way to the
 * conversation, where everything said is.
 */
@Composable
fun VoiceScreen(model: AppModel, id: String, back: () -> Unit) {
    val active = model.voice.active?.takeIf { it.id == id }
    val conversation = active?.let { key -> model.conversations.firstOrNull { it.host == key.host && it.id == key.id } }
    // Ended (Stop, the notification, the person saying so), or never started on this screen: its conversation.
    LaunchedEffect(conversation == null) { if (conversation == null) back() }
    if (conversation == null) return
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    VoiceView(model.agentLabel("${conversation.host}/${conversation.agent}"), model.voice.state, onTap = model.voice::tapped, onStop = back)
}

/** The voice view's content, apart from the model. */
@Composable
internal fun VoiceView(agent: String, state: VoiceState, onTap: () -> Unit, onStop: () -> Unit) {
    val p = palette
    val phase = voicePhaseLabel(state)
    val speaking = state.phase == VoicePhase.Speaking && !state.paused
    Column(
        Modifier.fillMaxSize().background(p.bg).windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 20.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Voice mode", style = Type.code, color = p.textFaint)
        Text(agent, style = Type.heading, color = p.text, maxLines = 1, modifier = Modifier.semantics { heading() })
        Gap(20.dp)
        // The centre control: where the exchange is, and, while the agent speaks, a tap interrupts it.
        Box(
            Modifier.size(168.dp).clip(RoundedCornerShape(28.dp))
                .background(if (speaking) p.buttonBg else p.surface)
                .border(2.dp, if (state.phase == VoicePhase.Hearing) p.accent else p.lineStrong, RoundedCornerShape(28.dp))
                .clickable(enabled = speaking, onClickLabel = "Interrupt the reply", role = Role.Button, onClick = onTap)
                .semantics { contentDescription = phase; liveRegion = LiveRegionMode.Polite },
            contentAlignment = Alignment.Center,
        ) {
            when {
                state.paused -> Glyph(Glyphs.clock, p.textFaint, size = 56.dp)
                state.phase == VoicePhase.Working -> WorkingWave(square = 14.dp, lift = 10.dp)
                speaking -> Glyph(Glyphs.stop, p.buttonText, size = 56.dp)
                else -> Glyph(Glyphs.mic, if (state.phase == VoicePhase.Hearing) p.accent else p.textMuted, size = 64.dp)
            }
        }
        Gap(12.dp)
        Text(phase, style = Type.label, color = if (state.phase == VoicePhase.Hearing) p.accent else p.textMuted, textAlign = TextAlign.Center)
        Gap(16.dp)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (state.waiting) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, p.accent, RoundedCornerShape(12.dp)).padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Glyph(Glyphs.inbox, p.accent)
                Text("Waiting for you on screen: a question or an approval, answered in the conversation.", style = Type.small, color = p.text)
            }
            state.problem?.let { Text(it, style = Type.small, color = p.textMuted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            state.heard?.let { said ->
                Column {
                    Text("You said", style = Type.code, color = p.textFaint)
                    Text(said, style = Large, color = p.textMuted)
                }
            }
            state.reply?.let { reply ->
                Column {
                    Text(agent, style = Type.code, color = p.textFaint)
                    // Its words, without the marks of its markdown: read at a glance, not studied.
                    Text(Markdown.plain(reply), style = Large.copy(fontWeight = FontWeight.Medium), color = p.text)
                }
            }
            if (state.heard == null && state.reply == null) {
                Text(
                    "Speak when you want: a pause sends your turn. Say \"stop\" on its own to end. " +
                        "Your voice goes to this agent's runtime and the speech service it is set up with.",
                    style = Type.small, color = p.textFaint, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Gap(12.dp)
        Box(
            Modifier.fillMaxWidth().height(72.dp).clip(RoundedCornerShape(16.dp)).background(p.buttonBg)
                .clickable(onClickLabel = "End voice mode", role = Role.Button, onClick = onStop),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Glyph(Glyphs.stop, p.buttonText)
                Text("Stop", style = Type.heading, color = p.buttonText)
            }
        }
    }
}

/** What was heard and what was answered: large enough for a glance. */
private val Large = Type.body.copy(fontSize = 22.sp, lineHeight = 30.sp)
