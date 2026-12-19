package io.github.victorbonnet.enclos.prototype

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import io.github.victorbonnet.enclos.ui.*
import kotlin.math.PI
import kotlin.math.sin

// Local presentation adapted from Screens.kt, AgentListRow.kt and ui/Parts.kt.
// The fixture supplies a connected host, initials instead of photos and local actions.
@Composable
internal fun MockLink(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Text(label, style = Type.label, color = palette.accent,
        modifier = modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).padding(vertical = 14.dp))
}

@Composable
private fun Chevron(color: Color, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    Canvas(modifier.size(size)) {
        val unit = this.size.width / 24f
        val path = Path().apply {
            moveTo(9 * unit, 6 * unit)
            lineTo(15 * unit, 12 * unit)
            lineTo(9 * unit, 18 * unit)
        }
        drawPath(path, color, style = Stroke(2 * unit, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
internal fun HostHeading(
    text: String,
    open: Boolean,
    foldable: Boolean,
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
            Box(Modifier.size(8.dp).background(p.accent))
            Text(text, style = Type.meta.copy(letterSpacing = 0.04.em), color = p.textMuted, maxLines = 1, modifier = Modifier.weight(1f))
            if (foldable) Box(Modifier.rotate(turn)) { Chevron(p.textMuted, size = 16.dp) }
        }
    }
}

@Composable
internal fun SandboxHeading(text: String, note: String, open: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Open $text", onClick = open)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)
            .semantics(mergeDescendants = true) { heading() },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            Corners(p.accent, Modifier.size(16.dp))
            Box(Modifier.size(16.dp * 0.22f).background(p.accent))
        }
        Text(text, style = Type.meta.copy(letterSpacing = 0.04.em), color = p.textMuted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(note, style = Type.meta, color = p.textFaint, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f), textAlign = TextAlign.End)
        Chevron(p.textFaint)
    }
}

@Composable
internal fun AgentListRow(
    agent: MockAgent,
    tasksExpanded: Boolean = false,
    toggleTasks: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val p = palette
    val busy = agent.busy
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Open ${agent.label}", onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AgentInitial(agent.label, busy, side = 32.dp)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(agent.label, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Chevron(p.textFaint, size = 16.dp)
            }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) WorkingWave(square = 4.dp, lift = 3.dp)
                Text(
                    agent.status,
                    style = Type.small, color = if (busy) p.accent else p.textMuted, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = toggleTasks == null),
                )
                if (toggleTasks != null) {
                    Box(
                        Modifier.size(48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = toggleTasks)
                            .semantics {
                                contentDescription = if (tasksExpanded) "Hide current tasks for ${agent.label}"
                                    else "Show current tasks for ${agent.label}"
                                stateDescription = if (tasksExpanded) "Expanded" else "Collapsed"
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Chevron(p.textMuted, Modifier.rotate(if (tasksExpanded) -90f else 90f), size = 14.dp)
                    }
                }
            }
        }
    }
}

private val TRUNK = 32.dp
private val BRANCH = 18.dp

/** Draws the tree beside a task: the trunk down (to the middle on the [last] one) and a branch to it. */
private fun Modifier.branch(color: Color, last: Boolean) = drawBehind {
    val x = TRUNK.toPx()
    val mid = size.height / 2
    val w = 1.dp.toPx()
    drawLine(color, Offset(x, 0f), Offset(x, if (last) mid else size.height), w)
    drawLine(color, Offset(x, mid), Offset(x + BRANCH.toPx(), mid), w)
}

@Composable
internal fun TaskBranch(task: MockTask, last: Boolean, open: () -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = "Open task: ${task.title}, ${task.state}", role = Role.Button, onClick = open)
            .branch(p.lineStrong, last)
            .padding(start = 60.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            task.title,
            style = Type.name.copy(fontSize = 15.sp, fontWeight = FontWeight.Normal),
            color = p.text,
            modifier = Modifier.weight(1f),
        )
        Text(task.state, style = Type.small, color = p.accent, maxLines = 1)
        Chevron(p.textFaint, size = 16.dp)
    }
}

@Composable
internal fun WorkingOnlyEmpty(searching: Boolean, showAll: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(if (searching) "No working agents match your search" else "No agents working", style = Type.name, color = palette.text)
        Spacer(Modifier.height(8.dp))
        Text(
            "Show all agents",
            style = Type.label,
            color = palette.accent,
            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp).clickable(role = Role.Button, onClick = showAll)
                .padding(vertical = 14.dp),
        )
    }
}

@Composable
private fun Corners(color: Color, modifier: Modifier = Modifier, stroke: Dp = 2.dp, arm: Float = 0.3f) {
    Canvas(modifier) {
        val s = stroke.toPx()
        val h = s / 2
        val ax = size.width * arm
        val ay = size.height * arm
        val r = size.width - h
        val b = size.height - h
        val path = Path().apply {
            moveTo(ax, h); lineTo(h, h); lineTo(h, ay)
            moveTo(r - (ax - h), h); lineTo(r, h); lineTo(r, ay)
            moveTo(h, b - (ay - h)); lineTo(h, b); lineTo(ax, b)
            moveTo(r, b - (ay - h)); lineTo(r, b); lineTo(r - (ax - h), b)
        }
        drawPath(path, color, style = Stroke(width = s))
    }
}

private fun agentColors(name: String): Pair<Color, Color> {
    val hue = ((name.hashCode() % 360) + 360) % 360f
    return Color.hsl(hue, 0.42f, 0.46f) to Color.hsl((hue + 40f) % 360f, 0.48f, 0.32f)
}

/**
 * An agent: a round picture of its own two colours, a diagonal blend, with
 * the first letter of its name in white. While it is [working], a ring in
 * `accent` swells out of it and fades, every 1.4 s; with animations off,
 * the ring stays.
 */
@Composable
private fun AgentInitial(name: String, working: Boolean = false, side: Dp = 28.dp) {
    val p = palette
    val (from, to) = remember(name) { agentColors(name) }
    Box(
        Modifier.size(side).then(if (working) Modifier.semantics { contentDescription = "$name is working" } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (working) {
            if (animationsOff()) {
                Box(Modifier.size(side + 6.dp).border(1.5.dp, p.accent, CircleShape))
            } else {
                val pulse = rememberInfiniteTransition(label = "active")
                val t by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "pulse")
                Box(
                    Modifier.size(side).graphicsLayer {
                        // Read here, the pulse redraws the ring without recomposing it.
                        val grow = (t / 0.7f).coerceAtMost(1f)
                        scaleX = 1f + 0.45f * grow
                        scaleY = 1f + 0.45f * grow
                        alpha = 0.8f * (1f - grow)
                    }.border(2.dp, p.accent, CircleShape),
                )
            }
        }
        Box(
            Modifier.size(side).clip(CircleShape).background(Brush.linearGradient(listOf(from, to))),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                name.take(1).uppercase(),
                style = Type.name.copy(fontSize = (side.value * 0.44f).coerceAtLeast(11f).sp, fontWeight = FontWeight.SemiBold),
                color = Color.White,
            )
        }
    }
}

@Composable
private fun WorkingWave(square: Dp = 6.dp, lift: Dp = 4.dp) {
    val still = animationsOff()
    val wave = rememberInfiniteTransition(label = "working")
    val phase by wave.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = LinearEasing)),
        label = "phase",
    )
    val up = with(LocalDensity.current) { lift.toPx() }
    Row(horizontalArrangement = Arrangement.spacedBy(square * 5 / 6), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            Box(
                Modifier.size(square).graphicsLayer {
                    // Read here, the phase redraws the squares without recomposing them.
                    val bump = if (still) 0f else bump((phase - i * 0.18f + 1f) % 1f)
                    translationY = -up * bump
                    alpha = 0.4f + 0.6f * bump
                }.background(palette.accent),
            )
        }
    }
}

/** 0 → 1 → 0 over the first half of the cycle, then rest: one square's rise. */
private fun bump(t: Float): Float = if (t < 0.5f) sin(PI.toFloat() * t / 0.5f) else 0f
