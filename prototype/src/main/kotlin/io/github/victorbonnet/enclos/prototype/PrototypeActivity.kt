package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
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
    Available("Update available"), Preview("Review update"), Confirm("Confirmation"), Running("In progress"),
    Interrupted("Connection interrupted"), Checking("Checking operation"), Unknown("Unknown / unreachable"),
    Restored("Failed · files restored"), Recovery("Recovery needed"), Success("Completed"),
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HostUpdatePrototype() {
    val p = palette
    val context = LocalContext.current
    var stage by remember { mutableStateOf(Stage.Available) }
    var track by remember { mutableStateOf("Release") }
    var showConfirm by remember { mutableStateOf(false) }
    var showStageMenu by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var statusAnnouncement by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()

    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) {
        val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
        context.findActivity()?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    fun moveTo(next: Stage) {
        stage = next
        statusAnnouncement++
    }

    GlassScaffold(
        insets = WindowInsets.navigationBars,
        top = { AppBar {
            Text("Host update", style = Type.heading, color = p.text, modifier = Modifier.weight(1f).semantics { heading() })
            Text("PROTOTYPE · FAKE DATA", style = Type.meta, color = p.accent)
        } },
    ) { room ->
        Column(Modifier.fillMaxSize().background(p.bg).verticalScroll(scroll).padding(room).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("laptop · personal host", style = Type.code, color = p.textMuted)
            Text("Enclos itself", style = Type.titleLarge, color = p.text, modifier = Modifier.semantics { heading() })
            Text("This changes the Enclos host. Sandbox runtime updates are separate.", style = Type.body, color = p.textMuted)
            Card(colors = CardDefaults.cardColors(containerColor = p.surface), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Update track", style = Type.label, color = p.textMuted)
                    Column(Modifier.fillMaxWidth().selectableGroup()) {
                        listOf("Release", "Dev").forEach { option ->
                            Row(Modifier.fillMaxWidth().selectable(track == option, enabled = stage !in setOf(Stage.Running, Stage.Interrupted, Stage.Checking), role = Role.RadioButton) { track = option }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = track == option, onClick = null, modifier = Modifier.size(48.dp))
                                Column(Modifier.padding(start = 8.dp)) {
                                    Text(option, style = Type.name, color = p.text)
                                    Text(if (option == "Release") "Stable, published builds" else "Development builds; may be untested", style = Type.small, color = p.textMuted)
                                }
                            }
                        }
                    }
                    Text("Track changes do not install an update.", style = Type.small, color = p.textMuted)
                }
            }
            Card(colors = CardDefaults.cardColors(containerColor = p.surface), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Installed · Release 1.4.2 · build 142", style = Type.label, color = p.text)
                    if (track == "Dev") Text("Selected Dev track · changes no installed files", style = Type.small, color = p.textMuted)
                    Text("PROPOSED capability · Not available on a real host", style = Type.small, color = p.accent)
                    Text(when(stage) {
                        Stage.Available -> "A newer $track build is shown here when the host can verify one."
                        Stage.Preview -> "Preview is read-only. Check every affected sandbox and service before confirming."
                        Stage.Confirm -> "Confirm once for this host-wide update. This state is shown in the confirmation dialog."
                        Stage.Running -> "Update in progress. If the connection ends, check this operation after reconnecting."
                        Stage.Interrupted -> "Connection lost during the update. The operation may have reached the host; its outcome is not known."
                        Stage.Checking -> "Checking the status of this operation. No update request is sent."
                        Stage.Unknown -> "Host unreachable. Outcome unknown; reconnect only checks this operation. No update is resent."
                        Stage.Restored -> "Update failed. Host report says the Enclos binary and databases were restored. Service states are reported separately and may need checking."
                        Stage.Recovery -> "Recovery required. Files are not confirmed restored and the host may need repair. Do not start another update."
                        Stage.Success -> "Update complete · $track 1.4.3 · build 143. Host reports the prior service states resumed."
                    }, style = Type.body, color = p.text, modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                        contentDescription = "${stage.label}. $statusAnnouncement"
                    })
                    if (stage == Stage.Available) Text("$track 1.4.3 · build 143\nNotes: maintenance and compatibility updates", style = Type.small, color = p.textMuted)
                }
            }
            if (stage == Stage.Preview || stage == Stage.Confirm || stage == Stage.Available) {
                Text("Before you continue", style = Type.label, color = p.text)
                Text("The host may restart services. Newer session or network records may be lost if data is restored. Policies, secrets and sandbox home contents are not rolled back; actions already performed by agents cannot be undone.", style = Type.small, color = p.textMuted)
                Text("Preview · fake host laptop · proposed provenance: Enclos release workflow · verified mark required", style = Type.small, color = p.text)
                Text("Target · $track 1.4.3 · build 143 · commit 7ac41d2 · SHA-256 verified (fake data)", style = Type.code, color = p.text)
                Text("Notes · maintenance and compatibility updates", style = Type.small, color = p.textMuted)
                Text("Affected · bridge, proxy and runtime services may stop; fake sandbox ‘research’ had bridge, proxy and runtime services running; sandbox ‘ops’ was stopped. Existing agent actions are not reversed.", style = Type.small, color = p.textMuted)
                Text("Preview and all host-update behavior are proposed; this screen uses fake data only.", style = Type.small, color = p.accent)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ActionButton("Review preview", enabled = stage == Stage.Available, onClick = { moveTo(Stage.Preview) })
                    ActionButton("Update…", enabled = stage == Stage.Preview, onClick = { showConfirm = true; moveTo(Stage.Confirm) })
                }
            }
            if (stage == Stage.Interrupted) ActionButton("Reconnect and check", onClick = { moveTo(Stage.Checking); checking = true })
            if (stage == Stage.Checking && checking) {
                LaunchedEffect(stage) { kotlinx.coroutines.delay(900); checking = false; moveTo(Stage.Unknown) }
            }
            if (stage == Stage.Unknown) ActionButton("Check operation again", onClick = { moveTo(Stage.Checking); checking = true })
            if (stage == Stage.Restored) {
                Text("Restored files do not prove that services are running.", style = Type.small, color = p.textMuted)
                Text("Bridge · status not verified\nProxy · status not verified\nRuntime · status not verified", style = Type.code, color = p.text)
            }
            if (stage == Stage.Recovery) {
                Text("Do not retry the update. Keep this host available for recovery.", style = Type.small, color = p.textMuted)
                Text("Proposed recovery checklist · fake data", style = Type.label, color = p.text)
                Text("1. Preserve the operation record.\n2. Inspect host logs and restored files.\n3. Verify each service before resuming.", style = Type.body, color = p.text)
            }
            ExposedDropdownMenuBox(
                expanded = showStageMenu,
                onExpandedChange = { showStageMenu = it },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = "Prototype state selector. Current state: ${stage.label}"
                },
            ) {
                OutlinedTextField(
                    value = stage.label,
                    onValueChange = {},
                    readOnly = true,
                    singleLine = false,
                    label = { Text("Prototype state") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showStageMenu) },
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = p.text,
                        unfocusedTextColor = p.text,
                        focusedBorderColor = p.accent,
                        unfocusedBorderColor = p.textMuted,
                    ),
                )
                ExposedDropdownMenu(expanded = showStageMenu, onDismissRequest = { showStageMenu = false }) {
                    Stage.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label, style = Type.body, color = p.text) },
                            onClick = {
                                showStageMenu = false
                                if (option == Stage.Checking) {
                                    checking = true
                                    moveTo(Stage.Checking)
                                } else {
                                    checking = false
                                    moveTo(option)
                                }
                            },
                            modifier = Modifier.semantics {
                                contentDescription = "Show prototype state: ${option.label}"
                            },
                        )
                    }
                }
            }
        }
    }

    if (showConfirm) AlertDialog(
        onDismissRequest = { showConfirm = false; if (stage == Stage.Confirm) moveTo(Stage.Preview) },
        title = { Text("Update this host?", style = Type.heading) },
        text = { Text("Host laptop · Install $track 1.4.3 · build 143 (commit 7ac41d2)\n\nAffected: bridge, proxy, runtime services; ‘research’ was running and ‘ops’ stopped. Policies, secrets and sandbox home contents are not rolled back; newer session/network records may be lost, and agent actions cannot be undone. This fake preview uses proposed capability only.", style = Type.body) },
        confirmButton = { TextButton(onClick = { showConfirm = false; moveTo(Stage.Running) }) { Text("Confirm host update") } },
        dismissButton = { TextButton(onClick = { showConfirm = false; moveTo(Stage.Preview) }) { Text("Cancel") } },
    )
}

private fun android.content.Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
