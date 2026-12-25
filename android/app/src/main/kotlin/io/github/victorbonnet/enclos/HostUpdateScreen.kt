package io.github.victorbonnet.enclos

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.ActionButton
import io.github.victorbonnet.enclos.ui.AppBar
import io.github.victorbonnet.enclos.ui.GlassScaffold
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.IconButton
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/**
 * The Enclos host's own update, drawn from a typed [state] only. Nothing in the
 * app opens it yet: the app has no host-update record, so this screen is
 * unreachable until a host supplies one.
 */
@Composable
fun HostUpdateScreen(state: HostUpdateState, back: () -> Unit, dismiss: () -> Unit) {
    when (state) {
        is HostUpdateState.Restored -> RestoredScreen(state, back, dismiss)
    }
}

@Composable
private fun RestoredScreen(state: HostUpdateState.Restored, back: () -> Unit, dismiss: () -> Unit) {
    val p = palette
    val update = state.update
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
            Text(state.host, style = Type.code, color = p.textMuted)
            Text("Enclos itself", style = Type.titleLarge, color = p.text, modifier = Modifier.semantics { heading() })
            Text("This changes the Enclos host. Sandbox runtime updates are separate.", style = Type.body, color = p.textMuted)
            TrackCard(update.installed.track)
            RestoredCard(update.installed)
            // Fixed: this state can only be read from the host's bridge, so the bridge is running again.
            Text("Host bridge · Running again.", style = Type.body, color = p.text)
            update.services.forEach { service ->
                Text(service.line, style = Type.body, color = p.text)
            }
            Text(
                "Possible data loss · Newer session or network records may have been lost when the host state database was restored. Services running again does not show that those records were recovered.",
                style = Type.small,
                color = p.text,
            )
            ActionButton("Dismiss", onClick = dismiss)
        }
    }
}

/** The host's update track, shown read-only: the installed build's [selected] track. */
@Composable
private fun TrackCard(selected: UpdateTrack) {
    val p = palette
    Column(
        Modifier.fillMaxWidth().clip(Shapes.bubble).background(p.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Update track", style = Type.label, color = p.textMuted)
        Column(Modifier.fillMaxWidth().selectableGroup()) {
            TrackChoice(UpdateTrack.Release, "Default · stable, published builds", selected == UpdateTrack.Release)
            TrackChoice(UpdateTrack.Dev, "Development builds · not tested by hand · asks before switching", selected == UpdateTrack.Dev)
        }
        Text("Track selection is read-only in this state.", style = Type.small, color = p.textMuted)
        Text("Track changes do not install an update.", style = Type.small, color = p.textMuted)
    }
}

@Composable
private fun TrackChoice(track: UpdateTrack, description: String, selected: Boolean) {
    val p = palette
    Row(
        Modifier.fillMaxWidth().selectable(selected = selected, enabled = false, role = Role.RadioButton, onClick = {}).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = null,
            enabled = false,
            colors = RadioButtonDefaults.colors(selectedColor = p.accent, unselectedColor = p.textFaint),
        )
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            Text(track.label, style = Type.name, color = p.text)
            Text(description, style = Type.small, color = p.textMuted)
        }
    }
}

/** What the app kept from before it restarted: the installed build and the host's restoration. */
@Composable
private fun RestoredCard(installed: InstalledBuild) {
    val p = palette
    Column(
        Modifier.fillMaxWidth().clip(Shapes.bubble).background(p.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Kept from before the app restarted", style = Type.small, color = p.accent)
        Text("Installed · " + installed.line, style = Type.label, color = p.text)
        Text(
            "Update failed. The host confirmed restoration of the previous Enclos binary and host state database. Some service states remain unverified.",
            style = Type.body,
            color = p.text,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
