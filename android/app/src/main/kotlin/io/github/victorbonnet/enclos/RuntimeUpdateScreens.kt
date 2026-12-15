package io.github.victorbonnet.enclos

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.ActionButton
import io.github.victorbonnet.enclos.ui.Gap
import io.github.victorbonnet.enclos.ui.PrimaryButton
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/** What the person can do about a runtime update. */
internal class UpdateActions(
    val review: () -> Unit = {},
    val confirm: () -> Unit = {},
    val dismiss: () -> Unit = {},
    val check: () -> Unit = {},
)

/**
 * A sandbox's runtime update, under what it runs on (enclos ADR 0074):
 * [supported] is whether its connected host runs updates for this device,
 * null while that is not known.
 */
@Composable
internal fun RuntimeUpdateSection(sandbox: Sandbox, supported: Boolean?, update: RuntimeUpdate?, actions: UpdateActions) {
    if (sandbox.runtime == null) return
    val newer = sandbox.outdated == true
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
        when (update) {
            null, is RuntimeUpdate.Confirm -> when {
                supported == true && newer -> {
                    Gap(14.dp)
                    PrimaryButton("Update", onClick = actions.review)
                }
                supported == true && sandbox.outdated == null -> Note("Latest version unavailable. Update status is unknown.")
                supported == false && newer -> Note("This host does not support runtime updates from the app.")
                else -> {}
            }
            is RuntimeUpdate.Reading -> StatusCard("Checking sandbox…", "The host is reading what an update would interrupt. Nothing is updated yet.", busy = true)
            is RuntimeUpdate.NoPreview -> {
                StatusCard("Update not available", update.why)
                if (supported == true) Action("Review update", actions.review)
                Action("Dismiss", actions.dismiss)
            }
            is RuntimeUpdate.Submitting -> StatusCard("Waiting for host…", "The host has not confirmed that the update started.", busy = true)
            is RuntimeUpdate.Running -> StatusCard("Updating runtime…", "The host accepted the update. The runtime update is in progress.", busy = true)
            is RuntimeUpdate.Finished -> {
                StatusCard(
                    "Update finished",
                    listOfNotNull(
                        "Installed version: ${update.version ?: "not known"}",
                        servicesLine(update.services),
                        "The host could not record the update's end in its audit log.".takeIf { !update.recorded },
                    ).joinToString("\n"),
                )
                if (update.services == UpdatedServices.Unknown) LogsCommand(sandbox.name)
                Action("Dismiss", actions.dismiss)
            }
            is RuntimeUpdate.Failed -> {
                StatusCard(
                    "Update failed",
                    when (update.why) {
                        UpdateFailure.UpdaterFailed -> "The updater failed."
                        UpdateFailure.TimedOut -> "The updater was stopped at the host's time limit."
                        UpdateFailure.NotCompleted -> "The update ended early on the host."
                        UpdateFailure.Unknown -> "The host did not say why."
                    } + " ${servicesLine(update.services)}. Check the sandbox on the host.",
                )
                LogsCommand(sandbox.name)
                Action("Dismiss", actions.dismiss)
            }
            is RuntimeUpdate.Cancelled -> {
                StatusCard("Update cancelled", "A stop on the host cancelled the update. ${servicesLine(update.services)}.")
                Action("Dismiss", actions.dismiss)
            }
            RuntimeUpdate.PreviewChanged -> {
                StatusCard("Preview changed", "The sandbox changed since this preview, or the preview expired. Nothing was updated. Review a new preview before confirming.")
                if (supported == true) Action("Review update", actions.review)
                Action("Dismiss", actions.dismiss)
            }
            is RuntimeUpdate.NotStarted -> {
                StatusCard("Update not started", "${update.why ?: "The host could not start the update."}\nNothing was updated.")
                if (supported == true) Action("Review update", actions.review)
                Action("Dismiss", actions.dismiss)
            }
            is RuntimeUpdate.Unknown -> {
                StatusCard(
                    "Outcome unknown",
                    if (update.asked) {
                        "The host cannot say how the update ended. It may still be updating. Check the sandbox on the host. A missing result does not mean the update did not start."
                    } else {
                        "The host did not confirm the result. It may still be updating. Reconnect and check with the host. A missing result does not mean the update did not start."
                    },
                )
                if (update.asked) {
                    LogsCommand(sandbox.name)
                    // The host refuses a preview while anything of the earlier update may run.
                    if (supported == true) Action("Review update", actions.review)
                    Action("Dismiss", actions.dismiss)
                } else {
                    Action("Reconnect and check", actions.check)
                }
            }
        }
    }
    if (update is RuntimeUpdate.Confirm) ConfirmUpdate(update.preview, sandbox, actions)
}

/** What the update interrupts, and the person's yes: nothing is sent before it. */
@Composable
private fun ConfirmUpdate(preview: UpdatePreview, sandbox: Sandbox, actions: UpdateActions) {
    val p = palette
    AlertDialog(
        onDismissRequest = actions.dismiss,
        title = { Text("Update ${runtimeName(preview.runtime)}?", style = Type.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Host-reported activity entries: ${preview.activity ?: "unknown"}", style = Type.code)
                Text(
                    when (preview.activity) {
                        null -> "The number of running tasks could not be determined."
                        0 -> "No active tasks were reported."
                        else -> "This count is a snapshot of activity entries, not all sessions."
                    },
                    style = Type.small,
                )
                Text("Running turns and tasks will be interrupted; they are not drained or awaited.", style = Type.small)
                Text("Runtime services stop and all open sessions end, even if no tasks are reported.", style = Type.small)
                if (preview.policyMissing.isNotEmpty()) {
                    Text("This sandbox's policy does not allow ${preview.policyMissing.joinToString(", ")}, which the runtime uses. The update may fail.", style = Type.small)
                }
                Text("Installed: ${preview.installed ?: "unknown"} → Available: ${preview.available ?: "unknown"}", style = Type.code)
            }
        },
        confirmButton = { PrimaryButton("Update", onClick = actions.confirm) },
        dismissButton = { ActionButton("Cancel", onClick = actions.dismiss) },
        shape = Shapes.bubble,
        containerColor = p.surface,
        titleContentColor = p.text,
        textContentColor = p.textMuted,
    )
}

private fun servicesLine(services: UpdatedServices) = when (services) {
    UpdatedServices.Running -> "Runtime services running"
    UpdatedServices.Paused -> "Runtime services stay paused"
    UpdatedServices.None -> "No runtime service is installed"
    UpdatedServices.Unknown -> "Runtime service state is unknown"
}

@Composable
private fun Note(text: String) {
    Gap(12.dp)
    Text(text, style = Type.small, color = palette.textMuted)
}

@Composable
private fun Action(text: String, onClick: () -> Unit) = ActionButton(text, Modifier.fillMaxWidth(), wrap = true, onClick = onClick)

/** The host's command that shows the sandbox's logs: a tap copies it. */
@Composable
private fun LogsCommand(sandbox: String) {
    val context = LocalContext.current
    val command = "enclos logs $sandbox"
    Action("Check on host: $command") {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Command", command))
    }
}

@Composable
private fun StatusCard(title: String, body: String, busy: Boolean = false) {
    val p = palette
    Gap(16.dp)
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .clip(RoundedCornerShape(16.dp)).background(p.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (busy) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = p.accent)
            Text(title, style = Type.name.copy(fontWeight = FontWeight.SemiBold), color = p.text)
        }
        Text(body, style = Type.small, color = p.textMuted)
    }
}
