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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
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
    var fixture by remember { mutableStateOf(Fixture.Paired) }
    var choosing by remember { mutableStateOf(false) }
    LaunchedEffect(dark) { onDark(dark) }
    EnclosTheme(dark = dark) {
        Column(Modifier.fillMaxSize().background(palette.bg).windowInsetsPadding(WindowInsets.safeDrawing).padding(top = 24.dp)) {
            SideBySideOrStacked(Modifier.fillMaxWidth().padding(horizontal = 16.dp), gap = 16.dp) {
                Text("Agents", style = Type.titleLarge, color = palette.text)
                Row(horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { dark = !dark }) { Text(if (dark) "Dark" else "Light") }
                    Box {
                        TextButton(onClick = { choosing = true }) { Text("${fixture.label} ▾") }
                        DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                            Fixture.entries.forEach { option ->
                                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                                    fixture = option
                                    choosing = false
                                })
                            }
                        }
                    }
                }
            }
            key(fixture) { MockRoster(fixture) }
        }
    }
}

private enum class Fixture(val label: String) {
    Paired("Paired"), LongText("Long text"), NoHost("No host"),
    NoneWorking("Zero working"), NoMatch("No match"),
}

internal data class MockTask(val title: String, val state: String)

internal data class MockAgent(
    val label: String,
    val busy: Boolean,
    val status: String,
    val tasks: List<MockTask> = emptyList(),
)

private fun roster(fixture: Fixture): List<MockAgent> {
    if (fixture == Fixture.NoHost) return emptyList()
    val release = MockAgent("Release helper", false, "active 3 hours ago")
    if (fixture == Fixture.NoneWorking) return listOf(release, MockAgent("Research", false, "no message yet"))
    val long = fixture == Fixture.LongText
    return listOf(
        MockAgent(
            if (long) "Build assistant · Android integration and release engineering" else "Build assistant",
            true, "working on a task",
            listOf(
                MockTask(if (long) "Fix the Android build and verify compatibility across all supported platforms" else "Fix the build", "running"),
                MockTask("Update test coverage", "queued"),
            ),
        ),
        MockAgent("Research", true, "working on a task", listOf(MockTask("Review API behavior", "running"))),
        release,
    )
}

@Composable
private fun MockRoster(fixture: Fixture) {
    val agents = remember(fixture) { roster(fixture) }
    val searching = fixture == Fixture.NoMatch // Fixed query with no matching sandbox or agent.
    var workingOnly by remember { mutableStateOf(fixture == Fixture.NoneWorking || searching) }
    var folded by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    val switchFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var refocus by remember { mutableStateOf(false) }
    LaunchedEffect(refocus) {
        if (refocus) listState.scrollToItem(0)
    }
    var destination by remember { mutableStateOf<String?>(null) }
    val visible = agents.filter { !searching && (!workingOnly || it.busy) }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        item(key = "agents-header") {
            if (refocus) {
                LaunchedEffect(Unit) {
                    switchFocus.requestFocus()
                    refocus = false
                }
            }
            AgentsHeader(
                total = agents.size,
                working = agents.count { it.busy },
                workingOnly = if (fixture == Fixture.NoHost) null else workingOnly,
                onWorkingOnly = { workingOnly = it },
                switchModifier = Modifier.focusRequester(switchFocus),
            )
        }
        when {
            fixture == Fixture.NoHost -> item {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp)) {
                    Text("No host yet.", style = Type.name, color = palette.text)
                    Spacer(Modifier.height(4.dp))
                    Text("On a host, run enclos app serve, then enclos app pair, and scan its code.", style = Type.small, color = palette.textMuted)
                    MockLink("Pair a host →") { destination = "Pair a host" }
                }
            }
            visible.isEmpty() -> item {
                if (workingOnly) {
                    WorkingOnlyEmpty(searching) {
                        workingOnly = false
                        refocus = true
                    }
                } else {
                    Text("No sandbox or agent matches.", style = Type.small, color = palette.textMuted, modifier = Modifier.padding(16.dp))
                }
            }
            else -> {
                val open = workingOnly || !folded
                item(key = "host") {
                    HostHeading("Studio host", open, foldable = !workingOnly) {
                        folded = !folded
                        expanded.clear()
                    }
                }
                if (open) {
                    item(key = "details") {
                        MockLink("Host details →", Modifier.padding(horizontal = 16.dp)) { destination = "Studio host" }
                        SandboxHeading("coder-lab", "Hermes 0.23.1") { destination = "coder-lab" }
                    }
                    items(visible, key = { it.label }) { agent ->
                        val shown = expanded[agent.label] == true
                        Column {
                            AgentListRow(
                                agent, tasksExpanded = shown,
                                toggleTasks = if (agent.tasks.isEmpty()) null else ({
                                    expanded[agent.label] = !shown
                                }),
                                onClick = { destination = agent.label },
                            )
                            if (shown) agent.tasks.forEachIndexed { index, task ->
                                TaskBranch(task, last = index == agent.tasks.lastIndex) { destination = task.title }
                            }
                        }
                    }
                }
            }
        }
    }
    destination?.let { title ->
        AlertDialog(
            onDismissRequest = { destination = null },
            title = { Text(title) },
            text = { Text("Prototype only. This action stays on the Agents screen.") },
            confirmButton = { TextButton(onClick = { destination = null }) { Text("Close") } },
        )
    }
}
