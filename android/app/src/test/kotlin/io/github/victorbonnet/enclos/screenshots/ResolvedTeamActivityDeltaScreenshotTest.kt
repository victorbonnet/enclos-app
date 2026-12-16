package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Fixture-only visual delta for review; no product state or protocol is claimed. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class ResolvedTeamActivityDeltaScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private enum class Classification { VerifiedTeamEpisode, Unknown }
    private enum class Availability { Available, Unavailable }
    private enum class Panel { Thread, TaskSheet }
    private enum class Resolution { Reassigned, Completed }

    private val title = "Update the runtime compatibility notes"
    private val introduction = "Held task: $title\nThe task was waiting for review.\nAssigned to Writer.\nI also sent the release notes."
    private val question = "Should I include the older runtime guide too?"

    @Composable private fun TaskSheetPanel(availability: Availability) {
        val p = palette
        // The real destination is a dismissible bottom sheet. This fixture draws
        // its open surface separately; it never duplicates details in the thread.
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .background(p.bg).border(1.dp, p.line, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Task sheet · open", style = Type.meta, color = p.textMuted)
            Text(title, style = Type.heading, color = p.text)
            Text("No longer held · assigned to Writer", style = Type.small, color = p.textMuted)
            Text("Asked by Lead", style = Type.small, color = p.textMuted)
            if (availability == Availability.Available) {
                Text("Task body and history are available below.", style = Type.body, color = p.text)
                Text("Runtimes", style = Type.meta, color = p.textMuted)
                Text("Hermes and OpenClaw details are supplied by their runtime when available.", style = Type.small, color = p.textMuted)
            } else {
                Text("Details need the host connected.", style = Type.small, color = p.textMuted)
            }
            Text("Close", style = Type.label, color = p.accent, modifier = Modifier.defaultMinSize(minHeight = 48.dp).padding(vertical = 14.dp))
        }
    }

    @Composable private fun ThreadPanel(classification: Classification, availability: Availability, resolution: Resolution) {
        val p = palette
        Column(
            Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Home · Lead", style = Type.meta, color = p.textMuted)
            Text("How is the runtime guide going?", style = Type.body, color = p.text)
            if (classification == Classification.VerifiedTeamEpisode) {
                // It is the real conversation's line/bubble position and task-line pattern,
                // but the history wording is intentionally a proposed delta.
                Text("Update to team task · no longer held", style = Type.meta, color = p.textMuted)
                Text(title, style = Type.body, color = p.text)
                Text(
                    if (resolution == Resolution.Reassigned) "Assigned to Writer · waiting for the next step"
                    else "Done · Writer",
                    style = Type.small, color = p.textMuted,
                )
                Text("Open task", style = Type.label, color = p.accent,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp).clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button, onClickLabel = "Open task") { }.padding(horizontal = 12.dp, vertical = 14.dp))
            } else {
                Text("Task history owner could not be verified", style = Type.meta, color = p.textMuted)
                // Keep all original mixed introduction text readable, unchanged.
                Text(introduction, style = Type.body, color = p.text)
                if (availability == Availability.Unavailable) {
                    Text("Task details need the host connected.", style = Type.small, color = p.textMuted)
                } else {
                    Text("Task details are available from the task sheet.", style = Type.small, color = p.textMuted)
                    Text("Open task", style = Type.label, color = p.accent, modifier = Modifier.defaultMinSize(minHeight = 48.dp).padding(horizontal = 12.dp, vertical = 14.dp))
                }
            }
            Text("The agent asks", style = Type.small, color = p.accent)
            Text(question, style = Type.body, color = p.text)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Include it", style = Type.label, color = p.text, modifier = Modifier.defaultMinSize(minHeight = 48.dp).padding(12.dp))
                Text("Skip question", style = Type.label, color = p.textMuted, modifier = Modifier.defaultMinSize(minHeight = 48.dp).padding(12.dp))
            }
            if (classification == Classification.VerifiedTeamEpisode && availability == Availability.Unavailable) {
                Text("Task details need the host connected.", style = Type.small, color = p.textMuted)
            }
        }
    }

    @Composable private fun Screen(panel: Panel, classification: Classification, availability: Availability, resolution: Resolution) {
        if (panel == Panel.Thread) ThreadPanel(classification, availability, resolution)
        else TaskSheetPanel(availability)
    }

    private fun draw(name: String, panel: Panel, classification: Classification, availability: Availability, resolution: Resolution, look: Look) {
        compose.drawn("resolved-team-$name", look) { Screen(panel, classification, availability, resolution) }
    }

    @Test fun verifiedReassignedThreadLightSmall() = draw("thread-verified-reassigned-light-small", Panel.Thread, Classification.VerifiedTeamEpisode, Availability.Available, Resolution.Reassigned, Look(Phone.Small, false))
    @Test fun verifiedReassignedThreadDarkSmall() = draw("thread-verified-reassigned-dark-small", Panel.Thread, Classification.VerifiedTeamEpisode, Availability.Available, Resolution.Reassigned, Look(Phone.Small, true))
    @Test fun verifiedReassignedThreadLightLargePhone() = draw("thread-verified-reassigned-light-large", Panel.Thread, Classification.VerifiedTeamEpisode, Availability.Available, Resolution.Reassigned, Look(Phone.Large, false))
    @Test fun verifiedReassignedThreadDarkLargePhone() = draw("thread-verified-reassigned-dark-large", Panel.Thread, Classification.VerifiedTeamEpisode, Availability.Available, Resolution.Reassigned, Look(Phone.Large, true))
    @Test fun verifiedReassignedThreadLargeTextLight() = draw("thread-verified-reassigned-light-small-font-1.3", Panel.Thread, Classification.VerifiedTeamEpisode, Availability.Available, Resolution.Reassigned, Look(Phone.Small, false, 1.3f))
    @Test fun verifiedReassignedThreadLargeTextDark() = draw("thread-verified-reassigned-dark-small-font-1.3", Panel.Thread, Classification.VerifiedTeamEpisode, Availability.Available, Resolution.Reassigned, Look(Phone.Small, true, 1.3f))
    @Test fun unknownThreadDetailsAvailable() = draw("thread-unknown-details-available-light-small", Panel.Thread, Classification.Unknown, Availability.Available, Resolution.Reassigned, Look(Phone.Small, false))
    @Test fun verifiedThreadDetailsUnavailable() = draw("thread-verified-details-unavailable-light-small", Panel.Thread, Classification.VerifiedTeamEpisode, Availability.Unavailable, Resolution.Reassigned, Look(Phone.Small, false))
    @Test fun verifiedTaskSheetAvailable() = draw("sheet-verified-available-light-small", Panel.TaskSheet, Classification.VerifiedTeamEpisode, Availability.Available, Resolution.Reassigned, Look(Phone.Small, false))
    @Test fun verifiedTaskSheetUnavailable() = draw("sheet-verified-unavailable-dark-small", Panel.TaskSheet, Classification.VerifiedTeamEpisode, Availability.Unavailable, Resolution.Reassigned, Look(Phone.Small, true))
    @Test fun unknownTaskSheetAvailable() = draw("sheet-unknown-available-light-small", Panel.TaskSheet, Classification.Unknown, Availability.Available, Resolution.Reassigned, Look(Phone.Small, false))
}
