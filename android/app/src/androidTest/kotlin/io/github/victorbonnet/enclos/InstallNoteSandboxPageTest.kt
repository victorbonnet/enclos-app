package io.github.victorbonnet.enclos

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.DatabaseUtils
import android.graphics.Bitmap
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.core.graphics.Insets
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
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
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
 * `install-note-<present|absent>-<light|dark|system>-<gesture|two-button|three-button|no-navigation-bar>.png`,
 * to the app's external files folder, so a run in each navigation mode keeps its own.
 *
 * Runs only on a disposable empty emulator (no preferences file left from a cut-short write,
 * no paired host, no device key, no database file, push off, no live model; the probe also
 * refuses any preference entry or database file); it removes what it seeded, finishes the
 * Activity, waits for its model to clear, then deletes the database that model made, so each
 * later test of the class (in name order) starts from a reset target. `a0_refuses_cut_short_preferences`,
 * `a_refuses_corrupt_database`, `refuses_kept_preference` and `refuses_kept_database` seed data
 * the former guards let through, check that they refuse before loading it or making a model
 * and leave the data in place, then clean up.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class InstallNoteSandboxPageTest {
    private val runner get() = InstrumentationRegistry.getInstrumentation()

    @Test fun note_present() = capture(NOTE, "present")

    @Test fun note_absent() = capture(null, "absent")

    private fun capture(note: String?, case: String) {
        val context = runner.targetContext
        val theme = InstrumentationRegistry.getArguments().getString("installNoteTheme")
        require(theme == null || theme == "light" || theme == "dark") { "installNoteTheme is light or dark, not $theme" }
        emptyTarget(context)
        // The probe refuses a kept database too; checked here so the cleanup below only ever
        // deletes the one this capture's model made.
        absentDatabase(context)

        val intent = probeIntent(context)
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

            val navigation = onMain { navigation(probe) }
            val image = runner.uiAutomation.takeScreenshot()
            assertNotNull(image)
            try {
                val file = File(context.getExternalFilesDir(null), "install-note-$case-${theme ?: "system"}-$navigation.png")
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
                // The model's start made conversations.db (none was there before: checked above).
                // Once its writers have stopped and its Store is closed, delete it, so the class's
                // later tests start from a reset target again.
                probe.model?.let(::release)
                context.deleteDatabase(STORE)
                absentDatabase(context)
            }
            runner.waitForIdleSync()
        }
    }

    /**
     * Stops a cleared [model]'s use of its database: its executors (shut down by onCleared,
     * which lets queued writes finish) have terminated, then its [Store] is closed. Reached as
     * [sandboxes] reaches its fields.
     */
    private fun release(model: AppModel) {
        fun field(name: String): Any = AppModel::class.java.getDeclaredField(name).apply { isAccessible = true }.get(model)!!
        listOf("disk", "work", "saving").forEach { name ->
            val executor = field(name) as java.util.concurrent.ExecutorService
            assertTrue("the model's $name executor was still running", executor.awaitTermination(10, java.util.concurrent.TimeUnit.SECONDS))
        }
        (field("store") as Store).close()
    }

    /**
     * A preference entry the old guard (paired hosts only) let through: the obsolete
     * `inbox.grouped` setting, which [AppModel]'s construction removes. The probe refuses
     * before it makes a model, and the entry is still there. The test makes the `settings`
     * preferences itself: it refuses, on the file system alone and before loading them, if
     * their file is there already, so it never writes to or deletes preferences it did not make.
     */
    @Test fun refuses_kept_preference() {
        val context = runner.targetContext
        emptyTarget(context)
        val folder = File(context.applicationInfo.dataDir, "shared_prefs")
        listOf("settings.xml", "settings.xml.bak").firstOrNull { File(folder, it).exists() }?.let {
            error("Run this class on a reset disposable emulator: the preferences file $it already exists.")
        }
        val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        try {
            assertTrue(settings.edit().putBoolean(OBSOLETE, true).commit())
            refusal(context, "the preferences settings hold data")
            assertTrue("the probe's start removed $OBSOLETE", settings.getBoolean(OBSOLETE, false))
        } finally {
            try {
                assertTrue(settings.edit().remove(OBSOLETE).commit())
            } finally {
                // This test made them: none were there before, and none stay.
                assertTrue(context.deleteSharedPreferences("settings"))
            }
        }
    }

    /**
     * A preferences file whose write was cut short, its backup left: loading those preferences
     * restores the backup, a write. The test's own preflight refuses before it loads any
     * preferences (the paired hosts' included), the probe refuses before it makes a model, and
     * neither restores the backup. Runs first, before anything in this process loads `hosts`.
     */
    @Test fun a0_refuses_cut_short_preferences() {
        val context = runner.targetContext
        val folder = File(context.applicationInfo.dataDir, "shared_prefs")
        val kept = File(folder, "hosts.xml")
        val backup = File(folder, "hosts.xml.bak")
        check(!kept.exists() && !backup.exists()) { "Run this class on a reset disposable emulator: the hosts preferences exist." }
        val bytes = "<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map />\n".toByteArray()
        assertTrue(folder.mkdirs() || folder.isDirectory)
        backup.writeBytes(bytes)
        try {
            val refused = runCatching { emptyTarget(context) }.exceptionOrNull()
            assertTrue("the preflight let a cut-short write through: $refused", refused is IllegalStateException)
            assertEquals(
                "Use an empty disposable emulator: the preferences file hosts.xml.bak is left from a cut-short write.",
                refused!!.message,
            )
            assertFalse("the preflight restored the backup", kept.exists())
            refusal(context, "the preferences file hosts.xml.bak is left from a cut-short write")
            assertFalse("the probe restored the backup", kept.exists())
            assertTrue("the backup changed", backup.readBytes().contentEquals(bytes))
        } finally {
            backup.delete()
            // There only if a check above loaded the preferences, restoring the backup.
            kept.delete()
        }
    }

    /**
     * A corrupt database: opening it, even read only, could hand it to Android's default
     * corruption handler, which may delete it. The probe refuses on its file alone, opens
     * nothing, and the bytes stay as seeded. Run first on a reset disposable emulator, then
     * leave no fixture behind for the later tests. The capture's and the row fixture's
     * precondition ([absentDatabase]) refuses it too, so [Store] never opens it.
     */
    @Test fun a_refuses_corrupt_database() {
        val context = runner.targetContext
        emptyTarget(context)
        val database = absentDatabase(context)
        val bytes = "not a SQLite database".toByteArray()
        assertTrue(database.parentFile!!.mkdirs() || database.parentFile!!.isDirectory)
        database.writeBytes(bytes)
        try {
            refusal(context, "the database file conversations.db exists")
            val refused = runCatching { absentDatabase(context) }.exceptionOrNull()
            assertTrue("the row fixture's precondition let a kept database through: $refused", refused is IllegalStateException)
            assertTrue("the probe changed the corrupt database", database.exists())
            assertTrue("the probe changed the corrupt database", database.readBytes().contentEquals(bytes))
        } finally {
            database.delete()
        }
    }

    /**
     * A database with a row: an unreadable open item that [Store.recent] deletes during model
     * startup. The probe refuses on the file alone (any kept database, rows or not), before it
     * makes a model, and the row stays. No database may be there before: the capture tests,
     * which run earlier by name, delete the one their model made. [Store] makes this one (it
     * never opens, so never upgrades, one it did not make), and the test deletes it after.
     */
    @Test fun refuses_kept_database() {
        val context = runner.targetContext
        emptyTarget(context)
        absentDatabase(context)
        val store = Store(context)
        val id = "fixture-open-${UUID.randomUUID()}"
        val where = arrayOf(HOST, id)
        try {
            store.writableDatabase.insertOrThrow("open_items", null, ContentValues().apply {
                put("host", HOST); put("item_key", id); put("info", "not JSON")
            })
            refusal(context, "the database file conversations.db exists")
            assertEquals(1L, DatabaseUtils.queryNumEntries(store.readableDatabase, "open_items", "host = ? AND item_key = ?", where))
        } finally {
            try {
                store.close()
            } finally {
                // This test made it: none was there before, and none stays.
                context.deleteDatabase(STORE)
            }
        }
    }

    /**
     * [Store]'s database file, checked on the file system alone (asking the Context would make
     * its folder): refuses unless neither it nor any of its side files exists.
     */
    private fun absentDatabase(context: Context): File {
        val folder = File(context.applicationInfo.dataDir, "databases")
        listOf(STORE, "$STORE-journal", "$STORE-wal", "$STORE-shm").firstOrNull { File(folder, it).exists() }?.let {
            error("Run this class on a reset disposable emulator: the database file $it already exists.")
        }
        return File(folder, STORE)
    }

    /** Starts the probe on what was seeded: it refuses for [why], having made no model. */
    private fun refusal(context: Context, why: String) {
        val probe = runner.startActivitySync(probeIntent(context)) as SandboxPageProbeActivity
        try {
            val actual = onMain { probe.refused }.orEmpty()
            assertTrue("Expected refusal starting with '$why', got '$actual'", actual.startsWith(why))
            assertNull("the probe made a model", onMain { probe.model })
            assertNull("a model started in this process", onMain { PushTokens.changed })
        } finally {
            onMain { probe.finish() }
            until("the probe was not destroyed") { onMain { probe.isDestroyed } }
        }
    }

    private fun probeIntent(context: Context) =
        Intent().setClassName(context, "io.github.victorbonnet.enclos.SandboxPageProbeActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Each navigation mode names its own capture: none shares a file with another. */
    @Test fun navigation_names() {
        val bar = Insets.of(0, 0, 0, 48)
        val names = listOf(
            navigationName(Insets.NONE, Insets.NONE) { fail("asked the mode with no navigation bar"); null },
            navigationName(bar, Insets.NONE) { fail("asked the mode of a gesture bar"); null },
            navigationName(bar, bar) { "1" },
            navigationName(bar, bar) { "0" },
        )
        assertEquals(listOf("no-navigation-bar", "gesture", "two-button", "three-button"), names)
        listOf(null, "", "2").forEach { mode ->
            val refused = runCatching { navigationName(bar, bar) { mode } }.exceptionOrNull()
            assertTrue("a bar of buttons in mode '$mode' was named", refused is IllegalStateException)
        }
    }

    /**
     * The system navigation the capture shows, from the window's insets and, for a bar of
     * buttons, the system's navigation mode: `gesture` (a bar with nothing to tap), `two-button`,
     * `three-button`, or `no-navigation-bar`.
     */
    private fun navigation(activity: SandboxPageProbeActivity): String {
        val insets = ViewCompat.getRootWindowInsets(activity.window.decorView)!!
        return navigationName(
            insets.getInsets(WindowInsetsCompat.Type.navigationBars()),
            insets.getInsets(WindowInsetsCompat.Type.tappableElement()),
        ) {
            // Android 10+ names the mode (0 three buttons, 1 two, 2 gestures); Android 9's
            // two-button mode is its swipe-up setting.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                secureSetting("navigation_mode")
            } else {
                if (secureSetting("swipe_up_to_switch_apps_enabled") == "1") "1" else "0"
            }
        }
    }

    /**
     * The capture's navigation name from the navigation bar's and the tappable insets, asking
     * [mode] (`0` three buttons, `1` two) only for a bar of buttons. Any other mode refuses
     * rather than give two layouts one name.
     */
    private fun navigationName(bar: Insets, tappable: Insets, mode: () -> String?): String = when {
        bar == Insets.NONE -> "no-navigation-bar"
        // The status bar is tappable too: only the navigation bar's sides count.
        tappable.bottom == 0 && tappable.left == 0 && tappable.right == 0 -> "gesture"
        else -> when (val m = mode()) {
            "0" -> "three-button"
            "1" -> "two-button"
            else -> error("A bar of buttons in navigation mode '$m': neither two- nor three-button.")
        }
    }

    /** A secure setting as the shell reads it; null when unset. */
    private fun secureSetting(name: String): String? =
        runner.uiAutomation.executeShellCommand("settings get secure $name").use {
            ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().use { reader -> reader.readText().trim() }
        }.takeUnless { it == "null" }

    /** Refuses, before anything is made or loaded, unless the app's data is a disposable empty target. */
    private fun emptyTarget(context: Context) {
        check(!PushSetup.configured) { "Use the push-disabled disposable test pair." }
        check(onMain { PushTokens.changed } == null) { "An AppModel is live in this process." }
        // Listed on the file system before any preferences are loaded: loading one whose write
        // was cut short restores its backup, a write.
        File(context.applicationInfo.dataDir, "shared_prefs").listFiles().orEmpty().sortedBy { it.name }
            .firstOrNull { !it.name.endsWith(".xml") }
            ?.let { error("Use an empty disposable emulator: the preferences file ${it.name} is left from a cut-short write.") }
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
        /** [Store]'s file, the app's only database. */
        const val STORE = "conversations.db"
        /** A setting [AppModel]'s construction removes (the inbox's former grouping choice). */
        const val OBSOLETE = "inbox.grouped"
        /** Synthetic: shaped like the host's note (backticks included), not its wording. */
        const val NOTE = "Synthetic fixture note: a first-install setting no longer holds its default. See `enclos audit`."
    }
}
