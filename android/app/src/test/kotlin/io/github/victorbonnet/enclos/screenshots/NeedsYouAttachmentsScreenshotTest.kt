package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.ActionButton
import io.github.victorbonnet.enclos.ui.Gap
import io.github.victorbonnet.enclos.ui.PrimaryButton
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Rule
import androidx.compose.ui.test.junit4.createComposeRule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Synthetic design-only states. Buttons are intentionally inert; no transport is exercised. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class NeedsYouAttachmentsScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private enum class State { MissingQuestion, UnknownOwnership, AskFailed, AskUnconfirmed, ImageDecision, HistoricalEvidence, Preparing, OfflineMissing, OfflineCached, MissingBytes, LegacyUnsupported, FileDecision }

    @Composable private fun Screen(state: State) {
        val p = palette
        Column(Modifier.fillMaxSize().background(p.bg).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Needs you", style = Type.titleLarge, color = p.text)
            Text("studio · Lead", style = Type.small, color = p.textMuted)
            when (state) {
                State.MissingQuestion -> {
                    Text("Waiting task", style = Type.heading, color = p.text)
                    Text("The agent has not given you a question yet.", style = Type.body, color = p.text)
                    Text("Review is paused while the agent looks into the task.", style = Type.small, color = p.textMuted)
                    PrimaryButton("Ask the agent to look into this", onClick = {})
                    Text("Sends a message and marks this task answered. It does not resume the task.", style = Type.small, color = p.textMuted)
                }
                State.UnknownOwnership -> {
                    Text("Waiting task", style = Type.heading, color = p.text)
                    Text("Ownership not reported", style = Type.label, color = p.text)
                    Text("The host has not confirmed who this task is waiting for. No answer or Resume is available.", style = Type.small, color = p.textMuted)
                    ActionButton("Refresh", Modifier.fillMaxWidth(), onClick = {})
                }
                State.AskFailed, State.AskUnconfirmed -> {
                    Text("Waiting task", style = Type.heading, color = p.text)
                    Text("The agent has not given you a question yet.", style = Type.body, color = p.text)
                    if (state == State.AskFailed) {
                        Text("The host did not take this answer, so nothing was sent.", style = Type.small, color = p.textMuted)
                        PrimaryButton("Ask the agent to look into this", onClick = {})
                        Text("Sends a message and marks this task answered. It does not resume the task.", style = Type.small, color = p.textMuted)
                    } else {
                        Text("The host could not confirm the answer outcome. It may have reached the agent. Refresh before trying again.", style = Type.small, color = p.textMuted)
                        ActionButton("Refresh", Modifier.fillMaxWidth(), onClick = {})
                    }
                }
                State.ImageDecision, State.FileDecision, State.HistoricalEvidence -> {
                    if (state == State.HistoricalEvidence) {
                        Text("Earlier task · completed", style = Type.heading, color = p.text)
                        Text("This task was decided previously. The evidence is kept for reference only.", style = Type.body, color = p.textMuted)
                    } else {
                        Text(if (state == State.ImageDecision) "Choose the review direction" else "Choose how to proceed", style = Type.heading, color = p.text)
                        Text("The review is waiting on this decision.", style = Type.body, color = p.text)
                    }
                    if (state == State.FileDecision) {
                        FileRow("review-notes.pdf", "PDF · 248 KB")
                    } else {
                        AttachmentPreview()
                    }
                    if (state != State.HistoricalEvidence) {
                        Choice("Approve the update", true)
                        Choice("Request changes", false)
                        ActionButton("Answer in your own words", Modifier.fillMaxWidth(), wrap = true, onClick = {})
                    }
                }
                State.Preparing -> {
                    Text("Choose the review direction", style = Type.heading, color = p.text)
                    Notice("Evidence is being prepared", "The required files are not ready. You cannot answer this decision yet.")
                    AttachmentMissing("Required image · Preparing")
                    Choice("Approve the update", false, enabled = false)
                }
                State.OfflineMissing -> {
                    Text("Choose the review direction", style = Type.heading, color = p.text)
                    Notice("Offline · last known state", "This attachment is not available on this phone. Connect to refresh it. Nothing is queued.")
                    AttachmentMissing("Required image not available")
                    Choice("Approve the update", false, enabled = false)
                }
                State.OfflineCached -> {
                    Text("Choose the review direction", style = Type.heading, color = p.text)
                    Notice("Offline · last known evidence", "Cached files are from this decision, but current access cannot be confirmed. Reconnect before answering.")
                    AttachmentPreview(true)
                    Choice("Approve the update", false, enabled = false)
                    Choice("Request changes", false, enabled = false)
                }
                State.MissingBytes -> {
                    Text("Choose the review direction", style = Type.heading, color = p.text)
                    Notice("Attachment unavailable", "The complete set could not be loaded. This decision is disabled until the attachment is available.")
                    AttachmentMissing("diagram.png · Could not load")
                    ActionButton("Retry", Modifier.fillMaxWidth(), onClick = {})
                }
                State.LegacyUnsupported -> {
                    Text("Choose the review direction", style = Type.heading, color = p.text)
                    Notice("Attachments not supported", "This host cannot show the files required for this decision. The decision is unavailable.")
                    AttachmentMissing("No attachment preview")
                }
            }
        }
    }

    @Composable private fun AttachmentPreview(image: Boolean = true) {
        val p = palette
        Column(Modifier.fillMaxWidth().clip(Shapes.bubble).background(p.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // Neutral fixture illustration; no real attachment bytes or producer/transport are implied.
            Text("Proposed · sample only · not a received file", style = Type.meta, color = p.textMuted)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(p.bg).padding(24.dp)) {
            Text(if (image) "┌──────────────┐\n│  REVIEW FLOW │\n│  Start → End │\n└──────────────┘" else "", style = Type.heading, color = p.text)
        }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Previous", Modifier.weight(1f), onClick = {})
                Text("Image 1 of 2", style = Type.small, color = p.text, modifier = Modifier.weight(1f).semantics { contentDescription = "Image 1 of 2" })
                ActionButton("Next", Modifier.weight(1f), onClick = {})
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Zoom in", Modifier.weight(1f), onClick = {})
                ActionButton("Reset zoom", Modifier.weight(1f), onClick = {})
            }
            Text("review-diagram.png · Image description: review flow", style = Type.small, color = p.textMuted)
        }
    }

    @Composable private fun FileRow(name: String, info: String) {
        val p = palette
        Column(Modifier.fillMaxWidth().clip(Shapes.control).background(p.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(name, style = Type.label, color = p.text)
            Text(info, style = Type.small, color = p.textMuted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionButton("Open", onClick = {})
                ActionButton("Share", onClick = {})
            }
        }
    }
    @Composable private fun AttachmentMissing(label: String) {
        val p = palette
        Text(label, style = Type.label, color = p.textMuted, modifier = Modifier.fillMaxWidth().clip(Shapes.control).border(1.dp, p.line, Shapes.control).padding(14.dp))
    }
    @Composable private fun Notice(title: String, body: String) {
        val p = palette
        Column(Modifier.fillMaxWidth().clip(Shapes.control).background(p.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = Type.label, color = p.text)
            Text(body, style = Type.small, color = p.textMuted)
        }
    }
    @Composable private fun Choice(label: String, recommended: Boolean, enabled: Boolean = true) {
        val p = palette
        val background = if (recommended) p.buttonBg else p.surface
        val foreground = if (recommended) p.buttonText else p.text
        Column(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .clip(Shapes.control)
                .background(background)
                .border(1.dp, p.line, Shapes.control)
                .clickable(enabled = enabled, role = Role.Button, onClick = {})
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    if (!enabled) disabled()
                    onClick(label = if (enabled) "Select $label" else "$label unavailable") { enabled }
                }
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            if (recommended) Text("Recommended", style = Type.small, color = p.buttonText)
            Text(label, style = Type.label, color = if (enabled) foreground else p.textFaint)
        }
    }
    private fun draw(state: State, look: Look) { compose.drawn("needs-you-${state.name.lowercase()}", look) { Screen(state) } }

    @Test fun missingQuestionLightSmall() = draw(State.MissingQuestion, Look(Phone.Small, false))
    @Test fun missingQuestionDarkLargeFont() = draw(State.MissingQuestion, Look(Phone.Small, true, 1.3f))
    @Test fun ownershipUnknownSmall() = draw(State.UnknownOwnership, Look(Phone.Small, false))
    @Test fun askFailedSmall() = draw(State.AskFailed, Look(Phone.Small, true))
    @Test fun askUnconfirmedSmallLargeFont() = draw(State.AskUnconfirmed, Look(Phone.Small, false, 1.3f))
    @Test fun imageDecisionLightLarge() = draw(State.ImageDecision, Look(Phone.Large, false))
    @Test fun imageDecisionDarkSmall() = draw(State.ImageDecision, Look(Phone.Small, true))
    @Test fun fileDecisionSmall() = draw(State.FileDecision, Look(Phone.Small, false))
    @Test fun offlineMissingDarkLarge() = draw(State.OfflineMissing, Look(Phone.Large, true))
    @Test fun missingBytesSmallLargeFont() = draw(State.MissingBytes, Look(Phone.Small, false, 1.3f))
    @Test fun legacyUnsupportedSmall() = draw(State.LegacyUnsupported, Look(Phone.Small, true))
    @Test fun currentReadySmall() = draw(State.ImageDecision, Look(Phone.Small, false))
    @Test fun historicalReadOnlyDark() = draw(State.HistoricalEvidence, Look(Phone.Small, true))
    @Test fun preparingLargeText() = draw(State.Preparing, Look(Phone.Small, false, 1.3f))
    @Test fun offlineCachedDarkLarge() = draw(State.OfflineCached, Look(Phone.Large, true))
}
