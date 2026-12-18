package io.github.victorbonnet.enclos.prototype

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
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
        // Drawn behind the bars from the first frame, as the app is; the screen pads itself clear of them.
        enableEdgeToEdge()
        setContent {
            PrototypeScreen(onDark = { dark ->
                // The status and navigation bars' icons, readable on the theme shown (as in the app).
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
            })
        }
    }
}

@Composable
private fun PrototypeScreen(onDark: (Boolean) -> Unit) {
    var dark by remember { mutableStateOf(false) }
    var explained by remember { mutableStateOf(false) }
    var long by remember { mutableStateOf(false) }
    var workingOnly by remember { mutableStateOf(false) }
    LaunchedEffect(dark) { onDark(dark) }
    EnclosTheme(dark = dark) {
        // The palette's background, drawn: the theme only provides colours, and the window's own is light.
        Column(Modifier.fillMaxSize().background(palette.bg).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 24.dp)) {
            SideBySideOrStacked(Modifier.fillMaxWidth().padding(horizontal = 16.dp), gap = 16.dp) {
                Text("Agents", style = Type.titleLarge, color = palette.text)
                Row(horizontalArrangement = Arrangement.End) { TextButton(onClick = { dark = !dark }) { Text(if (dark) "Dark" else "Light") }; TextButton(onClick = { long = !long }) { Text(if (long) "Long text" else "Normal") } }
            }
            val agents = if (long) listOf(
                MockAgent("Build assistant · exceptionally long display name used to check wrapping and trailing action alignment", "working on tasks", listOf("Fix the build · running", "Update test coverage · queued")),
                MockAgent("Research", "working on a task", listOf("Review API behavior · running")),
                MockAgent("Release helper", "active 3 hours ago", emptyList()),
            ) else listOf(
                MockAgent("Build assistant", "working on tasks", listOf("Fix the build · running", "Update test coverage · queued")),
                MockAgent("Research", "working on a task", listOf("Review API behavior · running")),
                MockAgent("Release helper", "active 3 hours ago", emptyList()),
            )
            val working = agents.count { it.tasks.isNotEmpty() }
            val shownAgents = agents.filter { !workingOnly || it.tasks.isNotEmpty() }
            AgentsHeader(total = agents.size, working = working, explained = explained, onExplained = { explained = it }, workingOnly = workingOnly, onWorkingOnly = { workingOnly = it })
            if (explained) Text(WORK_EXPLANATION, style = Type.small, color = palette.textMuted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                item { Text("Studio host  ·  Connected", style = Type.label, color = palette.textMuted, modifier = Modifier.padding(16.dp)) }
                item { Text("coder-lab  ·  Hermes 0.23.1", style = Type.label, color = palette.text, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                items(shownAgents) { agent ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Text(agent.name, style = Type.name, color = palette.text)
                        Text(agent.subtitle, style = Type.small, color = palette.textMuted)
                        agent.tasks.forEach { task -> Text(task, style = Type.small, color = palette.accent) }
                    }
                    HorizontalDivider(color = palette.line)
                }
            }
        }
    }
}

private data class MockAgent(val name: String, val subtitle: String, val tasks: List<String>)

private const val WORK_EXPLANATION = "Shows work reported to this app. Offline or unreported work may not appear."
