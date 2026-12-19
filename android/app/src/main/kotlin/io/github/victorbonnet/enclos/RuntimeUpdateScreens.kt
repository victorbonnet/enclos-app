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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 8.dp)) {
        // A listing can still describe the version from before the update.
        // Wait for it to confirm the result before retiring a clean success.
        val superseded = supported == true && update is RuntimeUpdate.Finished &&
            update.recorded == true && update.services != UpdatedServices.Unknown &&
            update.version != null && update.version == sandbox.runtimeVersion &&
            sandbox.update?.version?.let { it != update.version } == true
        if (superseded) {
            LaunchedEffect(sandbox.address, update) { actions.dismiss() }
        }
        val card = update?.let(::updateCard)
        if (card == null || superseded) {
            Offer(sandbox, supported, actions.review)
        } else {
            // One card for every state, so a screen reader hears it change.
            StatusCard(card)
            when (update) {
                is RuntimeUpdate.Reading -> Action("Cancel", actions.dismiss)
                is RuntimeUpdate.Unknown -> if (!update.asked) Action("Reconnect and check", actions.check)
                else -> {}
            }
            hostCommand(update, sandbox.name)?.let { HostCommand(it) }
            if (supported == true && reviewable(update)) Action("Review update", actions.review)
            if (update.ended || update is RuntimeUpdate.NoPreview || (update is RuntimeUpdate.Unknown && update.asked)) {
                Action("Dismiss", actions.dismiss)
            }
        }
    }
    if (update is RuntimeUpdate.Confirm) ConfirmUpdate(update.preview, update.error, actions)
}

@Composable
private fun Offer(sandbox: Sandbox, supported: Boolean?, review: () -> Unit) {
    val newer = sandbox.outdated == true
    when {
        supported == true && newer -> {
            Gap(14.dp)
            PrimaryButton("Update", onClick = review)
        }
        // Only of a sandbox its host listed: one known from its agents alone has no state.
        supported == true && sandbox.outdated == null && sandbox.state != null -> Note(
            if (sandbox.release == null) "Latest version unavailable. Update status is unknown."
            else "Installed version unavailable. Update status is unknown.",
        )
        supported == false && newer -> Note("This host does not support runtime updates from the app.")
        else -> {}
    }
}

internal class UpdateCard(val title: String, val body: String, val busy: Boolean = false)

/** What the card says of [update]; null when the page shows the button instead. */
internal fun updateCard(update: RuntimeUpdate): UpdateCard? = when (update) {
    is RuntimeUpdate.Confirm -> null
    is RuntimeUpdate.Reading -> UpdateCard("Checking sandbox…", "The host is reading what an update would interrupt. Nothing is updated yet.", busy = true)
    is RuntimeUpdate.NoPreview -> UpdateCard("Update not available", update.why)
    is RuntimeUpdate.Submitting -> UpdateCard("Waiting for host…", "The host has not confirmed that the update started.", busy = true)
    is RuntimeUpdate.Running -> UpdateCard("Updating runtime…", "The host accepted the update. The runtime update is in progress.", busy = true)
    is RuntimeUpdate.Finished -> UpdateCard(
        "Update finished",
        listOfNotNull(
            "Installed version: ${update.version ?: "not known"}",
            servicesLine(update.services),
            when (update.recorded) {
                true -> null
                false -> "The host could not record the update's end in its audit log."
                null -> "The host did not confirm whether the update's end was recorded in its audit log."
            },
        ).joinToString("\n"),
    )
    is RuntimeUpdate.Failed -> UpdateCard(
        "Update failed",
        when (update.why) {
            UpdateFailure.UpdaterFailed -> "The updater failed."
            UpdateFailure.TimedOut -> "The updater was stopped at the host's time limit."
            UpdateFailure.NotCompleted -> "The update ended early on the host."
            UpdateFailure.Unknown -> "The host did not say why."
        } + " ${servicesLine(update.services)}. Check the sandbox on the host.",
    )
    is RuntimeUpdate.Cancelled -> UpdateCard("Update cancelled", "A stop on the host cancelled the update. ${servicesLine(update.services)}.")
    RuntimeUpdate.PreviewChanged -> UpdateCard("Preview changed", "The sandbox changed since this preview, or the preview expired. Nothing was updated. Review a new preview before confirming.")
    is RuntimeUpdate.NotStarted -> UpdateCard("Update not started", "${update.why ?: "The host could not start the update."}\nNothing was updated.")
    is RuntimeUpdate.Unknown -> UpdateCard(
        "Outcome unknown",
        if (update.asked) {
            "The host cannot say how the update ended. It may still be updating. Check the sandbox on the host. A missing result does not mean the update did not start."
        } else {
            "The host did not confirm the result. It may still be updating. Reconnect and check with the host. A missing result does not mean the update did not start."
        },
    )
}

/** States a new preview follows from. The host refuses one while anything of an earlier update may run. */
private fun reviewable(update: RuntimeUpdate) = update is RuntimeUpdate.NoPreview || update is RuntimeUpdate.PreviewChanged ||
    update is RuntimeUpdate.NotStarted || (update is RuntimeUpdate.Unknown && update.asked)

/** Where the host says more: the bridge's log of why an update ended early, or the sandbox's services' logs. */
internal fun hostCommand(update: RuntimeUpdate, sandbox: String): String? = when {
    update is RuntimeUpdate.Failed && update.why == UpdateFailure.NotCompleted -> "enclos app log"
    update is RuntimeUpdate.NotStarted && update.why == null -> "enclos app log"
    update is RuntimeUpdate.Unknown && update.asked -> "enclos app log"
    update is RuntimeUpdate.Failed -> "enclos logs $sandbox"
    update is RuntimeUpdate.Finished && update.services == UpdatedServices.Unknown -> "enclos logs $sandbox"
    else -> null
}

/** What the update interrupts, and the person's yes: nothing is sent before it. */
@Composable
private fun ConfirmUpdate(preview: UpdatePreview, error: String?, actions: UpdateActions) {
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
                if (error != null) {
                    Text(error, style = Type.small, color = p.text)
                }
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

/** A command to run on the host: a tap copies it. */
@Composable
private fun HostCommand(command: String) {
    val context = LocalContext.current
    ActionButton("Check on host: $command", Modifier.fillMaxWidth().semantics { contentDescription = "Copy the host command $command" }, wrap = true) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Command", command))
    }
}

@Composable
private fun StatusCard(card: UpdateCard) {
    val p = palette
    Gap(16.dp)
    Column(
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .clip(RoundedCornerShape(16.dp)).background(p.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (card.busy) CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp, color = p.accent)
            Text(card.title, style = Type.name.copy(fontWeight = FontWeight.SemiBold), color = p.text)
        }
        Text(card.body, style = Type.small, color = p.textMuted)
    }
}
