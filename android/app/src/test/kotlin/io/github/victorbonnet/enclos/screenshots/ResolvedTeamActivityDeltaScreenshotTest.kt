package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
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

    private val task = AgentTask(
        host = "studio", id = "t_42", title = "Update the runtime compatibility notes",
        assignee = "lab/writer", askedBy = "lab/lead", conversation = "home.lab.lead",
        state = TaskState.Done, since = 1_798_900_000, summary = "Notes checked; task complete.",
        placed = 1_798_892_800,
    )

    @Composable private fun Screen(state: State) {
        val p = palette
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Home · Lead", style = Type.meta, color = p.textMuted)
            Text("Review the compatibility notes when you have a moment.", style = Type.body, color = p.text)
            if (state == State.VerifiedResolved) {
                // Proposed copy only: requires episode-bound proof; not asserted by current app code.
                Text("Team task · completed", style = Type.small, color = p.textMuted)
                Text(task.title, style = Type.body, color = p.text)
                Text("Done · Writer · task details", style = Type.small, color = p.textMuted)
                Text("Notes checked; task complete.", style = Type.small, color = p.textMuted)
                Text("View task", style = Type.small, color = p.accent, modifier = Modifier.padding(vertical = 8.dp))
            } else {
                Text("History details unavailable", style = Type.small, color = p.textMuted)
                Text(
                    "The earlier task update is shown below because its team owner and completed state cannot be confirmed.",
                    style = Type.body, color = p.text,
                )
                // Preserve original readable content; don't compact from a screenshot or latest row.
                Text("Held task: Update the runtime compatibility notes\nThe task was waiting for review.\nAssigned to Writer.", style = Type.body, color = p.text)
            }
            Text("The agent asks", style = Type.small, color = p.accent)
            Text("Should I include the older runtime guide too?", style = Type.body, color = p.text)
            Text("Include it", style = Type.small, color = p.text, modifier = Modifier.padding(12.dp))
            Text("Skip question", style = Type.small, color = p.textMuted, modifier = Modifier.padding(12.dp))
            Text("Runtimes", style = Type.meta, color = p.textMuted)
            Text("Runtime · Hermes 0.23.2", style = Type.body, color = p.text)
            Text("Task details remain separate from this question.", style = Type.small, color = p.textMuted)
        }
    }

    private fun draw(state: State, look: Look) { compose.drawn("resolved-team-${state.name.lowercase()}", look) { Screen(state) } }

    @Test fun verifiedLightSmall() = draw(State.VerifiedResolved, Look(Phone.Small, false))
    @Test fun verifiedDarkSmall() = draw(State.VerifiedResolved, Look(Phone.Small, true))
    @Test fun verifiedLightLargePhone() = draw(State.VerifiedResolved, Look(Phone.Large, false))
    @Test fun verifiedDarkLargePhone() = draw(State.VerifiedResolved, Look(Phone.Large, true))
    @Test fun verifiedLargeTextLight() = draw(State.VerifiedResolved, Look(Phone.Small, false, 1.3f))
    @Test fun verifiedLargeTextDark() = draw(State.VerifiedResolved, Look(Phone.Small, true, 1.3f))
    @Test fun unknownLightSmall() = draw(State.UnknownProof, Look(Phone.Small, false))
    @Test fun unknownDarkSmallLargeText() = draw(State.UnknownProof, Look(Phone.Small, true, 1.3f))
}
