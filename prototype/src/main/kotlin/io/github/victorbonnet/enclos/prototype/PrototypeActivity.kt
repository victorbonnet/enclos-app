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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*

/** Fake-data-only host connection presentation. No bridge or retry is called. */
class PrototypeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { EnclosTheme { ConnectionHelpPrototype() } }
    }
}

private enum class ViewState(val label: String) {
    Failure("Host not answering"), Recovered("Recovered — sample only"), Unknown("Unclassified failure"),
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

    GlassScaffold(
        insets = WindowInsets.navigationBars,
        top = {
            Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Hosts", style = Type.label, color = p.accent, modifier = Modifier.clickable { })
                Spacer(Modifier.width(16.dp))
                Text("Host laptop", style = Type.heading, color = p.text, modifier = Modifier.weight(1f).semantics { heading() })
            }
        },
    ) { room ->
        Column(
            Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(room).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Host laptop", style = Type.titleLarge, color = p.text, modifier = Modifier.semantics { heading() })
            Text("100.100.0.1", style = Type.code, color = p.textFaint)

            Card(colors = CardDefaults.cardColors(containerColor = p.surface), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(state.label, style = Type.name, color = p.text)
                    when (state) {
                        ViewState.Failure -> {
                            Text(
                                "Check the address, make sure Tailscale is connected on this phone, and check that the host is available and enclos app serve is running.",
                                style = Type.body,
                                color = p.textMuted,
                            )
                            TextButton(onClick = { details = !details }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                                Text(if (details) "Hide details" else "Show details", style = Type.label)
                            }
                            if (details) Text("Sample technical detail: connection attempt did not complete.", style = Type.code, color = p.textMuted)
                            Button(onClick = { /* Existing reconnect action: visual affordance only. */ }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                                Text("Reconnect", style = Type.label)
                            }
                        }
                        ViewState.Unknown -> {
                            Text("Could not connect. Try again.", style = Type.body, color = p.textMuted)
                            Button(onClick = { /* Existing reconnect action: visual affordance only. */ }, modifier = Modifier.defaultMinSize(minHeight = 48.dp)) {
                                Text("Reconnect", style = Type.label)
                            }
                        }
                        ViewState.Recovered ->
                            Text("Sample recovered view. This is not a live connection.", style = Type.body, color = p.textMuted)
                    }
                }
            }

            Text("PROTOTYPE · FAKE DATA · NO CONNECTION", style = Type.meta, color = p.accent)
            ExposedDropdownMenuBox(expanded = showMenu, onExpandedChange = { showMenu = it }, modifier = Modifier.fillMaxWidth().semantics {
                contentDescription = "Prototype state selector. Current state: ${state.label}"
            }) {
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
                            modifier = Modifier.semantics { contentDescription = "Show prototype state: ${option.label}" },
                        )
                    }
                }
            }
        }
    }
}

private fun android.content.Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}