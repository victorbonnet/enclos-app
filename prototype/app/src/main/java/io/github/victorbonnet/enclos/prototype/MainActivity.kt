package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.*
import io.github.victorbonnet.enclos.ui.*

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PrototypeScreen() }
    }
}

@Composable
private fun PrototypeScreen() {
    var dark by remember { mutableStateOf(false) }
    var explained by remember { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    var workingOnly by remember { mutableStateOf(false) }
    EnclosTheme(dark = dark) {
        Column(Modifier.fillMaxSize().padding(top = 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Agents", style = Type.titleLarge, color = palette.text)
                Row { TextButton(onClick = { dark = !dark }) { Text(if (dark) "Dark" else "Light") }; TextButton(onClick = { long = !long }) { Text(if (long) "Long text" else "Normal") } }
            }
            // Reuse the production screen's measured intrinsic-width layout: if both parts fit,
            // the action's trailing edge is exactly the right content inset; otherwise it stacks.
            AgentsHeader(total = 3, working = 2, explained = explained, onExplained = { explained = it }, workingOnly = workingOnly, onWorkingOnly = { workingOnly = it })
            if (explained) Text(WORK_EXPLANATION, style = Type.small, color = palette.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item { Text("Studio host  ·  Connected", style = Type.label, color = palette.textMuted, modifier = Modifier.padding(16.dp)) }
                item { Text("coder-lab  ·  Hermes 0.23.1", style = Type.label, color = palette.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                items(if (long) listOf("Build assistant · exceptionally long display name used to check wrapping and trailing action alignment", "Research", "Release helper") else listOf("Build assistant", "Research", "Release helper")) { agent ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(agent, style = Type.name, color = palette.text)
                        Text(if (agent.startsWith("Build")) "working on a task" else "active 3 hours ago", style = Type.small, color = palette.textMuted)
                        if (agent.startsWith("Build")) Text("Fix the build · running", style = Type.small, color = palette.accent)
                    }
                    HorizontalDivider(color = palette.line)
                }
            }
        }
    }
}

private const val WORK_EXPLANATION = "Shows work reported to this app. Offline or unreported work may not appear."
