package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.ActionButton
import io.github.victorbonnet.enclos.ui.Gap
import io.github.victorbonnet.enclos.ui.PrimaryButton
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import androidx.compose.ui.test.junit4.createComposeRule

/** Proposed runtime-update states. Synthetic data only; drawn by `just screenshots` on Robolectric. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class RuntimeUpdateScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private enum class State { Available, ConfirmKnown, ConfirmZero, ConfirmUnknown, Progress, Submitting, Success, Failure, Partial, UnknownOutcome, Unsupported, Current, NoLatest, Unauthorized, PreviewChanged }

    @Composable private fun Screen(state: State) {
        val p = palette
        Column(Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text("‹  workshop", style = Type.label, color = p.accent)
            Gap(20.dp)
            Text("workshop", style = Type.titleLarge, color = p.text)
            Text(if (state == State.Success || state == State.Partial) "Hermes 0.23.2 · studio" else "Hermes 0.23.1 · studio", style = Type.code, color = p.textFaint)
            Gap(22.dp)
            if (state != State.ConfirmUnknown && state != State.ConfirmKnown && state != State.ConfirmZero) {
                SectionLabel("Agents · 2")
                Text("No agent activity shown here", style = Type.small, color = p.textMuted)
                Gap(22.dp)
            }
            SectionLabel("Runs on")
            InfoLine("Runtime", if (state == State.Success || state == State.Partial) "Hermes 0.23.2" else "Hermes 0.23.1")
            InfoLine("Latest", when (state) {
                State.Unsupported -> "Not available from this host"
                State.NoLatest -> "Latest version not available"
                State.Current -> "0.23.1 · current"
                State.Success -> "Update result shown below"
                else -> "0.23.2 available · not checked with this host's enclos yet"
            })
            if (state == State.Available || state == State.ConfirmUnknown || state == State.ConfirmKnown || state == State.ConfirmZero) {
                Gap(14.dp)
                PrimaryButton("Update", onClick = {})
            }
            if (state == State.Progress || state == State.Submitting) {
                Gap(16.dp)
                StatusCard(if (state == State.Submitting) "Waiting for host…" else "Updating runtime…", if (state == State.Submitting) "The host has not confirmed that the update started." else "The host accepted the update. The runtime update is in progress.", busy = true)
            }
            if (state == State.Success) {
                Gap(16.dp)
                StatusCard("Update finished", "Installed version: 0.23.2\nRuntime services running", good = true)
            }
            if (state == State.Failure) {
                Gap(16.dp)
                StatusCard("Update failed", "The updater failed. Runtime service state is unknown. Check the sandbox on the host.", bad = true)
                ActionButton("Check on host: enclos logs workshop", Modifier.fillMaxWidth(), wrap = true, onClick = {})
            }
            if (state == State.Partial) {
                Gap(16.dp)
                StatusCard("Update finished · services not restored", "Installed version: 0.23.2\nThe runtime service was not restored. Check the sandbox on the host.", bad = true)
            }
            if (state == State.UnknownOutcome) {
                Gap(16.dp)
                StatusCard("Outcome unknown", "The host did not confirm the result. It may still be updating. Reconnect and check with the host. A missing result does not mean the update did not start.", bad = true)
                ActionButton("Reconnect and check", Modifier.fillMaxWidth(), wrap = true, onClick = {})
            }
            if (state == State.Unsupported || state == State.NoLatest) {
                Gap(16.dp)
                Text(if (state == State.Unsupported) "This host does not support runtime updates from the app." else "Latest version unavailable. Update status is unknown.", style = Type.small, color = p.textMuted)
            }
            if (state == State.Unauthorized) {
                Gap(16.dp)
                Text("Only the host's person can update this runtime from a paired device.", style = Type.small, color = p.textMuted)
            }
            if (state == State.PreviewChanged) {
                Gap(16.dp)
                StatusCard("Preview changed", "The sandbox changed since this preview. Nothing was updated. Review a new preview before confirming.", bad = true)
                ActionButton("Review update", Modifier.fillMaxWidth(), wrap = true, onClick = {})
            }
            Gap(20.dp)
            SectionLabel("Policy")
            InfoLine("Active", "Assistant")
            Spacer(Modifier.height(18.dp))
        }
        if (state in setOf(State.ConfirmUnknown, State.ConfirmKnown, State.ConfirmZero)) {
            AlertDialog(
                onDismissRequest = {},
            title = { Text("Update Hermes?", style = Type.name) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Host-reported activity entries: ${when (state) { State.ConfirmKnown -> "2"; State.ConfirmZero -> "0"; else -> "unknown" }}", style = Type.code)
                        if (state == State.ConfirmUnknown) Text("The number of running tasks could not be determined.", style = Type.small)
                        else if (state == State.ConfirmZero) Text("No active tasks were reported.", style = Type.small)
                        else Text("This count is a snapshot of activity entries, not all sessions.", style = Type.small)
                        Text("Running turns and tasks will be interrupted; they are not drained or awaited.", style = Type.small)
                        Text("Runtime services stop and all open sessions end, even if no tasks are reported.", style = Type.small)
                        Text("Installed: 0.23.1 → Available: 0.23.2", style = Type.code)
                    }
                },
                confirmButton = { PrimaryButton("Update", onClick = {}) },
                dismissButton = { ActionButton("Cancel", onClick = {}) },
                shape = Shapes.bubble,
                containerColor = p.surface,
                titleContentColor = p.text,
                textContentColor = p.textMuted,
            )
        }
    }

    @Composable private fun SectionLabel(text: String) {
        Text(text.uppercase(), style = Type.meta, color = palette.textFaint, modifier = Modifier.padding(vertical = 8.dp))
    }
    @Composable private fun InfoLine(label: String, value: String) {
        Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(label, style = Type.small, color = palette.textMuted, modifier = Modifier.weight(0.35f))
            Text(value, style = Type.small, color = palette.text, modifier = Modifier.weight(0.65f))
        }
    }
    @Composable private fun StatusCard(title: String, body: String, busy: Boolean = false, good: Boolean = false, bad: Boolean = false) {
        val p = palette
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.surface).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (busy) CircularProgressIndicator(modifier = Modifier.height(22.dp), strokeWidth = 2.dp, color = p.accent)
                Text(title, style = Type.name.copy(fontWeight = FontWeight.SemiBold), color = if (bad) p.text else p.text)
            }
            Text(body, style = Type.small, color = p.textMuted)
        }
    }

    private fun draw(state: State, look: Look) {
        compose.drawn("runtime-update-${state.name.lowercase()}", look) { Screen(state) }
    }
    @Test fun availableLightSmall() = draw(State.Available, Look(Phone.Small, false))
    @Test fun availableDarkSmall() = draw(State.Available, Look(Phone.Small, true))
    @Test fun confirmKnownSmall() = draw(State.ConfirmKnown, Look(Phone.Small, false))
    @Test fun confirmZeroSmall() = draw(State.ConfirmZero, Look(Phone.Small, true))
    @Test fun confirmUnknownLightSmall() = draw(State.ConfirmUnknown, Look(Phone.Small, false))
    @Test fun confirmUnknownDarkSmall() = draw(State.ConfirmUnknown, Look(Phone.Small, true))
    @Test fun progressLightLarge() = draw(State.Progress, Look(Phone.Large, false))
    @Test fun progressDarkLarge() = draw(State.Progress, Look(Phone.Large, true))
    @Test fun submittingSmall() = draw(State.Submitting, Look(Phone.Small, false))
    @Test fun successLightSmallLargeFont() = draw(State.Success, Look(Phone.Small, false, 1.3f))
    @Test fun successDarkSmallLargeFont() = draw(State.Success, Look(Phone.Small, true, 1.3f))
    @Test fun failureLightLarge() = draw(State.Failure, Look(Phone.Large, false))
    @Test fun currentSmall() = draw(State.Current, Look(Phone.Small, false))
    @Test fun noLatestSmall() = draw(State.NoLatest, Look(Phone.Small, true))
    @Test fun unauthorizedSmall() = draw(State.Unauthorized, Look(Phone.Small, false))
    @Test fun previewChangedSmall() = draw(State.PreviewChanged, Look(Phone.Small, true))
    @Test fun partialLarge() = draw(State.Partial, Look(Phone.Large, false))
    @Test fun failureDarkLarge() = draw(State.Failure, Look(Phone.Large, true))
    @Test fun outcomeUnknownLightSmall() = draw(State.UnknownOutcome, Look(Phone.Small, false))
    @Test fun outcomeUnknownDarkSmall() = draw(State.UnknownOutcome, Look(Phone.Small, true))
    @Test fun unsupportedLightSmall() = draw(State.Unsupported, Look(Phone.Small, false))
    @Test fun unsupportedDarkSmall() = draw(State.Unsupported, Look(Phone.Small, true))
}
