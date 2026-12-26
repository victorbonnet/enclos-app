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
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Match the light prototype surface so Android's clock and system icons remain dark.
        window.statusBarColor = android.graphics.Color.rgb(250, 250, 250)
        window.decorView.systemUiVisibility = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        setContent { EnclosTheme { ProposalApp() } }
    }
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
    Note("#263 proposal default: Activity only · successful reports stay in the conversation without inbox or push attention.")
    Text("Two proposals · no choice selected", style = Type.label, color = palette.text, modifier = Modifier.padding(vertical = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            CardBox { Text("#263 · Routine results", style = Type.label, color = palette.accent); Note("Global setting; agent override inherits unless changed.")
                ChoiceLine("Activity only", "Default · quiet Show / Hide row; searchable.")
                ChoiceLine("Inbox only", "Unread, order and preview; no push.")
                ChoiceLine("Inbox and alerts", "Like Inbox only + permitted, private push.") }
        }
        Column(Modifier.weight(1f)) {
            CardBox { Text("#257 · Notification level", style = Type.label, color = palette.accent); Note("Per-agent controls implied; no inherited global default shown.")
                ChoiceLine("Only when needed", "#257 proposed default · grouped activity outside unread, preview, push and order.")
                ChoiceLine("Important updates", "Includes milestones; exact milestone treatment remains a proposal.")
                ChoiceLine("Everything", "Shows the full timeline inline.") }
        }
    }
}

@Composable private fun AgentPage() {
    Title("Mira", "Workstation · Agent settings")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            CardBox {
                Text("#263 · Global + agent", style = Type.label, color = palette.accent)
                Text("Routine results", style = Type.name, color = palette.text)
                Note("Mira · Use phone default")
                ChoiceLine("Activity only", "Default for new agents.")
                Text("Override · Mira only", style = Type.name, color = palette.text)
                ChoiceLine("Inbox only", "Conceptual example; not selected.")
                OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Use default · reset override") }
                Note("#263 specifies that removing Mira clears this override.")
            }
        }
        Column(Modifier.weight(1f)) {
            CardBox {
                Text("#257 · Per-agent proposal", style = Type.label, color = palette.accent)
                Text("Mira · Routine results", style = Type.name, color = palette.text)
                Note("Per-agent controls are implied by #257.")
                ChoiceLine("Only when needed", "#257 proposed default.")
                ChoiceLine("Important updates", "Milestones included; treatment is not specified.")
                ChoiceLine("Everything", "Full timeline inline.")
                Note("No global inheritance or reset/removal effect specified. This panel is a conceptual comparison, not a #257 UI specification.")
            }
        }
    }
}

@Composable private fun ChatPage() {
    Title("Mira", "Conversation · Workstation")
    CardBox { Text("Needs your answer", style = Type.label, color = palette.accent); Text("Allow the backup to access the archive?", style = Type.name, color = palette.text); Note("Pending question · remains separate and visible") }
    CardBox { Text("#263 · per-report row", style = Type.label, color = palette.accent); Text("Routine result · 9:41 PM", style = Type.name, color = palette.text); Note("Nightly backup · Finished"); Text("Show", style = Type.label, color = palette.accent); Note("Collapsed example") }
    CardBox { Text("#263 · expanded row", style = Type.label, color = palette.accent); Text("Routine result · 9:41 PM", style = Type.name, color = palette.text); Body("Backup complete: 18 files · 2.4 GB"); Text("Hide", style = Type.label, color = palette.accent); Note("Expanded example · same position; preference unchanged") }
    CardBox { Text("#257 · grouped activity", style = Type.label, color = palette.accent); Text("▸ 3 activities · 9:41 PM", style = Type.name, color = palette.text); Note("One expandable in-place row; opening reveals the full timestamped timeline without moving the pending question.") }
}

@Composable private fun InboxRow(name: String, preview: String, unread: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f)) {
            Text(name, style = Type.name, color = palette.text)
            Text(preview, style = Type.small, color = palette.textMuted)
        }
        Text(unread, style = Type.label, color = palette.accent, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable private fun ModesPage() {
    Title("Inbox", "One fixture · three #263 mode outcomes · no choice selected")
    Note("Same starting inbox: Mira’s pending question, Ivo’s planning reply, and Mira’s successful backup report.")
    CardBox {
        Text("#263 · Activity only", style = Type.label, color = palette.accent)
        InboxRow("Mira", "Needs your answer · Allow archive access?", "")
        InboxRow("Ivo", "Planning update · tomorrow’s schedule", "")
        Note("Backup report stays in Mira’s conversation as a timestamped row. No unread count, inbox reorder, preview or push; search can find it.")
    }
    CardBox {
        Text("#263 · Inbox only", style = Type.label, color = palette.accent)
        InboxRow("Mira · 1 unread", "Backup complete: 18 files · 9:41 PM", "1")
        InboxRow("Mira", "Needs your answer · Allow archive access?", "")
        InboxRow("Ivo", "Planning update · tomorrow’s schedule", "")
        Note("The report is unread and moves Mira to the top with its preview. No push.")
    }
    CardBox {
        Text("#263 · Inbox and alerts", style = Type.label, color = palette.accent)
        InboxRow("Mira · 1 unread", "Backup complete: 18 files · 9:41 PM", "1")
        InboxRow("Mira", "Needs your answer · Allow archive access?", "")
        InboxRow("Ivo", "Planning update · tomorrow’s schedule", "")
        Note("Same inbox result as Inbox only; a push is additionally subject to system permission, channel and privacy.")
    }
    CardBox {
        Text("#257 · Alternative labels", style = Type.label, color = palette.accent)
        ChoiceLine("Only when needed · proposed default", "Grouped background activity; not in unread, preview, push or order.")
        ChoiceLine("Important updates", "Milestones included; exact milestone treatment is not specified.")
        ChoiceLine("Everything", "Full timeline inline; pending decisions stay separate.")
        Note("No further #257 inbox, unread or alert outcomes are inferred here. These labels do not map one-to-one to #263.")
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
