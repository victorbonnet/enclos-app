package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.victorbonnet.enclos.ui.*

/** Fake-data-only host connection presentation. No bridge or retry is called. */
class PrototypeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { EnclosTheme { ConnectionHelpPrototype() } }
    }
}

private enum class ViewState(val label: String) {
    Failure("Host not answering"),
    Unknown("Unclassified failure · sample"),
    Recovered("Recovered · sample only"),
}

@Composable
private fun ConnectionHelpPrototype() {
    val p = palette
    val context = LocalContext.current
    var state by remember { mutableStateOf(ViewState.Failure) }
    var details by remember { mutableStateOf(false) }
    var showMenu by remember { mutableStateOf(false) }
    val dark = isSystemInDarkTheme()
    LaunchedEffect(dark) {
        val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
        context.findActivity()?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    }

    GlassScaffold(insets = WindowInsets.navigationBars, top = {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Hosts", style = Type.label, color = p.textMuted, modifier = Modifier.defaultMinSize(minHeight = 48.dp).wrapContentHeight())
                Spacer(Modifier.width(16.dp))
                Text("Host laptop", style = Type.heading.copy(fontSize = 18.sp), color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
    }) { room ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(room).padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).background(if (state == ViewState.Recovered) p.accent else p.textMuted, shape = androidx.compose.foundation.shape.CircleShape))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        when (state) {
                            ViewState.Failure -> "Host not answering"
                            ViewState.Unknown -> "Connection ended · sample"
                            ViewState.Recovered -> "Connected · sample only"
                        },
                        style = Type.small,
                        color = p.text,
                        modifier = Modifier.semantics { heading() },
                    )
                    if (state == ViewState.Failure) {
                        Text(
                            "Check the address, Tailscale on this phone, and whether the host is available. If it is, check enclos app serve is running.",
                            style = Type.small,
                            color = p.textMuted,
                        )
                        TextButton(onClick = { details = !details }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                            Text(if (details) "Hide details" else "Show details", style = Type.label, color = p.accent)
                        }
                        if (details) Text("Sample technical detail: connection attempt did not complete.", style = Type.code, color = p.textMuted)
                    }
                    if (state == ViewState.Unknown) {
                        Text("The host could not be reached. Check the address, Tailscale on this phone and whether the host is available.", style = Type.small, color = p.textMuted)
                        TextButton(onClick = { details = !details }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                            Text(if (details) "Hide details" else "Show details", style = Type.label, color = p.accent)
                        }
                        if (details) Text("Sample technical detail: the connection ended before a reason was available.", style = Type.code, color = p.textMuted)
                    }
                    if (state == ViewState.Recovered) {
                        Text("Sample host data below; this is not a live connection and no authentication occurred.", style = Type.small, color = p.textMuted)
                    }
                }
            }
            Text("https://host.example.test:443", style = Type.code, color = p.textFaint)
            if (state != ViewState.Recovered) {
                TextButton(onClick = { /* Visual only; never connects or retries. */ }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                    Text("Reconnect · sample only", style = Type.label, color = p.accent)
                }
            }
            when (state) {
                ViewState.Failure -> {
                    Text("It may be off, asleep or offline, or enclos app serve is not running there. Check too that Tailscale is connected on this phone.", style = Type.small, color = p.textMuted)
                    TextButton(onClick = { details = !details }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text(if (details) "Hide details" else "Show details", style = Type.label, color = p.accent)
                    }
                    if (details) Text("Sample technical detail: connection attempt did not complete.", style = Type.code, color = p.textMuted)
                }
                ViewState.Unknown -> {
                    Text("The host could not be reached. Check the address, Tailscale on this phone and whether the host is available.", style = Type.small, color = p.textMuted)
                    TextButton(onClick = { details = !details }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                        Text(if (details) "Hide details" else "Show details", style = Type.label, color = p.accent)
                    }
                    if (details) Text("Sample technical detail: the connection ended before a reason was available.", style = Type.code, color = p.textMuted)
                }
                ViewState.Recovered -> Text("Sample connected layout only. This is not a live connection and no host authentication occurred.", style = Type.small, color = p.textMuted)
            }
            Text("Sandboxes", style = Type.name, color = p.text)
            SampleSandboxRow("production")
            if (state == ViewState.Failure || state == ViewState.Recovered) SampleSandboxRow("staging")
            if (state == ViewState.Recovered) {
                Text("Usage", style = Type.name, color = p.text)
                Text("Sample usage content; no host data is loaded.", style = Type.small, color = p.textMuted)
                Text("Audit", style = Type.name, color = p.text)
                Text("Sample audit content; no host data is loaded.", style = Type.small, color = p.textMuted)
            } else {
                Text("Usage", style = Type.name, color = p.text)
                Text("Connect to this host to see its usage.", style = Type.small, color = p.textMuted)
                Text("Audit", style = Type.name, color = p.text)
                Text("Connect to this host to see its audit.", style = Type.small, color = p.textMuted)
            }
            Text("PROTOTYPE · FAKE DATA · NO CONNECTION", style = Type.meta, color = p.accent)
            ExposedDropdownMenuBox(expanded = showMenu, onExpandedChange = { showMenu = it }, modifier = Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = state.label,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Prototype state") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = showMenu) },
                    modifier = Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable).fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = p.text, unfocusedTextColor = p.text, focusedBorderColor = p.accent, unfocusedBorderColor = p.textMuted),
                )
                ExposedDropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                    ViewState.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label, style = Type.body, color = p.text) },
                            onClick = { showMenu = false; state = option; details = false },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SampleSandboxRow(name: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(name, style = Type.name, color = palette.text)
        Text("Sample runtime", style = Type.small, color = palette.textMuted)
    }
}

private fun android.content.Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
