package io.github.victorbonnet.enclos

import android.content.Intent
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.victorbonnet.enclos.ui.EnclosTheme
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt

/**
 * The host-update offer screens on a device: the four approved states captured, and
 * the platform's own accessibility nodes read (what a screen reader is given), not
 * Compose's semantics tree.
 *
 * The screens are hosted by the debug manifest's empty, unexported ComponentActivity
 * and filled with synthetic text. No MainActivity, AppModel, bridge or navigation is
 * involved, and every callback only records its name; the one thing a tap changes is
 * this fixture showing the dialog. It says nothing about a host or an updater, nor
 * about what TalkBack speaks. How to run it and get the files: README.md here.
 */
@RunWith(AndroidJUnit4::class)
class HostUpdatePreviewDeviceTest {
    private enum class Page { Available, Preview }

    private val runner = InstrumentationRegistry.getInstrumentation()
    private val calls = CopyOnWriteArrayList<String>()
    private var host: ComponentActivity? = null

    // Synthetic display text matching the approved images; not a host's report.
    private val sample = HostUpdatePresentation(
        hostLine = "laptop · personal host",
        hostName = "laptop",
        track = UpdateTrack.Release,
        installed = "Release 1.4.2 · build 142",
        target = "Release 1.4.3 · build 143",
        targetVersion = "1.4.3",
        notes = "Maintenance and compatibility updates",
        workflow = "Enclos Release workflow",
        commit = "7ac41d2",
        verification = "SHA-256 verified",
        affected = "The host bridge will restart. In research, the proxy and runtime will stop. " +
            "In ops, both services are already stopped.",
        affectedNow = "The host bridge restarts. In research, the proxy and runtime stop. " +
            "In ops, both services are already stopped.",
    )

    private val names = mapOf(
        UpdateTrack.Release to "Release. Default · stable, published builds",
        UpdateTrack.Dev to "Dev. Development builds · not tested by hand · asks before switching",
    )

    @Test fun the_update_available_state() = show(Page.Available, sample) {
        until("the page") { textNode("Review update") }
        assertTrackRows(UpdateTrack.Release)
        capture("1-update-available")
        click("Review update")
        untilCalls("review")
    }

    @Test fun the_review_states_and_the_confirmation() = show(Page.Preview, sample) {
        until("the page") { textNode("Before you continue") }
        assertTrackRows(UpdateTrack.Release)
        capture("2-review-update-top")

        scrollToEnd()
        assertNotNull("Update is not on screen at the end of the page", textNode("Update"))
        capture("3-review-update-bottom")

        click("Update")
        until("the dialog") { textNode("Install 1.4.3") }
        assertEquals(listOf("update"), calls.toList())
        assertNotNull(textNode("Update this host?"))
        assertNotNull(textNode("Cancel"))
        capture("4-confirmation")
        click("Cancel")
        untilCalls("update", "cancel")
    }

    /** Each selected state is clickable too, and only reports its injected row. */
    @Test fun an_accessibility_click_on_selected_dev_only_reports_dev() =
        assertClickOnlyReports(UpdateTrack.Dev, selected = UpdateTrack.Dev)

    @Test fun an_accessibility_click_on_selected_release_only_reports_release() =
        assertClickOnlyReports(UpdateTrack.Release, selected = UpdateTrack.Release)

    private fun assertClickOnlyReports(track: UpdateTrack, selected: UpdateTrack) = show(Page.Preview, sample.copy(track = selected)) {
        until("the rows") { described(names.getValue(track)).singleOrNull() }
        assertTrackRows(selected)
        write("tree-selected-${selected.label}.txt", tree())
        assertTrue(described(names.getValue(track)).single().performAction(AccessibilityNodeInfo.ACTION_CLICK))
        untilCalls("track:${track.label}")
        settle()
        assertTrackRows(selected)
        assertEquals(listOf("track:${track.label}"), calls.toList())
    }

    /**
     * Each track is one enabled, clickable radio node named "name. description", checked as given.
     */
    @Suppress("DEPRECATION") // isChecked: deprecated from API 36 for a tri-state; the boolean is still set.
    private fun assertTrackRows(selected: UpdateTrack) {
        val all = nodes()
        assertEquals("radio nodes\n${tree()}", 2, all.count { it.className?.toString() == RADIO })
        names.forEach { (track, name) ->
            val row = all.single { it.contentDescription?.toString() == name }
            val click = row.actionList.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }
            assertEquals(RADIO, row.className?.toString())
            assertEquals("$name has children\n${tree()}", 0, row.childCount)
            assertTrue("$name visible", row.isVisibleToUser)
            assertTrue("$name enabled", row.isEnabled)
            assertTrue("$name checkable", row.isCheckable)
            assertEquals("$name checked", track == selected, row.isChecked)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                assertEquals("$name state", if (track == selected) "Selected" else "Not selected", row.stateDescription?.toString())
            }
            assertTrue("$name clickable", row.isClickable)
            assertEquals("$name click label", "Select ${track.label}", click?.label?.toString())
        }
        // The rows' own texts are not separate stops.
        assertTrue(all.none { it.text?.toString() in names.keys.map(UpdateTrack::label) })
    }

    // ---- the fixture

    private fun show(page: Page, content: HostUpdatePresentation, check: () -> Unit) {
        calls.clear()
        var confirming by mutableStateOf(false)
        val activity = runner.startActivitySync(
            Intent().setClassName(runner.targetContext, ComponentActivity::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        ) as ComponentActivity
        try {
            runner.runOnMainSync {
                val bars = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                activity.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
                activity.setContent {
                    EnclosTheme(dark = false) {
                        val back = { calls += "back" }
                        val select = { track: UpdateTrack -> calls += "track:${track.label}" }
                        when (page) {
                            Page.Available -> HostUpdateAvailableScreen(content, back, select, review = { calls += "review" })
                            Page.Preview ->
                                HostUpdatePreviewScreen(content, back, select, update = { calls += "update"; confirming = true }, confirming = confirming)
                        }
                        if (confirming) {
                            HostUpdateConfirmDialog(
                                content,
                                install = { calls += "install" },
                                cancel = { calls += "cancel"; confirming = false },
                            )
                        }
                    }
                }
            }
            settle()
            host = activity
            check()
        } finally {
            host = null
            runner.runOnMainSync { activity.finish() }
            runner.waitForIdleSync()
        }
    }

    // ---- the platform's accessibility nodes, of the active window (the dialog's, once it is open)

    private fun nodes(): List<AccessibilityNodeInfo> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) runner.uiAutomation.clearCache()
        val root = runner.uiAutomation.rootInActiveWindow?.takeIf { it.packageName?.toString() == runner.targetContext.packageName }
        return root?.let(::below).orEmpty()
    }

    private fun below(node: AccessibilityNodeInfo): List<AccessibilityNodeInfo> =
        listOf(node) + (0 until node.childCount).flatMap { node.getChild(it)?.let(::below).orEmpty() }

    private fun textNode(text: String) = nodes().firstOrNull { it.isVisibleToUser && it.text?.toString() == text }

    private fun described(name: String) = nodes().filter { it.isVisibleToUser && it.contentDescription?.toString() == name }

    /** Clicks the control that holds [text]: the app's buttons put their label in a child of the clickable node. */
    private fun click(text: String) {
        val target = generateSequence(textNode(text)) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
        assertNotNull("no enabled control holds \"$text\"\n${tree()}", target)
        assertTrue("\"$text\" refused the click", target!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    /** Scrolls until the page offers no more forward scroll. */
    private fun scrollToEnd() {
        repeat(20) {
            val page = nodes().firstOrNull { AccessibilityAction.ACTION_SCROLL_FORWARD in it.actionList } ?: return
            page.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            settle()
        }
        throw AssertionError("the page still scrolls after 20 steps\n${tree()}")
    }

    /** Waits until two reads of the tree, a moment apart, are the same: a scroll or the dialog's entry has ended. */
    private fun settle() {
        runner.waitForIdleSync()
        var last = ""
        until("a still screen") {
            val now = tree()
            (now.isNotEmpty() && now == last).also { last = now }.takeIf { it }
        }
    }

    private fun untilCalls(vararg expected: String) {
        until("the callbacks ${expected.toList()}") { if (calls.toList() == expected.toList()) Unit else null }
    }

    private fun <T : Any> until(what: String, read: () -> T?): T {
        val end = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < end) {
            read()?.let { return it }
            SystemClock.sleep(250)
        }
        throw AssertionError("timed out waiting for $what; calls $calls\n${tree()}")
    }

    // ---- the evidence

    private fun capture(name: String) {
        settle()
        val window = host!!.window.decorView
        val statusBar = ViewCompat.getRootWindowInsets(window)?.getInsets(WindowInsetsCompat.Type.statusBars())?.top
        assertEquals("$name needs the approved images' status bar (px)", approvedStatusBar(window.resources), statusBar)
        val image = runner.uiAutomation.takeScreenshot()
        assertNotNull("no screenshot for $name", image)
        folder.mkdirs()
        try {
            File(folder, "$name.png").outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally {
            image.recycle()
        }
        write("$name.txt", tree())
    }

    private fun write(name: String, text: String) {
        folder.mkdirs()
        File(folder, name).writeText(text)
    }

    /** The active window's nodes, one line each, indented by depth. */
    @Suppress("DEPRECATION") // isChecked, as above
    private fun tree(): String {
        fun line(node: AccessibilityNodeInfo, depth: Int): String {
            val state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) node.stateDescription else null
            val actions = node.actionList.map { action -> action.label?.let { "${action.id}:$it" } ?: "${action.id}" }
            val own = "  ".repeat(depth) + "${node.className} text=${node.text} desc=${node.contentDescription} state=$state " +
                "heading=${node.isHeading} checkable=${node.isCheckable} checked=${node.isChecked} clickable=${node.isClickable} " +
                "enabled=${node.isEnabled} visible=${node.isVisibleToUser} bounds=${Rect().also(node::getBoundsInScreen).toShortString()} " +
                "actions=$actions\n"
            return own + (0 until node.childCount).joinToString("") { i -> node.getChild(i)?.let { line(it, depth + 1) }.orEmpty() }
        }
        return nodes().firstOrNull()?.let { line(it, 0) }.orEmpty()
    }

    companion object {
        private const val RADIO = "android.widget.RadioButton"

        private val folder =
            File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "host-update-preview")

        /** So that a run that fails before a capture leaves no earlier run's files to be taken for its own. */
        @BeforeClass @JvmStatic fun removeEarlierCaptures() {
            folder.deleteRecursively()
            assertTrue("$folder still exists", !folder.exists())
        }

        /** The approved images' status bar: 24dp, 63px at their 420 dpi. */
        private fun approvedStatusBar(resources: Resources) = (24 * resources.displayMetrics.density).roundToInt()

        // ---- the emulator's phone frame

        /** The device overlays this run turned off, to turn on again after it. */
        private val frames = mutableListOf<String>()

        /**
         * The emulator tries to enable its AVD's phone overlays (`…emulation.pixel_6`, a camera
         * cutout under a 128px status bar) after it boots, and does not always succeed. The approved
         * images have the plain 63px bar, so every page starts 65px higher in them. Turned off here,
         * before any activity is up: an overlay change recreates the ones that are.
         */
        @BeforeClass @JvmStatic fun removePhoneFrame() {
            frames += shell("cmd overlay list --user current").lines().map(String::trim)
                .filter { it.startsWith("[x]") && ".emulation.pixel_" in it }.map { it.removePrefix("[x]").trim() }
            if (frames.isEmpty()) return
            frames.forEach { shell("cmd overlay disable --user current $it") }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
            val context = InstrumentationRegistry.getInstrumentation().targetContext
            val windows = context.getSystemService(WindowManager::class.java)
            val end = SystemClock.uptimeMillis() + 20_000
            // Several reads in a row, so that the system has finished laying its bars out again.
            var still = 0
            while (still < 4) {
                val top = windows.maximumWindowMetrics.windowInsets.getInsets(WindowInsets.Type.statusBars()).top
                still = if (top == approvedStatusBar(context.resources)) still + 1 else 0
                assertTrue("the status bar is still ${top}px without $frames", SystemClock.uptimeMillis() < end)
                SystemClock.sleep(500)
            }
        }

        @AfterClass @JvmStatic fun restorePhoneFrame() {
            frames.forEach { shell("cmd overlay enable --user current $it") }
            frames.clear()
        }

        private fun shell(command: String): String =
            ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command))
                .bufferedReader().use { it.readText() }
    }
}
