package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.AgentTask
import io.github.victorbonnet.enclos.TaskState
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

    private enum class State { VerifiedResolved, UnknownProof }
    private enum class Destination { Available, Unavailable }

    private val task = AgentTask(
        host = "studio", id = "t_42", title = "Update the runtime compatibility notes",
        assignee = "lab/writer", askedBy = "lab/lead", conversation = "home.lab.lead",
        state = TaskState.Done, since = 1_798_900_000, summary = "Notes checked; task complete.",
        placed = 1_798_892_800,
    )

    @Composable private fun TaskDetails(destination: Destination) {
        val p = palette
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(p.bg).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Task details · proposal", style = Type.meta, color = p.textMuted)
            Text(task.title, style = Type.heading, color = p.text)
            Text("Done · Writer", style = Type.small, color = p.textMuted)
            Text("Notes checked; task complete.", style = Type.body, color = p.text)
            if (destination == Destination.Unavailable) {
                Text("Task details are unavailable on this phone. The original conversation text is still shown above.", style = Type.body, color = p.text)
            } else {
                Text("This task is shown as a proposed destination only; no navigation is implemented by this fixture.", style = Type.small, color = p.textMuted)
            }
        }
    }

    @Composable private fun TaskAccess(destination: Destination) {
        val p = palette
        if (destination == Destination.Available) {
            Text(
                "View task", style = Type.small.copy(fontWeight = FontWeight.SemiBold), color = p.accent,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = "View task") { }
                    .defaultMinSize(minHeight = 48.dp).padding(horizontal = 14.dp, vertical = 12.dp),
            )
        } else {
            Text("Task details unavailable on this phone", style = Type.small, color = p.textMuted)
        }
    }

    @Composable private fun Screen(state: State, destination: Destination) {
        val p = palette
        Column(
            Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Home · Lead", style = Type.meta, color = p.textMuted)
            if (state == State.VerifiedResolved) {
                // Fully classified synthetic case: line belongs only to a team-held task episode.
                Text("Review the compatibility notes when you have a moment.", style = Type.body, color = p.text)
                Text("Team task · completed", style = Type.small, color = p.textMuted)
                Text(task.title, style = Type.body, color = p.text)
                Text("Done · Writer · task details", style = Type.small, color = p.textMuted)
                Text("Notes checked; task complete.", style = Type.small, color = p.textMuted)
            } else {
                Text("History details unavailable", style = Type.small, color = p.textMuted)
                // Mixed original introduction stays intact; do not extract/compact a task line.
                Text(
                    "Held task: Update the runtime compatibility notes\nThe task was waiting for review.\nAssigned to Writer.\nI also sent the release notes.",
                    style = Type.body, color = p.text,
                )
            }
            TaskAccess(destination)
            if (destination == Destination.Available) TaskDetails(destination)
            Text("The agent asks", style = Type.small, color = p.accent)
            Text("Should I include the older runtime guide too?", style = Type.body, color = p.text)
            Text("Include it", style = Type.small, color = p.text, modifier = Modifier.defaultMinSize(minHeight = 48.dp).padding(12.dp))
            Text("Skip question", style = Type.small, color = p.textMuted, modifier = Modifier.defaultMinSize(minHeight = 48.dp).padding(12.dp))
            Text("Runtimes", style = Type.meta, color = p.textMuted)
            Text("Hermes · task details available in this proposal.", style = Type.body, color = p.text)
            Text("OpenClaw · when task details are unsupported or unknown, keep the full introduction; do not infer a resolved team task.", style = Type.body, color = p.text)
            if (state == State.UnknownProof) {
                Text(
                    "Task details are unavailable on this phone. The original conversation text above remains available.",
                    style = Type.body, color = p.text,
                )
            } else {
                Text("Task details remain separate from this question.", style = Type.small, color = p.textMuted)
            }
        }
    }

    private fun draw(state: State, destination: Destination, look: Look) {
        compose.drawn("resolved-team-${state.name.lowercase()}-${destination.name.lowercase()}", look) { Screen(state, destination) }
    }

    @Test fun verifiedLightSmall() = draw(State.VerifiedResolved, Destination.Available, Look(Phone.Small, false))
    @Test fun verifiedDarkSmall() = draw(State.VerifiedResolved, Destination.Available, Look(Phone.Small, true))
    @Test fun verifiedLightLargePhone() = draw(State.VerifiedResolved, Destination.Available, Look(Phone.Large, false))
    @Test fun verifiedDarkLargePhone() = draw(State.VerifiedResolved, Destination.Available, Look(Phone.Large, true))
    @Test fun verifiedLargeTextLight() = draw(State.VerifiedResolved, Destination.Available, Look(Phone.Small, false, 1.3f))
    @Test fun verifiedLargeTextDark() = draw(State.VerifiedResolved, Destination.Available, Look(Phone.Small, true, 1.3f))
    @Test fun unknownLightSmall() = draw(State.UnknownProof, Destination.Unavailable, Look(Phone.Small, false))
    @Test fun unknownDarkSmallLargeText() = draw(State.UnknownProof, Destination.Unavailable, Look(Phone.Small, true, 1.3f))
}
