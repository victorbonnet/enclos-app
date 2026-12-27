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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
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

private enum class DisplayChoice { SharedPhoto, Default, Pattern }
private enum class Page(val title: String) {
    Agent("Agent"), Chooser("Chooser"), Saved("Saved choice"), Cancelled("Cancel"),
    RestorePhoto("Restore photo"), RestoreDefault("Restore default")
}

@Composable
private fun AvatarPrototype() {
    val key = "host:aster"
    val defaultPattern = patterns[Math.floorMod(key.hashCode(), patterns.size)]
    var saved by remember { mutableStateOf(DisplayChoice.SharedPhoto) }
    var savedPattern by remember { mutableIntStateOf(1) }
    var draft by remember { mutableStateOf(saved) }
    var draftPattern by remember { mutableIntStateOf(savedPattern) }
    var page by remember { mutableStateOf(Page.Agent) }
    var dialog by remember { mutableStateOf(false) }

    fun openChooser() {
        draft = saved
        draftPattern = savedPattern
        dialog = true
        page = Page.Chooser
    }

    Column(Modifier.fillMaxSize().background(palette.bg)) {
        Row(
            Modifier.fillMaxWidth().padding(6.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Page.entries.forEach { item ->
                Text(
                    item.title,
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .background(if (page == item) palette.surface else palette.bg)
                        .clickable {
                            page = item
                            if (item == Page.Chooser) openChooser() else dialog = false
                        }.padding(horizontal = 10.dp, vertical = 9.dp),
                    color = if (page == item) palette.text else palette.textMuted,
                    fontSize = 12.sp,
                )
            }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
        ) {
            Spacer(Modifier.height(18.dp))
            Text("Aster", style = MaterialTheme.typography.headlineMedium, color = palette.text)
            Text("Host · connected", color = palette.textMuted)
            Spacer(Modifier.height(18.dp))
            val current = when (page) {
                Page.Saved -> saved
                Page.RestorePhoto -> DisplayChoice.SharedPhoto
                Page.RestoreDefault -> DisplayChoice.Default
                else -> saved
            }
            val patternIndex = if (page == Page.Saved) savedPattern else draftPattern
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Avatar(current, patternIndex, defaultPattern, 64)
                Column {
                    Text("Agent list", color = palette.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                    Text(choiceDescription(current, patternIndex, defaultPattern), color = palette.textMuted)
                }
            }
            Spacer(Modifier.height(20.dp))
            Text("Photo and pattern states", style = MaterialTheme.typography.titleLarge, color = palette.text)
            Text("Shared photo is shared across connected apps. A pattern is shown only on this phone.", color = palette.textMuted)
            Spacer(Modifier.height(10.dp))
            val contexts = listOf("Agents list", "Inbox row", "Conversation header", "Group member", "Identified request")
            contexts.forEachIndexed { index, label ->
                val display = when {
                    page == Page.RestorePhoto -> DisplayChoice.SharedPhoto
                    page == Page.RestoreDefault -> DisplayChoice.Default
                    page == Page.Saved -> saved
                    page == Page.Cancelled -> DisplayChoice.SharedPhoto
                    saved == DisplayChoice.Pattern -> DisplayChoice.Pattern
                    saved == DisplayChoice.Default -> DisplayChoice.Default
                    else -> DisplayChoice.SharedPhoto
                }
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Avatar(display, patternIndex, defaultPattern, if (index == 4) 36 else 40)
                    Column(Modifier.weight(1f)) {
                        Text(label, color = palette.text)
                        Text(contextCopy(display, patternIndex, defaultPattern), color = palette.textMuted, fontSize = 12.sp)
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Text("Reference patterns", style = MaterialTheme.typography.titleMedium, color = palette.text)
            Column(Modifier.selectableGroup()) {
                patterns.chunked(3).forEachIndexed { row, group ->
                    Row(Modifier.fillMaxWidth()) {
                        group.forEachIndexed { col, pattern ->
                            val index = row * 3 + col
                            val selected = (if (dialog) draft == DisplayChoice.Pattern && draftPattern == index else saved == DisplayChoice.Pattern && savedPattern == index)
                            Column(
                                Modifier.weight(1f).padding(2.dp).clip(RoundedCornerShape(10.dp))
                                    .border(if (selected) 2.dp else 1.dp, if (selected) palette.accent else palette.line, RoundedCornerShape(10.dp))
                                    .selectable(selected, onClick = {
                                        if (!dialog) openChooser()
                                        draft = DisplayChoice.Pattern
                                        draftPattern = index
                                    })
                                    .padding(vertical = 7.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                DotAvatar(index, 46)
                                Text(pattern.label, color = palette.textMuted, fontSize = 10.sp, maxLines = 1)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Text("Tap the agent avatar to open the chooser. The dialog has its own draft until Save.", color = palette.textMuted)
            Spacer(Modifier.height(12.dp))
        }
    }

    if (dialog) {
        AlertDialog(
            onDismissRequest = {
                draft = saved
                draftPattern = savedPattern
                dialog = false
                page = Page.Cancelled
            },
            title = { Text("Choose avatar") },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Avatar(draft, draftPattern, defaultPattern, 64)
                    Text("Dot patterns apply only on this phone.", color = palette.textMuted, modifier = Modifier.padding(vertical = 10.dp))
                    Column(Modifier.selectableGroup()) {
                        patterns.chunked(3).forEachIndexed { row, group ->
                            Row {
                                group.forEachIndexed { col, pattern ->
                                    val index = row * 3 + col
                                    val selected = draft == DisplayChoice.Pattern && draftPattern == index
                                    Box(
                                        Modifier.size(56.dp)
                                            .then(if (selected) Modifier.border(2.dp, palette.accent, CircleShape) else Modifier)
                                            .selectable(selected, onClick = { draft = DisplayChoice.Pattern; draftPattern = index }),
                                        contentAlignment = Alignment.Center,
                                    ) { DotAvatar(index, 42) }
                                }
                            }
                        }
                    }
                    TextButton(
                        onClick = { draft = if (sharedPhotoAvailable) DisplayChoice.SharedPhoto else DisplayChoice.Default },
                        enabled = draft != if (sharedPhotoAvailable) DisplayChoice.SharedPhoto else DisplayChoice.Default,
                    ) { Text(if (sharedPhotoAvailable) "Use shared photo" else "Use default") }
                    if (sharedPhotoAvailable && hostConnected && canEditSharedPhoto) {
                        TextButton(onClick = { /* fixture: visually documents picker entry only */ }) { Text("Choose shared photo") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { saved = draft; savedPattern = draftPattern; dialog = false; page = Page.Saved }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { draft = saved; draftPattern = savedPattern; dialog = false; page = Page.Cancelled }) { Text("Cancel") }
            },
        )
    }
}

private const val sharedPhotoAvailable = true
private const val hostConnected = true
private const val canEditSharedPhoto = true

@Composable
private fun Avatar(choice: DisplayChoice, selectedPattern: Int, defaultPattern: Pattern, side: Int) {
    when (choice) {
        DisplayChoice.SharedPhoto -> FakeSharedPhoto(side)
        DisplayChoice.Default -> DotAvatar(patterns.indexOf(defaultPattern), side)
        DisplayChoice.Pattern -> DotAvatar(selectedPattern, side)
    }
}

@Composable
private fun FakeSharedPhoto(side: Int) {
    Box(Modifier.size(side.dp).clip(CircleShape).background(Color(0xff527b73))) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(Color(0xffffd18a), radius = size.minDimension * .18f, center = androidx.compose.ui.geometry.Offset(size.width * .72f, size.height * .28f))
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
private fun DotAvatar(index: Int, side: Int) {
    val pattern = patterns[index]
    Box(Modifier.size(side.dp).clip(CircleShape).background(pattern.ink), contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy((side / 24f).dp)) {
            pattern.cells.forEach { line ->
                Row(horizontalArrangement = Arrangement.spacedBy((side / 24f).dp)) {
                    line.forEach { cell ->
                        Box(
                            Modifier.size((side / 8.5f).dp).clip(CircleShape)
                                .background(if (cell == '1') Color.White else Color.Transparent),
                        )
                    }
                }
            }
        }
    }
}

private fun choiceDescription(choice: DisplayChoice, selectedPattern: Int, defaultPattern: Pattern): String = when (choice) {
    DisplayChoice.SharedPhoto -> "Representative shared photo · Aster’s host image"
    DisplayChoice.Default -> "Stable default · ${defaultPattern.label} for host:aster"
    DisplayChoice.Pattern -> "Saved on this phone · ${patterns[selectedPattern].label}"
}

private fun contextCopy(choice: DisplayChoice, selectedPattern: Int, defaultPattern: Pattern): String = when (choice) {
    DisplayChoice.SharedPhoto -> "Shared image remains visible until a local choice is saved"
    DisplayChoice.Default -> "No shared photo · stable ${defaultPattern.label} fallback"
    DisplayChoice.Pattern -> "Local ${patterns[selectedPattern].label} preview in this placement"
}
