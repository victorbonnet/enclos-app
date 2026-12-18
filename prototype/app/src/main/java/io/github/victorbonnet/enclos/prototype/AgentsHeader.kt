package io.github.victorbonnet.enclos.prototype

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.Shapes
import io.github.victorbonnet.enclos.ui.Type
import io.github.victorbonnet.enclos.ui.palette

@Composable
internal fun AgentsHeader(
    total: Int,
    working: Int,
    explained: Boolean,
    onExplained: (Boolean) -> Unit,
    workingOnly: Boolean,
    onWorkingOnly: (Boolean) -> Unit,
) {
    val colors = palette
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (total == 1) "1 agent" else "$total agents", style = Type.name, color = colors.text)
            Row(
                Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(Shapes.pill)
                    .then(if (explained) Modifier.background(colors.surface) else Modifier.border(1.dp, colors.accent, Shapes.pill))
                    .clickable(onClick = { onExplained(!explained) })
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("$working working", style = Type.label, color = colors.accent)
            }
        }
        Row(
            Modifier.defaultMinSize(minHeight = 48.dp)
                .toggleable(value = workingOnly, role = Role.Switch, onValueChange = onWorkingOnly)
                .semantics { contentDescription = "Working only" },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Working only", style = Type.label, color = colors.text)
            Switch(
                checked = workingOnly,
                onCheckedChange = null,
                modifier = Modifier.clearAndSetSemantics {},
                colors = SwitchDefaults.colors(
                    checkedThumbColor = colors.bg,
                    checkedTrackColor = colors.accent,
                    checkedBorderColor = colors.accent,
                    uncheckedThumbColor = colors.textMuted,
                    uncheckedTrackColor = colors.surface,
                    uncheckedBorderColor = colors.lineStrong,
                ),
            )
        }
    }
}
