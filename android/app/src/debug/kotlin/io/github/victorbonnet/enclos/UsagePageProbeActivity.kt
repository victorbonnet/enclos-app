package io.github.victorbonnet.enclos

import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.LocalAgentPictures
import io.github.victorbonnet.enclos.ui.palette

/**
 * Debug-only: the production [AgentScreen] alone, on made-up usage a local bridge answers
 * ([UsageProbe]). Its Usage row starts collapsed; a tap on it expands it, as in the app, and the
 * page then loads and shows what the bridge answers. Everything the page would navigate to is
 * inert, only recorded in [calls].
 *
 * It is not the app: no route, lock, secure window or notification, and no host is paired or
 * connected. It is not exported, so only the app's own process (instrumentation) or root starts it.
 * It finishes at once, making no model, where [UsageProbeTarget] refuses; [refused] says why.
 *
 * Intent extras, all optional: `dark` (boolean, else the system's), `width` and `height` (int dp,
 * 240 to 2000, else the window's, which also bounds them), `font` (float text scale, 0.85 to 2,
 * else the system's) and `answer_ms` (int, how long loading shows, up to 10 s, under the app's
 * own 15 s limit). The text scale is the platform's curve for that scale; a dialog keeps the system's.
 *
 * Each Activity owns its model and closes it when destroyed, a recreation included.
 */
class UsagePageProbeActivity : ComponentActivity() {
    internal var probe: UsageProbe? = null
        private set
    var refused: String? = null
        private set
    val calls = mutableListOf<String>()

    /** The width and height asked for, in dp; null for the window's. */
    var frame: Pair<Int?, Int?> = null to null
        private set
    var font: Float? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refused = UsageProbeTarget.refusal()
        refused?.let {
            Log.w("enclos", "the usage probe does not run: $it")
            finish()
            return
        }
        frame = dp("width") to dp("height")
        font = if (intent.hasExtra("font")) intent.getFloatExtra("font", 1f).coerceIn(0.85f, 2f) else null
        val forced = if (intent.hasExtra("dark")) intent.getBooleanExtra("dark", false) else null
        val probe = UsageProbe(application, intent.getIntExtra("answer_ms", USAGE_PROBE_ANSWER_MS.toInt()).coerceIn(0, 10_000).toLong())
        this.probe = probe
        val model = probe.model

        enableEdgeToEdge()
        setContent {
            val dark = forced ?: isSystemInDarkTheme()
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                // As the app: no scrim behind a 3-button navigation bar.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
            }
            var seeded by remember { mutableStateOf(false) }
            LaunchedEffect(model.ready) {
                if (model.ready && !seeded) {
                    probe.seed()
                    seeded = true
                }
            }
            val system = LocalDensity.current
            val density = remember(system) { font?.let(::scaled) ?: system }
            EnclosTheme(dark) {
                CompositionLocalProvider(LocalAgentPictures provides model.agentImages.pictures, LocalDensity provides density) {
                    Box(Modifier.fillMaxSize().background(palette.bg)) {
                        val line = palette.line
                        val (width, height) = frame
                        // The app's frame for a full-screen route: its ground, with a hairline left edge.
                        Box(
                            Modifier
                                .then(if (width != null) Modifier.width(width.dp) else Modifier.fillMaxWidth())
                                .then(if (height != null) Modifier.height(height.dp) else Modifier.fillMaxHeight())
                                .background(palette.bg)
                                .drawBehind { drawRect(line, size = Size(1.dp.toPx(), size.height)) },
                        ) {
                            if (seeded) {
                                AgentScreen(
                                    model,
                                    probe.agent.address,
                                    back = { calls += "back" },
                                    openChat = { calls += "chat:$it" },
                                    start = { calls += "start:${it.address}" },
                                    openRoutines = { calls += "routines" },
                                    openModel = { calls += "model" },
                                    openFeatures = { calls += "features" },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        // The composition ends first: nothing asks the model for more.
        super.onDestroy()
        probe?.close()
    }

    private fun dp(extra: String): Int? = if (intent.hasExtra(extra)) intent.getIntExtra(extra, 0).coerceIn(240, 2_000) else null

    /** The density at text scale [font], with the platform's own curve (large text grows less from Android 14). */
    private fun scaled(font: Float): Density =
        Density(createConfigurationContext(Configuration(resources.configuration).apply { fontScale = font }))
}
