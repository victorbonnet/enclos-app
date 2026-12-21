package io.github.victorbonnet.enclos

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.LocalAgentPictures
import io.github.victorbonnet.enclos.ui.palette
import java.io.File

/**
 * Debug-only instrumentation surface: the production [SandboxScreen] alone, with this
 * Activity's own [AppModel] (from its ViewModelStore), for state the instrumentation seeds.
 *
 * It is not MainActivity and claims nothing of it: no route, back stack, transition, lock
 * gate, secure window, notification or pairing intent, and no applied night mode. It
 * never calls [AppModel.foreground], the model's only path to opening a connection, so no
 * host is connected and no bridge, network or credential is used. Every callback the
 * screen takes is inert: it is only recorded in [calls].
 *
 * Its frame follows what MainActivity gives a full-screen route: edge to edge with
 * transparent bars and no navigation-bar contrast scrim, a root at the window's top over the
 * app's ground, then the route's own ground with its hairline left edge; [SandboxScreen]'s
 * `GlassScaffold` takes the status-bar and navigation-bar insets itself.
 *
 * It refuses (renders nothing, makes no model) unless the app's data is a disposable empty
 * target: push not configured in this build, no other model live in the process, no device
 * signing key (the model's start deletes those no host names), no preference entry in any
 * preferences file (a paired host's included; the start removes obsolete ones), and no
 * database file at all, [Store]'s own and its side files included (the start opens it
 * read/write, so it could make, upgrade or prune it, or rewrite its locale metadata). It checks
 * all of that read only, before it makes the model; no database is ever opened.
 */
class SandboxPageProbeActivity : ComponentActivity() {
    /** Why it refused to make a model, or null once it made one. */
    var refused: String? = null
        private set

    /** This Activity's own model; null when [refused]. */
    var model: AppModel? = null
        private set

    /** Every navigation the screen asked for, none acted on. */
    val calls = mutableListOf<String>()

    /** The `host/sandbox` shown; nothing shows until the instrumentation sets it, after seeding. */
    var address by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refused = occupied()
        if (refused != null) {
            finish()
            return
        }
        val model = ViewModelProvider(this)[AppModel::class.java]
        this.model = model
        // Not drawn under the app lock, which MainActivity would show instead (in a secure window).
        if (model.lock.on.value) {
            refused = "the app lock is on"
            finish()
            return
        }
        // As MainActivity: edge to edge from the first frame, with no navigation-bar contrast scrim.
        enableEdgeToEdge()
        clearNavigationBarScrim()
        val forced = if (intent.hasExtra("dark")) intent.getBooleanExtra("dark", false) else null
        setContent {
            // As MainActivity: the system's light or dark unless the person chose; a test may force one.
            val dark = forced ?: model.theme.value.dark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                clearNavigationBarScrim()
            }
            EnclosTheme(dark) {
                CompositionLocalProvider(LocalAgentPictures provides model.agentImages.pictures) {
                    // As MainActivity: the root starts at the window's top; the status bar's room is
                    // the screen's own (its `GlassScaffold` top bar fills it).
                    Box(Modifier.fillMaxSize().background(palette.bg)) {
                        val line = palette.line
                        Box(
                            Modifier.fillMaxSize().background(palette.bg).drawBehind {
                                drawRect(line, size = Size(1.dp.toPx(), size.height))
                            },
                        ) {
                            address?.let { shown ->
                                SandboxScreen(
                                    model,
                                    shown,
                                    back = { calls += "back" },
                                    openAgent = { calls += "agent:${it.address}" },
                                    openChat = { calls += "chat:$it" },
                                    openPolicy = { calls += "policy" },
                                    openWork = { calls += "work:$shown" },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** As MainActivity's: Android 10+ paints a scrim behind a 3-button navigation bar unless told not to. */
    private fun clearNavigationBarScrim() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) window.isNavigationBarContrastEnforced = false
    }

    /** Why the app's data is not a disposable empty target, read only; null when it is. */
    private fun occupied(): String? {
        if (PushSetup.configured) return "push is configured in this build"
        if (PushTokens.changed != null) return "another AppModel is live in this process"
        val keys = java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keys.aliases().toList().any { it.startsWith(DEVICE_KEY_PREFIX) }) return "a device signing key exists"
        // The folders are listed, not asked of the Context, which would make a missing one.
        val data = File(applicationInfo.dataDir)
        val preferences = File(data, "shared_prefs").listFiles().orEmpty().sortedBy { it.name }
        // Listed before any is loaded: loading one whose write was cut short restores its backup, a write.
        preferences.firstOrNull { !it.name.endsWith(".xml") }?.let { return "the preferences file ${it.name} is left from a cut-short write" }
        // Any entry at all, a paired host's included: the model's start reads them and may change them.
        preferences.map { it.name.removeSuffix(".xml") }.firstOrNull { getSharedPreferences(it, MODE_PRIVATE).all.isNotEmpty() }
            ?.let { return "the preferences $it hold data" }
        return keptDatabase(File(data, "databases"))
    }

    /**
     * Why [folder] holds a database file, from its listing alone; null when it holds none. Any
     * file refuses, [Store]'s own (`conversations.db`) and its side files included, even an empty
     * one at the current version: the model's start opens it read/write, which can change it (its
     * locale metadata at least). Nothing is opened, so a corrupt one never reaches SQLite or
     * Android's corruption handler, which may delete it.
     */
    private fun keptDatabase(folder: File): String? =
        folder.list().orEmpty().sorted().firstOrNull()?.let { "the database file $it exists" }
}
