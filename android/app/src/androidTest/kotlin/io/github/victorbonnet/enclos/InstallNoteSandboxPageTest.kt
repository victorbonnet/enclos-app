package io.github.victorbonnet.enclos

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.util.UUID

/**
 * The host's note on a completed runtime install, on the production [SandboxScreen], drawn by
 * the debug-only [SandboxPageProbeActivity] with that Activity's own [AppModel]. Seeded state:
 * one synthetic listed sandbox with a runtime and its matching completed `runtime.install`
 * [SandboxOperation] (made by the production `completed` transition), with or without a note.
 * Nothing else: no paired host, link, agent, conversation, capability or connection.
 *
 * What it shows: the note under the success line, plain, only when present; the absent case
 * shows nothing in that place. What it does not show: MainActivity's routing, transitions or
 * lock gate, a connected host, a bridge reply, or the note's arrival over the protocol (the
 * JVM `ProvisioningClientTest` covers that). The note text is synthetic, not the host's.
 *
 * Select a case with `-e class io.github.victorbonnet.enclos.InstallNoteSandboxPageTest#note_present`
 * (or `#note_absent`); `-e installNoteTheme light|dark` forces a theme, else the production
 * rule (the person's choice, or the system's) applies. Each run writes one screenshot,
 * `install-note-<present|absent>-<light|dark|system>.png`, to the app's external files folder.
 *
 * Runs only on a disposable empty emulator (no paired host, no device key, push off, no live
 * model); it removes what it seeded, finishes the Activity and waits for its model to clear.
 */
@RunWith(AndroidJUnit4::class)
class InstallNoteSandboxPageTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()

    @Test fun note_present() = capture(NOTE, "present")

    @Test fun note_absent() = capture(null, "absent")

    private fun capture(note: String?, case: String) {
        val context = runner.targetContext
        val theme = InstrumentationRegistry.getArguments().getString("installNoteTheme")
        require(theme == null || theme == "light" || theme == "dark") { "installNoteTheme is light or dark, not $theme" }
        emptyTarget(context)

        val intent = Intent().setClassName(context, "io.github.victorbonnet.enclos.SandboxPageProbeActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (theme != null) intent.putExtra("dark", theme == "dark")
        val address = "$HOST/$SANDBOX"
        val request = "fixture-install-${UUID.randomUUID()}"
        var activity: SandboxPageProbeActivity? = null
        try {
            val probe = runner.startActivitySync(intent) as SandboxPageProbeActivity
            activity = probe
            assertNull("the probe refused: ${probe.refused}", probe.refused)
            val model = checkNotNull(probe.model) { "the probe made no model" }
            until("the model's kept data was not read") { onMain { model.ready } }

            // Asserted on the main thread through onMain, which rethrows here, never in the app's process.
            onMain {
                // Every other state absent: nothing kept or listed for any host.
                assertTrue(model.paired.isEmpty())
                assertTrue(model.links.isEmpty())
                assertTrue(model.agents.isEmpty())
                assertTrue(model.conversations.isEmpty())
                assertTrue(model.provisioning.isEmpty())
                assertTrue(sandboxes(model).isEmpty())
                assertFalse(model.connected(HOST))

                sandboxes(model)[HOST] = listOf(Sandbox(HOST, SANDBOX, runtime = "openclaw"))
                val done = SandboxOperation(request, "runtime.install", SANDBOX, runtime = "openclaw", message = "Installing OpenClaw…")
                    .completed(request, "runtime.install", SANDBOX, SUCCESS, note = note)
                assertTrue(done.done && !done.busy && done.error == null && done.login == null)
                assertEquals(note, done.note)
                model.provisioning[address] = done
                probe.address = address
            }
            runner.waitForIdleSync()
            until("the sandbox page did not show the success line") { onMain { texts(probe).any { it.first == SUCCESS } } }

            onMain {
                val shown = texts(probe)
                val success = shown.single { it.first == SUCCESS }.second
                val agents = shown.single { it.first == "Agents · 0" }.second
                // What lies between the success line and the next heading: the note alone, or nothing.
                val between = shown.filter { it.second.top >= success.bottom && it.second.bottom <= agents.top }.map { it.first }
                if (note != null) {
                    assertEquals(listOf(note), between)
                    assertEquals(1, shown.count { it.first == note })
                } else {
                    assertEquals(emptyList<String>(), between)
                    assertFalse(shown.any { it.first == NOTE })
                }
                assertFalse(shown.any { it.first.startsWith("Continue login and setup on the host") })
                assertFalse(shown.any { it.first == "$HOST · connected" })

                // Edge to edge: the content is drawn from the window's top, the app bar below the status bar.
                val root = roots(probe.window.decorView).single() as View
                val at = IntArray(2).also(root::getLocationInWindow)
                assertEquals(0, at[1])
                val statusTop = ViewCompat.getRootWindowInsets(probe.window.decorView)!!
                    .getInsets(WindowInsetsCompat.Type.statusBars()).top
                val back = nodes(probe).single { it.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.contains("Back") }
                assertTrue("Back at ${back.boundsInWindow.top}, status bar to $statusTop", back.boundsInWindow.top >= statusTop)
            }

            val image = runner.uiAutomation.takeScreenshot()
            assertNotNull(image)
            try {
                val file = File(context.getExternalFilesDir(null), "install-note-$case-${theme ?: "system"}.png")
                file.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally {
                image.recycle()
            }
            assertEquals(emptyList<String>(), onMain { probe.calls.toList() })
        } finally {
            activity?.let { probe ->
                onMain {
                    try {
                        probe.address = null
                        probe.model?.let { m ->
                            sandboxes(m).remove(HOST)
                            m.provisioning.remove(address)
                        }
                    } finally {
                        probe.finish()
                    }
                }
                until("the probe was not destroyed") { onMain { probe.isDestroyed } }
                // Its model cleared (onCleared drops the push-token listener): none outlives the test.
                until("the probe's model was not cleared") { onMain { PushTokens.changed == null } }
            }
            runner.waitForIdleSync()
        }
    }

    /** Refuses, before anything is made, unless the app's data is a disposable empty target. */
    private fun emptyTarget(context: Context) {
        check(!PushSetup.configured) { "Use the push-disabled disposable test pair." }
        check(onMain { PushTokens.changed } == null) { "An AppModel is live in this process." }
        check(context.getSharedPreferences("hosts", Context.MODE_PRIVATE).getString("hosts", "[]") == "[]") {
            "Use an empty disposable emulator: a host is paired."
        }
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        check(keys.aliases().toList().none { it.startsWith(DEVICE_KEY_PREFIX) }) {
            "Use an empty disposable emulator: a device signing key exists."
        }
    }

    /** The model's listed sandboxes, by host (private to it, as other tests reach its fields). */
    private fun sandboxes(model: AppModel): MutableMap<String, List<Sandbox>> {
        val client = AppModel::class.java.getDeclaredField("provisioningClient").apply { isAccessible = true }.get(model) as ProvisioningClient
        return client.sandboxes
    }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) +
            if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)

    private fun nodes(activity: SandboxPageProbeActivity): List<SemanticsNode> {
        val root = roots(activity.window.decorView).single()
        root.measureAndLayoutForTest()
        return all(root.semanticsOwner.unmergedRootSemanticsNode)
    }

    /** Each text shown, with its bounds in the window. */
    private fun texts(activity: SandboxPageProbeActivity): List<Pair<String, Rect>> =
        nodes(activity).flatMap { node ->
            node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text to node.boundsInWindow }
        }

    private fun <T> onMain(read: () -> T): T {
        var value: Result<T>? = null
        runner.runOnMainSync { value = runCatching(read) }
        return value!!.getOrThrow()
    }

    private fun until(why: String, deadlineMs: Long = 10_000, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + deadlineMs
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(50)
        }
        fail(why)
    }

    private companion object {
        const val HOST = "fixture-host"
        const val SANDBOX = "fixture-sandbox"
        const val SUCCESS = "OpenClaw installed."
        /** Synthetic: shaped like the host's note (backticks included), not its wording. */
        const val NOTE = "Synthetic fixture note: a first-install setting no longer holds its default. See `enclos audit`."
    }
}
