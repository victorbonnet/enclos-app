package io.github.victorbonnet.enclos

import android.app.UiAutomation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.view.Window
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.allViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Production confirmation with fixture state only. No app navigation, model, receipt store or bridge. */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 34)
class RuntimeUpdateErrorAccessibilityDeviceTest {
    private val runner = InstrumentationRegistry.getInstrumentation()
    private val context = runner.targetContext
    private val automation by lazy {
        checkNotNull(runner.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES))
    }
    private val sandbox = Sandbox("mac", "home", "hermes", "running", "1.0.6", RuntimeRelease("1.0.7", false), true)

    @Test fun longPreviewAtLargeText() = exercise("long", 2f, (1..16).map { "telemetry-ingest-$it.eu-west.runtime-vendor.example" })

    @Test fun shortPreviewAtNormalText() = exercise("short", 1f, emptyList())

    private fun exercise(name: String, scale: Float, missing: List<String>) {
        val output = File(checkNotNull(context.getExternalFilesDir(null)), "runtime-update-error-accessibility/$name")
        check(output.isDirectory || output.mkdirs())
        // Clear all known files before any assumption or setup can skip/fail.
        for (file in listOf("before.txt", "before.png", "arrival.txt", "arrival.png", "scrolled.txt", "scrolled.png", "events.txt")) {
            output.resolve(file).let { check(!it.exists() || it.delete()) }
        }
        assumeTrue("Requires Android API 34+", Build.VERSION.SDK_INT >= 34)
        assumeTrue("Requires font scale $scale", context.resources.configuration.fontScale == scale)
        // The dialog has its own window. Use the runner's real configuration for both windows.
        val long = missing.isNotEmpty()
        val preview = UpdatePreview("fixture", "hermes", "1.0.6", "1.0.7", if (long) 3 else 0, missing)
        val state = mutableStateOf(RuntimeUpdate.Confirm(preview))
        val delivered = CountDownLatch(1)
        val actions = UpdateActions()
        val events = CopyOnWriteArrayList<String>()
        val activity = runner.startActivitySync(
            Intent(context, ComponentActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as ComponentActivity
        try {
            runner.runOnMainSync {
                activity.setContent {
                    val current = state.value
                    EnclosTheme(dark = false) { RuntimeUpdateSection(sandbox, true, current, actions) }
                    if (current.error == ERROR) SideEffect { delivered.countDown() }
                }
            }
            val id = awaitDialog().first().windowId
            try {
                automation.setOnAccessibilityEventListener { event ->
                    if (event.windowId == id && event.packageName?.toString() == context.packageName) {
                        val type = AccessibilityEvent.eventTypeToString(event.eventType)
                        events += "event uptime=${event.eventTime} $type changes=${event.contentChangeTypes}"
                    }
                }
                events += "${System.currentTimeMillis()} epochMs uptime=${SystemClock.uptimeMillis()} before window=$id fontScale=$scale"
                val before = capture(output, "before", id)
                assertTrue("Unexpected initial error", before.none { it.text?.toString() == ERROR })
                if (long) assertTrue("Preview must overflow", before.any { ACTION_SCROLL_FORWARD in it.actionList })

                runner.runOnMainSync {
                    events += "${System.currentTimeMillis()} epochMs uptime=${SystemClock.uptimeMillis()} inject"
                    state.value = state.value.copy(error = ERROR)
                }
                assertTrue("Error state never composed", delivered.await(5, TimeUnit.SECONDS))
                events += "${System.currentTimeMillis()} epochMs uptime=${SystemClock.uptimeMillis()} host composed error state"
                val arrived = capture(output, "arrival", id)
                if (long) {
                    events += "${System.currentTimeMillis()} epochMs uptime=${SystemClock.uptimeMillis()} long arrival captured; clipped error may be absent from nodes"
                    assertTrue("Expected error below the fold", !visibleError(arrived))
                    events += "${System.currentTimeMillis()} epochMs uptime=${SystemClock.uptimeMillis()} scrolling"
                    scrollToEnd(id)
                } else {
                    assertTrue("Short error not visible on arrival", visibleError(arrived))
                    events += "${System.currentTimeMillis()} epochMs uptime=${SystemClock.uptimeMillis()} short error visible in dialog"
                }
                val end = if (long) capture(output, "scrolled", id) else arrived
                if (!long) assertTrue("Short preview must fit without scrolling", end.none { ACTION_SCROLL_FORWARD in it.actionList })
                assertTrue("Save error must be visible", visibleError(end))
                if (long) events += "${System.currentTimeMillis()} epochMs uptime=${SystemClock.uptimeMillis()} long error visible in dialog after scroll"
            } finally {
                automation.setOnAccessibilityEventListener(null)
                output.resolve("events.txt").writeText(events.joinToString("\n"))
            }
        } finally {
            runner.runOnMainSync { activity.finish() }
            runner.waitForIdleSync()
        }
    }

    private fun visibleError(nodes: List<AccessibilityNodeInfo>) =
        nodes.any { it.isVisibleToUser && it.text?.toString() == ERROR }

    private fun scrollToEnd(id: Int) {
        repeat(40) {
            val scroll = awaitDialog(id).firstOrNull { ACTION_SCROLL_FORWARD in it.actionList } ?: return
            assertTrue("Forward scroll refused", scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
        }
        throw AssertionError("Dialog still scrolls after 40 steps")
    }

    private fun descendants(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
        listOf(node) + (0 until node.childCount).flatMap { node.getChild(it)?.let(::descendants).orEmpty() }

    // Wait for entry, recomposition or animated scrolling to settle in the same active window.
    private fun awaitDialog(id: Int? = null): List<AccessibilityNodeInfo> {
        val deadline = SystemClock.uptimeMillis() + 8_000
        var last = ""
        while (SystemClock.uptimeMillis() < deadline) {
            SystemClock.sleep(250)
            automation.clearCache()
            val root = automation.rootInActiveWindow ?: continue
            if (root.packageName?.toString() != context.packageName || (id != null && id != root.windowId)) continue
            val nodes = descendants(root)
            if (nodes.none { it.isVisibleToUser && it.text?.toString() == TITLE }) continue
            val now = describe(nodes)
            if (now == last) return nodes
            last = now
        }
        throw AssertionError("Expected the same open, stable confirmation dialog")
    }

    private fun capture(output: File, phase: String, id: Int): List<AccessibilityNodeInfo> {
        val nodes = awaitDialog(id)
        // Capture only the focused Compose dialog surface, never the display or another app.
        lateinit var dialog: Window
        runner.runOnMainSync {
            val decor = WindowInspector.getGlobalWindowViews().single { it.hasWindowFocus() }
            dialog = decor.allViews.filterIsInstance<DialogWindowProvider>().single().window
            check(dialog.decorView === decor)
        }
        val bitmap = checkNotNull(automation.takeScreenshot(dialog))
        output.resolve("$phase.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        output.resolve("$phase.txt").writeText(describe(nodes))
        for (label in listOf("Update", "Cancel")) {
            val text = nodes.firstOrNull { it.isVisibleToUser && it.text?.toString() == label }
            assertTrue("$label unavailable at $phase", generateSequence(text) { it.parent }.any {
                it.isVisibleToUser && it.isEnabled && it.isClickable
            })
        }
        return nodes
    }

    // Allowlist labels. Never serialize arbitrary node text, descriptions or event payloads.
    private fun describe(nodes: List<AccessibilityNodeInfo>) = nodes.joinToString("\n") { node ->
        val label = when (node.text?.toString()) {
            TITLE -> "title"
            ERROR -> "error"
            "Update" -> "update"
            "Cancel" -> "cancel"
            else -> "-"
        }
        val bounds = Rect().also { node.getBoundsInScreen(it) }
        "window=${node.windowId} $label $bounds visible=${node.isVisibleToUser} " +
            "inputFocus=${node.isFocused} accessibilityFocus=${node.isAccessibilityFocused} " +
            "clickable=${node.isClickable} enabled=${node.isEnabled} liveRegion=${node.liveRegion}"
    }

    private companion object {
        const val TITLE = "Update Hermes?"
        const val ERROR = "Fixture save error 7Q4: this phone could not keep the update before sending it."
    }
}
