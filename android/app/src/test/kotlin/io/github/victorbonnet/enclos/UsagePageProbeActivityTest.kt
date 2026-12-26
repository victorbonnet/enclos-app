package io.github.victorbonnet.enclos

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.util.concurrent.ExecutorService

/**
 * The debug-only usage page probe as the merged manifest declares it: what it shows, that every
 * request stays with its local bridge, that it leaves the app's own data alone, and that its
 * model ends with it. Semantics on Robolectric only: nothing here is evidence of its appearance.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE) // real text measurement, for the text scale
@Config(application = Application::class, qualifiers = "w411dp-h891dp")
class UsagePageProbeActivityTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val pushConfigured = UsageProbeTarget.pushConfigured
    private val keyAliases = UsageProbeTarget.keyAliases

    /** The build under test may have push settings, and the JVM has no Android Keystore: each test says its own. */
    @Before fun disposableTarget() {
        UsageProbeTarget.pushConfigured = { false }
        UsageProbeTarget.keyAliases = { emptyList() }
    }

    @After fun restoreTarget() {
        UsageProbeTarget.pushConfigured = pushConfigured
        UsageProbeTarget.keyAliases = keyAliases
        // Released whatever it is, so that one leak does not fail the tests after it.
        val left = PushTokens.changed
        PushTokens.changed = null
        assertNull("a model outlived its Activity", left)
    }

    @Test fun collapsed_then_expanded_loads_then_shows_the_fake_usage_from_the_local_bridge_alone() = launched { scenario ->
        val probe = scenario.probe()
        compose.onNodeWithText("Review the nightly build").assertExists()
        val disclosure = compose.onNodeWithText("Usage").performScrollTo().assertIsDisplayed()
        disclosure.assert(hasStateDescription("Collapsed"))
        compose.onNodeWithText("Usage · last 24 hours", ignoreCase = true).assertDoesNotExist()
        // The page's own first request, for the host's last day: held until the bridge's delay is over.
        assertEquals(1, probe.bridge.sent("usage.get").size)
        compose.onNodeWithText("851.9k tokens · 24h").assertDoesNotExist()
        answer()
        compose.onNodeWithText("851.9k tokens · 24h").assertExists()

        disclosure.performClick()
        compose.waitForIdle()
        disclosure.assert(hasStateDescription("Expanded"))
        compose.onNodeWithText("Loading usage…").assertExists()
        compose.onNodeWithText("Refresh").assertDoesNotExist()
        val scoped = probe.bridge.sent("usage.get").last()
        assertEquals("lab" to "worker", scoped.getString("sandbox") to scoped.getString("agent"))
        assertEquals(UsageWindow.Week.bucket, scoped.getLong("bucket"))

        answer()
        compose.onNodeWithText("Loading usage…").assertDoesNotExist()
        control("7 days").assertIsSelected()
        compose.onNodeWithText("~$2.10 · 4.3M tokens over the last 7 days").performScrollTo().assertIsDisplayed()
        compose.onNodeWithContentDescription("Estimated cost over the last 7 days, a bar per day.", substring = true).assertExists()

        // Another window loads and answers the same way.
        control("24 hours").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Loading usage…").assertExists()
        answer()
        compose.onNodeWithText("~$0.42 · 851.9k tokens over the last 24 hours").assertExists()

        // The bridge is the only way out, and it only ever saw usage requests.
        assertEquals(List(3) { "usage.get" }, probe.bridge.frames.map { it.getString("type") })
        assertNoNetwork(probe)
    }

    @Test fun every_window_answers_with_points_the_chart_can_show_that_add_up_to_its_total() {
        for (window in UsageWindow.entries) {
            val now = 1_798_250_000L
            val request = JSONObject().put("id", "r").put("since", now - window.seconds).put("bucket", window.bucket)
                .put("offset", 3_600).put("sandbox", "lab").put("agent", "worker").put("cost", true)
            val usage = HostUsage().loading("r", window, now, 3_600).received("r", usageProbeReport(request, now))
            assertNull(window.label, usage.error)
            val total = usage.agents.single { it.agent == "lab/worker" }
            assertEquals(window.label, total.total.tokens.total, usage.sum.sumOf { it.tokens ?: 0 })
            assertEquals(window.label, total.total.calls, usage.sum.sumOf { it.calls })
            assertEquals(window.label, total.cost?.usdMicros, usage.sum.sumOf { it.cost?.usdMicros ?: 0 })
            val bars = sumBars(usage.sum, "lab/worker", false, window, usage.at, usage.offset)
            assertEquals(window.label, total.total.tokens.total, bars.sumOf { it.tokens })
            assertTrue(window.label, bars.count { it.tokens > 0 } > 3)
        }
    }

    @Test fun destroying_the_activity_closes_its_model_bridge_store_and_files() {
        val scenario = ActivityScenario.launch<UsagePageProbeActivity>(intent())
        settled(scenario)
        val probe = scenario.probe()
        val executors = probe.executors()
        val folder = probe.app.folder
        assertTrue("its database is in its own folder", File(folder, "databases/conversations.db").isFile)
        assertEquals("its first request is still unanswered", 1, probe.bridge.sent("usage.get").size)

        scenario.close()

        assertTrue(probe.closed)
        executors.forEach { (name, executor) -> assertTrue("$name ended", executor.isTerminated) }
        assertEquals("the bridge was closed once", 1, probe.bridge.closes)
        assertNull("the process-wide push hook is released", PushTokens.changed)
        assertFalse("its files are gone", folder.exists())
        // The answer pending at the end never reaches the closed model.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(60))
        assertNull(probe.model.recentUsage.values.single().at)
        // Closing again does nothing.
        probe.close()
        assertEquals(1, probe.bridge.closes)
    }

    @Test fun a_model_closed_while_it_still_starts_ends_as_well() {
        // On its own, not through the scenario, which would let the start finish first.
        val probe = UsageProbe(app, USAGE_PROBE_ANSWER_MS)
        assertFalse(probe.model.ready)
        val executors = probe.executors()
        probe.close()
        executors.forEach { (name, executor) -> assertTrue("$name ended", executor.isTerminated) }
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse("what its start posted was dropped", probe.model.ready)
        assertFalse(probe.app.folder.exists())
        assertNull(PushTokens.changed)
    }

    @Test fun recreating_the_activity_ends_the_first_model_before_making_another_and_stays_expanded() = launched { scenario ->
        val first = scenario.probe()
        compose.onNodeWithText("Usage").performScrollTo().performClick()
        compose.waitForIdle()

        scenario.recreate()
        settled(scenario)

        val second = scenario.probe()
        assertNotSame(first.model, second.model)
        assertTrue(first.closed)
        assertFalse(second.closed)
        assertNotNull("the live model keeps its hook", PushTokens.changed)
        compose.onNodeWithText("Usage").assert(hasStateDescription("Expanded"))
        answer()
        compose.onNodeWithText("~$2.10 · 4.3M tokens over the last 7 days").assertExists()
        assertNoNetwork(second)
    }

    @Test fun the_apps_own_hosts_preferences_and_databases_are_neither_loaded_nor_changed() {
        val paired = encodeHosts(listOf(fixtureHost("real-host")))
        assertTrue(app.getSharedPreferences("hosts", Context.MODE_PRIVATE).edit().putString("hosts", paired).commit())
        val data = File(app.applicationInfo.dataDir)
        fun files() = listOf("shared_prefs", "databases").flatMap { File(data, it).walkTopDown().filter(File::isFile) }
            .associate { it.path to it.readText() }
        val before = files()

        launched { scenario ->
            val probe = scenario.probe()
            assertEquals(emptyList<Host>(), probe.model.paired.toList())
            assertEquals(setOf(USAGE_PROBE_HOST), probe.model.field<Map<String, *>>("connections").keys)
            assertFalse("never brought to the foreground", probe.model.field("foreground"))
            // A setting the model writes stays in the probe.
            probe.model.fold("x")
        }

        assertEquals(before, files())
        assertEquals(mapOf("hosts" to paired), app.getSharedPreferences("hosts", Context.MODE_PRIVATE).all)
        assertTrue(app.getSharedPreferences("settings", Context.MODE_PRIVATE).all.isEmpty())
    }

    @Test fun a_target_that_is_not_disposable_is_refused_before_any_model() {
        val noPush = { false }
        val noKeys = { emptyList<String>() }
        assertRefused("push is configured in this build", { true }, noKeys)
        // The model's start deletes the device keys no host names, and here none is named.
        assertRefused("a device signing key exists", noPush) { listOf("other", "${DEVICE_KEY_PREFIX}real") }
        assertRefused("the device keys could not be read", noPush) { throw java.security.KeyStoreException("none") }
        PushTokens.changed = {}
        try {
            assertRefused("another AppModel is live in this process", noPush, noKeys)
            assertNotNull("the other model keeps its hook", PushTokens.changed)
        } finally {
            PushTokens.changed = null
        }
    }

    @Test fun width_height_and_font_size_are_the_intents_within_bounds() {
        fun textHeight(intent: Intent): Float {
            var height = 0f
            launched(intent) { height = compose.onNodeWithText("Usage", useUnmergedTree = true).getUnclippedBoundsInRoot().let { it.bottom - it.top }.value }
            return height
        }
        launched(intent().putExtra("width", 320).putExtra("height", 640)) { scenario ->
            scenario.onActivity { assertEquals(320 to 640, it.frame) }
            val row = compose.onNodeWithText("Usage").getUnclippedBoundsInRoot()
            assertTrue("the page is inside 320 dp", row.right.value <= 320f)
        }
        launched(intent().putExtra("width", 5).putExtra("height", 99_999).putExtra("font", 9f)) { scenario ->
            scenario.onActivity {
                assertEquals(240 to 2_000, it.frame)
                assertEquals(2f, it.font)
            }
        }
        val regular = textHeight(intent().putExtra("font", 1f))
        val large = textHeight(intent().putExtra("font", 2f))
        assertTrue("$large is taller than $regular", large > regular * 1.4f)
        assertEquals("the system's text size without the extra", regular, textHeight(intent()))
    }

    @Test fun it_is_declared_in_the_debug_source_set_alone_and_not_exported() {
        val name = "UsagePageProbeActivity"
        val info = app.packageManager.getActivityInfo(android.content.ComponentName(app, "io.github.victorbonnet.enclos.$name"), 0)
        assertFalse("no other app may start it", info.exported)
        assertTrue(File("src/debug/AndroidManifest.xml").readText().contains("\".$name\""))
        val main = File("src/main").walkTopDown().filter { it.isFile && it.extension in setOf("kt", "xml") && "generated" !in it.path }.toList()
        assertTrue("main sources found", main.any { it.name == "AppModel.kt" } && main.any { it.name == "AndroidManifest.xml" })
        assertEquals(emptyList<String>(), main.filter { "UsageProbe" in it.readText() || name in it.readText() }.map { it.path })
    }

    @Test fun its_code_names_no_way_to_connect_pair_or_start_the_app() {
        val comments = Regex("(?s)/\\*.*?\\*/|(?m)^\\s*//.*$")
        val sources = listOf("UsagePageProbeActivity.kt", "UsageProbe.kt")
            .map { File("src/debug/kotlin/io/github/victorbonnet/enclos/$it") }
        for (source in sources) {
            val code = source.readText().replace(comments, "")
            for (call in listOf("MainActivity", "foreground(", "connect(", "reconnect(", ".open()", "newWebSocket", "OkHttpClient", "PushSetup.start", "askToken", "Hosts(")) {
                assertFalse("${source.name} uses $call", call in code)
            }
        }
    }

    private fun intent() = Intent(app, UsagePageProbeActivity::class.java)

    private fun launched(intent: Intent = intent(), body: (ActivityScenario<UsagePageProbeActivity>) -> Unit) {
        ActivityScenario.launch<UsagePageProbeActivity>(intent).use { scenario ->
            settled(scenario)
            body(scenario)
        }
    }

    /** Waits for the model's own start, which reads its (empty) store on another thread, and for the page. */
    private fun settled(scenario: ActivityScenario<UsagePageProbeActivity>) {
        settle { scenario.probe().model.ready }
        compose.waitForIdle()
    }

    private fun ActivityScenario<UsagePageProbeActivity>.probe(): UsageProbe {
        var probe: UsageProbe? = null
        onActivity { probe = it.probe }
        return requireNotNull(probe) { "refused" }
    }

    /** Lets the bridge's delay pass: it answers what it was asked. */
    private fun answer() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(USAGE_PROBE_ANSWER_MS))
        compose.waitForIdle()
    }

    /** A control of the scoped section, scrolled to from above it, as the app bar covers the top. */
    private fun control(text: String): SemanticsNodeInteraction {
        compose.onNodeWithText("Usage · last 24 hours", ignoreCase = true).performScrollTo()
        return compose.onNodeWithText(text).performScrollTo().assertIsDisplayed()
    }

    /** Every thread the model owns: its three, and its photos' one. */
    private fun UsageProbe.executors() = listOf("saving", "work", "disk").associateWith { model.field<ExecutorService>(it) } +
        ("photos" to AgentImages::class.java.getDeclaredField("io").apply { isAccessible = true }.get(model.agentImages) as ExecutorService)

    /** Nothing opened a socket: the app's one HTTP client is idle and unused, and the connection still holds the local socket. */
    private fun assertNoNetwork(probe: UsageProbe) {
        val client = BridgeConnection.client
        assertEquals(0, client.dispatcher.runningCallsCount())
        assertEquals(0, client.dispatcher.queuedCallsCount())
        assertEquals(0, client.connectionPool.connectionCount())
        val connection = probe.model.field<Map<String, BridgeConnection>>("connections").values.single()
        assertSame(probe.bridge.connection, connection)
        val socket = BridgeConnection::class.java.getDeclaredField("socket").apply { isAccessible = true }.get(connection)
        assertSame(probe.bridge.socket, socket)
    }

    private fun assertRefused(why: String, push: () -> Boolean, keys: () -> List<String>) {
        UsageProbeTarget.pushConfigured = push
        UsageProbeTarget.keyAliases = keys
        ActivityScenario.launchActivityForResult<UsagePageProbeActivity>(intent()).use { scenario ->
            assertEquals(why, Lifecycle.State.DESTROYED, scenario.state)
        }
        assertEquals(why, UsageProbeTarget.refusal())
    }
}
