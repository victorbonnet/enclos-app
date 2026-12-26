package io.github.victorbonnet.enclos

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.ActionButton
import io.github.victorbonnet.enclos.ui.AppBar
import io.github.victorbonnet.enclos.ui.GlassScaffold
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.IconButton
import io.github.victorbonnet.enclos.ui.PrimaryButton
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/*
 * The approved host-update presentation for an offered build: the update-available
 * page, the review page and the confirmation dialog. They are drawn only from the
 * display text a caller passes in and report taps through the caller's callbacks;
 * nothing here reads a host, changes a track or installs anything. Nothing in the
 * app opens them yet: there is no host-update contract to fill them from.
 */

/**
 * The text the host-update offer screens display, given by the caller as is.
 * The screens neither check nor derive it from a host; no production code
 * builds one yet.
 */
data class HostUpdatePresentation(
    /** "laptop · personal host" */
    val hostLine: String,
    /** "laptop", as named in the review page and the confirmation. */
    val hostName: String,
    /** The track drawn as selected. */
    val track: UpdateTrack,
    /** "Release 1.4.2 · build 142" */
    val installed: String,
    /** "Release 1.4.3 · build 143" */
    val target: String,
    /** "1.4.3", named on the dialog's install action. */
    val targetVersion: String,
    /** "Maintenance and compatibility updates" */
    val notes: String,
    /** "Enclos Release workflow" */
    val workflow: String,
    /** "7ac41d2" */
    val commit: String,
    /** "SHA-256 verified" */
    val verification: String,
    /** What the update will affect, as the review page words it. */
    val affected: String,
    /** The same, as the confirmation words it: what happens now. */
    val affectedNow: String,
)

/**
 * One account of what an update cannot undo, word for word on the review page and
 * in the confirmation, so the person never reads two versions of the same action.
 */
internal const val HOST_UPDATE_RISK = "Policies, secrets and sandbox home contents are not rolled back, newer session or " +
    "network records may be lost if data is restored, and actions already performed by agents cannot be undone."

/** The update-available page: the offered build and its "Review update" action. */
@Composable
fun HostUpdateAvailableScreen(
    content: HostUpdatePresentation,
    back: () -> Unit,
    selectTrack: (UpdateTrack) -> Unit,
    review: () -> Unit,
) {
    val p = palette
    OfferPage(
        content,
        back,
        selectTrack,
        card = {
            Text("Installed · " + content.installed, style = Type.small, color = p.textMuted)
            Text("Install · " + content.target, style = Type.label, color = p.text)
            Text(content.notes, style = Type.small, color = p.textMuted)
            Text(
                "A newer ${content.track.label} build is ready. Nothing changes on this host until you confirm the update.",
                style = Type.body,
                color = p.text,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        below = { PrimaryButton("Review update", onClick = review) },
    )
}

/**
 * The review page: the offered build's details, the shared risk warning and its "Update" action.
 * The caller sets [confirming] while it shows [HostUpdateConfirmDialog] over the page: the page
 * is then drawn as approved behind the dialog, its track rows and "Update" disabled.
 */
@Composable
fun HostUpdatePreviewScreen(
    content: HostUpdatePresentation,
    back: () -> Unit,
    selectTrack: (UpdateTrack) -> Unit,
    update: () -> Unit,
    confirming: Boolean = false,
) {
    val p = palette
    OfferPage(
        content,
        back,
        selectTrack,
        card = {
            Text("Installed · " + content.installed, style = Type.label, color = p.text)
            Text("Install · " + content.target, style = Type.label, color = p.text)
            Text(
                if (confirming) {
                    "Confirm once for this host-wide update. This state is shown in the confirmation dialog."
                } else {
                    "Preview is read-only. Check every affected sandbox and service before confirming."
                },
                style = Type.body,
                color = p.text,
                // Not announced under the dialog, which has its own title and text.
                modifier = if (confirming) Modifier else Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
        below = {
            Text("Before you continue", style = Type.label, color = p.text, modifier = Modifier.semantics { heading() })
            Text(HOST_UPDATE_RISK, style = Type.small, color = p.textMuted)
            Text("Preview · ${content.hostName} · ${content.workflow} · verified mark required", style = Type.small, color = p.text)
            Text("Target · " + content.target, style = Type.code, color = p.text)
            Text("commit ${content.commit} · ${content.verification}", style = Type.code, color = p.textMuted)
            Text("Notes · " + content.notes, style = Type.small, color = p.textMuted)
            Text("Affected · " + content.affected, style = Type.small, color = p.textMuted)
            ActionButton("Update", enabled = !confirming, onClick = update)
        },
        tracksEnabled = !confirming,
    )
}

/**
 * The confirmation over the review page: what happens now, the shared risk warning,
 * and "Install <version>" or "Cancel". Dismissing it is a cancel.
 */
@Composable
fun HostUpdateConfirmDialog(content: HostUpdatePresentation, install: () -> Unit, cancel: () -> Unit) {
    val p = palette
    AlertDialog(
        onDismissRequest = cancel,
        title = { Text("Update this host?", style = Type.name, modifier = Modifier.semantics { heading() }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Install ${content.target} on ${content.hostName} now.", style = Type.body, color = p.text)
                Text(content.affectedNow, style = Type.small, color = p.textMuted)
                Text(HOST_UPDATE_RISK, style = Type.small, color = p.text)
            }
        },
        confirmButton = { PrimaryButton("Install ${content.targetVersion}", onClick = install) },
        dismissButton = { ActionButton("Cancel", onClick = cancel) },
        shape = Shapes.bubble,
        containerColor = p.surface,
        titleContentColor = p.text,
        textContentColor = p.textMuted,
    )
}

/**
 * What the offer pages share: the host, "Enclos itself", the track choice, then the
 * build [card]'s lines in a card and whatever comes [below] it.
 */
@Composable
private fun OfferPage(
    content: HostUpdatePresentation,
    back: () -> Unit,
    selectTrack: (UpdateTrack) -> Unit,
    card: @Composable ColumnScope.() -> Unit,
    below: @Composable ColumnScope.() -> Unit,
    tracksEnabled: Boolean = true,
) {
    val p = palette
    GlassScaffold(
        insets = WindowInsets.navigationBars,
        top = {
            AppBar {
                IconButton(Glyphs.back, "Back", back)
                Text(
                    "Host update",
                    style = Type.heading,
                    color = p.text,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
            }
        },
    ) { room ->
        Column(
            Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState())
                .padding(room).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(content.hostLine, style = Type.code, color = p.textMuted)
            Text("Enclos itself", style = Type.titleLarge, color = p.text, modifier = Modifier.semantics { heading() })
            Text("This changes the Enclos host. Sandbox runtime updates are separate.", style = Type.body, color = p.textMuted)
            OfferTrackCard(content.track, tracksEnabled, selectTrack)
            Column(
                Modifier.fillMaxWidth().clip(Shapes.bubble).background(p.surface).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                content = card,
            )
            below()
        }
    }
}

/**
 * The update track, as approved: both rows selectable, a tap reported to
 * [selectTrack] only. The selection drawn is [selected] as given; a tap changes
 * nothing here. Not [enabled], the rows are dimmed and a line says so.
 */
@Composable
private fun OfferTrackCard(selected: UpdateTrack, enabled: Boolean, selectTrack: (UpdateTrack) -> Unit) {
    val p = palette
    Column(
        Modifier.fillMaxWidth().clip(Shapes.bubble).background(p.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Update track", style = Type.label, color = p.textMuted)
        Column(
            Modifier.fillMaxWidth().selectableGroup()
                .semantics { collectionInfo = CollectionInfo(rowCount = UpdateTrack.entries.size, columnCount = 1) },
        ) {
            OfferTrackRow(UpdateTrack.Release, "Default · stable, published builds", selected == UpdateTrack.Release, enabled, selectTrack)
            OfferTrackRow(UpdateTrack.Dev, "Development builds · not tested by hand · asks before switching", selected == UpdateTrack.Dev, enabled, selectTrack)
        }
        if (!enabled) Text("Track selection is read-only in this state.", style = Type.small, color = p.textMuted)
        Text("Track changes do not install an update.", style = Type.small, color = p.textMuted)
    }
}

/**
 * One track as one radio node: the row's texts leave the accessibility tree and the
 * row itself carries "name. description", its state and a labelled click.
 *
 * The state is given as `toggleableState`, not `selected`: Compose takes the click
 * action off the Android node of a radio button whose `selected` is true. Compose
 * numbers a `selectableGroup`'s rows by `selected` too, so the position is given here.
 */
@Composable
private fun OfferTrackRow(track: UpdateTrack, description: String, selected: Boolean, enabled: Boolean, selectTrack: (UpdateTrack) -> Unit) {
    val p = palette
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled, onClickLabel = "Select ${track.label}", role = Role.RadioButton) { selectTrack(track) }
            .clearAndSetSemantics {
                contentDescription = "${track.label}. $description"
                toggleableState = ToggleableState(selected)
                stateDescription = if (selected) "Selected" else "Not selected"
                collectionItemInfo = CollectionItemInfo(rowIndex = track.ordinal, rowSpan = 1, columnIndex = 0, columnSpan = 1)
            }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, modifier = Modifier.size(48.dp))
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(track.label, style = Type.name, color = p.text)
            Text(description, style = Type.small, color = p.textMuted)
        }
    }
}
