package io.github.victorbonnet.enclos

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import io.github.victorbonnet.enclos.ui.Glyph
import io.github.victorbonnet.enclos.ui.Glyphs
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

/** The runtime identifies the source of a report, not whether its contents are important. */
internal enum class RoutineMode(val label: String, val detail: String) {
    Activity("Activity only", "Fold reports in chat. No unread count, inbox bump or alert."),
    Inbox("Inbox only", "Show reports as unread messages without push alerts."),
    All("Inbox and alerts", "Show reports as messages and allow push alerts."),
}

internal val Line.plainReport: Boolean
    get() = from == "agent" && kind == "notify" && routine != null &&
        question == null && heldTask == null && attachments.isEmpty() && suggestedReplies.isEmpty() &&
        taskEvent == null && !spoken && voice == null

/** The UI observes choices. A background push reads the same preferences without an AppModel. */
internal class RoutineAlerts(context: Context) {
    companion object {
        private fun prefs(context: Context) = context.getSharedPreferences("routine-alerts", Context.MODE_PRIVATE)
        private fun prefix(host: String) = "${host.length}:$host:"
        private fun key(agent: AgentKey?) = agent?.let { prefix(it.host) + it.name } ?: "default"

        fun allowsPush(context: Context, agent: AgentKey): Boolean {
            val prefs = prefs(context)
            val chosen = prefs.getString(key(agent), null) ?: prefs.getString(key(null), null)
            return chosen == RoutineMode.All.name
        }
    }

    private val prefs = prefs(context)
    private val choices = mutableStateMapOf<String, RoutineMode>().apply {
        prefs.all.forEach { (key, value) -> RoutineMode.entries.find { it.name == value }?.let { put(key, it) } }
    }

    fun selected(agent: AgentKey?) = choices[key(agent)]
    fun mode(agent: AgentKey? = null) = selected(agent) ?: selected(null) ?: RoutineMode.Activity

    fun set(agent: AgentKey?, mode: RoutineMode?) {
        val key = key(agent)
        if (choices[key] == mode) return
        if (mode == null) choices.remove(key) else choices[key] = mode
        prefs.edit { putString(key, mode?.name) }
    }

    fun forget(host: String) {
        val keys = choices.keys.filter { it.startsWith(prefix(host)) }
        prefs.edit { keys.forEach { choices.remove(it); remove(it) } }
    }
}

@Composable
internal fun RoutineAlertSetting(alerts: RoutineAlerts, agent: AgentKey? = null) {
    var open by remember(agent) { mutableStateOf(false) }
    val inherited = "Use default (${alerts.mode().label})"
    val selected = alerts.selected(agent)
    SettingRow(Modifier.clickable(role = Role.Button, onClickLabel = "Choose how to show routine results") { open = true }) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Routine results", style = Type.name, color = palette.text)
                Text(if (agent != null && selected == null) inherited else alerts.mode(agent).label,
                    style = Type.small, color = palette.textMuted)
            }
            Glyph(Glyphs.chevron, palette.textMuted, size = 16.dp)
        }
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("Routine results") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                Text("Applies to scheduled text reports on this phone, including errors sent as reports. Questions and approvals stay visible.")
                val options = if (agent == null) RoutineMode.entries else listOf(null) + RoutineMode.entries
                for (option in options) {
                    val checked = option == (if (agent == null) alerts.mode() else selected)
                    Row(
                        Modifier.fillMaxWidth().selectable(checked, role = Role.RadioButton) {
                            alerts.set(agent, option)
                            open = false
                        }.padding(vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = checked, onClick = null)
                        Column(Modifier.weight(1f)) {
                            Text(option?.label ?: inherited, style = Type.label)
                            if (option != null) Text(option.detail, style = Type.small)
                        }
                    }
                }
                Text("Older hosts may still send alerts without a routine label.", style = Type.small)
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}

@Composable
internal fun RoutineReportToggle(line: Line, open: Boolean, toggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClickLabel = if (open) "Hide report" else "Show report", onClick = toggle)
            .semantics { stateDescription = if (open) "Expanded" else "Collapsed" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Glyph(Glyphs.clock, palette.textMuted, size = 16.dp)
        Text(line.routine?.name ?: "Routine result", style = Type.small, color = palette.textMuted, modifier = Modifier.weight(1f))
        Text(Times.clock(line.time), style = Type.small, color = palette.textMuted)
        Text(if (open) "Hide" else "Show", style = Type.label, color = palette.accent)
    }
}
