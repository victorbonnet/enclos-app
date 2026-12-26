package io.github.victorbonnet.enclos.prototype

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.palette

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { EnclosTheme { ProposalApp() } } }
}

@Composable private fun ProposalApp() {
    var page by remember { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().background(palette.bg).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().background(palette.surface).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Enclos", style = Type.name, color = palette.text)
            Text("Proposal · ${page + 1} / 5", style = Type.meta, color = palette.textMuted)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            listOf("Setting", "Agent", "Chat", "Modes", "Fallback").forEachIndexed { i, label ->
                TextButton(onClick = { page = i }) { Text(label, color = if (page == i) palette.accent else palette.textMuted) }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
            when (page) { 0 -> SettingsPage(); 1 -> AgentPage(); 2 -> ChatPage(); 3 -> ModesPage(); else -> FallbackPage() }
        }
    }
}

@Composable private fun Title(t: String, subtitle: String) {
    Text(t, style = Type.titleLarge, color = palette.text)
    Text(subtitle, style = Type.small, color = palette.textMuted, modifier = Modifier.padding(top = 4.dp, bottom = 16.dp))
}
@Composable private fun CardBox(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 12.dp).background(palette.surface, Shapes.control).border(1.dp, palette.line, Shapes.control).padding(14.dp), content = content)
}
@Composable private fun Body(t: String) = Text(t, style = Type.body, color = palette.text)
@Composable private fun Note(t: String) = Text(t, style = Type.small, color = palette.textMuted, modifier = Modifier.padding(top = 5.dp))
@Composable private fun ChoiceLine(label: String, description: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.Top) {
        RadioButton(selected = false, onClick = {}, modifier = Modifier.size(40.dp))
        Column(Modifier.padding(start = 4.dp, top = 7.dp)) { Text(label, style = Type.name, color = palette.text); Note(description) }
    }
}

@Composable private fun SettingsPage() {
    Title("Routine results", "Settings  ›  Notifications  ·  This phone")
    CardBox {
        Text("Successful scheduled reports", style = Type.name, color = palette.text)
        Note("Default · Activity only")
        Note("Show a time-stamped report in its conversation without adding unread, changing inbox order or preview, or sending a push alert.")
    }
    Text("Two proposals · no choice selected", style = Type.label, color = palette.text, modifier = Modifier.padding(bottom = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            CardBox { Text("#263 · Routine results", style = Type.label, color = palette.accent); Note("Global setting; agent override inherits unless changed.")
                ChoiceLine("Activity only", "Quiet timestamped row; Show / Hide. Search finds it.")
                ChoiceLine("Inbox only", "Unread and inbox order; no push.")
                ChoiceLine("Inbox and alerts", "Normal alerts, subject to permission and privacy.") }
        }
        Column(Modifier.weight(1f)) {
            CardBox { Text("#257 · Notification level", style = Type.label, color = palette.accent); Note("Per-agent controls implied; no inherited global default shown.")
                ChoiceLine("Only when needed", "#257 default: group background activity; keep it out of unread, preview, push and order.")
                ChoiceLine("Important updates", "Include milestones; exact milestone treatment remains a proposal.")
                ChoiceLine("Everything", "Show the full timeline inline; pending decisions stay separate.") }
        }
    }
    CardBox { Text("Same routine · nightly report", style = Type.name, color = palette.text); Note("Finished · 9:41 PM · “Backup complete: 18 files.”"); Note("Compare whether it is searchable, unread, ordered and previewed in each proposal.") }
}

@Composable private fun AgentPage() {
    Title("Mira", "Workstation · Agent settings")
    CardBox { Text("Routine results", style = Type.name, color = palette.text); Note("Using this phone’s default · Activity only"); Note("No agent-specific choice. Reports follow the global setting.") }
    CardBox { Text("Override", style = Type.name, color = palette.text); Note("Choose a mode for Mira only. Other agents keep their own inherited state.")
        ChoiceLine("Activity only", "Timestamped row; does not affect unread or order.")
        ChoiceLine("Inbox only", "Unread and order; no push alert.")
        ChoiceLine("Inbox and alerts", "Alerts follow system permission, channel and privacy.")
        OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Use default · reset override") }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        CardBox { Text("#263", style = Type.label, color = palette.accent); Note("Global setting + per-agent inherited override. Removing Mira clears this override.") }
        CardBox { Text("#257", style = Type.label, color = palette.accent); Note("Implied per-agent controls. No global inheritance or reset effect specified.") }
    }
}

@Composable private fun ChatPage() {
    Title("Mira", "Conversation · Workstation")
    CardBox { Text("Needs your answer", style = Type.label, color = palette.accent); Text("Allow the backup to access the archive?", style = Type.name, color = palette.text); Note("Pending question · remains separate and visible") }
    CardBox { Text("#263 · per-report row", style = Type.label, color = palette.accent); Text("Routine result · 9:41 PM", style = Type.name, color = palette.text); Note("Nightly backup · Finished"); Text("Show", style = Type.label, color = palette.accent); Note("Collapsed example") }
    CardBox { Text("#263 · expanded row", style = Type.label, color = palette.accent); Text("Routine result · 9:41 PM", style = Type.name, color = palette.text); Body("Backup complete: 18 files · 2.4 GB"); Text("Hide", style = Type.label, color = palette.accent); Note("Expanded example · same position; preference unchanged") }
    CardBox { Text("#257 · grouped activity", style = Type.label, color = palette.accent); Text("▸ 3 activities · 9:41 PM", style = Type.name, color = palette.text); Note("One expandable in-place row; opening reveals the full timestamped timeline without moving the pending question.") }
}

@Composable private fun ModesPage() {
    Title("Inbox", "Same conversations · compare proposals, no choice selected")
    CardBox {
        Text("#263 · Routine results", style = Type.label, color = palette.accent)
        Note("Mira · Backup complete · Ivo · Needs your answer · Sol · Build finished")
        ChoiceLine("Activity only", "Report stays in conversation; no unread, inbox reordering, preview or push. Search can find it.")
        ChoiceLine("Inbox only", "Unread increases and inbox ordering reflects the report; preview is ordinary; no push.")
        ChoiceLine("Inbox and alerts", "Same unread, order and preview as Inbox only; alerts subject to permission, channel and privacy.")
    }
    CardBox {
        Text("#257 · Notification level", style = Type.label, color = palette.accent)
        ChoiceLine("Only when needed · default", "Grouped expandable activity; routine stays out of unread, preview, push and order.")
        ChoiceLine("Important updates", "Includes milestones. Exact milestone presentation is not specified here.")
        ChoiceLine("Everything", "Shows the full timeline inline; pending decisions remain separate.")
        Note("These labels do not map one-to-one to #263 modes. No #257 inbox or alert behavior is proposed by this comparison.")
    }
    CardBox { Text("Same report · Backup complete, 18 files", style = Type.name, color = palette.text); Note("#263 proposes one timestamped Show / Hide row; #257 proposes one expandable group containing the timeline.") }
}

@Composable private fun FallbackPage() {
    Title("Conversation", "Fallback · uncertain or unmarked report")
    CardBox { Text("Ordinary message · failed", style = Type.label, color = palette.text); Note("Routine outcome: failure"); Body("Backup could not finish: destination unavailable."); Note("Failure stays visible as an ordinary message.") }
    CardBox { Text("Ordinary message · unknown", style = Type.label, color = palette.text); Note("Routine marker missing or malformed"); Body("Backup status could not be confirmed."); Note("Unknown outcomes are not classified as quiet success.") }
    CardBox { Text("#263", style = Type.label, color = palette.accent); Note("Only a valid structured routine success qualifies. An unmarked old-host report remains ordinary.") }
    CardBox { Text("#257", style = Type.label, color = palette.accent); Note("Ambiguous or legacy messages stay visible. A pending question is never grouped away.") }
}
