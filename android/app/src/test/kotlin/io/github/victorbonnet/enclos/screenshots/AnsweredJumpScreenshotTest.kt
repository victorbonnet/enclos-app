package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import io.github.victorbonnet.enclos.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Proposal-only UI for the unavailable original-message outcome in #67. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class AnsweredJumpScreenshotTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.createComposeRule()

    private fun draw(look: Look, state: String = "original-unavailable") {
        val staysInInbox = state in setOf("missing-ambiguous", "removed", "offline-no-cache")
        val screen = if (staysInInbox) "inbox-$state" else "answered-jump-$state"
        compose.drawn(screen, look) {
            val p = palette
            if (staysInInbox) {
                Column(Modifier.fillMaxSize().background(p.bg)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Inbox", color = p.text, style = Type.heading)
                        Text("Answered · waiting on the agent", color = p.textMuted, style = Type.small)
                    }
                    Hairline()
                    LazyColumn(Modifier.weight(1f)) {
                        item {
                            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(when(state) {
                                    "missing-ambiguous" -> "This conversation is not available on this phone."
                                    "removed" -> "This task is no longer available."
                                    else -> "Reconnect the host to open this conversation."
                                }, color = p.text, style = Type.body)
                                Text("Fix the reconnect backoff", style = Type.name, color = p.text)
                                Text("Answered · waiting on the agent", style = Type.small, color = p.textMuted)
                            }
                        }
                    }
                    Hairline()
                    Text("No conversation was opened.", style = Type.small, color = p.textMuted, modifier = Modifier.padding(16.dp))
                }
            } else {
                val taskAvailable = state != "removed"
                val message = when (state) {
                    "offline-cached" -> "Offline · last known. Only messages already on this phone are shown."
                    else -> "The original message is not available here."
                }
                Column(Modifier.fillMaxSize().background(p.bg)) {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("‹  Inbox", color = p.accent, style = Type.label,
                            modifier = Modifier.clickable(role = Role.Button, onClickLabel = "Back to Inbox") {})
                        Text("Conversation", color = p.text, style = Type.heading)
                        Text("Engineer · studio", color = p.textMuted, style = Type.small)
                    }
                    Hairline()
                    LazyColumn(Modifier.weight(1f)) {
                        item {
                            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("Earlier messages", color = p.textMuted, style = Type.meta, modifier = Modifier.semantics { heading() })
                                if (state == "existing-linked") Text("This is the task I asked you to fix.", color = p.text, style = Type.body)
                                if (state == "original-unavailable") Text(message, color = p.text, style = Type.body)
                                if (state == "original-unavailable") Text("This task is shown below the conversation.", color = p.textMuted, style = Type.small)
                                if (state == "offline-cached") Text(message, color = p.text, style = Type.body)
                            }
                        }
                        if (taskAvailable) items(listOf("Fix the reconnect backoff")) { title ->
                            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.surface).padding(14.dp)) {
                                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                        Text("Held task · task-42", style = Type.small, color = p.textMuted)
                                        Text(title, style = Type.name, color = p.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text("Answered", style = Type.label, color = p.accent)
                                        Text("Waiting on the agent to continue this task.", style = Type.small, color = p.textMuted)
                                    }
                                }
                            }
                        }
                    }
                    Hairline()
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Conversation history may be incomplete.", style = Type.small, color = p.textMuted)
                        Text("Only messages already on this phone are shown.", style = Type.small, color = p.textMuted)
                    }
                }
            }
        }
    }

    @Test fun lightSmall() = draw(Look(Phone.Small, dark = false))
    @Test fun darkSmall() = draw(Look(Phone.Small, dark = true))
    @Test fun lightLargeText() = draw(Look(Phone.Small, dark = false, fontScale = 1.3f))
    @Test fun darkLargeText() = draw(Look(Phone.Small, dark = true, fontScale = 1.3f))
    @Test fun lightLargePhone() = draw(Look(Phone.Large, dark = false))
    @Test fun darkLargePhone() = draw(Look(Phone.Large, dark = true))
    @Test fun missingOrAmbiguousTargetLight() = draw(Look(Phone.Small, dark = false), "missing-ambiguous")
    @Test fun missingOrAmbiguousTargetDark() = draw(Look(Phone.Small, dark = true), "missing-ambiguous")
    @Test fun missingOrAmbiguousTargetLargeText() = draw(Look(Phone.Small, dark = false, fontScale = 1.3f), "missing-ambiguous")
    @Test fun missingOrAmbiguousTargetLargePhone() = draw(Look(Phone.Large, dark = false), "missing-ambiguous")
    @Test fun removedTaskLight() = draw(Look(Phone.Small, dark = false), "removed")
    @Test fun removedTaskDark() = draw(Look(Phone.Small, dark = true), "removed")
    @Test fun offlineCachedLight() = draw(Look(Phone.Small, dark = false), "offline-cached")
    @Test fun offlineCachedDark() = draw(Look(Phone.Small, dark = true), "offline-cached")
    @Test fun offlineNoCacheLight() = draw(Look(Phone.Small, dark = false), "offline-no-cache")
    @Test fun offlineNoCacheDark() = draw(Look(Phone.Small, dark = true), "offline-no-cache")
    @Test fun existingLinkedTargetLight() = draw(Look(Phone.Small, dark = false), "existing-linked")
    @Test fun existingLinkedTargetDark() = draw(Look(Phone.Small, dark = true), "existing-linked")
    @Test fun existingUnlinkedCardLight() = draw(Look(Phone.Small, dark = false), "existing-unlinked")
    @Test fun existingUnlinkedCardDark() = draw(Look(Phone.Small, dark = true), "existing-unlinked")
}