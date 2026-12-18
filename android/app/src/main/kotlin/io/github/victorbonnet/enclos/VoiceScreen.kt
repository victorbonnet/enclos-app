package io.github.victorbonnet.enclos

import android.app.Activity
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.core.view.WindowCompat
import io.github.victorbonnet.enclos.ui.AgentInitial
import io.github.victorbonnet.enclos.ui.Gap
import io.github.victorbonnet.enclos.ui.Glyph
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.animationsOff
import io.github.victorbonnet.enclos.ui.palette
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sin

/** What a screen reader says of each phase; the view shows it by movement alone. */
internal fun voicePhaseLabel(state: VoiceState, muted: Boolean = false, calling: Boolean = true): String = when {
    state.paused -> "On hold while another app uses the audio"
    state.phase == VoicePhase.Speaking -> "Speaking"
    state.phase == VoicePhase.Working -> "Thinking"
    muted -> "Microphone off"
    state.phase == VoicePhase.Hearing -> "Hearing you"
    state.catchingUp -> if (calling) "Calling. You can speak already" else "Thinking. You can speak already"
    else -> "Listening"
}

/** How long a call has lasted, as a phone shows it. */
internal fun callLength(seconds: Long): String {
    val s = seconds.coerceAtLeast(0)
    val minutes = "%02d:%02d".format(java.util.Locale.ROOT, s / 60 % 60, s % 60)
    return if (s < 3600) minutes else "${s / 3600}:$minutes"
}

/**
 * Voice mode's view: a call with the agent. Its picture inside the Home
 * base corners, its name, how long the call has lasted, a light that moves
 * with whoever speaks, and the controls of a call. What is said is heard,
 * not written here: the words are kept with the voice conversation. Leaving
 * the view ([back]) leaves the call on, under [CallBar]; ending it ends it.
 * It keeps the screen on while it shows.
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
        // The call is dark in both themes: the system's bars are light on it.
        val bars = (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view) }
        val status = bars?.isAppearanceLightStatusBars
        val navigation = bars?.isAppearanceLightNavigationBars
        bars?.isAppearanceLightStatusBars = false
        bars?.isAppearanceLightNavigationBars = false
        onDispose {
            view.keepScreenOn = false
            if (status != null) bars.isAppearanceLightStatusBars = status
            if (navigation != null) bars.isAppearanceLightNavigationBars = navigation
        }
    }
    // Where the person's voice goes is said during their first call on this phone, then never again.
    val context = LocalContext.current
    val first = remember {
        val prefs = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
        !prefs.getBoolean("told", false).also { told -> if (!told) prefs.edit { putBoolean("told", true) } }
    }
    VoiceView(
        model.agentLabel("${conversation.host}/${conversation.agent}"), model.voice.state,
        photo = PhotoKey(conversation.host, conversation.agent),
        onInterrupt = model.voice::tapped, onStop = model.voice::stop, onLeave = back,
        muted = model.voice.muted, onMute = { model.voice.mute(!model.voice.muted) }, level = { model.voice.level },
        silent = { model.voice.silent }, seconds = { model.voice.seconds }, first = first,
        output = { model.voice.output }, onOutput = model.voice::switchOutput,
    )
}

/**
 * The call's content, apart from the model. [level] is how loud the
 * microphone hears now, from 0 to 1; [seconds] how long the agent has been
 * on the line, none while it has not answered.
 */
@Composable
internal fun VoiceView(
    agent: String, state: VoiceState, onInterrupt: () -> Unit, onStop: () -> Unit, photo: PhotoKey? = null,
    muted: Boolean = false, onMute: () -> Unit = {}, level: () -> Float = { 0f },
    silent: () -> Boolean = { false }, seconds: () -> Long? = { null }, first: Boolean = false,
    output: () -> VoiceOutput = { VoiceOutput.Speaker }, onOutput: () -> Unit = {}, onLeave: () -> Unit = {},
) {
    val p = palette
    var noSound by remember { mutableStateOf(false) }
    var length by remember { mutableStateOf(seconds()) }
    var route by remember { mutableStateOf(output()) }
    LaunchedEffect(Unit) {
        while (true) {
            noSound = silent()
            route = output()
            length = seconds()
            delay(250)
        }
    }
    val speaking = state.phase == VoicePhase.Speaking && !state.paused
    val phase = voicePhaseLabel(state, muted, calling = length == null)
    val motion = callMotion(level)
    val off = state.paused || (muted && state.phase != VoicePhase.Speaking && state.phase != VoicePhase.Working)
    Box(Modifier.fillMaxSize().background(p.panelDeep)) {
        Aurora(state.phase, off, motion, Modifier.fillMaxSize())
        Column(
            // Clear of the status bar, a camera cutout and the navigation bar.
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier.padding(top = 12.dp).size(48.dp).clip(CircleShape).background(p.panelText.copy(alpha = 0.14f))
                        .clickable(onClickLabel = "Back to the app, the call goes on", role = Role.Button, onClick = onLeave)
                        .semantics { contentDescription = "Minimise the call" },
                    contentAlignment = Alignment.Center,
                ) { Glyph(Glyphs.minimise, p.panelText) }
                Caller(
                    agent, photo, state, off, calling = length == null, motion,
                    Modifier.align(Alignment.TopCenter).semantics { contentDescription = phase; liveRegion = LiveRegionMode.Polite },
                )
            }
            Text(
                agent, style = Type.heading, color = p.panelText,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() },
            )
            Gap(28.dp)
            Text(
                when {
                    state.paused -> "On hold"
                    else -> length?.let(::callLength) ?: "Calling…"
                },
                style = Type.titleLarge.copy(fontFeatureSettings = "tnum"), color = p.panelText,
            )
            // The light is the reply: a tap on it cuts the agent short.
            Box(
                Modifier.weight(1f).fillMaxWidth().clickable(
                    interactionSource = null, indication = null, enabled = speaking,
                    onClickLabel = "Interrupt the agent", onClick = onInterrupt,
                ),
            )
            // Only what the person must act on is written: something waits for them, or the call does not work.
            Box(Modifier.fillMaxWidth().defaultMinSize(minHeight = 64.dp), contentAlignment = Alignment.Center) {
                val notice = when {
                    noSound && !muted && !state.paused -> "No sound from the microphone. Check the phone's microphone access."
                    state.problem != null -> state.problem
                    state.waiting -> WAITING
                    state.silent -> SILENT
                    first && length == null -> "Your voice goes to this agent's speech service"
                    else -> null
                }
                if (notice != null) Text(
                    notice, style = Type.small, color = p.panelText, textAlign = TextAlign.Center, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 420.dp).clip(Shapes.bubble).background(p.panelDeep.copy(alpha = 0.55f))
                        .then(if (notice == WAITING || notice == SILENT) Modifier.clickable(onClickLabel = "Open the chat, the call goes on", onClick = onLeave) else Modifier)
                        .padding(horizontal = 16.dp, vertical = 10.dp).semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Gap(24.dp)
            Row(
                Modifier.widthIn(max = 400.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top,
            ) {
                val quiet = p.panelText.copy(alpha = 0.16f)
                // Speaking over the reply interrupts it in headphones, not on the speaker: there, a button does.
                if (route == VoiceOutput.Speaker) CallControl(Glyphs.stop, "Interrupt", quiet, p.panelText, enabled = speaking, onClick = onInterrupt)
                else CallControl(
                    if (route == VoiceOutput.SpeakerChosen) Glyphs.speaker else if (route == VoiceOutput.Bluetooth) Glyphs.bluetooth else Glyphs.headphones,
                    if (route == VoiceOutput.SpeakerChosen) "Speaker" else if (route == VoiceOutput.Bluetooth) "Bluetooth" else "Headphones",
                    p.panelText, p.panelDeep, action = "Change where the agent is heard", onClick = { onOutput(); route = output() },
                )
                CallControl(Glyphs.hangUp, "End", p.hangUp, Color.White, glyph = 40.dp, onClick = onStop)
                CallControl(
                    if (muted) Glyphs.micOff else Glyphs.mic, if (muted) "Unmute" else "Mute",
                    if (muted) p.panelText else quiet, if (muted) p.panelDeep else p.panelText, onClick = onMute,
                )
            }
            Gap(28.dp)
        }
    }
}

private const val WAITING = "A question waits for you in the chat"
private const val SILENT = "This answer has no sound. Read it in the chat"

/** A round control of the call, its name under it. */
@Composable
private fun CallControl(icon: ImageVector, label: String, fill: Color, tint: Color, glyph: Dp = 30.dp, enabled: Boolean = true, action: String = label, onClick: () -> Unit) {
    Column(
        Modifier.widthIn(min = 96.dp).alpha(if (enabled) 1f else 0.4f)
            .clickable(interactionSource = null, indication = null, enabled = enabled, onClickLabel = action, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(78.dp).clip(CircleShape).background(fill), contentAlignment = Alignment.Center) { Glyph(icon, tint, size = glyph) }
        Gap(10.dp)
        Text(label, style = Type.small, color = palette.panelText, textAlign = TextAlign.Center)
    }
}

/**
 * The call while another screen shows, over it: the microphone is open, so
 * the app says so wherever the person is. A tap goes back to the call.
 */
@Composable
internal fun CallBar(agent: String, muted: Boolean, seconds: () -> Long?, open: () -> Unit, end: () -> Unit) {
    val p = palette
    var length by remember { mutableStateOf(seconds()) }
    LaunchedEffect(Unit) {
        while (true) {
            length = seconds()
            delay(500)
        }
    }
    Column(Modifier.fillMaxWidth().background(p.surface).windowInsetsPadding(WindowInsets.statusBars)) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = "Back to the call", role = Role.Button, onClick = open).padding(start = 16.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Glyph(if (muted) Glyphs.micOff else Glyphs.call, p.accent, size = 20.dp)
            Text("On a call with $agent", style = Type.label, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(length?.let(::callLength) ?: "Calling…", style = Type.code, color = p.textMuted)
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(onClickLabel = "End the call", role = Role.Button, onClick = end).semantics { contentDescription = "End the call" },
                contentAlignment = Alignment.Center,
            ) { Glyph(Glyphs.hangUp, p.hangUp, size = 26.dp) }
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(p.line))
    }
}

/** What the call's picture moves with: the time in seconds, and the microphone's level followed without jumps. */
private class CallMotion(val still: Boolean) {
    var time by mutableFloatStateOf(0f)
    var voice by mutableFloatStateOf(0f)

    /** From 0 to 1 and back, every [seconds]. */
    fun wave(seconds: Float, shift: Float = 0f): Float = if (still) 0.5f else (sin((time / seconds + shift) * 2 * PI).toFloat() + 1) / 2

    /** The agent's voice: an uneven beat, as its reply's own loudness is not known here. */
    val speech: Float get() = if (still) 0.5f else (0.5f * wave(0.9f) + 0.3f * wave(0.37f) + 0.2f * wave(2.3f))
}

@Composable
private fun callMotion(level: () -> Float): CallMotion {
    val still = animationsOff()
    val motion = remember(still) { CallMotion(still) }
    LaunchedEffect(motion) {
        if (still) return@LaunchedEffect
        motion.voice = level()
        val start = withInfiniteAnimationFrameNanos { it }
        while (true) withInfiniteAnimationFrameNanos { now ->
            motion.time = (now - start) / 1e9f
            val to = level()
            // Up fast, down slowly.
            motion.voice += (to - motion.voice) * if (to > motion.voice) 0.5f else 0.10f
        }
    }
    return motion
}

/**
 * The light behind the call: the brand's greens drifting slowly past each
 * other, from the mark's forest to its lime. It rises from the bottom with
 * the person's voice, comes down from the agent's picture while it speaks,
 * and dims while the call is on hold or the microphone off.
 */
@Composable
private fun Aurora(phase: VoicePhase, off: Boolean, motion: CallMotion, modifier: Modifier) {
    val p = palette
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val lit = if (off) 0.35f else 1f
        fun glow(color: Color, alpha: Float, x: Float, y: Float, wide: Float, tall: Float) {
            // An ellipse: a circle of light, stretched.
            val centre = Offset(w * x, h * y)
            val radius = w * wide
            scale(1f, h * tall / radius, centre) {
                val c = color.copy(alpha = (alpha * lit).coerceIn(0f, 1f))
                // Eased out, so that no edge shows.
                drawCircle(Brush.radialGradient(0f to c, 0.35f to c.copy(alpha = c.alpha * 0.72f), 0.7f to c.copy(alpha = c.alpha * 0.2f), 1f to c.copy(alpha = 0f), center = centre, radius = radius), radius, centre)
            }
        }
        val voice = if (off) 0f else if (phase == VoicePhase.Hearing) max(0.2f, motion.voice) else motion.voice * 0.6f
        val speech = if (phase == VoicePhase.Speaking && !off) 0.35f + 0.65f * motion.speech else 0f
        glow(p.hill, 1f, 0.45f, 0.42f, 1.25f, 0.75f)
        glow(p.leaf, 0.55f, -0.08f + 0.10f * motion.wave(17f), 0.16f + 0.08f * motion.wave(13f), 0.62f, 0.42f)
        glow(lerp(p.leaf, p.lime, 0.35f), 0.46f, 1.10f - 0.10f * motion.wave(19f, 0.4f), 0.24f + 0.10f * motion.wave(15f, 0.2f), 0.52f, 0.36f)
        glow(p.panelDeep, 0.95f, 0.98f, 0.80f + 0.05f * motion.wave(21f), 0.85f, 0.34f)
        if (speech > 0f) {
            glow(p.leaf, 0.60f * speech, 0.5f, 0.30f, 0.75f + 0.25f * speech, 0.34f + 0.16f * speech)
            glow(p.lime, 0.42f * speech, 0.5f, 0.42f, 0.45f + 0.25f * speech, 0.20f + 0.12f * speech)
        }
        if (voice > 0f) {
            glow(p.leaf, 0.75f * voice, 0.30f, 1.02f - 0.10f * voice, 0.95f, 0.26f + 0.26f * voice)
            glow(p.lime, 0.60f * voice, 0.70f, 1.06f - 0.12f * voice, 0.75f, 0.18f + 0.24f * voice)
        }
        // The words and buttons stay readable whatever is lit.
        drawRect(Brush.verticalGradient(0f to p.panelDeep.copy(alpha = 0.30f), 0.35f to Color.Transparent, 0.72f to Color.Transparent, 1f to p.panelDeep.copy(alpha = 0.45f)))
    }
}

/**
 * The agent's picture inside the Home base corners. They ring outwards while
 * it has not answered, open with the voice of whoever speaks, and light one
 * after the other while it thinks. With animations off in the phone's
 * settings only their colour changes.
 */
@Composable
private fun Caller(agent: String, photo: PhotoKey?, state: VoiceState, off: Boolean, calling: Boolean, motion: CallMotion, modifier: Modifier) {
    val p = palette
    // On the line and preparing its first words: it thinks, as on any turn.
    val phase = if (state.catchingUp && !calling && state.phase == VoicePhase.Listening) VoicePhase.Working else state.phase
    val ringing = calling && phase == VoicePhase.Listening && !off
    Box(modifier.size(width = 200.dp, height = 176.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            val rest = 124.dp.toPx()
            val open = when {
                off || motion.still -> 0f
                phase == VoicePhase.Speaking -> motion.speech * 0.7f
                phase == VoicePhase.Hearing -> 0.15f + 0.85f * motion.voice
                phase == VoicePhase.Working -> 0f
                else -> 0.10f * motion.wave(4f) + 0.6f * motion.voice
            }
            val side = rest + 22.dp.toPx() * open.coerceIn(0f, 1f)
            if (ringing && !motion.still) repeat(2) { i ->
                // Two rings of corners leaving the mark, as a phone rings.
                val t = (motion.time / 1.8f + i * 0.5f) % 1f
                corners(rest + 46.dp.toPx() * t, stroke * (1f - 0.5f * t)) { p.lime.copy(alpha = 0.55f * (1f - t)) }
            }
            corners(side, stroke) { i ->
                when {
                    off -> p.panelMuted.copy(alpha = 0.35f)
                    phase == VoicePhase.Working -> {
                        // The light goes around the mark, a corner at a time.
                        val away = if (motion.still) 0.5f else ((motion.time / 0.35f - i) % 4f + 4f) % 4f
                        p.lime.copy(alpha = (1f - away / 2.2f).coerceIn(0.22f, 1f))
                    }
                    else -> p.lime
                }
            }
        }
        Box(
            Modifier.graphicsLayer {
                val grow = if (motion.still || off || phase != VoicePhase.Speaking) 1f else 1f + 0.035f * motion.speech
                scaleX = grow
                scaleY = grow
                alpha = if (off) 0.55f else 1f
            },
        ) { AgentInitial(agent, side = 92.dp, photo = photo) }
    }
}

/** The Home base mark's four corners, as a square of [side] around the centre: top left, then clockwise, each in its own [color]. */
private fun DrawScope.corners(side: Float, stroke: Float, color: (Int) -> Color) {
    val arm = 124.dp.toPx() * 0.26f
    val left = center.x - side / 2
    val top = center.y - side / 2
    val right = left + side
    val bottom = top + side
    fun corner(i: Int, x: Float, y: Float, dx: Float, dy: Float) {
        // Two bars that do not overlap, so that a faint corner is one tone.
        val c = color(i)
        drawRect(c, Offset(if (dx > 0) x else x - arm, if (dy > 0) y else y - stroke), Size(arm, stroke))
        drawRect(c, Offset(if (dx > 0) x else x - stroke, if (dy > 0) y + stroke else y - arm), Size(stroke, arm - stroke))
    }
    corner(0, left, top, 1f, 1f)
    corner(1, right, top, -1f, 1f)
    corner(2, right, bottom, -1f, -1f)
    corner(3, left, bottom, 1f, -1f)
}
