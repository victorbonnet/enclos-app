package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import io.github.victorbonnet.enclos.ui.Type
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette

class PrototypeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { EnclosTheme { AvatarPrototype() } }
    }
}

private data class Pattern(val label: String, val ink: Color, val cells: List<String>)

private val patterns = listOf(
    Pattern("Rose bloom", Color(0xffa43e66), listOf("01010", "10101", "01110", "10101", "01010")),
    Pattern("Blue peak", Color(0xff3657ac), listOf("00100", "01010", "10001", "01110", "11011")),
    Pattern("Teal wave", Color(0xff08786d), listOf("00010", "00101", "10101", "10100", "01000")),
    Pattern("Amber sun", Color(0xff995404), listOf("10101", "01110", "11011", "01110", "10101")),
    Pattern("Violet orbit", Color(0xff7050a1), listOf("01110", "10001", "10101", "10001", "01110")),
    Pattern("Green leaf", Color(0xff3d7333), listOf("00111", "01101", "11011", "10110", "10000")),
    Pattern("Red spark", Color(0xffad442e), listOf("00100", "00100", "11111", "00100", "00100")),
    Pattern("Slate grid", Color(0xff475e78), listOf("10101", "01010", "10101", "01010", "10101")),
    Pattern("Plum kite", Color(0xff8a417c), listOf("00100", "01010", "10001", "01010", "00100")),
)

private data class PhotoKey(val host: String, val agent: String) {
    val stored get() = "photo1|${host.length}|$host$agent"
    val fallback get() = patterns[Math.floorMod(stored.hashCode(), patterns.size)]
}

private val aster = PhotoKey("aster-host", "sandbox/agent")
private val fern = PhotoKey("aster-host", "sandbox/fern")
private val iris = PhotoKey("aster-host", "sandbox/iris")

// A null choice follows the host photo, falling back to the identity's pattern.
private data class Agent(
    val key: PhotoKey,
    val name: String,
    val hasPhoto: Boolean = false,
    val choice: Pattern? = null,
) {
    val picture get() = choice ?: if (hasPhoto) null else key.fallback
}

private enum class PhotoAccess(val label: String) {
    Editable("Editable"), ReadOnly("Read only"), Offline("Offline"), Busy("Busy")
}

@Composable
private fun AvatarPrototype() {
    var agent by remember { mutableStateOf(Agent(aster, "Aster", hasPhoto = true)) }
    var access by remember { mutableStateOf(PhotoAccess.Editable) }
    var choosing by remember { mutableStateOf(false) }
    val connected = access != PhotoAccess.Offline
    val editable = access != PhotoAccess.ReadOnly
    val busy = access == PhotoAccess.Busy

    Column(Modifier.fillMaxSize().background(palette.bg).safeDrawingPadding().verticalScroll(rememberScrollState())) {
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { agent = agent.copy(hasPhoto = true, choice = null) }) { Text("Restore photo") }
            TextButton(onClick = { agent = agent.copy(hasPhoto = false, choice = null) }) { Text("Restore default") }
            TextButton(onClick = { agent = agent.copy(choice = patterns[1]) }) { Text("Save Blue peak") }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup()) {
            PhotoAccess.entries.forEach { option ->
                FilterChip(
                    selected = access == option,
                    onClick = { access = option },
                    label = { Text(option.label) },
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
        Row(
            Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.clickable(role = Role.Button, onClickLabel = "Choose avatar") { choosing = true }
                    .semantics { contentDescription = "${agent.name}'s avatar" },
            ) { Avatar(agent, 64) }
            Column {
                Text(agent.name, style = Type.heading, color = palette.text)
                Text(
                    agent.choice?.let { "${it.label} on this phone" }
                        ?: if (agent.hasPhoto) "Shared photo" else "Default · ${agent.key.fallback.label}",
                    style = Type.small, color = palette.textMuted,
                )
                TextButton(onClick = { choosing = true }) { Text("Choose avatar") }
            }
        }
        Placements(agent, connected)
    }

    if (choosing) {
        Chooser(
            agent = agent,
            canChoosePhoto = editable && connected && !busy,
            close = { choosing = false },
            save = { agent = agent.copy(choice = it) },
            // Simulate a completed photo pick without opening device storage.
            choosePhoto = { agent = agent.copy(hasPhoto = true, choice = null) },
        )
    }
}

@Composable
private fun Chooser(
    agent: Agent,
    canChoosePhoto: Boolean,
    close: () -> Unit,
    save: (Pattern?) -> Unit,
    choosePhoto: () -> Unit,
) {
    var draft by remember(agent.key) { mutableStateOf(agent.choice) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Choose avatar") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Avatar(agent.copy(choice = draft), 64)
                Text("Dot patterns apply only on this phone.", modifier = Modifier.padding(vertical = 12.dp))
                Column(Modifier.selectableGroup()) {
                    patterns.chunked(3).forEach { group ->
                        Row {
                            group.forEach { pattern ->
                                val selected = draft == pattern
                                Box(
                                    Modifier.size(56.dp)
                                        .then(if (selected) Modifier.border(2.dp, palette.accent, CircleShape) else Modifier)
                                        .selectable(selected, role = Role.RadioButton) { draft = pattern }
                                        .semantics { contentDescription = pattern.label },
                                    contentAlignment = Alignment.Center,
                                ) { DotAvatar(pattern, 42) }
                            }
                        }
                    }
                }
                TextButton(onClick = { draft = null }, enabled = draft != null) {
                    Text(if (agent.hasPhoto) "Use shared photo" else "Use default")
                }
                if (canChoosePhoto) {
                    TextButton(onClick = {
                        close()
                        choosePhoto()
                    }) { Text("Choose shared photo") }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                save(draft)
                close()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun PlacementTitle(title: String) {
    Text(title, Modifier.padding(start = 16.dp, top = 8.dp), style = Type.code, color = palette.textMuted)
}

@Composable
private fun Placements(agent: Agent, connected: Boolean) {
    PlacementTitle("Agents list")
    Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Avatar(agent, 32)
        Column(Modifier.weight(1f)) {
            Text(agent.name, style = Type.name, color = palette.text)
            Text(if (connected) "Idle" else "Offline", style = Type.small, color = palette.textMuted)
        }
        Text("›", color = palette.textFaint)
    }

    PlacementTitle("Inbox")
    Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Avatar(agent, 32)
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(agent.name, Modifier.weight(1f), style = Type.name, color = palette.text)
                Text("2m", style = Type.small, color = palette.textFaint)
                Text("›", color = palette.textFaint)
            }
            Text("The trail map is ready.", style = Type.small, color = palette.textMuted)
        }
    }

    PlacementTitle("Conversation header")
    Row(
        Modifier.fillMaxWidth().padding(16.dp, 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("←", color = palette.text, fontSize = 22.sp)
        FramedAvatar(agent, connected)
        Column {
            Text("Weekend hike", style = Type.heading.copy(fontSize = 18.sp, lineHeight = 22.sp), color = palette.text)
            Text("${agent.name} · ${agent.key.host}", style = Type.small, color = palette.textMuted)
        }
    }

    PlacementTitle("Group members")
    val members = listOf(Agent(fern, "Fern"), Agent(iris, "Iris", choice = patterns[4]), agent)
    Row(
        Modifier.fillMaxWidth().padding(16.dp, 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val side = 30.dp
        val step = side * 0.55f
        Box(Modifier.size(side + step * (members.size - 1), side)) {
            members.forEachIndexed { index, member ->
                Box(
                    Modifier.padding(start = step * index).size(side).clip(CircleShape)
                        .background(palette.bg).padding(1.5.dp).semantics { contentDescription = member.name },
                ) { Avatar(member, 27) }
            }
        }
        Column {
            Text("Trail team", style = Type.name, color = palette.text)
            Text(members.joinToString { it.name }, style = Type.small, color = palette.textMuted)
        }
    }

    PlacementTitle("Identified request")
    Row(Modifier.fillMaxWidth().padding(16.dp, 12.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.semantics { contentDescription = "Requested by ${agent.name}" }) { Avatar(agent, 32) }
        Column(Modifier.weight(1f)) {
            Text("Allow file access?", style = Type.name, color = palette.text)
            Text("${agent.name} · ${agent.key.host} · Runtime approval", style = Type.small, color = palette.textMuted)
        }
        Text("›", color = palette.textFaint)
    }
}

@Composable
private fun FramedAvatar(agent: Agent, connected: Boolean) {
    val color = if (connected) palette.accent else palette.lineStrong
    Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.dp.toPx()
            val h = stroke / 2
            val arm = size.width * 0.3f
            val end = size.width - h
            val far = size.width - arm
            val corners = Path().apply {
                moveTo(arm, h); lineTo(h, h); lineTo(h, arm)
                moveTo(far, h); lineTo(end, h); lineTo(end, arm)
                moveTo(h, far); lineTo(h, end); lineTo(arm, end)
                moveTo(end, far); lineTo(end, end); lineTo(far, end)
            }
            drawPath(corners, color, style = Stroke(width = stroke))
        }
        Avatar(agent, 24)
    }
}

@Composable
private fun Avatar(agent: Agent, side: Int) {
    val picture = agent.picture
    if (picture == null) FakeSharedPhoto(side) else DotAvatar(picture, side)
}

@Composable
private fun FakeSharedPhoto(side: Int) {
    Box(Modifier.size(side.dp).clip(CircleShape).background(Color(0xff527b73))) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color(0xffffd18a), radius = size.minDimension * .18f, center = Offset(size.width * .72f, size.height * .28f))
            val hill = Path().apply {
                moveTo(0f, size.height * .72f)
                lineTo(size.width * .34f, size.height * .35f)
                lineTo(size.width * .54f, size.height * .62f)
                lineTo(size.width * .72f, size.height * .43f)
                lineTo(size.width, size.height * .75f)
                lineTo(size.width, size.height)
                lineTo(0f, size.height)
                close()
            }
            drawPath(hill, Color(0xff315a4c))
        }
    }
}

@Composable
private fun DotAvatar(pattern: Pattern, side: Int) {
    Canvas(Modifier.size(side.dp)) {
        val unit = size.minDimension / 7f
        drawCircle(pattern.ink)
        pattern.cells.forEachIndexed { y, row ->
            row.forEachIndexed { x, cell ->
                if (cell == '1') drawCircle(Color.White, unit * 0.35f, Offset((x + 1.5f) * unit, (y + 1.5f) * unit))
            }
        }
    }
}
