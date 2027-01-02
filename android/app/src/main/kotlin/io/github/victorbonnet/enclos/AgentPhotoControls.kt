package io.github.victorbonnet.enclos

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import io.github.victorbonnet.enclos.ui.AgentPicture
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import io.github.victorbonnet.enclos.ui.AgentInitial
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/** Pattern previews are local. Only the shared photo action launches the system picker. */
@Composable
fun EditableAgentPhoto(model: AppModel, agent: Agent, working: Boolean) {
    val images = model.agentImages
    val allowed = agent.canEditAvatar && model.connected(agent.host) && images.busy[agent.photoKey] == null
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) images.setPhoto(agent.photoKey, uri)
    }
    val key = agent.photoKey
    var choosing by remember(key) { mutableStateOf(false) }
    Box(Modifier.clickable(role = Role.Button, onClickLabel = "Choose avatar") {
        choosing = true
    }.semantics { contentDescription = "${agent.label}'s avatar" }) {
        AgentInitial(agent.label, working, side = 64.dp, photo = key)
    }
    if (choosing) {
        var choice by remember(key) { mutableStateOf(images.dots.saved[key]) }
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text("Choose avatar") },
            text = {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    AgentPicture(key, 64.dp, choice)
                    Text("Dot patterns apply only on this phone.", modifier = Modifier.padding(vertical = 12.dp))
                    Column(Modifier.selectableGroup()) {
                        DotPattern.entries.chunked(3).forEach { patterns ->
                            Row {
                                patterns.forEach { pattern ->
                                    val selected = choice == pattern
                                    Box(
                                        Modifier.size(56.dp)
                                            .then(if (selected) Modifier.border(2.dp, palette.accent, CircleShape) else Modifier)
                                            .selectable(selected, role = Role.RadioButton) { choice = pattern }
                                            .semantics { contentDescription = pattern.label },
                                        contentAlignment = Alignment.Center,
                                    ) { DotAvatar(pattern, 42.dp) }
                                }
                            }
                        }
                    }
                    TextButton(onClick = { choice = null }, enabled = choice != null) {
                        Text(if (images.hasPhoto(key)) "Use shared photo" else "Use default")
                    }
                    if (allowed) TextButton(onClick = {
                        choosing = false
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Text("Choose shared photo") }
                }
            },
            confirmButton = {
                TextButton(onClick = { images.dots.select(key, choice); choosing = false }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { choosing = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun AgentPhotoControls(model: AppModel, agent: Agent) {
    val images = model.agentImages
    val busy = images.busy[agent.photoKey]
    val allowed = agent.canEditAvatar && model.connected(agent.host) && busy == null
    var removing by remember(agent.address) { mutableStateOf(false) }
    LaunchedEffect(agent.address, model.connected(agent.host)) {
        if (model.connected(agent.host)) images.refresh(agent.photoKey)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (images.hasPhoto(agent.photoKey) && images.dots.saved[agent.photoKey] == null) TextButton(enabled = allowed, onClick = { removing = true }) { Text("Remove photo") }
        Text(busy ?: "Photos are shared. Dot patterns stay on this phone.", style = Type.small, color = palette.textMuted)
        images.errors[agent.photoKey]?.let { Text(it, style = Type.small, color = palette.textMuted) }
        val hint = when {
            !model.connected(agent.host) -> "Connect to the host to update the shared photo."
            !agent.supportsAvatars -> "Update the host to enable shared agent photos."
            !agent.canEditAvatar -> "Only the host's person can change this shared photo."
            else -> null
        }
        hint?.let { Text(it, style = Type.small, color = palette.textFaint) }
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text("Remove ${agent.label}'s photo?") },
        text = { Text("This removes the shared photo from connected apps.") },
        confirmButton = { TextButton(onClick = { removing = false; images.removePhoto(agent.photoKey) }, enabled = allowed) { Text("Remove photo") } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text("Cancel") } },
    )
}
