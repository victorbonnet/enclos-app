package io.github.victorbonnet.enclos.screenshots

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.*
import io.github.victorbonnet.enclos.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Proposal-only states in the current app's actual Inbox and Conversation compositions. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class)
class AnsweredJumpScreenshotTest {
    @get:Rule val compose = createComposeRule()

    private val host = "studio"
    private val agent = "lab/engineer"
    private val id = "home.lab.engineer"
    private val models = mutableListOf<AppModel>()

    private fun model(): AppModel {
        val m = fixtureModel()
        models += m
        m.paired.add(fixtureHost(host))
        FakeBridge().attach(m, host)
        m.agents.add(Agent(host, agent, "hermes", emptyList(), displayName = "Engineer"))
        m.conversations.add(Conversation(host, agent, id, home = true))
        val now = System.currentTimeMillis() / 1000
        m.lines[id] = listOf(
            Line(1, "person", "Can you fix the reconnect backoff?", "reply", now - 7200),
            Line(2, "agent", "I have capped it at five minutes and added a test.", "reply", now - 3600),
        )
        return m
    }

    private fun card(m: AppModel, state: String) {
        val answered = state != "removed"
        val c = HeldTask(
            host = host, agent = agent, conversation = id, task = "task-42", title = "Fix the reconnect backoff",
            reason = "Waiting for your answer", since = System.currentTimeMillis() / 1000 - 7200,
            resume = "Continue the task.", stateWire = if (answered) "answered" else "held", revision = 2,
            ask = HeldTaskAsk("Cap the backoff?", "Retries take too long.", listOf("Cap at five minutes"), recommended = 0),
            answer = if (answered) "Cap at five minutes" else null,
        )
        check(m.heldTasks.merge(c))
        val now = System.currentTimeMillis() / 1000
        val shown = listOf(
            Line(1, "person", "Can you fix the reconnect backoff?", "reply", now - 7200),
            Line(2, "agent", "I have capped it at five minutes and added a test.", "reply", now - 3600),
        ) + if (state == "existing-linked") listOf(Line(3, "agent", "This is the task I asked you to fix.", "reply", now - 1800, heldTask = c.task)) else emptyList()
        m.lines[id] = shown
        if (state == "removed") {
            m.heldTasks.cards.remove(c.key)
            m.heldTasks.gone[c.key] = System.currentTimeMillis() / 1000
        }
    }

    private fun drawConversation(look: Look, state: String) {
        val m = model()
        try {
            card(m, state)
            val file = compose.drawn("answered-jump-$state", look) {
                val p = palette
                Column(Modifier.fillMaxSize().background(p.bg)) {
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("‹", color = p.accent, style = Type.label)
                        Column {
                            Text("Engineer", color = p.text, style = Type.heading)
                            Text("studio/lab/engineer", color = p.textMuted, style = Type.code)
                        }
                    }
                    Hairline()
                    Column(Modifier.weight(1f).fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Bubble("Can you fix the reconnect backoff?", "10:00", outgoing = true)
                        Bubble("I have capped it at five minutes and added a test.", "11:00", outgoing = false)
                        if (state == "existing-linked") {
                            Bubble("This is the task I asked you to fix.", "11:30", outgoing = false, content = { HeldTaskCard(m.heldTasks, m.heldTasks.cards.values.single()) })
                        } else if (state == "removed") {
                            SystemLine("This task is no longer available.")
                        } else {
                            val notice = if (state == "offline-cached") "Offline · last known. Only messages already on this phone are shown." else "The original message is not available here."
                            Bubble(notice, "", outgoing = false)
                            Text("This task is shown below the conversation.", color = p.textMuted, style = Type.small)
                            if (state == "offline-cached") Text("Conversation history may be incomplete.", color = p.textMuted, style = Type.small)
                            Bubble("", "12:00", outgoing = false, content = { HeldTaskCard(m.heldTasks, m.heldTasks.cards.values.single()) })
                        }
                    }
                    Hairline()
                    Text("Message Engineer", modifier = Modifier.fillMaxWidth().padding(16.dp), color = p.textMuted, style = Type.small)
                }
            }
            println("drew ${file.path}")
        } finally { m.endFixture(); models.remove(m) }
    }

    private fun drawInbox(look: Look, state: String) {
        val m = model()
        try {
            card(m, state)
            val file = compose.drawn("inbox-$state", look) {
                val p = palette
                val selected = id
                Column(Modifier.fillMaxSize().background(p.bg)) {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Conversations", color = p.text, style = Type.heading)
                        Spacer(Modifier.weight(1f))
                        Text("Unread  Archived  Settings", color = p.textMuted, style = Type.small)
                    }
                    Text("Search conversations     Compose", color = p.textMuted, style = Type.small, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp))
                    Hairline()
                    LazyColumn(Modifier.weight(1f), state = rememberLazyListState()) {
                        item { FoldHeading("Groups", true, 0, false) {} }
                        item { Text("Release review · Engineer, Reviewer", color = p.textMuted, style = Type.small, modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) }
                        item { FoldHeading("Agents", true, 0, false) {} }
                        item { Text("Engineer · studio/lab/engineer", color = p.textMuted, style = Type.small, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                        item { SettingRow { Text("Fix the reconnect backoff", style = Type.name, color = p.text) } }
                        item {
                            SettingRow(Modifier.background(p.surface).clickable { selected.hashCode() }) {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text("Fix the reconnect backoff", style = Type.name, color = p.text)
                                    Text("Engineer · studio · 2 hours ago", style = Type.small, color = p.textMuted)
                                    Text(if (state == "offline-no-cache") "Reconnect the host to open this conversation." else "This conversation is not available on this phone.", style = Type.small, color = p.textMuted)
                                    if (state == "removed") Text("This task is no longer available.", style = Type.small, color = p.textMuted)
                                    Text("No conversation was opened.", style = Type.small, color = p.textMuted)
                                }
                            }
                        }
                    }
                    Hairline()
                    Text("Search conversations     Compose", color = p.textMuted, style = Type.small, modifier = Modifier.padding(16.dp))
                }
            }
            println("drew ${file.path}")
        } finally { m.endFixture(); models.remove(m) }
    }

    @Test fun linkedLight() = drawConversation(Look(Phone.Small, false), "existing-linked")
    @Test fun linkedDark() = drawConversation(Look(Phone.Small, true), "existing-linked")
    @Test fun linkedLargePhone() = drawConversation(Look(Phone.Large, false), "existing-linked")
    @Test fun linkedLargeText() = drawConversation(Look(Phone.Small, false, fontScale = 1.3f), "existing-linked")
    @Test fun unlinkedLight() = drawConversation(Look(Phone.Small, false), "existing-unlinked")
    @Test fun unlinkedDark() = drawConversation(Look(Phone.Small, true), "existing-unlinked")
    @Test fun unlinkedLargePhone() = drawConversation(Look(Phone.Large, false), "existing-unlinked")
    @Test fun unlinkedLargeText() = drawConversation(Look(Phone.Small, false, fontScale = 1.3f), "existing-unlinked")
    @Test fun cachedOfflineLight() = drawConversation(Look(Phone.Small, false), "offline-cached")
    @Test fun cachedOfflineDark() = drawConversation(Look(Phone.Small, true), "offline-cached")
    @Test fun removedLight() = drawConversation(Look(Phone.Small, false), "removed")
    @Test fun removedDark() = drawConversation(Look(Phone.Small, true), "removed")
    @Test fun inboxMissingLight() = drawInbox(Look(Phone.Small, false), "missing-ambiguous")
    @Test fun inboxMissingDark() = drawInbox(Look(Phone.Small, true), "missing-ambiguous")
    @Test fun inboxMissingLarge() = drawInbox(Look(Phone.Large, false), "missing-ambiguous")
    @Test fun inboxMissingLargeText() = drawInbox(Look(Phone.Small, false, fontScale = 1.3f), "missing-ambiguous")
    @Test fun inboxRemovedLight() = drawInbox(Look(Phone.Small, false), "removed")
    @Test fun inboxRemovedDark() = drawInbox(Look(Phone.Small, true), "removed")
    @Test fun inboxOfflineLight() = drawInbox(Look(Phone.Small, false), "offline-no-cache")
    @Test fun inboxOfflineDark() = drawInbox(Look(Phone.Small, true), "offline-no-cache")
}
