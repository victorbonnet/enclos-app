package io.github.victorbonnet.enclos

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.GlassScaffold
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/** Design-only, fake-data proposal. Not wired to app navigation or persistence. */
@Composable
fun EmptyGroupComposerPrototype(dark: Boolean = false, largeText: Boolean = false) {
    EnclosTheme(dark = dark) {
        MaterialTheme {
            var selected by remember { mutableStateOf(setOf<String>()) }
            var drafts by remember {
                mutableStateOf(mapOf(setOf("Alpha") to "Alpha-only draft", setOf("Beta") to "Beta's separate note"))
            }
            var restartIllustration by remember { mutableStateOf(false) }
            var availabilityAnnouncement by remember { mutableStateOf("No members selected. Message unavailable.") }
            fun selectMembers(next: Set<String>) {
                if (selected.isNotEmpty()) drafts = drafts + (selected to (drafts[selected] ?: ""))
                selected = next
                availabilityAnnouncement = if (next.isEmpty()) {
                    "No members selected. Message unavailable."
                } else {
                    "${next.sorted().joinToString(" and ")} selected. Message available."
                }
            }
            val p = palette
            GlassScaffold(
                insets = WindowInsets.navigationBars,
                top = {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 18.dp)) {
                        Text("New group", style = Type.heading, color = p.text)
                    }
                },
                bottom = {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.End) {
                        Button(
                            enabled = selected.isNotEmpty(),
                            onClick = {},
                            modifier = Modifier.heightIn(min = 48.dp),
                            shape = Shapes.control,
                            colors = ButtonDefaults.buttonColors(disabledContainerColor = p.line, disabledContentColor = p.textMuted),
                        ) { Text("Send", style = Type.label) }
                    }
                },
            ) { inset ->
                Column(
                    Modifier.fillMaxSize().padding(inset).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Text("Choose members", style = Type.name, color = p.text)
                    listOf("Alpha", "Beta").forEach { member ->
                        val checked = member in selected
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .toggleable(
                                    value = checked,
                                    role = Role.Checkbox,
                                    onValueChange = { on -> selectMembers(if (on) selected + member else selected - member) },
                                )
                                .semantics(mergeDescendants = true) {
                                    contentDescription = member
                                },
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                                modifier = Modifier.clearAndSetSemantics {},
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                member,
                                style = Type.body,
                                color = p.text,
                                modifier = Modifier.padding(top = 12.dp).clearAndSetSemantics {},
                            )
                        }
                    }
                    Text(
                        availabilityAnnouncement,
                        style = Type.small,
                        color = p.textMuted,
                        modifier = Modifier.fillMaxWidth().semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite },
                    )
                    if (selected.isEmpty()) {
                        Text("No draft is shown for an empty selection.", style = Type.small, color = p.textMuted)
                    } else {
                        Text("Message · ${selected.sorted().joinToString(" + ")}", style = Type.label, color = p.text)
                        OutlinedTextField(
                            value = drafts[selected] ?: "",
                            onValueChange = { drafts = drafts + (selected to it) },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp).semantics { contentDescription = "Draft for ${selected.sorted().joinToString(" and ")}" },
                            label = { Text("Group message") },
                            shape = Shapes.control,
                            textStyle = Type.message,
                        )
                        Text("This text belongs only to this exact selection.", style = Type.small, color = p.textMuted)
                    }
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = Shapes.control,
                        colors = CardDefaults.cardColors(containerColor = p.surface),
                        border = BorderStroke(1.dp, p.line),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Restart illustration · not persistence", style = Type.label, color = p.text)
                            Spacer(Modifier.height(6.dp))
                            Text(
                                "Illustration only: reopening might restore a draft if existing storage supports this exact selection. Persistence and selection identity after process death are unverified.",
                                style = Type.small,
                                color = p.textMuted,
                            )
                            if (restartIllustration) {
                                Text("Illustrative reopened state for ${selected.takeIf { it.isNotEmpty() }?.sorted()?.joinToString(" + ") ?: "no members"}: ${if (selected.isEmpty()) "message unavailable; no draft" else drafts[selected].orEmpty().ifBlank { "no saved draft shown" }}", style = Type.small, color = p.textMuted)
                            }
                            Button(onClick = { restartIllustration = !restartIllustration }, modifier = Modifier.heightIn(min = 48.dp), shape = Shapes.control) {
                                Text(if (restartIllustration) "Hide reopened-state illustration" else "Show reopened-state illustration", style = Type.label)
                            }
                        }
                    }
                    Text("Proposal: typing is unavailable until at least one member is selected.", style = Type.small, color = p.textFaint)
                    Spacer(Modifier.size(12.dp))
                }
            }
        }
    }
}
