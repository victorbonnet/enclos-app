package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.View
import io.github.victorbonnet.enclos.ViewSwitch
import io.github.victorbonnet.enclos.ui.ConversationFilters
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.IconButton
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The compact Inbox/Agents [ViewSwitch] drawn in the top bar's own row across counts
 * (0, 3, 128, 1234), both selections (Inbox and Agents), light and dark themes,
 * 100% and 200% text, and small (360 dp) and narrow (320 dp) screens.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class ViewSwitchScreenshotTest {
    @get:Rule val compose = createComposeRule()

    @Composable
    private fun SwitchSheet(selected: View) {
        val p = palette
        val rows = listOf(
            0 to "none",
            3 to "3 waiting",
            128 to "128 waiting",
            1234 to "1234 waiting",
        )
        Column(
            Modifier.fillMaxSize().background(p.bg).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            rows.forEach { (count, label) ->
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        "${selected.name}: $label",
                        style = Type.small,
                        color = p.textMuted,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ViewSwitch(selected, count) {}
                        Spacer(Modifier.weight(1f))
                        if (selected == View.Conversations) {
                            ConversationFilters(
                                unreadOnly = false,
                                archivedOnly = false,
                                onUnreadChange = {},
                                onArchivedChange = {},
                            )
                        }
                        IconButton(Glyphs.settings, "Settings", {}, tint = p.textMuted)
                    }
                }
            }
        }
    }

    private fun draw(selected: View, look: Look) {
        val screen = if (selected == View.Conversations) "view-switch-inbox" else "view-switch-agents"
        val file = compose.drawn(screen, look) { SwitchSheet(selected) }
        println("drew ${file.path}")
    }

    // Light & dark, default font, small (360 dp) phone — both selections
    @Test fun inboxLightSmall() = draw(View.Conversations, Look(Phone.Small, dark = false))
    @Test fun inboxDarkSmall() = draw(View.Conversations, Look(Phone.Small, dark = true))
    @Test fun agentsLightSmall() = draw(View.Agents, Look(Phone.Small, dark = false))
    @Test fun agentsDarkSmall() = draw(View.Agents, Look(Phone.Small, dark = true))

    // Narrow (320 dp) phone, default font — both selections, light & dark
    @Test fun inboxLightNarrow() = draw(View.Conversations, Look(Phone.Narrow, dark = false))
    @Test fun inboxDarkNarrow() = draw(View.Conversations, Look(Phone.Narrow, dark = true))
    @Test fun agentsLightNarrow() = draw(View.Agents, Look(Phone.Narrow, dark = false))
    @Test fun agentsDarkNarrow() = draw(View.Agents, Look(Phone.Narrow, dark = true))

    // Large text 200% on narrow (320 dp) phone — both selections, light & dark
    @Test fun inboxLightNarrowFont200() = draw(View.Conversations, Look(Phone.Narrow, dark = false, fontScale = 2f))
    @Test fun inboxDarkNarrowFont200() = draw(View.Conversations, Look(Phone.Narrow, dark = true, fontScale = 2f))
    @Test fun agentsLightNarrowFont200() = draw(View.Agents, Look(Phone.Narrow, dark = false, fontScale = 2f))
    @Test fun agentsDarkNarrowFont200() = draw(View.Agents, Look(Phone.Narrow, dark = true, fontScale = 2f))
}
