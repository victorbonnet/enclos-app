package io.github.victorbonnet.enclos

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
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
import io.github.victorbonnet.enclos.ui.animationsOff
import io.github.victorbonnet.enclos.ui.palette
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** What the voice view says of each phase, and what its centre is called. */
internal fun voicePhaseLabel(state: VoiceState, muted: Boolean = false): String = when {
    state.paused -> "Paused while another app uses the audio"
    state.phase == VoicePhase.Speaking -> "Speaking · tap to interrupt"
    state.phase == VoicePhase.Working -> "Thinking"
    muted -> "Microphone off"
    state.phase == VoicePhase.Hearing -> "Hearing you"
    state.catchingUp -> "Listening · catch-up on its way"
    else -> "Listening"
}

/**
 * Voice mode's view, in place of the conversation's while it is on: one
 * shape in the middle that moves with what is happening (the person's
 * voice as the microphone hears it, the agent thinking, the agent
 * speaking), a line saying which, what was heard and answered under it,
 * and two round buttons: the microphone, off or on, and the end. Nothing
 * on it has to be read or touched: each change is also a sound
 * ([VoiceCue]) or the reply itself. It keeps the screen on while it shows;
 * voice mode goes on without it. When voice mode ends, however it ends,
 * the view gives way to the conversation, where everything said is.
 */
@Composable
fun VoiceScreen(model: AppModel, id: String, back: () -> Unit) {
    val active = model.voice.active?.takeIf { it.id == id }
    val conversation = active?.let { key -> model.conversations.firstOrNull { it.host == key.host && it.id == key.id } }
    // Ended (the end button, the notification, the person saying so), or never started on this screen: its conversation.
    LaunchedEffect(conversation == null) { if (conversation == null) back() }
    if (conversation == null) return
    val view = LocalView.current
    DisposableEffect(view) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    VoiceView(
        model.agentLabel("${conversation.host}/${conversation.agent}"), model.voice.state,
        onTap = model.voice::tapped, onStop = back,
        muted = model.voice.muted, onMute = { model.voice.mute(!model.voice.muted) }, level = { model.voice.level },
        silent = { model.voice.silent }, hearing = { if (BuildConfig.DEBUG) model.voice.hearing else null },
    )
}

/** The voice view's content, apart from the model. [level] is how loud the microphone hears now, from 0 to 1. */
@Composable
internal fun VoiceView(
    agent: String, state: VoiceState, onTap: () -> Unit, onStop: () -> Unit,
    muted: Boolean = false, onMute: () -> Unit = {}, level: () -> Float = { 0f },
    silent: () -> Boolean = { false }, hearing: () -> String? = { null },
) {
    val p = palette
    // Read twice a second: the capture's thread keeps them, not the screen's state.
    var noSound by remember { mutableStateOf(silent()) }
    var numbers by remember { mutableStateOf(hearing()) }
    LaunchedEffect(Unit) {
        while (true) {
            noSound = silent()
            numbers = hearing()
            delay(500)
        }
    }
    val phase = voicePhaseLabel(state, muted)
    val speaking = state.phase == VoicePhase.Speaking && !state.paused
    Column(
        // Clear of the status bar, a camera cutout and the navigation bar.
        Modifier.fillMaxSize().background(p.bg).windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Gap(12.dp)
        Text(agent, style = Type.heading, color = p.text, maxLines = 1, modifier = Modifier.semantics { heading() })
        Text("Voice mode", style = Type.code, color = p.textFaint)
        Box(Modifier.weight(1.1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            VoiceOrb(
                state, muted, level,
                Modifier.size(260.dp).clip(CircleShape)
                    .clickable(enabled = speaking, onClickLabel = "Interrupt the reply", role = Role.Button, onClick = onTap)
                    .semantics { contentDescription = phase; liveRegion = LiveRegionMode.Polite },
            )
        }
        Text(phase, style = Type.label, color = if (state.phase == VoicePhase.Hearing && !muted) p.accent else p.textMuted, textAlign = TextAlign.Center, modifier = Modifier.clearAndSetSemantics { })
        // A test build says what the microphone hears: a phone that hears nobody is told from a threshold set wrong.
        numbers?.let { Text(it, style = Type.code, color = p.textFaint, textAlign = TextAlign.Center, modifier = Modifier.clearAndSetSemantics { }) }
        Gap(16.dp)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.waiting) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).border(1.dp, p.accent, RoundedCornerShape(12.dp)).padding(12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Glyph(Glyphs.inbox, p.accent)
                Text("Waiting for you on screen: a question or an approval, answered in the conversation.", style = Type.small, color = p.text)
            }
            if (noSound && !muted && !state.paused) Text(
                "The phone gives this app no sound from the microphone. Check that microphone access is on in the phone's quick settings, and that no other app is recording.",
                style = Type.small, color = p.text, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            state.problem?.let { Text(it, style = Type.small, color = p.textMuted, textAlign = TextAlign.Center, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }) }
            state.heard?.let { said -> Text(said, style = Caption, color = p.textMuted, textAlign = TextAlign.Center) }
            // Its words, without the marks of its markdown: read at a glance, not studied.
            state.reply?.let { reply -> Text(Markdown.plain(reply), style = Caption.copy(fontWeight = FontWeight.Medium), color = p.text, textAlign = TextAlign.Center) }
            if (state.heard == null && state.reply == null && state.problem == null && !muted) {
                Text(
                    "Speak when you want: a pause sends your turn. Say \"stop\" on its own to end. " +
                        "Your voice goes to this agent's runtime and the speech service it is set up with.",
                    style = Type.small, color = p.textFaint, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        Gap(12.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(40.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundControl(
                if (muted) Glyphs.micOff else Glyphs.mic, if (muted) "Turn the microphone on" else "Turn the microphone off",
                fill = if (muted) p.text else p.surface, tint = if (muted) p.bg else p.text, line = if (muted) p.text else p.lineStrong, onClick = onMute,
            )
            RoundControl(Glyphs.clear, "End voice mode", fill = p.buttonBg, tint = p.buttonText, line = p.buttonBg, onClick = onStop)
        }
        Gap(20.dp)
    }
}

/** One of the two round buttons under the voice view. */
@Composable
private fun RoundControl(icon: ImageVector, label: String, fill: Color, tint: Color, line: Color, onClick: () -> Unit) {
    Box(
        Modifier.size(72.dp).clip(CircleShape).background(fill).border(1.dp, line, CircleShape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) { Glyph(icon, tint, size = 28.dp) }
}

/**
 * The shape in the middle: a disc with two soft rings around it. Listening,
 * it rests and swells with the person's voice as the microphone hears it
 * ([level]); hearing a turn, it takes the accent colour; while the agent
 * thinks, three dots turn inside it; while the agent speaks, it is filled
 * and beats. With animations off in the phone's settings it only changes
 * colour.
 */
@Composable
private fun VoiceOrb(state: VoiceState, muted: Boolean, level: () -> Float, modifier: Modifier = Modifier) {
    val p = palette
    val still = animationsOff()
    val off = state.paused || (muted && state.phase != VoicePhase.Speaking && state.phase != VoicePhase.Working)
    // The time, in seconds, and the level followed without jumps: up fast, down slowly.
    var time by remember { mutableFloatStateOf(0f) }
    var heard by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        val start = withFrameNanos { it }
        while (true) withFrameNanos { now ->
            time = (now - start) / 1e9f
            val to = level()
            heard += (to - heard) * if (to > heard) 0.5f else 0.12f
        }
    }
    val phase = state.phase
    Canvas(modifier) {
        val centre = center
        val full = size.minDimension / 2
        val breath = if (still) 0f else (sin(time * 2 * PI / 4.0).toFloat() + 1) / 2
        val voice = if (still || off) 0f else heard
        val beat = if (still) 0f else ((sin(time * 2 * PI / 0.9).toFloat() + sin(time * 2 * PI / 0.37).toFloat()) / 4 + 0.5f)
        val (core, swell) = when {
            off -> p.lineStrong to 0f
            phase == VoicePhase.Speaking -> p.buttonBg to beat * 0.9f
            phase == VoicePhase.Working -> p.buttonBg to breath * 0.25f
            phase == VoicePhase.Hearing -> p.accent to (0.25f + voice)
            else -> p.buttonBg to (breath * 0.12f + voice)
        }
        val base = full * 0.56f
        val r = base * (1f + 0.16f * swell.coerceIn(0f, 1f))
        // Two rings that follow the disc, further out as it swells.
        drawCircle(core.copy(alpha = 0.08f), radius = (r + full * (0.20f + 0.22f * swell.coerceIn(0f, 1f))).coerceAtMost(full), center = centre)
        drawCircle(core.copy(alpha = 0.14f), radius = (r + full * (0.09f + 0.12f * swell.coerceIn(0f, 1f))).coerceAtMost(full), center = centre)
        drawCircle(core, radius = r, center = centre)
        if (phase == VoicePhase.Working && !off) {
            // Three dots turning: the agent is at work.
            val orbit = base * 0.42f
            repeat(3) { i ->
                val a = (if (still) 0f else time * 2.4f) + i * (2 * PI / 3).toFloat()
                drawCircle(p.buttonText, radius = base * 0.085f, center = centre + androidx.compose.ui.geometry.Offset(kotlin.math.cos(a) * orbit, sin(a) * orbit))
            }
        }
    }
}

/** What was heard and what was answered: large enough for a glance. */
private val Caption = Type.body.copy(fontSize = 20.sp, lineHeight = 28.sp)
