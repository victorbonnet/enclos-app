package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import io.github.victorbonnet.enclos.ui.Shapes

/** Fake-data-only host update concept. No bridge or updater is called. */
class PrototypeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { EnclosTheme { HostUpdatePrototype() } }
    }
}

// Match the two controls used here without compiling the app-dependent Parts.kt.
@Composable
private fun AppBar(content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(64.dp).padding(start = 4.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        content = content,
    )
}

@Composable
private fun ActionButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier.defaultMinSize(minHeight = 48.dp).clip(Shapes.control)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = Type.label, color = if (enabled) palette.accent else palette.textFaint,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private enum class Stage(val label: String) {
    Available("Available"), Preview("Review update"), Running("In progress"),
    Unknown("Unknown / unreachable"), Restored("Failed · files restored"),
    Recovery("Recovery needed"), Success("Completed"),
}

@Composable
private fun HostUpdatePrototype() {
    val p = palette
    var stage by remember { mutableStateOf(Stage.Available) }
    var track by remember { mutableStateOf("Release") }
    var showConfirm by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    GlassScaffold(
        insets = WindowInsets.navigationBars,
        top = { AppBar {
            Text("Host update", style = Type.heading, color = p.text, modifier = Modifier.weight(1f))
            Text("PROTOTYPE · FAKE DATA", style = Type.meta, color = p.accent)
        } },
        bottom = { Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Stage.Available, Stage.Preview, Stage.Running, Stage.Unknown, Stage.Restored, Stage.Recovery, Stage.Success).forEach { state ->
                TextButton(onClick = { stage = state }, modifier = Modifier.weight(1f)) {
                    Text(state.name.take(3), style = Type.meta, color = if (stage == state) p.accent else p.textMuted)
                }
            }
        } },
    ) { room ->
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(room).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("laptop · personal host", style = Type.code, color = p.textMuted)
            Text("Enclos itself", style = Type.titleLarge, color = p.text)
            Text("This changes the Enclos host. Sandbox runtime updates are separate.", style = Type.body, color = p.textMuted)
            Card(colors = CardDefaults.cardColors(containerColor = p.surface), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Update track", style = Type.label, color = p.textMuted)
                    listOf("Release", "Dev").forEach { option ->
                        Row(Modifier.fillMaxWidth().selectable(track == option, role = Role.RadioButton) { track = option }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = track == option, onClick = { track = option }, modifier = Modifier.size(48.dp))
                            Column(Modifier.padding(start = 8.dp)) {
                                Text(option, style = Type.name, color = p.text)
                                Text(if (option == "Release") "Stable, published builds" else "Development builds; may be untested", style = Type.small, color = p.textMuted)
                            }
                        }
                    }
                    Text("Track changes do not install an update.", style = Type.small, color = p.textMuted)
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = p.surface), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Installed · Release 1.4.2 · build 142", style = Type.label, color = p.text)
                    Text("PROPOSED capability · Not available on a real host", style = Type.small, color = p.accent)
                    Text(when(stage) {
                        Stage.Available -> "A newer $track build is shown here when the host can verify one."
                        Stage.Preview -> "Preview is read-only. Check every affected sandbox and service before confirming."
                        Stage.Running -> "Update in progress. If the connection ends, check this operation after reconnecting."
                        Stage.Unknown -> "Host unreachable. Outcome unknown; reconnect only checks this operation. No update is resent."
                        Stage.Restored -> "Update failed. Files restored; service state is not yet verified."
                        Stage.Recovery -> "Recovery required. Do not start another update. Follow the host's recovery instructions."
                        Stage.Success -> "Update complete · Release 1.4.3 · build 143. Services: reported running."
                    }, style = Type.body, color = p.text)
                    if (stage == Stage.Available) Text("Release 1.4.3 · build 143\nNotes: maintenance and compatibility updates", style = Type.small, color = p.textMuted)
                }
            }
            if (stage == Stage.Preview || stage == Stage.Available) {
                Text("Before you continue", style = Type.label, color = p.text)
                Text("The host may restart services. Newer session or network records may be lost if data is restored. Actions already performed by agents cannot be undone.", style = Type.small, color = p.textMuted)
                Text("Preview and all host-update behavior are proposed; this screen uses fake data only.", style = Type.small, color = p.accent)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ActionButton("Review preview", enabled = stage == Stage.Available, onClick = { stage = Stage.Preview })
                    ActionButton("Update…", enabled = stage == Stage.Preview, onClick = { showConfirm = true })
                }
            }
            if (stage == Stage.Unknown) ActionButton("Reconnect and check", onClick = { stage = Stage.Unknown })
            if (stage == Stage.Restored || stage == Stage.Recovery) ActionButton("Check recovery status", onClick = { stage = Stage.Recovery })
            Text("State selector is for this prototype only.", style = Type.meta, color = p.textMuted)
        }
    }

    if (showConfirm) AlertDialog(
        onDismissRequest = { showConfirm = false },
        title = { Text("Update this host?", style = Type.heading) },
        text = { Text("Install Release 1.4.3 · build 143 on laptop. Services may stop. Newer session/network records may be lost on restore; agent actions cannot be undone. This fake preview is not a real host capability.", style = Type.body) },
        confirmButton = { TextButton(onClick = { showConfirm = false; stage = Stage.Running }) { Text("Confirm update") } },
        dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } },
    )
}
