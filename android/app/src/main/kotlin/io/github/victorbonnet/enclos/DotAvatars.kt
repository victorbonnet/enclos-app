package io.github.victorbonnet.enclos

import android.content.SharedPreferences
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.core.content.edit

/** Persist the name, never the position in the picker. */
internal enum class DotPattern(val label: String, val ink: Color, val rows: List<String>) {
    Bloom("Rose bloom", Color(0xffa43e66), listOf("01010", "10101", "01110", "10101", "01010")),
    Peak("Blue peak", Color(0xff3657ac), listOf("00100", "01010", "10001", "01110", "11011")),
    Wave("Teal wave", Color(0xff08786d), listOf("00010", "00101", "10101", "10100", "01000")),
    Sun("Amber sun", Color(0xff995404), listOf("10101", "01110", "11011", "01110", "10101")),
    Orbit("Violet orbit", Color(0xff7050a1), listOf("01110", "10001", "10101", "10001", "01110")),
    Leaf("Green leaf", Color(0xff3d7333), listOf("00111", "01101", "11011", "10110", "10000")),
    Spark("Red spark", Color(0xffad442e), listOf("00100", "00100", "11111", "00100", "00100")),
    Grid("Slate grid", Color(0xff475e78), listOf("10101", "01010", "10101", "01010", "10101")),
    Kite("Plum kite", Color(0xff8a417c), listOf("00100", "01010", "10001", "01010", "00100"));

    companion object {
        fun defaultFor(key: PhotoKey) = entries[Math.floorMod(key.stored.hashCode(), entries.size)]
    }
}

internal val LocalDotChoices = staticCompositionLocalOf<Map<PhotoKey, DotPattern>> { emptyMap() }

/** A saved pattern overrides display on this phone only. Shared image bytes stay untouched. */
internal class DotChoices(private val prefs: SharedPreferences) {
    val saved = mutableStateMapOf<PhotoKey, DotPattern>()

    init {
        prefs.all.forEach { (stored, value) ->
            val key = PhotoKey.parse(stored) ?: return@forEach
            DotPattern.entries.find { it.name == value }?.let { saved[key] = it }
        }
    }

    fun select(key: PhotoKey, pattern: DotPattern?) {
        if (pattern == null) saved.remove(key) else saved[key] = pattern
        prefs.edit { putString(key.stored, pattern?.name) }
    }

    fun forget(host: String) {
        saved.keys.filter { it.host == host }.forEach { select(it, null) }
    }
}

@Composable
internal fun DotAvatar(pattern: DotPattern, side: Dp) {
    Canvas(Modifier.size(side)) {
        val unit = size.minDimension / 7f
        drawCircle(pattern.ink)
        pattern.rows.forEachIndexed { y, row ->
            row.forEachIndexed { x, cell ->
                if (cell == '1') drawCircle(Color.White, unit * 0.35f, Offset((x + 1.5f) * unit, (y + 1.5f) * unit))
            }
        }
    }
}
