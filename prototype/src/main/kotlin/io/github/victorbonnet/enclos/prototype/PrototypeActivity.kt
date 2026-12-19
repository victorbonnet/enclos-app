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
    Restored("Failed · rollback confirmed"), Recovery("Recovery needed"), Success("Completed"),
}

private const val ORIGINAL_BUILD = "Release 1.4.2 · build 142"

private data class Preview(
    val track: String,
    val build: String = "$track 1.4.3 · build 143",
    val commit: String = "7ac41d2",
    val workflow: String = "Enclos $track workflow",
    val notes: String = "Maintenance and compatibility updates",
    val affected: String = "The host bridge will restart. In research, the proxy and runtime will stop. " +
        "In ops, both services are already stopped.",
)

// The selector can jump straight to any fixture, including the actual confirmation dialog.
private data class Scenario(
    val stage: Stage = Stage.Available,
    val offer: Preview = Preview("Release"),
    val snapshot: Preview? = null,
) {
    val canSelectTrack get() = stage == Stage.Available || stage == Stage.Preview

    fun selectTrack(track: String) =
        if (canSelectTrack && track != offer.track) Scenario(offer = Preview(track)) else this

    fun show(next: Stage) = copy(
        stage = next,
        snapshot = if (next == Stage.Available) null else snapshot ?: offer,
    )

    fun advance(from: Stage, reviewed: Preview): Scenario = when {
        stage != from -> this
        reviewed !== snapshot || reviewed != offer -> show(Stage.Available)
        stage == Stage.Preview -> show(Stage.Confirm)
        stage == Stage.Confirm -> show(Stage.Running)
        else -> this
    }
}

@Composable
private fun HostUpdatePrototype() {
    val p = palette
    val context = LocalContext.current
    var scenario by remember { mutableStateOf(Scenario()) }
    val stage = scenario.stage
    val track = scenario.offer.track
    val snapshot = scenario.snapshot
    var showStageMenu by remember { mutableStateOf(false) }
    val scroll = rememberScrollState()

    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) {
        val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
        context.findActivity()?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    fun moveTo(next: Stage) {
        scenario = scenario.show(next)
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
                            Row(Modifier.fillMaxWidth().selectable(track == option, enabled = scenario.canSelectTrack, role = Role.RadioButton) {
                                scenario = scenario.selectTrack(option)
                            }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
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
                    val installed = when (stage) {
                        Stage.Success -> "Installed · ${requireNotNull(snapshot).build}"
                        Stage.Available, Stage.Preview, Stage.Confirm, Stage.Restored -> "Installed · $ORIGINAL_BUILD"
                        else -> "Before update · $ORIGINAL_BUILD"
                    }
                    Text(installed, style = Type.label, color = p.text)
                    if (scenario.canSelectTrack && track == "Dev") Text("Selected Dev track · changes no installed files", style = Type.small, color = p.textMuted)
                    Text("PROPOSED capability · Not available on a real host", style = Type.small, color = p.accent)
                    Text(when(stage) {
                        Stage.Available -> "A newer $track build is shown here when the host can verify one."
                        Stage.Preview -> "Preview is read-only. Check every affected sandbox and service before confirming."
                        Stage.Confirm -> "Confirm once for this host-wide update. This state is shown in the confirmation dialog."
                        Stage.Running -> "Update in progress. If the connection ends, check this operation after reconnecting."
                        Stage.Interrupted -> "Connection lost during the update. The operation may have reached the host; its outcome is not known."
                        Stage.Checking -> "Checking the status of this operation. No update request is sent."
                        Stage.Unknown -> "Host unreachable. Outcome unknown; reconnect only checks this operation. No update is resent."
                        Stage.Restored -> "Update failed. The host confirmed restoration of the previous Enclos binary and both sandbox databases. Some service states remain unverified."
                        Stage.Recovery -> "Recovery required. Files are not confirmed restored and the host may need repair. Do not start another update."
                        Stage.Success -> "Update complete · ${requireNotNull(snapshot).build}. The host bridge is running."
                    }, style = Type.body, color = p.text, modifier = Modifier.semantics {
                        liveRegion = LiveRegionMode.Polite
                    })
                    if (stage == Stage.Available) Text("${scenario.offer.build}\nNotes · ${scenario.offer.notes}", style = Type.small, color = p.textMuted)
                }
            }
            if (stage == Stage.Available) {
                ActionButton("Review preview") { moveTo(Stage.Preview) }
            }
            if (stage == Stage.Preview || stage == Stage.Confirm) {
                val preview = requireNotNull(snapshot)
                Text("Before you continue", style = Type.label, color = p.text)
                Text("The host may restart services. Newer session or network records may be lost if data is restored. Policies, secrets and sandbox home contents are not rolled back; actions already performed by agents cannot be undone.", style = Type.small, color = p.textMuted)
                Text("Preview · fake host laptop · proposed provenance: ${preview.workflow} · verified mark required", style = Type.small, color = p.text)
                Text("Target · ${preview.build} · commit ${preview.commit} · SHA-256 verified (fake data)", style = Type.code, color = p.text)
                Text("Notes · ${preview.notes}", style = Type.small, color = p.textMuted)
                Text("Affected · ${preview.affected}", style = Type.small, color = p.textMuted)
                Text("Preview and all host-update behavior are proposed. This screen uses fake data only.", style = Type.small, color = p.accent)
                ActionButton("Update…", enabled = stage == Stage.Preview) {
                    scenario = scenario.advance(Stage.Preview, preview)
                }
            }
            if (stage == Stage.Interrupted) ActionButton("Reconnect and check") { moveTo(Stage.Checking) }
            if (stage == Stage.Checking) {
                LaunchedEffect(stage) { kotlinx.coroutines.delay(900); moveTo(Stage.Unknown) }
            }
            if (stage == Stage.Unknown) ActionButton("Check operation again") { moveTo(Stage.Checking) }
            if (stage == Stage.Success) {
                Text("research · Proxy and runtime restarted and are running.", style = Type.body, color = p.text)
                Text("ops · Proxy and runtime remained stopped.", style = Type.body, color = p.text)
            }
            if (stage == Stage.Restored) {
                Text("Host bridge · Running again.", style = Type.body, color = p.text)
                Text("research · Database restored. Proxy running again. Runtime status unverified.", style = Type.body, color = p.text)
                Text("ops · Database restored. Proxy remains stopped. Runtime status unverified.", style = Type.body, color = p.text)
                ActionButton("Dismiss") { moveTo(Stage.Available) }
            }
            if (stage == Stage.Recovery) {
                Text("Do not retry the update. Keep this host available for recovery.", style = Type.small, color = p.textMuted)
                Text("Proposed recovery checklist · fake data", style = Type.label, color = p.text)
                Text("1. Preserve the operation record.\n2. Inspect host logs and verify the binary and databases.\n3. Verify each service before resuming.", style = Type.body, color = p.text)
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
                                moveTo(option)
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

    if (stage == Stage.Confirm) {
        val preview = requireNotNull(snapshot)
        AlertDialog(
            onDismissRequest = { moveTo(Stage.Preview) },
            title = { Text("Update this host?", style = Type.heading) },
            text = {
                Text(
                    "Host laptop · Install ${preview.build} (commit ${preview.commit})\n" +
                        "${preview.workflow} · ${preview.notes}\n\n${preview.affected}\n\n" +
                        "Policies, secrets and sandbox home contents are not rolled back. Newer session or network " +
                        "records may be lost, and agent actions cannot be undone. Fake preview only.",
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    style = Type.body,
                )
            },
            confirmButton = {
                TextButton(onClick = { scenario = scenario.advance(Stage.Confirm, preview) }) { Text("Confirm host update") }
            },
            dismissButton = { TextButton(onClick = { moveTo(Stage.Preview) }) { Text("Cancel") } },
        )
    }
}

private fun android.content.Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
