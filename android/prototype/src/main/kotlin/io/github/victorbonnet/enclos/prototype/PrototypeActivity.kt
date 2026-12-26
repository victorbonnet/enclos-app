package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.palette

class PrototypeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { EnclosTheme { AvatarPrototype() } } }
}

@Composable
private fun AvatarPrototype() {
    val states = listOf("Default", "Selected", "Cancel", "Saved", "Shared photo", "Default restored")
    var page by remember { mutableIntStateOf(0) }
    var chosen by remember { mutableIntStateOf(2) }
    Column(Modifier.fillMaxSize().background(palette.bg)) {
        Row(Modifier.fillMaxWidth().padding(6.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            states.forEachIndexed { i, label -> Text(label, Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).background(if (page == i) palette.surface else palette.bg).clickable { page = i }.padding(5.dp), color = if (page == i) palette.text else palette.textMuted, fontSize = 9.sp, lineHeight = 11.sp) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp)) {
            Spacer(Modifier.height(18.dp)); Text("Agent", style = MaterialTheme.typography.headlineMedium, color = palette.text)
            Text("Aster · local profile", color = palette.textMuted)
            Spacer(Modifier.height(22.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                DotAvatar(if (page == 3 || page == 1) chosen else if (page == 4) 0 else -1, 64)
                Column { Text("Aster", color = palette.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold); Text("Host · connected", color = palette.textMuted) }
            }
            Spacer(Modifier.height(22.dp)); Text("Choose avatar", style = MaterialTheme.typography.titleLarge, color = palette.text)
            Text("A local dot pattern replaces the shared photo only on this phone.", color = palette.textMuted)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                DotAvatar(if (page == 1) chosen else -1, 72)
                Column(Modifier.weight(1f).padding(start = 16.dp)) { Text(if (page == 1) "Selected pattern" else "Default preview", color = palette.text); Text(if (page == 1) "Pattern ${chosen + 1}" else "Shared photo stays until saved", color = palette.textMuted) }
            }
            Spacer(Modifier.height(14.dp)); Text("Choose a pattern", color = palette.text, style = MaterialTheme.typography.titleMedium)
            repeat(3) { row -> Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) { repeat(3) { col ->
                val i = row * 3 + col
                Column(Modifier.weight(1f).clickable { chosen = i }.padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    DotAvatar(i, 42); Text("Pattern ${i + 1}", color = palette.textMuted, fontSize = 10.sp); RadioButton(selected = chosen == i, onClick = { chosen = i })
                }
            } } }
            Spacer(Modifier.height(6.dp))
            Text(when(page) { 2 -> "Cancel · shared photo is unchanged."; 3 -> "Saved on this phone; connected apps still use the shared photo."; 4 -> "Restore shared photo · Aster’s host photo appears again."; 5 -> "Restore default · the coloured initial appears again."; else -> "Existing photo remains the default until you save a pattern." }, color = palette.textMuted)
            Spacer(Modifier.height(14.dp)); Text("Where it appears", color = palette.text, style = MaterialTheme.typography.titleMedium)
            listOf("Agent list", "Inbox row", "Conversation header", "Group member", "Identified sandbox request").forEach { label ->
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { DotAvatar(if (page == 4) 0 else 2, 34); Column { Text(label, color = palette.text); Text(if (page == 4) "Shared photo restored" else "Local pattern preview", color = palette.textMuted, fontSize = 12.sp) } }
            }
            Spacer(Modifier.height(14.dp))
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { page = 2 }) { Text("Cancel") }; TextButton(onClick = { page = 5 }) { Text("Restore") }; Button(onClick = { page = 3 }) { Text("Save") }
        }
    }
}

@Composable
private fun DotAvatar(pattern: Int, side: Int) {
    val colors = listOf(Color(0xff3d6c9e), Color(0xff765491), Color(0xff356f61), Color(0xffa55e45), Color(0xff55756f), Color(0xff875c60), Color(0xff4c6493), Color(0xff79704b), Color(0xff6a5a9c))
    val color = if (pattern < 0) palette.textMuted else colors[pattern % colors.size]
    Box(Modifier.size(side.dp).clip(CircleShape).background(color).border(2.dp, palette.lineStrong, CircleShape), contentAlignment = Alignment.Center) {
        if (pattern < 0) Text("A", color = Color.White, fontSize = (side * .42f).sp, fontWeight = FontWeight.Bold)
        else Column(horizontalAlignment = Alignment.CenterHorizontally) { repeat(3) { r -> Row(horizontalArrangement = Arrangement.spacedBy((side / 14).dp)) { repeat(3) { c ->
            val on = when (pattern % 3) { 0 -> (r + c) % 2 == 0; 1 -> r == c || r + c == 2; else -> (r * 3 + c + pattern) % 3 != 0 }
            Box(Modifier.size((side / 12).dp).clip(CircleShape).background(if (on) Color.White else Color.White.copy(alpha = .22f)))
        } } } }
    }
}
