// OkHttp's platform hook, compared by identity before and after: internal to OkHttp, read by tests only.
@file:OptIn(okhttp3.internal.OkHttpInternalApi::class)

package io.github.victorbonnet.enclos

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.database.DatabaseErrorHandler
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import io.github.victorbonnet.enclos.ui.EnclosTheme
import io.github.victorbonnet.enclos.ui.LocalAgentPictures
import okhttp3.internal.platform.Platform
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/**
 * NATIVE UI OVER A SIMULATED CONNECTED MODEL: the Agents working count, its
 * explanation and Working only (docs/spec.md, Agents), on the production
 * [Screens] composition, drawn on Android in this process and driven through
 * the platform's accessibility nodes ([android.app.UiAutomation]).
 *
 * This is **not** connected or authenticated evidence. [HostLink.Connected]
 * is set in the model as a presentation precondition: no bridge, socket,
 * pairing, Noise session, sync or `agent.activity` delivery over a wire is
 * involved. The agents are put in the model's public roster, and their
 * activity goes through the production [Activities.received] with synthetic
 * `agent.activity` JSON. The authenticated path stays
 * [ConnectedNeedsYouCaptureTest]'s, untouched here.
 *
 * Everything the test runs on is its own, made after read-only checks and
 * given back whatever stopped it ([Owned]):
 * - The Activity: the empty `androidx.activity.ComponentActivity` the debug
 *   manifest already keeps, non-exported, for Compose tests in the app's own
 *   process (`src/debug/AndroidManifest.xml`); never [MainActivity], so no
 *   `foreground()`, reconnect, lock, intent handling or push permission runs.
 *   The test sets its content.
 * - The model: one [AppModel] made by the test in a [ViewModelStore] it owns
 *   (not the Activity's), on an [IsolatedData] application whose preferences
 *   carry a per-run prefix and whose files, cache and database live under a
 *   per-run folder; any other storage call is refused and fails the test.
 *   The folder is made by the run itself, with one `mkdir`, before the model:
 *   one found there is refused and kept as it is, and only a folder the run
 *   made is removed, never following a link ([OwnedRoot]).
 *   [Store]'s database is checked open on this run's file, by name and path,
 *   after the model's start and after the scenario, and deleted with the folder.
 *   The Keystore is per app, not per context: a model's start deletes the
 *   device keys no host of its own data names, so the test refuses, before
 *   making anything, a target holding any device key.
 *
 * What a failure means, by its first word:
 * - `REFUSED`: the target is not one this test may run on; nothing was made.
 * - `SETUP`: the simulated precondition or the platform did not hold; no product result.
 * - `SIMULATED-MODEL FAIL`: the production UI contradicted the specified behaviour over the simulated model.
 * - `NOT GIVEN BACK`: the test's teardown, or a check that the app's data, keys and hooks are as before, failed.
 *
 * Read only, never changed: the app's own `shared_prefs`, `databases` and
 * `cache` folders, by raw path (their existence and each file's SHA-256,
 * before and after; a folder only the run made, empty, is removed); the
 * Keystore's aliases; [PushTokens.changed];
 * OkHttp's platform hook; [BridgeConnection.client]'s calls and connections.
 * Reflection reads (never writes) the model's private `connections`,
 * `foreground` and `failures` to show no connection was opened, and its
 * executors and [Store] to end them.
 *
 * A second test, [working_only_native_capture_filter_on_and_search_empty],
 * runs on the same fixture and saves two of its states as the display's
 * pixels, for app issue #246; it keeps its PNGs for retrieval.
 *
 * Another, [stopped_sandbox_agent_row_native_ui_over_simulated_model], runs
 * on the same fixture with one host, sandbox and agent of its own, for app
 * PR #283: a stopped sandbox's agent row against the work its runtime
 * reports, in the Agents view and on the sandbox page. It saves no pixels.
 *
 * Not covered: the authenticated transport, sync and ordering, event
 * delivery, the no-host and large-text screens, edge-to-edge insets (the test
 * Activity is not MainActivity's window), rotation, process death, TalkBack
 * speech, a physical phone and iOS.
 */
@RunWith(AndroidJUnit4::class)
class AgentsWorkingCountSimulatedModelTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target: Context = instrumentation.targetContext

    private fun note(text: String) = Log.i(TAG, text)

    private fun setup(condition: Boolean, why: () -> String) {
        if (!condition) throw AssertionError("SETUP (no product result): ${why()}")
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /** Synthetic names only: no key, no secret, no real host. */
    private class Synthetic(val nonce: String) {
        val host = "sim-$nonce"
        val alpha = "lab/alpha"
        val beta = "lab/beta"
        val gamma = "lab/gamma"
        val alphaLabel = "Simulated Alpha"
        val betaLabel = "Simulated Beta"
        val gammaLabel = "Simulated Gamma"
        val noMatch = "nomatch-$nonce"
        /** Neither paired nor in the roster: activity for it counts for nothing. */
        val unpaired = "sim-unpaired-$nonce"
        val ghost = "lab/ghost"
    }

    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun working_count_native_ui_over_simulated_connected_model() =
        runOwned("NATIVE UI OVER SIMULATED CONNECTED MODEL (not authenticated transport/sync evidence)", "scenario", ::scenario)

    /** #269: direct platform action on the unselected tab, independent of touchscreen navigation. */
    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun agents_tab_native_action_over_simulated_connected_model() =
        runOwned("AGENTS TAB ACTION OVER SIMULATED CONNECTED MODEL", "action probe") { owned, _ ->
            val ui = owned.ui
            ui.waitNode("Conversations search") { it.visible && it.desc == "Search conversations" }
            ui.waitNode("Agents tab") { it.visible && it.desc == "Agents" }
            ui.waitGone("Agents total before ACTION_CLICK") { it.desc == "3 agents total" }
            val accepted = ui.probeAgentsClick()
            if (accepted == true) {
                ui.waitNode("Agents total after ACTION_CLICK") { it.visible && it.desc == "3 agents total" }
                ui.waitNode("Agents search") { it.visible && it.desc == "Search sandboxes and agents" }
                probeLine("destination=Agents")
                ui.tap("Conversations tab") { it.desc == "Conversations" && it.enabled }
                ui.waitNode("Conversations search restored") { it.visible && it.desc == "Search conversations" }
                ui.waitGone("Agents total after reset") { it.desc == "3 agents total" }
                probeLine("reset=Conversations")
            } else {
                settle()
                val visible = ui.nodes().filter { it.visible }.map { it.desc }
                probeLine("conversationsSearch=${"Search conversations" in visible} agentsTotal=${"3 agents total" in visible}")
            }
        }

    private fun probeLine(detail: String) {
        val line = "AGENTS_ACTION_PROBE $detail"
        note(line)
        instrumentation.sendStatus(0, Bundle().apply { putString("stream", "\n$line\n") })
    }

    /**
     * NATIVE PIXELS OVER A SIMULATED CONNECTED MODEL, for app issue #246 (a
     * grey area behind Working only in the JVM screenshot fixture,
     * `AgentsCountScreenshotTest`'s `03-filter-on` and `16-search-empty`;
     * cause not established): the same two states on the production
     * [Screens] composition, drawn by Android and saved as the display's own
     * pixels ([android.app.UiAutomation.takeScreenshot]), never Robolectric.
     * The same isolated model, Activity, precondition and give-back as
     * [working_count_native_ui_over_simulated_connected_model]; the same
     * disclaimer: no bridge, socket, pairing or sync is involved.
     *
     * The Agents view and Working only are reached as a person's finger
     * does, by real touchscreen taps at the nodes' centres ([Ui.tap]),
     * whatever their accessibility actions say; the search by the
     * accessibility text action, as the scenario types it. Each state is
     * asserted before its capture and again after it.
     *
     * Evidence, kept after the run for retrieval (the only thing the run
     * leaves): `<the app's external files>/issue246/simulated-model-<run>/`,
     * made by the run ([Evidence]): `01-filter-on.png`,
     * `02-search-empty.png`, a `-hierarchy.txt` beside each (accessibility
     * nodes with their bounds, to find the Working only row in the pixels),
     * and `transcript.txt` (device, display, provenance, each PNG's SHA-256).
     * On the emulator:
     * `adb pull /sdcard/Android/data/io.github.victorbonnet.enclos/files/issue246/`.
     * A failure also saves the screen as `failure.png` when it can.
     */
    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun working_only_native_capture_filter_on_and_search_empty() =
        runOwned("NATIVE CAPTURE OVER SIMULATED CONNECTED MODEL, issue #246 (not authenticated transport/sync evidence)", "captures", ::captures)

    /**
     * One run on what the test owns ([Owned]): refused or recorded, the
     * isolated model made and seeded, the production composition shown,
     * [body] run, then everything given back and checked as before, whatever failed.
     */
    private fun runOwned(heading: String, stage: String, body: (Owned, Synthetic) -> Unit) {
        withOwnedModel(heading, stage) { owned ->
            val s = Synthetic(owned.nonce)
            seed(owned.model!!, s)
            assertPreconditions(owned, s)
            owned.launch { model -> EnclosTheme(dark = false) { CompositionLocalProvider(LocalAgentPictures provides model.agentImages.pictures) { Screens(model) { _, _ -> } } } }
            body(owned, s)
            assertNoConnection(owned, s, "after the $stage")
        }
    }

    /** Other native scenarios share the same refusal checks, isolated storage and verified teardown. */
    internal fun withIsolatedScreen(
        setup: (AppModel) -> Unit,
        content: @androidx.compose.runtime.Composable (AppModel) -> Unit,
        exercise: (Activity, AppModel) -> Unit,
    ) = withOwnedModel("ISOLATED SCREEN", "screen exercise") { owned ->
        onMain { setup(owned.model!!) }
        owned.launch(content)
        exercise(owned.activity!!, owned.model!!)
    }

    private fun withOwnedModel(heading: String, stage: String, body: (Owned) -> Unit) {
        val nonce = UUID.randomUUID().toString().take(8)
        note("$heading run $nonce pid ${Process.myPid()} package ${target.packageName}")
        val owned = Owned(nonce)
        var failed: Throwable? = null
        try {
            owned.refuseOrRecord()
            owned.makeModel()
            body(owned)
            owned.assertIsolatedDatabase("after the $stage")
        } catch (t: Throwable) {
            failed = t
        }
        note("accessibility nodes: ${owned.ui.walks} walks, ${owned.ui.obtained} obtained, ${owned.ui.released} given back, at most ${owned.ui.largest} in one walk, none held across walks")
        val notGivenBack = owned.release()
        val notAsBefore = if (owned.recorded) runCatching { owned.assertAsBefore() }.exceptionOrNull() else null
        note(if (failed == null && notGivenBack.isEmpty() && notAsBefore == null) "run $nonce passed and given back" else "run $nonce: failed=$failed notGivenBack=$notGivenBack notAsBefore=$notAsBefore")
        throwAll(failed, notGivenBack + listOfNotNull(notAsBefore))
    }

    // ---- the simulated precondition

    /** On the main thread, as the bridge's messages are: a paired host marked connected, its three agents, and their activity. */
    private fun seed(model: AppModel, s: Synthetic) = onMain {
        val now = System.currentTimeMillis() / 1000
        // In memory only: Hosts is not written, and no connection exists for it.
        model.paired.add(Host(s.host, "https://${s.host}.invalid", ByteArray(32), "d-${s.host}", ByteArray(0), "simulated-${s.nonce}", ByteArray(0)))
        model.links[s.host] = HostLink.Connected("simulated-person")
        listOf(s.alpha to s.alphaLabel, s.beta to s.betaLabel, s.gamma to s.gammaLabel).forEach { (name, label) ->
            model.agents.add(Agent(s.host, name, "hermes", listOf("typing", "activity"), displayName = label))
        }
        model.activities.received(s.host, activity(s.alpha, JSONObject().put("kind", "task").put("task", "t-${s.nonce}-alpha"), now - 60))
        model.activities.received(s.host, activity(s.beta, JSONObject().put("kind", "routine").put("routine", "r-${s.nonce}-beta"), now - 30))
        model.activities.received(s.host, activity(s.gamma, null, 0))
    }

    /** A synthetic `agent.activity` (enclos `docs/protocol.md`): [doing] one entry, or none when idle. */
    private fun activity(agent: String, doing: JSONObject?, since: Long): JSONObject = message(
        "agent.activity",
        "agent" to agent,
        "doing" to JSONArray().apply { doing?.let(::put) },
        "since" to since,
    )

    private fun assertPreconditions(owned: Owned, s: Synthetic) {
        val model = owned.model!!
        onMain {
            setup(model.getApplication<Application>() === owned.data) { "the model's application is not the test's isolated data" }
            setup(model.paired.map { it.name } == listOf(s.host)) { "paired: ${model.paired.map { it.name }}" }
            setup(model.links.toMap() == mapOf(s.host to HostLink.Connected("simulated-person"))) { "links: ${model.links.toMap()}" }
            setup(model.connected(s.host)) { "${s.host} not shown connected" }
            val listed = roster(listOf(s.host), model.agents)
            setup(listed.map { it.address } == listOf(s.alpha, s.beta, s.gamma).map { "${s.host}/$it" }) { "expected exactly three fixture agents, got ${listed.map { it.address }}" }
            setup(listed.count(model::showsWorking) == 2) { "expected two working, got ${listed.filter(model::showsWorking).map { it.address }}" }
            setup(model.activityOf("${s.host}/${s.alpha}")?.label == "working on a task") { "alpha: ${model.activityOf("${s.host}/${s.alpha}")}" }
            setup(model.activityOf("${s.host}/${s.beta}")?.label == "running a routine") { "beta: ${model.activityOf("${s.host}/${s.beta}")}" }
            setup(model.activityOf("${s.host}/${s.gamma}") == null) { "gamma expected idle: ${model.activityOf("${s.host}/${s.gamma}")}" }
            setup(!model.agentsWorkingOnly.value) { "Working only expected off at start" }
        }
        assertNoConnection(owned, s, "after seeding")
        note("preconditions: 1 host (simulated Connected), 3 agents, 2 working (task, routine), 1 idle")
    }

    /** No connection was opened or asked for: the model holds none, is not in the foreground, and the production HTTP client made no call. */
    private fun assertNoConnection(owned: Owned, s: Synthetic, stage: String) =
        assertNothingOpened(owned, stage, mapOf(s.host to HostLink.Connected("simulated-person")))

    /** [assertNoConnection] with the synthetic [links] the stage expects: set in the model by the test, never by a connection. */
    private fun assertNothingOpened(owned: Owned, stage: String, links: Map<String, HostLink>) {
        val model = owned.model!!
        onMain {
            setup(model.privateField<Map<*, *>>("connections").isEmpty()) { "$stage: the model holds a connection: ${model.privateField<Map<*, *>>("connections").keys}" }
            setup(!model.privateField<Boolean>("foreground")) { "$stage: the model is in the foreground" }
            setup(model.privateField<Map<*, *>>("failures").isEmpty()) { "$stage: the model counted connection failures" }
            setup(model.links.toMap() == links) { "$stage: links ${model.links.toMap()}" }
        }
        owned.assertClientIdle(stage)
    }

    // ---- the scenario: the approved connected checks, then state changes and negative controls

    private fun scenario(owned: Owned, s: Synthetic) {
        val ui = owned.ui
        val model = owned.model!!

        // 1. The Agents view: 3 agents, 2 working, collapsed; Working only off; the rows as reported.
        // The enabled Agents label can report isClickable=false. This fixture tap does not verify accessibility activation.
        // A timeout names each node described "Agents", its bounds and which geometry check it failed, and the display (#271).
        ui.tap("Agents tab", detail = { "${ui.dump()}; ${agentsTabGeometry(ui.nodes())}" }) {
            AgentsTabGeometry.accepts(it, target.resources.displayMetrics.widthPixels, target.resources.displayMetrics.heightPixels)
        }
        ui.waitNode("3 agents total") { it.visible && it.desc == "3 agents total" }
        assertCount(ui, 2, "initial", enabled = true, label = EXPAND, state = "Collapsed")
        assertFalse("SIMULATED-MODEL FAIL (initial): Working only checked", ui.waitNode("Working only") { switch(it) }.checked)
        assertEquals("SIMULATED-MODEL FAIL (initial): explanation shown while collapsed", 0, explanations(ui))
        val alphaRow = ui.waitNode("Alpha row") { row(it, s.alphaLabel) }
        val betaRow = ui.waitNode("Beta row") { row(it, s.betaLabel) }
        val gammaRow = ui.waitNode("Gamma row") { row(it, s.gammaLabel) }
        assertTrue("SIMULATED-MODEL FAIL (initial): Alpha's task: ${alphaRow.texts}", "working on a task" in alphaRow.texts)
        assertTrue("SIMULATED-MODEL FAIL (initial): Beta's routine: ${betaRow.texts}", "running a routine" in betaRow.texts)
        assertTrue("SIMULATED-MODEL FAIL (initial): Gamma idle: ${gammaRow.texts}", "no message yet" in gammaRow.texts)

        // 2. A search matching nothing leaves the count as it was.
        ui.search(s.noMatch)
        ui.waitNode("No sandbox or agent matches") { it.visible && it.text == "No sandbox or agent matches." }
        ui.waitGone("Alpha hidden by the search") { row(it, s.alphaLabel) }
        ui.waitNode("3 agents total during the search") { it.visible && it.desc == "3 agents total" }
        assertCount(ui, 2, "no-match search", enabled = true, label = EXPAND, state = "Collapsed")
        assertEquals("SIMULATED-MODEL FAIL (search): explanation shown while collapsed", 0, explanations(ui))
        ui.clickUnique("Clear the search") { it.clickable && it.desc == "Clear the search" }
        ui.waitGone("no-match note cleared") { it.text == "No sandbox or agent matches." }
        ui.waitNode("Gamma back after the search") { row(it, s.gammaLabel) }

        // 3. Collapsed to expanded.
        ui.clickUnique("2 working (expand)") { countButton(it, 2) }
        ui.waitNode("explanation expanded") { it.visible && it.text == WORK_EXPLANATION }
        assertCount(ui, 2, "expanded", enabled = true, label = COLLAPSE, state = "Expanded")
        assertEquals("SIMULATED-MODEL FAIL (expanded): explanations", 1, explanations(ui))

        // 4. Working only on: the explanation stays, once; the count unavailable, saying why; idle Gamma hidden.
        ui.clickUnique("Working only on (from expanded)") { switch(it) }
        ui.waitNode("Working only checked") { switch(it) && it.checked }
        ui.waitGone("Gamma hidden by Working only") { row(it, s.gammaLabel) }
        ui.waitNode("Alpha under Working only") { row(it, s.alphaLabel) }
        ui.waitNode("Beta under Working only") { row(it, s.betaLabel) }
        assertCount(ui, 2, "Working only from expanded", enabled = false, label = null, state = HELD)
        assertEquals("SIMULATED-MODEL FAIL (Working only from expanded): explanations", 1, explanations(ui))

        // 5. The unavailable count refuses its action and a real tap.
        ui.attemptUnavailableTap("2 working (held from expanded)") { countButton(it, 2) }
        assertCount(ui, 2, "after unavailable tap", enabled = false, label = null, state = HELD)
        assertEquals("SIMULATED-MODEL FAIL (after unavailable tap): explanations", 1, explanations(ui))
        assertTrue("SIMULATED-MODEL FAIL (after unavailable tap): Working only turned off", onMain { model.agentsWorkingOnly.value })

        // 6. Working only off gives back Expanded.
        ui.clickUnique("Working only off (restore expanded)") { switch(it) }
        ui.waitNode("Working only unchecked") { switch(it) && !it.checked }
        ui.waitNode("Gamma back (expanded)") { row(it, s.gammaLabel) }
        assertCount(ui, 2, "restored expanded", enabled = true, label = COLLAPSE, state = "Expanded")
        assertEquals("SIMULATED-MODEL FAIL (restored expanded): explanations", 1, explanations(ui))

        // 7. Collapsed, then Working only on and off gives back Collapsed; with a search under Working only on the way.
        ui.clickUnique("2 working (collapse)") { countButton(it, 2) }
        ui.waitGone("explanation collapsed") { it.text == WORK_EXPLANATION }
        assertCount(ui, 2, "collapsed", enabled = true, label = EXPAND, state = "Collapsed")
        ui.clickUnique("Working only on (from collapsed)") { switch(it) }
        ui.waitNode("Working only checked (from collapsed)") { switch(it) && it.checked }
        ui.waitNode("explanation shown by Working only") { it.visible && it.text == WORK_EXPLANATION }
        ui.waitGone("Gamma hidden by Working only (second pass)") { row(it, s.gammaLabel) }
        assertCount(ui, 2, "Working only from collapsed", enabled = false, label = null, state = HELD)
        ui.attemptUnavailableTap("2 working (held from collapsed)") { countButton(it, 2) }
        assertEquals("SIMULATED-MODEL FAIL (Working only from collapsed): explanations", 1, explanations(ui))

        ui.search(s.noMatch)
        ui.waitNode("No working agents match your search") { it.visible && it.text == "No working agents match your search" }
        assertTrue("SIMULATED-MODEL FAIL (Working only + search): Show all agents disabled", ui.waitNode("Show all agents") { it.visible && it.clickable && "Show all agents" in it.texts }.enabled)
        assertFalse("SIMULATED-MODEL FAIL (Working only + search): the plain no-match note shown", ui.nodes().any { it.visible && it.text == "No sandbox or agent matches." })
        ui.waitGone("Alpha hidden by Working only + search") { row(it, s.alphaLabel) }
        ui.waitGone("Beta hidden by Working only + search") { row(it, s.betaLabel) }
        ui.waitNode("3 agents total during Working only + search") { it.visible && it.desc == "3 agents total" }
        assertCount(ui, 2, "Working only + no-match search", enabled = false, label = null, state = HELD)
        assertEquals("SIMULATED-MODEL FAIL (Working only + search): explanations", 1, explanations(ui))
        ui.clickUnique("Clear the search (Working only)") { it.clickable && it.desc == "Clear the search" }
        ui.waitGone("working no-match note cleared") { it.text == "No working agents match your search" }
        ui.waitNode("Alpha back (Working only)") { row(it, s.alphaLabel) }
        ui.waitNode("Beta back (Working only)") { row(it, s.betaLabel) }
        assertTrue("SIMULATED-MODEL FAIL (Working only, search cleared): idle Gamma shown", ui.nodes().none { row(it, s.gammaLabel) })

        ui.clickUnique("Working only off (restore collapsed)") { switch(it) }
        ui.waitNode("Working only unchecked (restore collapsed)") { switch(it) && !it.checked }
        ui.waitGone("explanation restored collapsed") { it.text == WORK_EXPLANATION }
        ui.waitNode("Gamma back (collapsed)") { row(it, s.gammaLabel) }
        assertCount(ui, 2, "restored collapsed", enabled = true, label = EXPAND, state = "Collapsed")

        // 8. Negative controls: activity for an agent outside the roster, or of a host not paired, adds nothing.
        onMain {
            model.activities.received(s.host, activity(s.ghost, JSONObject().put("kind", "task").put("task", "t-${s.nonce}-ghost"), 0))
            model.activities.received(s.unpaired, activity(s.gamma, JSONObject().put("kind", "task").put("task", "t-${s.nonce}-unpaired"), 0))
            setup(model.activityOf("${s.host}/${s.ghost}") != null && model.activityOf("${s.unpaired}/${s.gamma}") != null) { "the non-roster activity was not held" }
        }
        settle()
        ui.waitNode("3 agents total with non-roster activity") { it.visible && it.desc == "3 agents total" }
        assertCount(ui, 2, "non-roster and unpaired activity", enabled = true, label = EXPAND, state = "Collapsed")
        assertTrue("SIMULATED-MODEL FAIL (non-roster): Gamma shown at work: ${ui.waitNode("Gamma row") { row(it, s.gammaLabel) }.texts}",
            "no message yet" in ui.waitNode("Gamma row") { row(it, s.gammaLabel) }.texts)

        // 9. State changes: Beta goes idle (2 -> 1); Alpha leaves the roster, its activity still held (1 -> 0).
        onMain { model.activities.received(s.host, activity(s.beta, null, 0)) }
        assertCount(ui, 1, "Beta idle", enabled = true, label = EXPAND, state = "Collapsed")
        ui.waitNode("Beta idle row") { row(it, s.betaLabel) && "no message yet" in it.texts }
        onMain {
            model.agents.removeAll { it.host == s.host && it.name == s.alpha }
            setup(model.activityOf("${s.host}/${s.alpha}") != null) { "Alpha's activity is expected still held after its removal" }
        }
        ui.waitNode("2 agents total after Alpha left") { it.visible && it.desc == "2 agents total" }
        assertCount(ui, 0, "Alpha removed", enabled = true, label = EXPAND, state = "Collapsed")
        ui.waitGone("Alpha row gone") { row(it, s.alphaLabel) }

        // 10. None at work: Working only says so, its count held at 0; off again gives back Collapsed.
        ui.clickUnique("Working only on (none working)") { switch(it) }
        ui.waitNode("No agents working") { it.visible && it.text == "No agents working" }
        assertCount(ui, 0, "Working only, none working", enabled = false, label = null, state = HELD)
        assertEquals("SIMULATED-MODEL FAIL (none working): explanations", 1, explanations(ui))
        ui.clickUnique("Working only off (none working)") { switch(it) }
        ui.waitNode("Working only unchecked (none working)") { switch(it) && !it.checked }
        ui.waitGone("explanation closed (none working)") { it.text == WORK_EXPLANATION }
        assertCount(ui, 0, "none working, restored", enabled = true, label = EXPAND, state = "Collapsed")

        // The same Activity and model throughout.
        assertSame("SIMULATED-MODEL FAIL: the Activity changed", owned.activity, onMain { owned.resumed() })
        note("scenario done: same activity ${System.identityHashCode(owned.activity)}, model ${System.identityHashCode(model)}, pid ${Process.myPid()}")
    }

    // ---- issue #246: the filter-on and search-empty states as native pixels

    private fun captures(owned: Owned, s: Synthetic) {
        val ui = owned.ui
        val evidence = Evidence(s.nonce)
        try {
            // Record the view switch as accessibility reports it before the tap.
            note("view switch nodes: " + ui.nodes().filter { it.visible && (it.desc == "Agents" || it.desc?.startsWith("Conversations") == true) }
                .joinToString(" | ") { "desc=${it.desc}, clickable=${it.clickable}, enabled=${it.enabled}, label=${it.clickLabel}, bounds=${it.bounds.toShortString()}" })

            // The Agents view, by a tap on its half of the switch: its roster, its search, collapsed, Working only off.
            ui.tap("Agents tab") { it.visible && it.desc == "Agents" }
            ui.waitNode("3 agents total") { it.visible && it.desc == "3 agents total" }
            ui.waitNode("Agents search") { it.visible && it.desc == "Search sandboxes and agents" }
            assertCount(ui, 2, "capture: initial", enabled = true, label = EXPAND, state = "Collapsed")
            assertFalse("SIMULATED-MODEL FAIL (capture: initial): Working only checked", ui.waitNode("Working only") { switch(it) }.checked)

            // 1. Working only on, from collapsed (the fixture's 03-filter-on): idle Gamma hidden, the count held, the explanation once.
            ui.tap("Working only") { switch(it) }
            val filterOn = {
                ui.waitNode("Working only checked") { switch(it) && it.checked }
                ui.waitGone("Gamma hidden by Working only") { row(it, s.gammaLabel) }
                ui.waitNode("Alpha under Working only") { row(it, s.alphaLabel) }
                ui.waitNode("Beta under Working only") { row(it, s.betaLabel) }
                assertCount(ui, 2, "capture: Working only", enabled = false, label = null, state = HELD)
                assertEquals("SIMULATED-MODEL FAIL (capture: Working only): explanations", 1, explanations(ui))
            }
            filterOn()
            evidence.capture(ui, "01-filter-on")
            filterOn()

            // 2. A search matching no working agent under Working only (the fixture's 16-search-empty).
            ui.search(s.noMatch)
            val searchEmpty = {
                ui.waitNode("No working agents match your search") { it.visible && it.text == "No working agents match your search" }
                ui.waitNode("Show all agents") { it.visible && it.clickable && "Show all agents" in it.texts }
                ui.waitNode("Working only still checked") { switch(it) && it.checked }
                ui.waitGone("Alpha hidden by Working only + search") { row(it, s.alphaLabel) }
                ui.waitGone("Beta hidden by Working only + search") { row(it, s.betaLabel) }
                assertCount(ui, 2, "capture: Working only + no-match search", enabled = false, label = null, state = HELD)
            }
            searchEmpty()
            evidence.capture(ui, "02-search-empty")
            searchEmpty()
            note("captures done: ${evidence.dir.absolutePath}")
        } catch (t: Throwable) {
            // The screen the failure left, when it can be read: never hides the failure itself.
            runCatching { evidence.capture(ui, "failure") }.onFailure { t.addSuppressed(it) }
            throw t
        }
    }

    // ---- PR #283: a stopped sandbox's agent row against the work its runtime reports

    /** Synthetic names only, unique to the run: no key, no secret, no real host, sandbox, agent or task. */
    private class StoppedRow(val nonce: String) {
        val host = "sim-stopped-$nonce"
        val sandbox = "simlab-$nonce"
        val agent = "$sandbox/simagent-$nonce"
        val address = "$host/$agent"
        val label = "Simulated Worker $nonce"
        val task = "t-$nonce-stopped"
        val taskTitle = "Simulated task $nonce"
        val connected: Map<String, HostLink> = mapOf(host to HostLink.Connected("simulated-person"))
        val ended: Map<String, HostLink> = mapOf(host to HostLink.Ended("simulated end, no transport"))
    }

    /**
     * NATIVE UI OVER A SIMULATED MODEL, for app PR #283 (docs/spec.md, An
     * agent's row: a stopped sandbox's agent row shows `stopped` unless the
     * connected runtime reports work for that agent; a cached task alone
     * cannot override it): one synthetic host, sandbox and agent, on the
     * production [Screens] composition and its [AgentListRow], first in the
     * Agents view, then on the sandbox page reached through the production
     * route (the sandbox heading's own click). On each surface: stopped with a
     * kept task and no activity; runtime activity while the sandbox still
     * reads stopped; activity cleared (stopped again, the task still kept);
     * activity again; paused while it lasts; the link set to Ended while it
     * lasts (`not known`); [HostLink.Connected] set again (the activity shows);
     * activity cleared (stopped).
     *
     * The same isolated model, Activity, refusals and give-back as
     * [working_count_native_ui_over_simulated_connected_model]. Every state
     * is set in the model by the test: the pause row, the link and the
     * activity (through the production [Activities.received]). Setting
     * [HostLink.Ended] then [HostLink.Connected] is a presentation check, not
     * a disconnection or a reconnect: the model's own end-of-connection path
     * (which drops pause state and activity) does not run. No bridge,
     * socket, pairing, sync, sandbox lifecycle, pause request or transport is
     * involved; after every step the model holds no connection, is not in the
     * foreground and counted no failure, and the bridge client is idle.
     *
     * Not covered: a pending message alone (the model's `awaiting` has no
     * public seam, and none is added); typing and unfinished tool steps as
     * override inputs; MainActivity's own route, lock and insets; real
     * disconnection, reconnection, pause or sandbox stop; a physical phone.
     */
    @Test
    @SdkSuppress(minSdkVersion = 30)
    fun stopped_sandbox_agent_row_native_ui_over_simulated_model() =
        withOwnedModel(
            "STOPPED-SANDBOX AGENT ROW OVER SIMULATED MODEL, PR #283 (not transport, reconnect, pause or sandbox lifecycle evidence)",
            "stopped-row scenario",
        ) { owned ->
            val s = StoppedRow(owned.nonce)
            seedStopped(owned.model!!, s)
            assertStoppedPreconditions(owned, s)
            owned.launch { model -> EnclosTheme(dark = false) { CompositionLocalProvider(LocalAgentPictures provides model.agentImages.pictures) { Screens(model) { _, _ -> } } } }
            stoppedScenario(owned, s)
            assertNothingOpened(owned, "after the stopped-row scenario", s.connected)
        }

    /** A synthetic `pause.state` for [s]'s host: its sandbox's lifecycle `stopped`, [paused] or not. */
    private fun pauseState(s: StoppedRow, paused: Boolean) = HostPauseState(
        paused = paused, partly = false, waiting = null, since = null, by = null, revision = 1,
        sandboxes = mapOf(s.sandbox to SandboxPauseRow(s.sandbox, paused, "stopped")),
    )

    private fun taskDoing(s: StoppedRow) = JSONObject().put("kind", "task").put("task", s.task)

    /** On the main thread: a paired host marked connected, its one agent, its sandbox stopped, and a running task the phone keeps for the agent. */
    private fun seedStopped(model: AppModel, s: StoppedRow) = onMain {
        val now = System.currentTimeMillis() / 1000
        // In memory only: Hosts is not written, and no connection exists for it.
        model.paired.add(Host(s.host, "https://${s.host}.invalid", ByteArray(32), "d-${s.host}", ByteArray(0), "simulated-${s.nonce}", ByteArray(0)))
        model.links[s.host] = HostLink.Connected("simulated-person")
        model.agents.add(Agent(s.host, s.agent, "hermes", listOf("typing", "activity", "tasks"), displayName = s.label))
        model.pause.states[s.host] = pauseState(s, paused = false)
        model.tasks.received(AgentTask(s.host, s.task, s.taskTitle, s.agent, null, null, TaskState.Running, now - 120, null))
    }

    private fun assertStoppedPreconditions(owned: Owned, s: StoppedRow) {
        val model = owned.model!!
        onMain {
            setup(model.getApplication<Application>() === owned.data) { "the model's application is not the test's isolated data" }
            setup(model.paired.map { it.name } == listOf(s.host)) { "paired: ${model.paired.map { it.name }}" }
            setup(model.agents.map { it.address } == listOf(s.address)) { "agents: ${model.agents.map { it.address }}" }
            setup(model.connected(s.host)) { "${s.host} not shown connected" }
            setup(model.currentTasks(model.agents.single()).isEmpty()) { "a current task shown with no activity" }
        }
        assertStoppedModel(model, s, "seeded", sandbox = "stopped", activity = false)
        assertNothingOpened(owned, "after seeding", s.connected)
        note("preconditions: 1 host (simulated Connected), 1 agent, its sandbox stopped, 1 running task kept, no activity")
    }

    /** What the test set in the model: the sandbox reads [sandbox] by the production rule (the link aside), the task is kept, and the activity is held or not. */
    private fun assertStoppedModel(model: AppModel, s: StoppedRow, step: String, sandbox: String, activity: Boolean) = onMain {
        val listed = model.sandboxesOf(s.host).firstOrNull { it.name == s.sandbox }?.state
        val reads = sandboxAgentRowStatus(model.pause.states[s.host], listed, s.sandbox)
        setup(reads == sandbox) { "$step: the sandbox reads $reads, not $sandbox" }
        setup(model.tasks[TaskKey(s.host, s.sandbox, s.task)]?.state == TaskState.Running) { "$step: the kept task: ${model.tasks[TaskKey(s.host, s.sandbox, s.task)]}" }
        setup((model.activityOf(s.address) != null) == activity) { "$step: activity ${model.activityOf(s.address)}, expected held=$activity" }
    }

    /** [s]'s one row on the surface shown reads [status], and none of the other statuses; the current-task disclosure shown or not. */
    private fun assertAgentRow(ui: Ui, s: StoppedRow, surface: String, step: String, status: String, disclosure: Boolean) {
        val shown = ui.waitNode("$surface ($step): ${s.label}'s row reading '$status'") { row(it, s.label) && status in it.texts }
        assertEquals("SIMULATED-MODEL FAIL ($surface, $step): rows for ${s.label}", 1, ui.nodes().count { row(it, s.label) })
        ROW_STATUSES.filter { it != status }.forEach { other ->
            assertFalse("SIMULATED-MODEL FAIL ($surface, $step): '$other' shown with '$status': ${shown.texts}", other in shown.texts)
        }
        val toggle = "Show current tasks for ${s.label}"
        if (disclosure) ui.waitNode("$surface ($step): $toggle") { it.visible && it.desc == toggle }
        else assertTrue("SIMULATED-MODEL FAIL ($surface, $step): '$toggle' shown", ui.nodes().none { it.visible && it.desc == toggle })
        note("$surface, $step: ${s.label} reads '$status', current-task disclosure ${if (disclosure) "shown" else "absent"}")
    }

    private fun stoppedScenario(owned: Owned, s: StoppedRow) {
        val ui = owned.ui

        // The Agents view.
        ui.tap("Agents tab", detail = { "${ui.dump()}; ${agentsTabGeometry(ui.nodes())}" }) {
            AgentsTabGeometry.accepts(it, target.resources.displayMetrics.widthPixels, target.resources.displayMetrics.heightPixels)
        }
        ui.waitNode("Agents search") { it.visible && it.desc == "Search sandboxes and agents" }
        stoppedTransitions(owned, s, "Agents", disclosure = true)

        // The sandbox page, through the production route: the sandbox heading's own click in the Agents view.
        ui.clickUnique("${s.sandbox} heading") { it.clickable && it.clickLabel == "Open ${s.sandbox}" }
        ui.waitNode("the sandbox page's agents heading") { it.visible && "Agents · 1" in it.texts }
        ui.waitGone("the Agents view left") { it.desc == "Search sandboxes and agents" }
        // The sandbox page offers no current-task disclosure (app issue #284).
        stoppedTransitions(owned, s, "sandbox page", disclosure = false)

        assertSame("SIMULATED-MODEL FAIL: the Activity changed", owned.activity, onMain { owned.resumed() })
        note("stopped-row scenario done: same activity ${System.identityHashCode(owned.activity)}, model ${System.identityHashCode(owned.model)}, pid ${Process.myPid()}")
    }

    /** The steps on one surface, from and back to: stopped, connected, the task kept, no activity. [disclosure]: the surface offers the current-task disclosure. */
    private fun stoppedTransitions(owned: Owned, s: StoppedRow, surface: String, disclosure: Boolean) {
        val ui = owned.ui
        val model = owned.model!!
        val working = "working on a task"
        fun at(step: String, sandbox: String, activity: Boolean, links: Map<String, HostLink>, status: String, tasks: Boolean) {
            assertStoppedModel(model, s, "$surface, $step", sandbox, activity)
            assertAgentRow(ui, s, surface, step, status, tasks)
            assertNothingOpened(owned, "$surface, $step", links)
        }
        fun now() = System.currentTimeMillis() / 1000

        // 1. Stopped, a running task kept, no runtime work: stopped.
        at("1 stopped, task kept, no activity", "stopped", false, s.connected, "stopped", false)
        // 2. Runtime activity while the sandbox still reads stopped: the activity overrides stopped.
        onMain { model.activities.received(s.host, activity(s.agent, taskDoing(s), now() - 30)) }
        at("2 activity while stopped", "stopped", true, s.connected, working, disclosure)
        // 3. Activity cleared: stopped again, though the task is still kept.
        onMain { model.activities.received(s.host, activity(s.agent, null, 0)) }
        at("3 activity cleared, task kept", "stopped", false, s.connected, "stopped", false)
        // 4. Activity again.
        onMain { model.activities.received(s.host, activity(s.agent, taskDoing(s), now())) }
        at("4 activity again", "stopped", true, s.connected, working, disclosure)
        // 5. Paused while the activity lasts: paused.
        onMain { model.pause.states[s.host] = pauseState(s, paused = true) }
        at("5 paused while activity lasts", "paused", true, s.connected, "paused", false)
        // 6. Not paused, stopped, the link set to Ended while the activity lasts: not known. Set by the test: no disconnection.
        onMain {
            model.pause.states[s.host] = pauseState(s, paused = false)
            model.links[s.host] = s.ended.getValue(s.host)
        }
        at("6 link set Ended while activity lasts", "stopped", true, s.ended, "not known", false)
        // 7. Connected set again while the activity lasts: the activity shows. Set by the test: no reconnect.
        onMain { model.links[s.host] = s.connected.getValue(s.host) }
        at("7 Connected set again while activity lasts", "stopped", true, s.connected, working, disclosure)
        // 8. Activity cleared: stopped, the task alone kept.
        onMain { model.activities.received(s.host, activity(s.agent, null, 0)) }
        at("8 activity cleared, task kept", "stopped", false, s.connected, "stopped", false)
    }

    /**
     * A run's native evidence, in `<the app's external files>/issue246/simulated-model-<nonce>/`:
     * made by the run (one already there is refused, kept as it is) and kept after it, to be pulled.
     * Outside the app's `shared_prefs`, `databases` and `cache`, which the run checks as before.
     */
    private inner class Evidence(nonce: String) {
        val dir: File
        private var shots = 0

        init {
            val base = target.getExternalFilesDir(null) ?: throw AssertionError("SETUP (no product result): no external files directory")
            val parent = File(base, "issue246").apply { mkdirs() }
            dir = File(parent, "simulated-model-$nonce")
            setup(dir.mkdir()) { "evidence folder $dir not made by this run (there already, or refused)" }
            val metrics = target.resources.displayMetrics
            transcript(
                "NATIVE UI OVER A SIMULATED CONNECTED MODEL (issue #246): not connected or authenticated evidence; HostLink.Connected is set in the model, " +
                    "no bridge, socket, pairing, Noise session or sync involved. Production Screens composition in the plain debug ComponentActivity, light theme.",
            )
            transcript("run $nonce pid ${Process.myPid()} package ${target.packageName} device ${Build.MANUFACTURER} ${Build.MODEL} sdk ${Build.VERSION.SDK_INT} (${Build.VERSION.RELEASE}) fingerprint ${Build.FINGERPRINT}")
            transcript("display ${metrics.widthPixels}x${metrics.heightPixels} px, density ${metrics.densityDpi} dpi, font scale ${target.resources.configuration.fontScale}")
        }

        private fun transcript(line: String) {
            note("evidence: $line")
            File(dir, "transcript.txt").appendText("$line\n")
        }

        /** The display's pixels now ([android.app.UiAutomation.takeScreenshot]) as `<state>.png`, and the accessibility nodes beside it. */
        fun capture(ui: Ui, state: String) {
            settle()
            // Compose's own animations (the explanation, the pager, a ripple) are not in the idle check: give them time.
            SystemClock.sleep(CAPTURE_SETTLE_MS)
            val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: throw AssertionError("SETUP (no product result): no screenshot for $state")
            val size = "${bitmap.width}x${bitmap.height}"
            val bytes = try {
                ByteArrayOutputStream().also { out -> setup(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) { "$state.png not encoded" } }.toByteArray()
            } finally {
                bitmap.recycle()
            }
            val png = File(dir, "$state.png")
            png.writeBytes(bytes)
            setup(png.length() == bytes.size.toLong() && bytes.isNotEmpty()) { "$state.png not written" }
            File(dir, "$state-hierarchy.txt").writeText(
                ui.nodes().joinToString("\n") { n ->
                    "  ".repeat(n.depth) + listOfNotNull(
                        n.className, n.text?.let { "text=\"$it\"" }, n.desc?.let { "desc=\"$it\"" }, n.state?.let { "state=\"$it\"" },
                        if (n.checkable) "checked=${n.checked}" else null, if (n.clickable) "click=\"${n.clickLabel}\"" else null,
                        if (!n.enabled) "disabled" else null, if (n.editable) "editable" else null, if (!n.visible) "hidden" else null,
                        n.bounds.toShortString(),
                    ).joinToString(" ")
                } + "\n",
            )
            transcript("${++shots}. $state.png $size sha256 ${AppStores.digest(bytes)} at uptime ${SystemClock.uptimeMillis()} ms")
        }
    }

    private fun settle() {
        instrumentation.waitForIdleSync()
        SystemClock.sleep(200)
    }

    /**
     * The Agents tab's geometry as the selector reads it ([AgentsTabGeometry]),
     * read again for a timeout's diagnostic, then the window's own maximum
     * bounds (screen coordinates, as the nodes' bounds are), which can differ
     * from the display metrics the selector compares with.
     */
    private fun agentsTabGeometry(nodes: List<Node>): String {
        val metrics = target.resources.displayMetrics
        val window = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { target.getSystemService(WindowManager::class.java).maximumWindowMetrics.bounds.toShortString() }
                .getOrElse { "unread: ${it.javaClass.simpleName}" }
        } else "unread below API 30"
        return "${AgentsTabGeometry.describe(nodes, metrics.widthPixels, metrics.heightPixels)}; window maximum bounds $window"
    }

    private fun row(n: Node, label: String) = n.visible && n.clickable && n.clickLabel == "Open $label"
    private fun switch(n: Node) = n.visible && n.clickable && n.checkable && "Working only" in n.texts
    private fun countButton(n: Node, count: Int) = n.visible && n.clickable && n.texts.contains("$count working, agents shown at work")
    private fun explanations(ui: Ui) = ui.nodes().count { it.visible && it.text == WORK_EXPLANATION }

    /** The one working count control: [count] in its description, enabled or not, its click label and spoken state. */
    private fun assertCount(ui: Ui, count: Int, context: String, enabled: Boolean, label: String?, state: String) {
        val description = "$count working, agents shown at work"
        // Waits for the UI to show it: a model change reaches the screen at the next frame.
        ui.waitNode("$description ($context)") { countButton(it, count) && it.enabled == enabled && it.clickLabel == label }
        val buttons = ui.nodes().filter { it.visible && it.clickable && description in it.texts }
        assertEquals("SIMULATED-MODEL FAIL ($context): one count control: $buttons", 1, buttons.size)
        assertEquals("SIMULATED-MODEL FAIL ($context): enabled", enabled, buttons.single().enabled)
        assertEquals("SIMULATED-MODEL FAIL ($context): click label", label, buttons.single().clickLabel)
        val stated = ui.nodes().filter { it.visible && it.state != null && description in it.texts }
        assertEquals("SIMULATED-MODEL FAIL ($context): one spoken state: $stated", 1, stated.size)
        assertEquals("SIMULATED-MODEL FAIL ($context): spoken state", state, stated.single().state)
        assertTrue("SIMULATED-MODEL FAIL ($context): another count shown", ui.nodes().none { it.visible && it.desc?.matches(Regex("\\d+ working, agents shown at work")) == true && it.desc != description })
    }

    // ---- what the test owns, and gives back

    /**
     * Everything the run makes, each recorded before it is made, and what it
     * read before anything was made ([refuseOrRecord]). [release] tries every
     * step whatever failed before and returns the failures; [assertAsBefore]
     * then compares the app's data, keys and hooks with what was read.
     */
    private inner class Owned(val nonce: String) {
        val data = IsolatedData(target, nonce)
        val ui = Ui()
        var model: AppModel? = null
        var activity: Activity? = null
        private var store: ViewModelStore? = null
        private val executors = mutableListOf<Pair<String, ExecutorService>>()
        private var modelStore: Store? = null
        private var threadsBefore: Set<Thread> = emptySet()

        var recorded = false
            private set
        private var storesBefore: Map<String, String> = emptyMap()
        private var appDatabaseBefore: Map<String, String> = emptyMap()
        private var aliasesBefore: List<String> = emptyList()
        private var platformBefore: Platform? = null

        /** Read only: refuses a target this run could change, else records what must be the same afterwards. */
        fun refuseOrRecord() {
            val devices = AppStores.deviceAliases()
            if (devices.isNotEmpty()) throw AssertionError("REFUSED (nothing made): device keys ${devices.size} present; a model's start deletes those its own (isolated, empty) data does not name")
            if (PushTokens.changed != null) throw AssertionError("REFUSED (nothing made): an AppModel's push-token listener is set: a model is live in this process")
            val main = onMain { listOf(Stage.PRE_ON_CREATE, Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED, Stage.RESTARTED).flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) } }
            if (main.isNotEmpty()) throw AssertionError("REFUSED (nothing made): activities alive in this process: ${main.map { it.javaClass.name }}")
            if (!data.root.parentFile!!.isDirectory) throw AssertionError("REFUSED (nothing made): the app's cache folder ${data.root.parentFile} is missing; this run makes none")
            if (data.root.exists()) throw AssertionError("REFUSED (nothing made): ${data.root} exists")
            val prefixed = data.preferenceFilesPresent()
            if (prefixed.isNotEmpty()) throw AssertionError("REFUSED (nothing made): preferences with this run's prefix exist: $prefixed")
            val isolatedDb = data.databaseFiles(data.expectedDatabase).filter(File::exists)
            if (isolatedDb.isNotEmpty()) throw AssertionError("REFUSED (nothing made): this run's database files exist: $isolatedDb")
            storesBefore = appData()
            appDatabaseBefore = appDatabase()
            aliasesBefore = AppStores.keyStore().aliases().toList().sorted()
            platformBefore = Platform.get()
            recorded = true
            assertClientIdle("before")
            threadsBefore = Thread.getAllStackTraces().keys.toSet()
            note("recorded before: app folders and files ${storesBefore.filterValues { it != "absent" }.keys} (read by path, never opened), app database files $appDatabaseBefore, keystore aliases ${aliasesBefore.size}")
        }

        /** The model, in the test's own [ViewModelStore], on [data]; started and its cache read (of the isolated data: nothing). */
        fun makeModel() {
            // The run's folder first, made by this run or refused (kept): every storage getter of [data] needs it.
            data.makeRoot()
            onMain {
                val owner = ViewModelStore().also { store = it }
                val made = ViewModelProvider(owner, object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = AppModel(data) as T
                })[AppModel::class.java]
                model = made
                // Recorded at once, to be ended whatever fails next.
                listOf("saving", "work", "disk").forEach { executors += it to made.privateField<ExecutorService>(it) }
                executors += "agentImages.io" to made.agentImages.privateField<ExecutorService>("io")
                modelStore = made.privateField<Store>("store")
            }
            val model = model!!
            poll("the model's start (its isolated cache read)", 20) { if (onMain { model.ready }) Unit else null }
            onMain {
                setup(model.paired.isEmpty() && model.agents.isEmpty() && model.links.isEmpty() && model.conversations.isEmpty()) {
                    "the fresh model did not start empty: paired ${model.paired.size}, agents ${model.agents.size}, links ${model.links.size}"
                }
            }
            assertIsolatedDatabase("after the model's start")
            note("model ${System.identityHashCode(model)} made in the test's ViewModelStore on isolated data ${data.prefix}")
        }

        /**
         * The model's [Store] is open on this run's file under [IsolatedData.root],
         * by [Store]'s own name, and on nothing else; the app's own database
         * files are as they were read before the run.
         */
        fun assertIsolatedDatabase(stage: String) {
            val db = modelStore
            setup(db != null) { "$stage: the model's Store was not read" }
            db!!
            setup(db.databaseName == IsolatedData.STORE_DATABASE) { "$stage: the Store's name is ${db.databaseName}" }
            setup(data.databasesAsked == listOf(IsolatedData.STORE_DATABASE)) { "$stage: databases asked for: ${data.databasesAsked}" }
            setup(data.databasesOpenedDirectly.all { it == IsolatedData.STORE_DATABASE }) { "$stage: databases opened directly: ${data.databasesOpenedDirectly}" }
            // Already open (the model's start read it): this returns that connection, it opens none.
            val open = File(db.readableDatabase.path).canonicalFile
            val expected = data.expectedDatabase.canonicalFile
            setup(open == expected) { "$stage: the Store is open on $open, not $expected" }
            setup(open.path.startsWith(data.root.canonicalPath + File.separator)) { "$stage: $open is outside ${data.root}" }
            setup(open.isFile) { "$stage: $open is not a file" }
            setup(open != appDatabaseFile().canonicalFile) { "$stage: the Store is open on the app's own database" }
            setup(appDatabase() == appDatabaseBefore) { "$stage: the app's own database files changed: before $appDatabaseBefore, now ${appDatabase()}" }
            setup(data.refused.isEmpty()) { "$stage: storage calls refused: ${data.refused}" }
            note("$stage: Store '${db.databaseName}' open on $open (this run's), app database files unchanged: $appDatabaseBefore")
        }

        /** The app's own database file (by raw path, its folder never made) and its SQLite companions: SHA-256 of the bytes, or absent. Read only. */
        fun appDatabase(): Map<String, String> = data.databaseFiles(appDatabaseFile())
            .associate { it.path to if (it.isFile) AppStores.digest(it.readBytes()) else "absent" }

        fun appDatabaseFile() = File(File(target.dataDir, "databases"), IsolatedData.STORE_DATABASE)

        /** The test's Activity, its content the production composition over [model]. */
        fun launch(content: @androidx.compose.runtime.Composable (AppModel) -> Unit) {
            val model = model!!
            val intent = Intent().setClassName(target, ComponentActivity::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val started = instrumentation.startActivitySync(intent)
            // Recorded before any check, to be finished whatever fails next.
            activity = started
            setup(started.javaClass == ComponentActivity::class.java) { "started ${started.javaClass.name}, not the plain ComponentActivity" }
            onMain { (started as ComponentActivity).setContent { content(model) } }
            onMain {
                val all = listOf(Stage.PRE_ON_CREATE, Stage.CREATED, Stage.STARTED, Stage.RESUMED, Stage.PAUSED, Stage.STOPPED, Stage.RESTARTED)
                    .flatMap { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(it) }
                setup(all.none { it is MainActivity }) { "MainActivity is alive: ${all.map { it.javaClass.name }}" }
                setup(started.application !== data) { "the Activity's application is the isolated data" }
            }
            instrumentation.waitForIdleSync()
            note("activity ${started.javaClass.name} ${System.identityHashCode(started)} in package ${started.packageName} pid ${Process.myPid()}; its own ViewModelStore holds no model of the test")
        }

        fun resumed(): Activity? = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).singleOrNull()

        /** The production HTTP client, which every bridge connection goes through, made no call and holds no connection. */
        fun assertClientIdle(stage: String) {
            val client = BridgeConnection.client
            setup(client.dispatcher.runningCallsCount() == 0 && client.dispatcher.queuedCallsCount() == 0) {
                "$stage: the bridge client has calls: running ${client.dispatcher.runningCallsCount()}, queued ${client.dispatcher.queuedCallsCount()}"
            }
            setup(client.connectionPool.connectionCount() == 0) { "$stage: the bridge client holds ${client.connectionPool.connectionCount()} connections" }
        }

        /**
         * The app's own stores, read by raw path under its data folder without
         * opening any and without the context's folder getters (which create a
         * missing `databases` or `shared_prefs` folder): whether each of
         * [APP_FOLDERS] exists, and every file in them by path, SHA-256 of
         * its bytes; this run's prefixed preferences and its own folder
         * ([IsolatedData.root], under `cache`) left out. Covers [AppStores]'
         * complete declared list and more.
         */
        fun appData(): Map<String, String> {
            val root = data.root.canonicalFile
            return APP_FOLDERS.flatMap { name ->
                val folder = File(target.dataDir, name)
                val files = folder.walkTopDown()
                    .onEnter { it.canonicalFile != root }
                    .filter { it.isFile && !(name == "shared_prefs" && it.name.startsWith(data.prefix)) }
                    .map { it.path to AppStores.digest(it.readBytes()) }
                    .toList()
                listOf(folder.path to if (folder.isDirectory) "dir" else "absent") + files
            }.toMap()
        }

        /** The folders of [APP_FOLDERS] absent before the run and present now: made by it (the platform makes `shared_prefs` at a first preference). */
        fun foldersMade(): List<File> = APP_FOLDERS.map { File(target.dataDir, it) }.filter { storesBefore[it.path] == "absent" && it.exists() }

        /** Gives back what was made, each step tried whatever failed before: the failures, none when all went. */
        fun release(): List<Throwable> {
            val failures = mutableListOf<Throwable>()
            fun step(label: String, action: () -> Unit) {
                runCatching(action).onSuccess { note("released $label") }.onFailure {
                    note("NOT GIVEN BACK $label: $it")
                    failures += AssertionError("NOT GIVEN BACK: $label", it)
                }
            }
            activity?.let { a ->
                step("activity") {
                    onMain { a.finish() }
                    poll("the test's Activity destroyed", 20) {
                        if (onMain { ActivityLifecycleMonitorRegistry.getInstance().getLifecycleStageOf(a) } == Stage.DESTROYED) Unit else null
                    }
                }
            }
            store?.let { owner -> step("model cleared (onCleared: executors shut down, push-token listener dropped)") { onMain { owner.clear() } } }
            executors.forEach { (name, executor) ->
                step("executor $name ended") { check(executor.awaitTermination(10, TimeUnit.SECONDS) && executor.isTerminated) { "$name still running" } }
            }
            modelStore?.let { db -> step("the model's Store closed") { db.close() } }
            step("isolated preferences deleted (opened by the model: ${data.opened})") { data.deletePreferences() }
            // Only a folder this run made and still holds: one found there (refused) is not this run's, and is kept.
            // The same teardown OwnedRootTest runs on its scratch folder: its refusal and partial-setup cases cover this call.
            data.giveBackRoot(::step) { note(it) }
            if (recorded) step("app folders this run made, empty, removed") {
                val made = foldersMade()
                val notEmpty = made.filter { !it.list().isNullOrEmpty() }
                check(notEmpty.isEmpty()) { "folders made by the run hold files: ${notEmpty.associate { it.path to it.list()?.toList() }}" }
                made.forEach { check(it.delete()) { "${it.path} not deleted" } }
                note("app folders made by the run and removed: ${made.map { it.name }}")
            }
            return failures
        }

        /** The app's data, keys and process hooks as they were read before the run; no storage call refused; no OkHttp thread left. */
        fun assertAsBefore() {
            val problems = mutableListOf<String>()
            val stores = appData()
            if (stores != storesBefore) problems += "the app's stores changed: before ${storesBefore.keys}, after ${stores.keys}, differing ${(stores.keys + storesBefore.keys).filter { stores[it] != storesBefore[it] }}"
            val appDb = appDatabase()
            if (appDb != appDatabaseBefore) problems += "the app's own database files changed: before $appDatabaseBefore, after $appDb"
            if (data.madeRoot && data.root.exists()) problems += "${data.root} still there"
            val aliases = AppStores.keyStore().aliases().toList().sorted()
            if (aliases != aliasesBefore) problems += "keystore aliases changed: ${aliasesBefore.size} before, ${aliases.size} after"
            if (PushTokens.changed != null) problems += "the push-token listener is still set"
            if (Platform.get() !== platformBefore) problems += "OkHttp's platform hook changed"
            runCatching { assertClientIdle("after") }.onFailure { problems += it.message.orEmpty() }
            if (data.refused.isNotEmpty()) problems += "storage calls outside the isolated data were refused: ${data.refused}"
            val prefixed = data.preferenceFilesPresent()
            if (prefixed.isNotEmpty()) problems += "isolated preferences still present: $prefixed"
            val newThreads = Thread.getAllStackTraces().keys.filter { it.isAlive && it !in threadsBefore }
            note("threads alive after release, made during the run: ${newThreads.map { it.name }}")
            if (newThreads.any { it.name.startsWith("OkHttp") }) problems += "OkHttp threads alive: ${newThreads.map { it.name }}"
            if (problems.isNotEmpty()) throw AssertionError("NOT GIVEN BACK: $problems")
            note("as before: app stores ${stores.size} unchanged, keystore aliases ${aliases.size} unchanged, no push-token listener, platform hook unchanged, bridge client idle, no refused storage call")
        }
    }

    // ---- the app through the platform's accessibility nodes

    /** A node as the platform's accessibility API reports it; [texts] its own text and description, then its descendants'. */
    data class Node(
        val text: String?, val desc: String?, val state: String?, val className: String?,
        val checkable: Boolean, val checked: Boolean, val clickable: Boolean, val enabled: Boolean, val editable: Boolean,
        val visible: Boolean, val clickLabel: String?, val bounds: Rect, val depth: Int, val texts: List<String>,
    )

    /**
     * The test Activity's window, through [android.app.UiAutomation]'s active window, the app's package only; no service flag is changed.
     *
     * Node ownership: every [AccessibilityNodeInfo] a walk obtains (the root
     * and each `getChild`) is the walk's own copy (the interaction client
     * copies the nodes an in-process query returns), is used only inside that
     * walk ([walk]'s `then`, where clicks and taps act), and is given back at
     * its end: recycled below API 33, where nodes are pooled; from API 33
     * `recycle()` does nothing and the walk drops its last reference. The
     * client's node cache is cleared before each walk (API 34 and up) or each
     * node refreshed. [obtained] and [released] count them: equal after every
     * walk, or the test fails; nothing is held across polls.
     */
    private inner class Ui {
        private val automation = instrumentation.uiAutomation
        var walks = 0
            private set
        var obtained = 0L
            private set
        var released = 0L
            private set
        var largest = 0
            private set

        private fun root(): AccessibilityNodeInfo? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) automation.clearCache()
            val root = automation.rootInActiveWindow ?: return null
            if (root.packageName?.toString() == target.packageName) return root
            obtained++
            give(listOf(root))
            return null
        }

        @Suppress("DEPRECATION")
        private fun give(nodes: List<AccessibilityNodeInfo>) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) nodes.forEach { it.recycle() }
            released += nodes.size
        }

        /** Visits every node of the window, then runs [then] while they are still the walk's; gives them all back, whatever [then] did. */
        private fun <R> walk(visit: (AccessibilityNodeInfo, Node, List<AccessibilityNodeInfo>) -> Unit, then: () -> R): R {
            val held = mutableListOf<AccessibilityNodeInfo>()
            walks++
            try {
                root()?.let { root ->
                    held += root
                    fun go(n: AccessibilityNodeInfo, depth: Int, ancestors: List<AccessibilityNodeInfo>): List<String> {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) n.refresh()
                        val own = listOfNotNull(n.text?.toString(), n.contentDescription?.toString())
                        val children = (0 until n.childCount).mapNotNull { n.getChild(it) }
                        held += children
                        val below = children.flatMap { go(it, depth + 1, ancestors + n) }
                        visit(n, read(n, depth, own + below), ancestors)
                        return own + below
                    }
                    go(root, 0, emptyList())
                }
                return then()
            } finally {
                obtained += held.size
                largest = maxOf(largest, held.size)
                give(held)
                check(obtained == released) { "accessibility nodes obtained $obtained, given back $released" }
            }
        }

        private fun walk(visit: (AccessibilityNodeInfo, Node) -> Unit) = walk({ info, node, _ -> visit(info, node) }) { }

        // isChecked: deprecated from API 36 for a tri-state; the boolean is still set.
        @Suppress("DEPRECATION")
        private fun read(n: AccessibilityNodeInfo, depth: Int, texts: List<String>) = Node(
            text = n.text?.toString(), desc = n.contentDescription?.toString(),
            state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) n.stateDescription?.toString() else null,
            className = n.className?.toString(), checkable = n.isCheckable, checked = n.isChecked, clickable = n.isClickable,
            enabled = n.isEnabled, editable = n.isEditable, visible = n.isVisibleToUser,
            clickLabel = n.actionList.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }?.label?.toString(),
            bounds = Rect().also(n::getBoundsInScreen), depth = depth, texts = texts,
        )

        fun nodes(): List<Node> = mutableListOf<Node>().also { list -> walk { _, n -> list += n } }

        /** The visible nodes that [match], handed to [use] while the walk still holds them (never kept after it). */
        private fun <R> live(match: (Node) -> Boolean, use: (List<Pair<AccessibilityNodeInfo, Node>>) -> R): R {
            val found = mutableListOf<Pair<AccessibilityNodeInfo, Node>>()
            return walk({ info, n, _ -> if (n.visible && match(n)) found += info to n }) { use(found) }
        }

        fun waitNode(what: String, seconds: Long = 20, match: (Node) -> Boolean): Node =
            poll(what, seconds, { dump() }) { nodes().firstOrNull(match) }

        fun waitGone(what: String, seconds: Long = 20, match: (Node) -> Boolean) {
            poll("$what gone", seconds, { dump() }) { if (nodes().none { it.visible && match(it) }) Unit else null }
        }

        /** [walk] visits children first, so the next shallower node is the parent, up to the root. */
        fun probeAgentsClick(): Boolean? {
            val path = mutableListOf<Pair<AccessibilityNodeInfo, AgentsTabClickTarget.Step>>()
            var matches = 0
            var settingsClicks = 0
            fun step(info: AccessibilityNodeInfo, n: Node) = AgentsTabClickTarget.Step(
                n, info.isSelected, info.actionList.map { it.id to it.label?.toString() },
            )
            return walk({ info, n, ancestors ->
                if (n.visible && n.desc == "Settings") {
                    val settings = step(info, n)
                    probeLine(AgentsTabClickTarget.line("Settings", settings))
                    if (settings.advertisesClick) settingsClicks++
                }
                if (n.visible && n.desc == "Agents") {
                    matches++
                    path.clear()
                    path += info to step(info, n)
                    ancestors.asReversed().forEachIndexed { index, ancestor ->
                        val depth = n.depth - index - 1
                        val accessible = listOfNotNull(ancestor.text?.toString(), ancestor.contentDescription?.toString())
                        val ancestorNode = read(ancestor, depth, accessible)
                        path += ancestor to step(ancestor, ancestorNode)
                    }
                }
            }) {
                probeLine("control=Settings nodesWithClick=$settingsClicks visibleAgents=$matches")
                setup(matches == 1) { "expected one visible Agents node, found $matches" }
                val steps = path.map { it.second }
                AgentsTabClickTarget.lines(steps).forEach { probeLine(it) }
                val target = AgentsTabClickTarget.index(steps)
                if (target == -1) {
                    probeLine("target=none from=Conversations ACTION_CLICK advertisedOnPath=${steps.any { it.advertisesClick }} " +
                        "eligibleOnAgentsBounds=false result=unavailable")
                    return@walk null
                }
                val (info, chosen) = path[target]
                val accepted = info.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                probeLine("target=${AgentsTabClickTarget.name(target)} depth=${chosen.node.depth} bounds=${chosen.node.bounds.toShortString()} " +
                    "from=Conversations ACTION_CLICK advertised=true result=$accepted")
                accepted
            }
        }

        /** Clicks (accessibility ACTION_CLICK) the one visible node that [match]es; two is an identity failure, never a guess. */
        fun clickUnique(what: String, match: (Node) -> Boolean) {
            poll("$what to click", 20, { dump() }) {
                live(match) { all ->
                    if (all.size > 1) throw AssertionError("SIMULATED-MODEL FAIL: ${all.size} nodes match $what")
                    all.singleOrNull()?.first?.performAction(AccessibilityNodeInfo.ACTION_CLICK)?.takeIf { it }
                }
            }
            note("clicked $what")
        }

        /** The one visible node that [match]es is disabled, refuses ACTION_CLICK, and gets a real touchscreen tap at its centre. */
        fun attemptUnavailableTap(what: String, match: (Node) -> Boolean) {
            val n = live(match) { found ->
                assertEquals("SIMULATED-MODEL FAIL: one visible node for $what, found ${found.map { it.second }}", 1, found.size)
                val (info, n) = found.single()
                assertFalse("SIMULATED-MODEL FAIL: $what enabled before the unavailable tap", info.isEnabled || n.enabled)
                assertFalse("SIMULATED-MODEL FAIL: unavailable $what accepted ACTION_CLICK", info.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                n
            }
            val (x, y) = touch(what, n.bounds)
            note("tapped unavailable $what at ($x, $y)")
        }

        /**
         * A real touchscreen tap, as a finger's, at the centre of the one visible
         * node that [match]es, whatever its accessibility actions say; two is
         * an identity failure, never a guess. [detail] is what a timeout shows.
         */
        fun tap(what: String, detail: () -> String = { dump() }, match: (Node) -> Boolean) {
            val n = poll("$what to tap", 20, detail) {
                val found = nodes().filter { it.visible && match(it) }
                if (found.size > 1) throw AssertionError("SIMULATED-MODEL FAIL: ${found.size} nodes match $what")
                found.singleOrNull()?.takeIf { !it.bounds.isEmpty }
            }
            val (x, y) = touch(what, n.bounds)
            note("tapped $what at ($x, $y)")
        }

        /** Injects a touchscreen DOWN and UP at the centre of [bounds], lets the app settle, and returns that point in whole pixels. */
        private fun touch(what: String, bounds: Rect): Pair<Int, Int> {
            val x = bounds.exactCenterX()
            val y = bounds.exactCenterY()
            val at = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(at, at, MotionEvent.ACTION_DOWN, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            val up = MotionEvent.obtain(at, at + 40, MotionEvent.ACTION_UP, x, y, 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            try {
                setup(automation.injectInputEvent(down, true)) { "touch DOWN refused for $what" }
                setup(automation.injectInputEvent(up, true)) { "touch UP refused for $what" }
            } finally {
                down.recycle()
                up.recycle()
            }
            settle()
            return x.toInt() to y.toInt()
        }

        /** Types [value] into the Agents search, the one editable field its description labels; "" clears it. */
        fun search(value: String) {
            val label = waitNode("Agents search") { it.visible && it.desc == "Search sandboxes and agents" }
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
            poll("the Agents search to take the text", 20, { dump() }) {
                live({ it.editable && it.className == "android.widget.EditText" && it.bounds == label.bounds }) { fields ->
                    if (fields.size > 1) throw AssertionError("SIMULATED-MODEL FAIL: ${fields.size} editable fields under the Agents search")
                    fields.singleOrNull()?.first?.takeIf { it.isEnabled }?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)?.takeIf { it }
                }
            }
            note("searched: $value")
        }

        fun dump(): String = nodes().filter { it.visible && (it.text != null || it.desc != null) }
            .joinToString(" | ") { "${it.text ?: ""}/${it.desc ?: ""}/${it.state ?: ""}/c=${it.clickable}/e=${it.enabled}/l=${it.clickLabel ?: ""}" }
            .take(4000)
    }

    private fun <T> poll(what: String, seconds: Long, detail: () -> String = { "" }, attempt: () -> T?): T {
        val until = SystemClock.uptimeMillis() + seconds * 1000
        while (true) {
            attempt()?.let { return it }
            if (SystemClock.uptimeMillis() >= until) {
                val shown = runCatching(detail).getOrElse { "unread: ${it.javaClass.simpleName}" }
                throw AssertionError("SIMULATED-MODEL FAIL: $what not reached in $seconds s; shown: $shown")
            }
            SystemClock.sleep(100)
        }
    }

    private companion object {
        const val TAG = "SimulatedModelUI"
        const val EXPAND = "Expand work count explanation"
        const val COLLAPSE = "Collapse work count explanation"
        const val HELD = "Shown while Working only is on"
        /** After the idle check, before a capture: Compose's animations (a few hundred ms) are over. */
        const val CAPTURE_SETTLE_MS = 1_000L
        /** The statuses an agent row can read in the stopped-row scenario: exactly one is shown at each step. */
        val ROW_STATUSES = listOf("working on a task", "working", "stopped", "paused", "not known", "no message yet")
        /** The app's folders the model's stores live in (preferences, database, caches), checked as before after the run. */
        val APP_FOLDERS = listOf("shared_prefs", "databases", "cache")
    }
}

/**
 * #275: which node the #269 action probe sends ACTION_CLICK to, and the
 * probe's bounded description of the Agents node and its ancestors. Pure:
 * no window is read here ([AgentsTabGeometryTest] checks it on synthetic
 * nodes).
 */
internal object AgentsTabClickTarget {
    /** How many ancestors of the Agents node the probe describes, at most; the rest counted. */
    const val MAX_ANCESTORS = 8

    /** A probe line's class name, at most, before its truncation mark. */
    private const val MAX_CLASS_NAME_CHARS = 80

    /** A text, description or state in a probe line, at most, before its truncation mark. */
    const val MAX_FIELD_CHARS = 160

    /** A probe line's action list, at most, before its truncation mark. */
    const val MAX_ACTIONS_CHARS = 400

    /** One node of the path, read during the walk: [actions] its advertised action ids and labels. */
    data class Step(
        val node: AgentsWorkingCountSimulatedModelTest.Node,
        val selected: Boolean,
        val actions: List<Pair<Int, String?>>,
    ) {
        val advertisesClick: Boolean get() = actions.any { it.first == AccessibilityNodeInfo.ACTION_CLICK }
    }

    /**
     * The index in [path] (the Agents node first, then its ancestors toward
     * the root) of the first node that is visible, enabled, advertises
     * ACTION_CLICK and has exactly the Agents node's (non-empty) bounds; -1
     * when none does. A larger clickable ancestor is never chosen.
     */
    fun index(path: List<Step>): Int {
        val tab = path.firstOrNull()?.node ?: return -1
        if (tab.bounds.isEmpty) return -1
        return path.indexOfFirst { step ->
            step.node.visible && step.node.enabled && step.node.bounds == tab.bounds && step.advertisesClick
        }
    }

    fun name(index: Int) = if (index == 0) "Agents" else "ancestor-$index"

    /** One line per node of [path], the Agents node and up to [MAX_ANCESTORS] ancestors; a last line counts those left out. */
    fun lines(path: List<Step>): List<String> {
        val shown = path.take(1 + MAX_ANCESTORS).mapIndexed { index, step -> line(name(index), step) }
        val cut = path.size - shown.size
        return if (cut > 0) shown + "ancestors omitted=$cut (truncated)" else shown
    }

    /** [step]'s accessible text, description, state, selected and enabled state, bounds and actions, each field bounded. */
    fun line(name: String, step: Step): String {
        val n = step.node
        fun quoted(value: String?) = JSONObject.quote(Bounded.text(value ?: "", MAX_FIELD_CHARS))
        val actions = Bounded.text(
            step.actions.joinToString(prefix = "[", postfix = "]") { (id, label) -> "$id=${label?.let(JSONObject::quote)}" },
            MAX_ACTIONS_CHARS,
        )
        val className = Bounded.text(n.className.toString(), MAX_CLASS_NAME_CHARS)
        return "node=$name depth=${n.depth} class=$className bounds=${n.bounds.toShortString()} " +
            "text=${quoted(n.text)} desc=${quoted(n.desc)} state=${quoted(n.state)} selected=${step.selected} " +
            "isVisible=${n.visible} isEnabled=${n.enabled} isClickable=${n.clickable} actionList=$actions"
    }
}

/**
 * #271: the scenario's Agents tab selector, and what its timeout says about
 * the geometry. Pure: no window or display is read here, the display's size
 * is given ([AgentsTabGeometryTest] checks both on synthetic nodes).
 */
internal object AgentsTabGeometry {
    /** How many nodes described "Agents" a diagnostic lists, at most; the rest counted. */
    const val MAX_NODES = 8

    /** The diagnostic's length, at most, before its truncation mark. */
    const val MAX_CHARS = 1_500

    /**
     * The Agents tab the scenario taps (#270): visible, enabled, described
     * "Agents", its bounds not empty and inside a display of [width] x
     * [height] px, edges included.
     */
    fun accepts(n: AgentsWorkingCountSimulatedModelTest.Node, width: Int, height: Int): Boolean =
        n.visible && n.enabled && n.desc == "Agents" && !n.bounds.isEmpty &&
            n.bounds.left >= 0 && n.bounds.top >= 0 &&
            n.bounds.right <= width &&
            n.bounds.bottom <= height

    /** Each geometry check of [accepts] that [bounds] fails on a display of [width] x [height] px; none when it passes them all. */
    fun problems(bounds: Rect, width: Int, height: Int): List<String> = listOfNotNull(
        if (bounds.isEmpty) "empty" else null,
        if (bounds.left < 0) "left ${bounds.left} < 0" else null,
        if (bounds.top < 0) "top ${bounds.top} < 0" else null,
        if (bounds.right > width) "right ${bounds.right} > display width $width" else null,
        if (bounds.bottom > height) "bottom ${bounds.bottom} > display height $height" else null,
    )

    /**
     * The display's size and every node of [nodes] described "Agents" (visible
     * or not): its bounds, its other conditions, and the geometry checks it
     * fails. Bounded to [MAX_NODES] nodes and [MAX_CHARS], each cut marked.
     */
    fun describe(nodes: List<AgentsWorkingCountSimulatedModelTest.Node>, width: Int, height: Int): String {
        val named = nodes.filter { it.desc == "Agents" }
        val listed = Bounded.first(named, MAX_NODES) { n ->
            val failed = problems(n.bounds, width, height)
            "bounds=${n.bounds.toShortString()} visible=${n.visible} enabled=${n.enabled} clickable=${n.clickable} " +
                "geometry=${if (failed.isEmpty()) "inside" else failed.joinToString(", ", prefix = "outside (", postfix = ")")}"
        }
        return Bounded.text("display ${width}x$height px (resources.displayMetrics); ${named.size} nodes described \"Agents\": $listed", MAX_CHARS)
    }
}

/** Reads (never writes) a private field of a production object, for the test's checks and teardown only. */
@Suppress("UNCHECKED_CAST")
internal fun <T> Any.privateField(name: String): T =
    javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T

/**
 * The application an [AppModel] made by a test is given: the app's own
 * context underneath, but its preferences named with a per-run [prefix] and
 * its files, cache and databases under a per-run [root], so the model reads
 * and writes none of the app's own stores. [Store]'s database is opened here
 * by a per-run path ([getDatabasePath], [openOrCreateDatabase]), never by the
 * app's context. Any other storage entry point is refused ([refused]) and
 * fails the test. Never registered with the system: the Activity's own
 * application stays the app's.
 *
 * [root] is this run's only once [makeRoot] made it ([OwnedRoot]): until
 * then, and after [releaseRoot], every folder getter is refused, so nothing
 * is made in, and nothing removed from, a folder the run found there.
 *
 * Not isolated, and so guarded by the test instead: the Android Keystore
 * (per app) and process-wide objects ([PushTokens], OkHttp's client).
 */
internal class IsolatedData(
    private val target: Context,
    nonce: String,
    /** Where [root] is made: the app's (no-backup) cache folder by raw path, as `getCacheDir` would make that folder if it were missing; a test's own scratch folder in [OwnedRootTest]. */
    parent: File = File(target.dataDir, "cache"),
) : Application() {
    val prefix = "simulated-model-$nonce-"
    /** This run's folder, once [makeRoot] made it. */
    val root = File(parent, "simulated-model-$nonce")
    private val rootOwner = OwnedRoot(root)
    /** [root] is held by this run: made by [makeRoot], not yet released. */
    val ownsRoot: Boolean get() = rootOwner.owned
    /** [root] was made by this run at some point. */
    val madeRoot: Boolean get() = rootOwner.made
    private val preferences: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
    /** The preferences the model opened, by their own names. */
    val opened: List<String> get() = synchronized(preferences) { preferences.toList() }
    val refused: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val databases: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())
    private val directlyOpened: MutableSet<String> = Collections.synchronizedSet(LinkedHashSet())

    init {
        attachBaseContext(target.applicationContext)
    }

    /** Makes [root], atomically; a folder, file or link already there is refused (`REFUSED`), and kept as it is. */
    fun makeRoot() {
        if (!rootOwner.acquire()) throw AssertionError("REFUSED (nothing made): $root is there already: not this run's, kept")
    }

    /** Removes [root] if this run made it and still holds it, never following a link; does nothing otherwise ([OwnedRoot.release]). */
    fun releaseRoot() = rootOwner.release()

    /**
     * The fixture's teardown of [root], as `Owned.release` runs it (and
     * [OwnedRootTest], on its scratch folder): only while this run holds
     * [root], one [step] that releases it ([releaseRoot]) and checks that it
     * and this run's database files are gone; otherwise a [note] and nothing
     * touched, so a folder found there (refused) is kept.
     */
    fun giveBackRoot(step: (label: String, action: () -> Unit) -> Unit, note: (String) -> Unit) {
        if (ownsRoot) step("isolated folder deleted, this run's database ($databasesAsked) with it") {
            releaseRoot()
            check(!Files.exists(root.toPath(), LinkOption.NOFOLLOW_LINKS)) { "$root still there" }
            val left = databaseFiles(expectedDatabase).filter(File::exists)
            check(left.isEmpty()) { "this run's database files still there: $left" }
        } else note("isolated folder $root: ${if (madeRoot) "already given back" else "not made by this run, left untouched"}")
    }

    /**
     * [root], only while this run holds it and [root] still names the folder
     * it made (device and inode, links not followed: [OwnedRoot.holdsPath]):
     * never made by a getter, never one found there, never a link or another
     * folder put in its place.
     */
    private fun ownedRoot(): File {
        if (!rootOwner.holdsPath()) refuse("storage outside a folder this run made and holds ($root)")
        return root
    }

    private fun dir(name: String) = File(ownedRoot(), name).apply { mkdirs() }

    private fun refuse(what: String): Nothing {
        refused += what
        throw UnsupportedOperationException("not isolated for this test: $what")
    }

    override fun getApplicationContext(): Context = this

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
        preferences += name
        return super.getSharedPreferences(prefix + name, mode)
    }

    override fun deleteSharedPreferences(name: String): Boolean = super.deleteSharedPreferences(prefix + name)
    override fun moveSharedPreferencesFrom(sourceContext: Context, name: String): Boolean = refuse("moveSharedPreferencesFrom")

    override fun getDataDir(): File = ownedRoot()
    override fun getFilesDir(): File = dir("files")
    override fun getNoBackupFilesDir(): File = dir("no-backup")
    override fun getCacheDir(): File = dir("cache")
    override fun getCodeCacheDir(): File = dir("code-cache")
    override fun getExternalFilesDir(type: String?): File = dir("external-files" + (type?.let { "/$it" } ?: ""))
    override fun getExternalFilesDirs(type: String?): Array<File> = arrayOf(getExternalFilesDir(type))
    override fun getExternalCacheDir(): File = dir("external-cache")
    override fun getExternalCacheDirs(): Array<File> = arrayOf(getExternalCacheDir())
    override fun getExternalMediaDirs(): Array<File> = refuse("getExternalMediaDirs")
    override fun getObbDir(): File = refuse("getObbDir")
    override fun getObbDirs(): Array<File> = refuse("getObbDirs")
    override fun getDir(name: String, mode: Int): File = dir("app_$name")
    override fun getFileStreamPath(name: String): File = File(filesDir, name)
    override fun openFileInput(name: String) = File(filesDir, name).inputStream()
    override fun openFileOutput(name: String, mode: Int) = refuse("openFileOutput")
    override fun deleteFile(name: String): Boolean = File(filesDir, name).delete()
    override fun fileList(): Array<String> = filesDir.list() ?: emptyArray()

    /**
     * The database [Store] opens: `SQLiteOpenHelper` asks this for the
     * file (API 27 and up: `getDatabasePath`, then `SQLiteDatabase.openDatabase`
     * on it), so it is this run's file under [root], never the app's. Only a
     * plain file name is taken: a path (absolute or with a separator), which
     * the platform's own context would follow out of any folder, is refused.
     */
    override fun getDatabasePath(name: String): File {
        if (name.isEmpty() || name == "." || name == ".." || name.contains(File.separatorChar) || File(name).isAbsolute) refuse("getDatabasePath($name): not a plain file name")
        databases += name
        return File(dir("databases"), name)
    }

    /** Older helpers' entry point (before API 27), and any direct caller: the same per-run file, opened here, never by the app's context. */
    override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?): SQLiteDatabase =
        openOrCreateDatabase(name, mode, factory, null)

    override fun openOrCreateDatabase(name: String, mode: Int, factory: SQLiteDatabase.CursorFactory?, errorHandler: DatabaseErrorHandler?): SQLiteDatabase {
        val path = getDatabasePath(name)
        val wal = if (mode and Context.MODE_ENABLE_WRITE_AHEAD_LOGGING != 0) SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING else 0
        directlyOpened += name
        return SQLiteDatabase.openDatabase(path.path, factory, SQLiteDatabase.CREATE_IF_NECESSARY or wal, errorHandler)
    }

    override fun deleteDatabase(name: String): Boolean = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
    override fun databaseList(): Array<String> = File(root, "databases").list() ?: emptyArray()
    override fun moveDatabaseFrom(sourceContext: Context, name: String): Boolean = refuse("moveDatabaseFrom")

    /** The database names asked for (by `getDatabasePath`, `openOrCreateDatabase` or `deleteDatabase`). */
    val databasesAsked: List<String> get() = synchronized(databases) { databases.toList() }
    /** Those opened through [openOrCreateDatabase] rather than by path. */
    val databasesOpenedDirectly: List<String> get() = synchronized(directlyOpened) { directlyOpened.toList() }

    /** The one database a model of this data may open: [Store]'s default name, under [root]. */
    val expectedDatabase: File get() = File(File(root, "databases"), STORE_DATABASE)

    /** [file] and SQLite's companions of it (journal, WAL, shared memory, wipe check). */
    fun databaseFiles(file: File): List<File> = listOf(file) + listOf("-journal", "-wal", "-shm", "-wipecheck").map { File(file.path + it) }

    companion object {
        /** [Store]'s default database name, the one [AppModel] opens. */
        const val STORE_DATABASE = "conversations.db"
    }

    /** This run's preference files in the app's preferences folder: none before the run, none after its release. */
    fun preferenceFilesPresent(): List<String> =
        File(target.dataDir, "shared_prefs").list()?.filter { it.startsWith(prefix) }.orEmpty()

    /** Each preferences file the model opened: a commit barrier for queued writes, then deleted, and checked gone. */
    fun deletePreferences() {
        val failures = mutableListOf<String>()
        preferences.toList().forEach { name ->
            val prefs = super.getSharedPreferences(prefix + name, Context.MODE_PRIVATE)
            if (!prefs.edit().commit()) failures += "$name: commit barrier answered false"
            if (!super.deleteSharedPreferences(prefix + name)) failures += "$name: delete answered false"
        }
        val left = preferenceFilesPresent()
        if (left.isNotEmpty()) failures += "still present: $left"
        check(failures.isEmpty()) { failures.joinToString("; ") }
    }
}
