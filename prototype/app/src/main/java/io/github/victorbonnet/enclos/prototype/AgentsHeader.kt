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
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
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
    SideBySideOrStacked(Modifier.fillMaxWidth().padding(horizontal = 16.dp), gap = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (total == 1) "1 agent" else "$total agents", style = Type.name, color = colors.text)
            Row(
                Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .clip(Shapes.pill)
                    // Outlined in both states, as in the app: dark `surface` alone barely differs from `bg`.
                    .then(if (explained) Modifier.background(colors.surface) else Modifier)
                    .border(1.dp, colors.accent, Shapes.pill)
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
            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End),
        ) {
            // Weighted, so the switch is measured first and never squeezed; on one line the row is
            // exactly label + gap + switch wide, stacked it spans the line with the switch at its end.
            Text("Working only", style = Type.label, color = colors.text, modifier = Modifier.weight(1f))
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

/**
 * Two parts on one line, the second at its end, when both fit at their full
 * width with [gap] between them; else one above the other, the second as wide
 * as the line. Measured, so large text stacks wherever it no longer fits. The
 * same layout as the app's own private `SideBySideOrStacked` in `Screens.kt`.
 */
@Composable
internal fun SideBySideOrStacked(modifier: Modifier, gap: Dp, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        if (measurables.size < 2) {
            val only = measurables.map { it.measure(loose) }
            return@Layout layout(constraints.maxWidth, only.maxOfOrNull { it.height } ?: 0) { only.forEach { it.place(0, 0) } }
        }
        val (first, second) = measurables
        val firstWidth = first.maxIntrinsicWidth(constraints.maxHeight)
        val secondWidth = second.maxIntrinsicWidth(constraints.maxHeight)
        if (firstWidth + gap.roundToPx() + secondWidth <= constraints.maxWidth) {
            val a = first.measure(loose)
            val b = second.measure(loose.copy(maxWidth = secondWidth))
            val height = maxOf(a.height, b.height)
            layout(constraints.maxWidth, height) {
                a.place(0, (height - a.height) / 2)
                b.place(constraints.maxWidth - b.width, (height - b.height) / 2)
            }
        } else {
            val a = first.measure(loose)
            val b = second.measure(loose.copy(minWidth = constraints.maxWidth))
            layout(constraints.maxWidth, a.height + b.height) {
                a.place(0, 0)
                b.place(0, a.height)
            }
        }
    }
}
