package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ListHeading
import io.github.victorbonnet.enclos.RuntimeRelease
import io.github.victorbonnet.enclos.RuntimeUpdate
import io.github.victorbonnet.enclos.RuntimeUpdateSection
import io.github.victorbonnet.enclos.Sandbox
import io.github.victorbonnet.enclos.UpdateActions
import io.github.victorbonnet.enclos.UpdateFailure
import io.github.victorbonnet.enclos.UpdatePreview
import io.github.victorbonnet.enclos.UpdatedServices
import io.github.victorbonnet.enclos.releaseLine
import io.github.victorbonnet.enclos.runtimeLine
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Draws a sandbox page's runtime update in each state, from synthetic values: the section is the app's own. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class RuntimeUpdateScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private enum class State(val update: RuntimeUpdate? = null, val supported: Boolean? = true, val outdated: Boolean? = true) {
        Available,
        ConfirmKnown(RuntimeUpdate.Confirm(preview(2))),
        ConfirmZero(RuntimeUpdate.Confirm(preview(0))),
        ConfirmUnknown(RuntimeUpdate.Confirm(preview(null, "github.com"))),
        Reading(RuntimeUpdate.Reading("r")),
        Progress(RuntimeUpdate.Running("o")),
        Submitting(RuntimeUpdate.Submitting("o")),
        Success(RuntimeUpdate.Finished("0.23.2", UpdatedServices.Running, recorded = true), outdated = false),
        SuccessServicesUnknown(RuntimeUpdate.Finished("0.23.2", UpdatedServices.Unknown, recorded = false), outdated = false),
        Failure(RuntimeUpdate.Failed(UpdateFailure.UpdaterFailed, UpdatedServices.Unknown)),
        Cancelled(RuntimeUpdate.Cancelled(UpdatedServices.None)),
        UnknownOutcome(RuntimeUpdate.Unknown("o", asked = false), supported = null),
        UnknownHost(RuntimeUpdate.Unknown("o", asked = true)),
        Unsupported(supported = false),
        Current(outdated = false),
        NoLatest(outdated = null),
        NoPreview(RuntimeUpdate.NoPreview("A policy change waits in sandbox workshop. Apply or discard it on the host, then try again.")),
        NotStarted(RuntimeUpdate.NotStarted(null)),
        PreviewChanged(RuntimeUpdate.PreviewChanged),
    }

    @Composable private fun Screen(state: State) {
        val p = palette
        val sandbox = Sandbox(
            "studio", "workshop", "hermes", "running",
            runtimeVersion = if (state.outdated == false) "0.23.2" else "0.23.1",
            release = RuntimeRelease("0.23.2", checked = false).takeIf { state.outdated != null },
            outdated = state.outdated,
        )
        Column(Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(vertical = 12.dp)) {
            ListHeading("Runs on")
            InfoLine("Runtime", runtimeLine(sandbox).orEmpty())
            releaseLine(sandbox)?.let { InfoLine("Latest", it) }
            RuntimeUpdateSection(sandbox, state.supported, state.update, UpdateActions())
            InfoLine("Host", "studio")
        }
    }

    @Composable private fun InfoLine(label: String, value: String) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(label, style = Type.small, color = palette.textMuted, modifier = Modifier.width(80.dp))
            Text(value, style = Type.small, color = palette.text, modifier = Modifier.weight(1f))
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
    @Test fun readingSmall() = draw(State.Reading, Look(Phone.Small, false))
    @Test fun noPreviewSmall() = draw(State.NoPreview, Look(Phone.Small, false))
    @Test fun notStartedSmall() = draw(State.NotStarted, Look(Phone.Small, true))
    @Test fun cancelledSmall() = draw(State.Cancelled, Look(Phone.Small, false))
    @Test fun successServicesUnknownSmall() = draw(State.SuccessServicesUnknown, Look(Phone.Small, false))
    @Test fun outcomeUnknownOnHostSmall() = draw(State.UnknownHost, Look(Phone.Small, true))
    @Test fun previewChangedSmall() = draw(State.PreviewChanged, Look(Phone.Small, true))
    @Test fun failureDarkLarge() = draw(State.Failure, Look(Phone.Large, true))
    @Test fun outcomeUnknownLightSmall() = draw(State.UnknownOutcome, Look(Phone.Small, false))
    @Test fun outcomeUnknownDarkSmall() = draw(State.UnknownOutcome, Look(Phone.Small, true))
    @Test fun unsupportedLightSmall() = draw(State.Unsupported, Look(Phone.Small, false))
    @Test fun unsupportedDarkSmall() = draw(State.Unsupported, Look(Phone.Small, true))
}

private fun preview(activity: Int?, vararg missing: String) =
    UpdatePreview("token", "hermes", "0.23.1", "0.23.2", activity, missing.toList())
