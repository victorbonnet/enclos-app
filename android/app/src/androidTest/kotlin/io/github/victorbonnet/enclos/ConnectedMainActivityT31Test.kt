// OkHttp's platform hook, compared by identity before and after: internal to OkHttp, used by tests only.
@file:OptIn(okhttp3.internal.OkHttpInternalApi::class)

package io.github.victorbonnet.enclos

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.UiAutomation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.util.Xml
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import okhttp3.internal.platform.Platform
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.junit.runners.model.Statement
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * T31 (reports/t_5e2a2430 matrix, C12; docs/spec.md, Agents, Working only),
 * as a finite connected scenario on the real [MainActivity]: the Activity the
 * system launches, its own [AppModel] (the one `by viewModels()` made, read
 * back from the Activity's ViewModelStore, never a second one), its real
 * screens, connected through the production transport to two [FakeBridge]s
 * in this process through the current [ReplacementFixture] ([AppStores],
 * [BridgeScript]).
 *
 * Two synthetic hosts, named afresh each run: H1 lists `lab/lead`,
 * `lab/helper` and `work/lead`; H2 lists `lab/lead`. Four agents, three of
 * them labelled `lead`. H1's `lab/lead` and `work/lead` are set to work
 * (typing), each acknowledged by a sentinel the app received. Then, through
 * the platform's accessibility nodes ([UiAutomation], no UI library): the
 * Inbox filters chosen first (Unread only on, Archived conversations off),
 * read the total, turn Working only on, open H1's `lab/lead` from its row,
 * the system Back, search H1's `lab/lead`, its work ends (acknowledged), the
 * no-match line, Show all agents; the search and the Inbox filters chosen at
 * the start are as they were.
 *
 * What a failure means, by its first word:
 * - `SETUP`: the fixture, the target or the platform did not allow the run: no product result.
 * - `REFUSED`: the target is not empty: nothing was taken, nothing changed.
 * - `T31 FAIL`: a native observation contradicted the expected T31 behaviour.
 *
 * Evidence (PNG per labelled state, its accessibility hierarchy, and a
 * transcript with the process id, the Activity and model identities and
 * each state) goes to the target's external files,
 * `/sdcard/Android/data/io.github.victorbonnet.enclos/files/t31/<run>/`,
 * which `adb pull` reads. It holds synthetic names only: no key, no secret.
 *
 * Disposable emulator only: it refuses, read only and before anything is
 * taken, a target with any app store, device key, the Noise wrapping key, a
 * process hook a run sets, or push configured ([AppStores.occupancy]).
 */
@RunWith(AndroidJUnit4::class)
class ConnectedMainActivityT31Test {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val target: Context = instrumentation.targetContext

    /** The run the test started ([start]), concluded by [evidence]. */
    private var current: Run? = null

    /**
     * Concludes the test's run ([Run.conclude]) whatever stopped the test:
     * its outcome noted; an evidence write that failed fails the test,
     * carried in the test's own failure when there is one, never in its place.
     */
    @get:Rule
    val evidence = TestRule { base, _ ->
        object : Statement() {
            override fun evaluate() {
                val failed = runCatching { base.evaluate() }.exceptionOrNull()
                val run = current
                if (run != null) run.conclude(failed) else throwAll(failed, emptyList())
            }
        }
    }

    private fun start(name: String): Run = Run.start(target, name).also { current = it }

    // ---- the scenario ----------------------------------------------------------------------------

    @Test
    fun t31_connected_main_activity_working_only_route() {
        val run = start("t31")
        val nonce = run.nonce
        val h1 = "t31-1-$nonce"
        val h2 = "t31-2-$nonce"
        val c = Convs(nonce)
        val hooks = Hooks.now()
        run.note("pid ${Process.myPid()} hosts $h1 $h2 hook ${System.identityHashCode(hooks.platform)}")

        // Refused before anything is taken: read only.
        refuseOccupied(AppStores(target), run)

        val fixture = ReplacementFixture(AppStores(target), modelAllowed = true)
        val owner = ActivityOwner(fixture, run)
        val native = Native(instrumentation.uiAutomation, target.packageName, run)
        // The flags are restored after the owner's teardown, even when open() itself failed half way.
        withNative(native, run) { owner.around { scenario(fixture, owner, native, run, h1, h2, c) } }
        // Given back: no MainActivity, the model cleared and its Store closed, the hooks the original ones.
        assertTrue("SETUP: no AppModel was read back from the Activity", owner.modelSeen)
        assertGivenBack(owner, fixture, hooks, listOf(h1, h2), run, bridges = 2)
        assertTrue("SETUP: UiAutomation's flags not restored", native.restored())
    }

    private fun scenario(fixture: ReplacementFixture, owner: ActivityOwner, native: Native, run: Run, h1: String, h2: String, c: Convs) {
        run.note("scenario starts")
        fixture.acquire()
        val b1 = fixture.pair(
            h1,
            script(
                listOf("lab/lead" to listOf("typing"), "lab/helper" to listOf("typing"), "work/lead" to listOf("typing")),
                listOf(c.h1LabLead to "lab/lead", c.h1Helper to "lab/helper", c.h1WorkLead to "work/lead"),
                sentinelAgent = "lab/helper",
            ),
        )
        val b2 = fixture.pair(h2, script(listOf("lab/lead" to listOf("typing")), listOf(c.h2LabLead to "lab/lead"), sentinelAgent = "lab/lead"))
        fixture.beforeModel()
        // Registered before the Activity exists: whatever stops the launch, the owner finishes it.
        fixture.holdModel(owner::endActivity)

        val activity = owner.launch(instrumentation)
        val model = owner.model!!
        run.note("activity ${owner.activityId} model ${owner.modelId} pid ${Process.myPid()}")

        // ---- connected and synced, acknowledged by the sentinel each bridge sends after its sync
        val s1 = b1.nextSession() ?: setupFail("$h1's bridge authenticated no connection: ${b1.problems}")
        val s2 = b2.nextSession() ?: setupFail("$h2's bridge authenticated no connection: ${b2.problems}")
        awaitSentinel(model, "$h1/lab/helper", "sync-1")
        awaitSentinel(model, "$h2/lab/lead", "sync-1")
        setup(onMain { model.connected(h1) && model.connected(h2) }) { "not both connected: ${onMain { model.links.toMap() }}" }
        run.note("synced: sessions ${s1.number} ${s2.number}")

        // ---- the Inbox filters, chosen first: Unread only on, Archived conversations off
        native.waitNode("the Inbox's filters") { it.desc == "Conversation filters" && it.visible }
        native.capture("01-inbox-before-filters")
        native.click("the Inbox's filters") { it.desc == "Conversation filters" && it.clickable }
        native.click("Unread only") { "Unread only" in it.texts && it.checkable }
        native.waitNode("Unread only on") { "Unread only" in it.texts && it.checkable && it.checked }
        val archivedChosen = native.waitNode("Archived conversations off") { "Archived conversations" in it.texts && it.checkable }.checked
        assertFalse("T31 FAIL: Archived conversations on before the run chose it", archivedChosen)
        native.back("closes the filters menu")
        native.waitGone("the filters menu") { "Unread only" in it.texts && it.checkable }
        native.waitNode("the filters say Unread only") { it.desc == "Conversation filters" && it.state == "Unread only" }
        native.capture("02-inbox-unread-only-chosen")

        // ---- two positive work inputs on H1, acknowledged
        s1.send(message("typing", "conversation" to c.h1LabLead, "agent" to "lab/lead", "on" to true))
        s1.send(message("typing", "conversation" to c.h1WorkLead, "agent" to "work/lead", "on" to true))
        s1.sentinel("work-1")
        awaitSentinel(model, "$h1/lab/helper", "work-1")
        val atWork = working(model, h1, h2)
        setup(atWork == setOf("$h1/lab/lead", "$h1/work/lead")) { "the work sent did not show in the model: $atWork" }
        run.note("work acknowledged: $atWork")

        // ---- the agents view: its total, read from the screen
        native.click("the Agents view") { it.desc == "Agents" && it.clickable }
        val total = native.waitNode("the total") { it.desc?.endsWith(" total") == true && it.visible }
        assertEquals("T31 FAIL: the total read on the screen", "4 agents total", total.desc)
        val all = native.waitRows("all four agents", h1, h2) { it.size == 4 }
        assertEquals(
            "T31 FAIL: the agents listed",
            setOf(Row(h1, "lab", "lead"), Row(h1, "lab", "helper"), Row(h1, "work", "lead"), Row(h2, "lab", "lead")),
            all.toSet(),
        )
        assertEquals("T31 FAIL: rows labelled lead", 3, all.count { it.label == "lead" })
        val switchOff = native.waitNode("Working only") { "Working only" in it.texts && it.checkable }
        assertFalse("T31 FAIL: Working only on before it was chosen", switchOff.checked)
        native.capture("03-agents-all-total-4")

        // ---- Working only
        native.click("Working only") { "Working only" in it.texts && it.checkable }
        native.waitNode("Working only on") { "Working only" in it.texts && it.checkable && it.checked }
        val workingRows = native.waitRows("the agents at work", h1, h2) { it.size == 2 }
        assertEquals("T31 FAIL: Working only rows", setOf(Row(h1, "lab", "lead"), Row(h1, "work", "lead")), workingRows.toSet())
        assertEquals("T31 FAIL: the total under Working only", "4 agents total", native.waitNode("the total") { it.desc?.endsWith(" total") == true }.desc)
        native.capture("04-working-only-on")

        // ---- open H1's lab/lead from its own row
        native.clickRow(Row(h1, "lab", "lead"), h1, h2)
        native.waitNode("H1 lab/lead's page") { it.text == "$h1/lab/lead" && it.visible }
        native.waitGone("the agents view") { "Working only" in it.texts && it.checkable }
        assertTrue("T31 FAIL: the agent page has no Back", native.nodes().any { it.visible && it.clickable && "Back" in it.texts })
        assertFalse("T31 FAIL: another lead's page", native.nodes().any { it.text == "$h1/work/lead" || it.text == "$h2/lab/lead" })
        native.capture("05-agent-page-h1-lab-lead")

        // ---- the system Back: the agents view, Working only kept
        native.back("from the agent's page")
        native.waitNode("Working only, still on") { "Working only" in it.texts && it.checkable && it.checked }
        val back = native.waitRows("the agents at work after Back", h1, h2) { it.size == 2 }
        assertEquals("T31 FAIL: rows after Back", setOf(Row(h1, "lab", "lead"), Row(h1, "work", "lead")), back.toSet())
        native.capture("06-back-working-only-kept")

        // ---- a search for H1's lab/lead
        val query = "$h1/lab/lead"
        // The field's description is on the editable node or a child of it: read among its descendants' words.
        native.setText("the agents search", query) { it.editable && "Search sandboxes and agents" in it.texts }
        native.waitNode("the search holds the query") { it.editable && it.text == query }
        val found = native.waitRows("the search's rows", h1, h2) { it.size == 1 }
        assertEquals("T31 FAIL: the search's row", listOf(Row(h1, "lab", "lead")), found)
        native.capture("07-query-h1-lab-lead-working")

        // ---- H1's lab/lead stops: acknowledged, then the no-match line
        s1.send(message("typing", "conversation" to c.h1LabLead, "agent" to "lab/lead", "on" to false))
        s1.sentinel("idle-1")
        awaitSentinel(model, "$h1/lab/helper", "idle-1")
        val idle = working(model, h1, h2)
        setup(idle == setOf("$h1/work/lead")) { "the end of lab/lead's work did not show in the model: $idle" }
        native.waitNode("the no-match line") { it.text == "No working agents match your search" && it.visible }
        native.waitRows("no row", h1, h2) { it.isEmpty() }
        native.waitNode("Working only, still on") { "Working only" in it.texts && it.checkable && it.checked }
        native.capture("08-idle-no-working-match")

        // ---- Show all agents: Working only off, the search kept
        native.click("Show all agents") { "Show all agents" in it.texts && it.clickable }
        native.waitNode("Working only off") { "Working only" in it.texts && it.checkable && !it.checked }
        native.waitNode("the search, kept") { it.editable && it.text == query }
        val shown = native.waitRows("the search's rows, all agents", h1, h2) { it.size == 1 }
        assertEquals("T31 FAIL: Show all's rows", listOf(Row(h1, "lab", "lead")), shown)
        assertEquals("T31 FAIL: the total after Show all", "4 agents total", native.waitNode("the total") { it.desc?.endsWith(" total") == true }.desc)
        native.capture("09-show-all-query-kept")

        // ---- the Inbox: its filters as chosen
        native.click("the Conversations view") { it.desc == "Conversations" && it.clickable }
        native.waitNode("the filters still say Unread only") { it.desc == "Conversation filters" && it.state == "Unread only" }
        native.click("the Inbox's filters") { it.desc == "Conversation filters" && it.clickable }
        native.waitNode("Unread only, still on") { "Unread only" in it.texts && it.checkable && it.checked }
        native.waitNode("Archived conversations, still off") { "Archived conversations" in it.texts && it.checkable && !it.checked }
        native.capture("10-inbox-filters-kept")
        native.back("closes the filters menu")
        native.waitGone("the filters menu") { "Unread only" in it.texts && it.checkable }

        // ---- the same process, Activity and model throughout
        assertSame("T31 FAIL: the Activity changed", activity, owner.resumed())
        assertSame("T31 FAIL: the Activity's model changed", model, owner.activityModel(activity))
        run.note("same pid ${Process.myPid()}, activity ${owner.activityId}, model ${owner.modelId}")
    }

    /**
     * Runs [body] with [native] open, then restores its flags whatever
     * stopped it (open() itself half way included), after the body's own
     * teardown and independent of it and of the evidence. The body's failure
     * is thrown, the restoration's and [run]'s failed writes carried in it,
     * or the restoration's alone, the failed writes in it ([Run.raise]).
     */
    private fun withNative(native: Native, run: Run, body: () -> Unit) {
        val failed = runCatching {
            native.open()
            body()
        }.exceptionOrNull()
        val notRestored = runCatching { native.close() }.exceptionOrNull()
        run.raise(failed, listOfNotNull(notRestored))
    }

    /**
     * What one bridge says, as T31 scripted it: no host capability, [roster]'s
     * agents (each `hermes`, with its capabilities), and on `sync` one home
     * conversation per entry of [conversations], before `synced` and the
     * sentinel for [sentinelAgent].
     */
    private fun script(roster: List<Pair<String, List<String>>>, conversations: List<Pair<String, String>>, sentinelAgent: String) = BridgeScript(
        capabilities = emptyList(),
        agents = roster.map { (agent, capabilities) -> JSONObject().put("agent", agent).put("runtime", "hermes").put("capabilities", JSONArray(capabilities)) },
        sync = conversations.map { (id, agent) -> message("conversation", "conversation" to id, "agent" to agent, "home" to true, "revision" to 1) },
        sentinelAgent = sentinelAgent,
    )

    /** The agents of the run's hosts the model shows at work. */
    private fun working(model: AppModel, h1: String, h2: String): Set<String> =
        onMain { model.agents.filter { it.host in setOf(h1, h2) }.filter(model::showsWorking).mapTo(HashSet()) { it.address } }

    // ---- the owner's own controls ----------------------------------------------------------------

    /**
     * An occupied target (a synthetic paired host, in an isolated copy beside
     * the app's own data) is refused before anything is taken, by this test's
     * check and by the fixture: its bytes, the app's own, the device keys,
     * the wrapping key and the hooks as before; the fixture owns nothing.
     */
    @Test
    fun an_occupied_target_is_refused_before_anything_is_taken() {
        val run = start("t31-refusal")
        refuseOccupied(AppStores(target), run)
        val stores = AppStores(target, "t31-refusal-${run.nonce}-")
        val prefs = stores.preferenceFiles(stores.prefix + "hosts")
        setup(prefs.none(File::exists)) { "${prefs.first().name} exists already: not this check's" }
        // Found absent: from here, its own to remove, and only it.
        val failed = runCatching {
            val stored = Host(
                name = "occupied-${run.nonce}", url = "https://example.invalid", bridgeKey = ByteArray(32), deviceId = "d-occupied",
                noiseKeyWrapped = ByteArray(44), keyAlias = "${DEVICE_KEY_PREFIX}occupied-${run.nonce}", pushKeyWrapped = ByteArray(44),
            )
            setup(target.getSharedPreferences(stores.prefix + "hosts", Context.MODE_PRIVATE).edit().putString("hosts", encodeHosts(listOf(stored))).commit()) {
                "the synthetic paired host not written"
            }
            val reasons = stores.occupancy()
            assertTrue("the paired host not named in $reasons", reasons.any { it.startsWith("store present") && it.endsWith("${stores.prefix}hosts.xml") })
            val refused = runCatching { refuseOccupied(stores, run) }.exceptionOrNull()
            assertTrue("not refused: $refused", refused is AssertionError && refused.message.orEmpty().startsWith("REFUSED"))
            // The fixture refuses it too, and owns nothing.
            assertRefused(stores, run, "a paired host")
        }.exceptionOrNull()
        attemptAll(failed, listOf {
            val answered = target.deleteSharedPreferences(stores.prefix + "hosts")
            setup(prefs.none(File::exists)) { "the check's own preferences not removed: answered $answered" }
        })
    }

    /** A device key no paired host names (AppModel's sweep would delete it) is refused too, the key kept. */
    @Test
    fun an_unpaired_device_key_is_refused_and_kept() {
        val run = start("t31-key-refusal")
        refuseOccupied(AppStores(target), run)
        val alias = "${DEVICE_KEY_PREFIX}t31-occupied-${run.nonce}"
        // Only a key this check made is its own to delete: not one found under the alias before.
        var ownsKey = false
        val failed = runCatching {
            setup(!AppStores.keyStore().containsAlias(alias)) { "$alias exists already: not this check's" }
            ownsKey = true
            Keys.newDeviceKey(alias)
            val reasons = AppStores(target).occupancy()
            assertTrue("the device key not named in $reasons", reasons.any { it.contains(alias) })
            val refused = runCatching { refuseOccupied(AppStores(target), run) }.exceptionOrNull()
            assertTrue("not refused: $refused", refused is AssertionError && refused.message.orEmpty().startsWith("REFUSED"))
            assertRefused(AppStores(target), run, "an unpaired device key")
            assertTrue("the key was not kept", AppStores.keyStore().containsAlias(alias))
        }.exceptionOrNull()
        attemptAll(failed, listOf { if (ownsKey) AppStores.keyStore().run { if (containsAlias(alias)) deleteEntry(alias) } })
        assertFalse("the check's own key was not deleted", AppStores.keyStore().containsAlias(alias))
    }

    /**
     * A setup stopped half way (a failure at H2's bridge, after H1 was
     * paired): the owner gives back what was made, only that; the failure is
     * the one thrown; the hooks are the original ones.
     */
    @Test
    fun a_partial_acquisition_is_given_back() {
        val run = start("t31-partial")
        val hooks = Hooks.now()
        refuseOccupied(AppStores(target), run)
        val h1 = "t31-p1-${run.nonce}"
        val h2 = "t31-p2-${run.nonce}"
        val fixture = ReplacementFixture(AppStores(target), modelAllowed = true)
        fixture.beforeStep = { if (it == "bridge $h2") throw Injected(it) }
        val owner = ActivityOwner(fixture, run)
        val thrown = runCatching {
            owner.around {
                fixture.acquire()
                fixture.pair(h1, script(listOf("lab/lead" to listOf("typing")), listOf("c-p1-${run.nonce}" to "lab/lead"), "lab/lead"))
                fixture.pair(h2, script(listOf("lab/lead" to listOf("typing")), listOf("c-p2-${run.nonce}" to "lab/lead"), "lab/lead"))
            }
        }.exceptionOrNull()
        assertTrue("not the injected failure: $thrown", thrown is Injected)
        assertEquals("teardown failures carried: ${thrown!!.suppressed.toList()}", 0, thrown.suppressed.size)
        assertEquals("hosts left", emptyList<String>(), pairedHostNames())
        assertGivenBack(owner, fixture, hooks, listOf(h1, h2), run, bridges = 1)
    }

    /**
     * A check failing while the Activity runs connected: the owner finishes
     * the Activity, waits for its destruction, its model's clearing and its
     * Store's close, then gives the rest back; the check's own failure is
     * thrown as it is.
     */
    @Test
    fun an_assertion_failure_with_the_activity_running_is_given_back() {
        val run = start("t31-assertion")
        val hooks = Hooks.now()
        refuseOccupied(AppStores(target), run)
        val h1 = "t31-f1-${run.nonce}"
        val fixture = ReplacementFixture(AppStores(target), modelAllowed = true)
        val owner = ActivityOwner(fixture, run)
        val thrown = runCatching {
            owner.around {
                fixture.acquire()
                val b = fixture.pair(h1, script(listOf("lab/lead" to listOf("typing")), listOf("c-f1-${run.nonce}" to "lab/lead"), "lab/lead"))
                fixture.beforeModel()
                fixture.holdModel(owner::endActivity)
                owner.launch(instrumentation)
                setup(b.nextSession() != null) { "no connection: ${b.problems}" }
                awaitSentinel(owner.model!!, "$h1/lab/lead", "sync-1")
                throw AssertionError("deliberate failure while connected")
            }
        }.exceptionOrNull()
        assertEquals("deliberate failure while connected", thrown?.message)
        assertEquals("teardown failures carried: ${thrown?.suppressed?.toList()}", 0, thrown!!.suppressed.size)
        assertTrue("the model was not seen", owner.modelSeen)
        assertGivenBack(owner, fixture, hooks, listOf(h1), run, bridges = 1)
    }

    /**
     * The Activity not ended at the first release (its model step failing,
     * injected once, before the Activity is finished): the bridges are still
     * closed and the hook restored, but the hosts, keys and stores the
     * running model may use stay held, untouched; the owner's retry ends the
     * Activity first (its model cleared, its Store closed), then gives them
     * back. The check's own failure is thrown, the model's carried in it.
     */
    @Test
    fun storage_and_keys_wait_until_the_model_is_gone() {
        val run = start("t31-model-held")
        val hooks = Hooks.now()
        refuseOccupied(AppStores(target), run)
        val h1 = "t31-m1-${run.nonce}"
        val fixture = ReplacementFixture(AppStores(target), modelAllowed = true)
        val owner = ActivityOwner(fixture, run)
        val attempts = mutableListOf<String>()
        // What was still there when the first release reached the platform hook, its last step.
        var whileHeld: Triple<Boolean, Boolean, Int>? = null
        var failures = 1
        fixture.beforeCleanup = { label ->
            attempts += label
            if (label == "platform" && whileHeld == null) {
                whileHeld = Triple(h1 in pairedHostNames(), AppStores.keyStore().containsAlias(ReplacementFixture.aliasOf(h1)), owner.liveActivities().size)
            }
            if (label == "model" && failures-- > 0) throw Injected(label)
        }
        val thrown = runCatching {
            owner.around {
                fixture.acquire()
                val b = fixture.pair(h1, script(listOf("lab/lead" to listOf("typing")), listOf("c-m1-${run.nonce}" to "lab/lead"), "lab/lead"))
                fixture.beforeModel()
                fixture.holdModel(owner::endActivity)
                owner.launch(instrumentation)
                setup(b.nextSession() != null) { "no connection: ${b.problems}" }
                awaitSentinel(owner.model!!, "$h1/lab/lead", "sync-1")
                throw AssertionError("deliberate failure while connected")
            }
        }.exceptionOrNull()
        run.note("cleanup attempts: $attempts; while held: $whileHeld")
        assertEquals("deliberate failure while connected", thrown?.message)
        val carried = thrown!!.suppressed.toList()
        assertTrue("the model's failure not carried: $carried", carried.any { it is Injected })
        val models = attempts.indices.filter { attempts[it] == "model" }
        assertEquals("model steps attempted: $attempts", 2, models.size)
        val first = attempts.subList(0, models[1])
        assertTrue("the bridge not closed while the model was held: $attempts", "bridge $h1" in first)
        assertTrue("the hook not restored while the model was held: $attempts", "platform" in first)
        assertTrue(
            "storage released while the model was held: $attempts",
            first.none { it.startsWith("host ") || it.startsWith("key ") || it.startsWith("database ") || it.startsWith("preferences ") || it.startsWith("cache ") },
        )
        assertEquals("while held: host stored, key kept, Activity alive", Triple(true, true, 1), whileHeld)
        assertTrue("storage not released after the model ended: $attempts", attempts.subList(models[1], attempts.size).any { it.startsWith("host ") })
        assertTrue("the model was not seen", owner.modelSeen)
        assertGivenBack(owner, fixture, hooks, listOf(h1), run, bridges = 1)
    }

    /**
     * A cleanup failing (injected once, at H1's bridge): every other cleanup
     * the fixture's fences allow still runs and the hook is restored; the
     * failure is carried, suppressed, in the check's own; the owner's retry
     * gives the bridge, then what it kept held, back.
     */
    @Test
    fun a_failed_cleanup_is_retained_and_retried() {
        val run = start("t31-cleanup")
        val hooks = Hooks.now()
        refuseOccupied(AppStores(target), run)
        val h1 = "t31-c1-${run.nonce}"
        val fixture = ReplacementFixture(AppStores(target), modelAllowed = true)
        var failures = 1
        fixture.beforeCleanup = { if (it == "bridge $h1" && failures-- > 0) throw Injected(it) }
        val owner = ActivityOwner(fixture, run)
        val thrown = runCatching {
            owner.around {
                fixture.acquire()
                fixture.pair(h1, script(listOf("lab/lead" to listOf("typing")), listOf("c-c1-${run.nonce}" to "lab/lead"), "lab/lead"))
                throw AssertionError("deliberate failure before the launch")
            }
        }.exceptionOrNull()
        assertEquals("deliberate failure before the launch", thrown?.message)
        val carried = thrown!!.suppressed.toList()
        assertTrue("the cleanup failure not carried: $carried", carried.any { it is Injected })
        assertGivenBack(owner, fixture, hooks, listOf(h1), run, bridges = 1)
    }

    // ---- the pieces ------------------------------------------------------------------------------

    private class Injected(at: String) : RuntimeException("injected failure at $at")

    /** What the refusing factory throws: the Activity's ViewModelStore holds no AppModel. */
    private class NoModel : IllegalStateException("the Activity's ViewModelStore holds no AppModel")

    /** The process hooks a run sets, by identity. */
    private class Hooks(val platform: Platform, val push: Any?) {
        companion object {
            fun now() = Hooks(Platform.get(), PushTokens.changed)
        }
    }

    /** Each host's conversations, named afresh for the run. */
    private class Convs(nonce: String) {
        val h1LabLead = "c-$nonce-1-lab-lead"
        val h1Helper = "c-$nonce-1-lab-helper"
        val h1WorkLead = "c-$nonce-1-work-lead"
        val h2LabLead = "c-$nonce-2-lab-lead"
    }

    /** An agent row as the screen shows it: its host and sandbox headings above it, its label. */
    data class Row(val host: String, val sandbox: String, val label: String)

    /**
     * Owns the Activity and the fixture: [around] runs a check, then gives
     * back everything whatever stopped it, the Activity first (finished,
     * destroyed, its model cleared, its writers drained, the model's Store
     * closed) through the fixture's model step, then the rest
     * ([ReplacementFixture.release]). A cleanup that failed is tried once
     * more; what still fails stays held and is thrown, carried in the check's
     * own failure when there is one. A note never throws ([Run.note]).
     */
    private inner class ActivityOwner(private val fixture: ReplacementFixture, private val run: Run) {
        /** The Activity's model, read back, never made. */
        var model: AppModel? = null
            private set
        /** The model's own Store, read back with it ([storeOf]): closed by the model step once its writers drained. */
        private var store: Store? = null
        var activityId = "none"
            private set
        var modelId = "none"
            private set
        private var cleared: CountDownLatch? = null
        /** Whether a model was read back from an Activity: its clear and its Store's close must then be proved. */
        val modelSeen: Boolean get() = model != null
        val modelCleared: Boolean get() = cleared?.count == 0L
        /** Whether the model step closed the model's Store, its connection to the database. */
        var storeClosed = false
            private set

        /** From just before startActivitySync: an Activity, and a model, may exist from then on. */
        private var launchAttempted = false
        private var launchReturned = false

        /** Why the model's end cannot be proved, once known: sticky, so the model step, and the storage behind it, stays held. */
        private var unprovable: String? = null

        /** Every bridge the fixture made, kept for the checks after teardown (the fixture forgets those it closed). */
        var bridgesMade: List<FakeBridge> = emptyList()
            private set

        /**
         * Runs [check], then [finish] whatever stopped it. Throws the check's
         * failure, the teardown's and the run's failed writes carried in it,
         * or the teardown's, the failed writes in it ([Run.raise]).
         */
        fun around(check: () -> Unit) {
            val failed = runCatching(check).exceptionOrNull()
            failed?.let { run.note("check failed: $it") }
            // Before any release: the fixture holds every bridge it made until it closed it.
            bridgesMade = fixture.bridges.toList()
            val teardown = finish()
            teardown?.let { run.note("teardown failed: $it") }
            if (failed != null || teardown != null) run.raise(failed, listOfNotNull(teardown))
        }

        /** Releases, once more if anything is still held; null when all was given back at the first attempt; else the first failure, the retry's in it. */
        private fun finish(): Throwable? {
            val first = runCatching { fixture.release() }.exceptionOrNull() ?: return null
            run.note("not all given back: $first; held ${fixture.held}; retried")
            val second = runCatching { fixture.release() }.exceptionOrNull()
            run.note(if (fixture.held.isEmpty()) "given back on retry: ${fixture.released}" else "still held after the retry: ${fixture.held}")
            return carrying(first, listOfNotNull(second))
        }

        /** Launches MainActivity as the system does, and reads back the model it made (never makes one). */
        fun launch(instrumentation: android.app.Instrumentation): MainActivity {
            val intent = Intent(target, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            baseline = Thread.getAllStackTraces().keys
            launchAttempted = true
            val activity = instrumentation.startActivitySync(intent) as MainActivity
            launchReturned = true
            observePool()
            activityId = "${activity.javaClass.simpleName}@${Integer.toHexString(System.identityHashCode(activity))}"
            readBack(activity)
            setup(model != null) { "the Activity had no AppModel; none is made by the test" }
            return activity
        }

        /** The Activity's own AppModel, from its ViewModelStore; a factory that refuses ([NoModel]) proves none is made here. */
        fun activityModel(activity: MainActivity): AppModel = onMain {
            val refuse = object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = throw NoModel()
            }
            ViewModelProvider(activity.viewModelStore, refuse, activity.defaultViewModelCreationExtras)[AppModel::class.java]
        }

        /**
         * Reads back [activity]'s model (never makes one), reads its Store
         * ([storeOf]) and registers its clear latch, before it is kept. The
         * one already kept is done; a second one beside it is ambiguous, and
         * throws. None in a finishing Activity's store, with none kept, may be
         * one cleared already, unseen: sticky, unprovable.
         */
        private fun readBack(activity: MainActivity) {
            val m = try {
                activityModel(activity)
            } catch (_: NoModel) {
                if (activity.isFinishing && model == null) {
                    unprovable = "a finishing Activity's store held no AppModel, and none was read before: whether one was made, and is gone, is unknown"
                }
                return
            }
            if (model === m) return
            check(model == null) { "a second AppModel ($m) beside the one read back: which one writes is ambiguous" }
            val s = storeOf(m)
            val latch = CountDownLatch(1)
            onMain { m.addCloseable(AutoCloseable { latch.countDown() }) }
            cleared = latch
            store = s
            model = m
            modelId = "AppModel@${Integer.toHexString(System.identityHashCode(m))}"
        }

        /**
         * [m]'s own Store: AppModel's private `store` field, read only (never
         * set), test-only, the exact field of exactly [Store]'s type. Its
         * field missing, of another type, unreadable or holding no Store, it
         * throws: the model is not kept, and the step stays held.
         */
        private fun storeOf(m: AppModel): Store {
            val held = try {
                val field = AppModel::class.java.getDeclaredField("store")
                check(field.type == Store::class.java) { "AppModel.store is a ${field.type.name}, not a Store" }
                field.isAccessible = true
                field.get(m)
            } catch (e: Exception) {
                throw IllegalStateException("the model's Store could not be read back: its close cannot be proved", e)
            }
            return held as? Store ?: throw IllegalStateException("AppModel.store holds no Store: its close cannot be proved")
        }

        fun resumed(): Activity? = onMain { ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull { it is MainActivity } }

        fun liveActivities(): List<Activity> = onMain {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            Stage.values().filter { it != Stage.DESTROYED }.flatMap { monitor.getActivitiesInStage(it) }.filter { it is MainActivity }
        }

        /**
         * The fixture's model step: each live MainActivity's model read back
         * before that Activity is finished; every one destroyed; the model
         * cleared, no model's push-token listener left, the writers drained
         * (whenever a launch was attempted), then the model's Store closed
         * ([closeStore]). Throws when any of it is not proved: the step, and
         * the storage behind it, stays held.
         */
        fun endActivity() {
            unprovable?.let { throw IllegalStateException(it) }
            if (launchAttempted && !launchReturned && model == null && liveActivities().isEmpty()) {
                unprovable = "the launch threw before its Activity's model was read back, and no Activity is live: whether a model was made, and is gone, is unknown"
            }
            val until = SystemClock.uptimeMillis() + 20_000
            while (true) {
                val live = liveActivities()
                if (live.isEmpty()) break
                if (SystemClock.uptimeMillis() >= until) throw IllegalStateException("activities not destroyed within 20 s: $live")
                run.note("ending activities $live")
                // Read back before it is finished: a model is never let go unseen.
                live.forEach { readBack(it as MainActivity) }
                observePool()
                onMain { live.filterNot(Activity::isFinishing).forEach(Activity::finish) }
                SystemClock.sleep(50)
            }
            unprovable?.let { throw IllegalStateException(it) }
            cleared?.let { latch ->
                if (!latch.await(20, TimeUnit.SECONDS)) throw IllegalStateException("the Activity's AppModel was not cleared within 20 s")
            }
            // A model's init sets it, its onCleared resets it: one still set is a model still live, read back or not.
            if (PushTokens.changed != null) throw IllegalStateException("an AppModel's push-token listener is still set: a model is live in this process")
            // Main idle: ViewModel.clear() ran onCleared, which shut the executors down, after the closeable's latch.
            instrumentation.waitForIdleSync()
            if (launchAttempted) awaitPoolThreads()
            closeStore()
            run.note("activity destroyed, model cleared=$modelCleared, store closed=$storeClosed, new pool threads ended: ${poolSeen.map { it.name }}")
            poolSeen.clear()
        }

        /**
         * Closes the model's Store only once the model is cleared and its
         * writers drained: the fixture's database step comes after this step,
         * never a database deleted under an open connection. A close that
         * fails throws; the step, and the storage behind it, stays held. No
         * model read back: no Store to close.
         */
        private fun closeStore() {
            if (model == null || storeClosed) return
            val s = store ?: throw IllegalStateException("the model's Store was not read back: its close cannot be proved")
            try {
                s.close()
            } catch (t: Throwable) {
                throw IllegalStateException("the model's Store not closed: its connection may still be open", t)
            }
            storeClosed = true
        }

        /** Live threads before [launch]: never waited on. */
        private var baseline: Set<Thread> = emptySet()

        /** The default thread factory's names (`Executors.defaultThreadFactory`). */
        private val poolName = Regex("pool-\\d+-thread-\\d+")

        /** Every new pool thread observed since [launch], kept by identity (a name can be reused). */
        private val poolSeen = mutableSetOf<Thread>()

        private fun observePool() {
            poolSeen += Thread.getAllStackTraces().keys.filter { it !in baseline && poolName.matches(it.name) }
        }

        /**
         * The cleared model's queued work ended: every default-factory thread
         * (`pool-N-thread-M`) new since [launch] is joined, never interrupted,
         * until none is live; one live after 20 s (the model's or not:
         * ambiguous) throws, and the stores stay held.
         */
        private fun awaitPoolThreads() {
            val until = SystemClock.uptimeMillis() + 20_000
            while (true) {
                observePool()
                val live = poolSeen.filter(Thread::isAlive)
                if (live.isEmpty()) return
                val left = until - SystemClock.uptimeMillis()
                if (left <= 0) throw IllegalStateException("new pool thread(s) still live 20 s after the model was cleared: ${live.map { it.name }}")
                live.first().join(left)
            }
        }
    }

    // ---- native input and observation ------------------------------------------------------------

    /**
     * A node as the platform's accessibility API reports it. Compose reports
     * its unmerged tree, a control's words often on its children: [texts] are
     * its own text and description, then its descendants', in order.
     */
    data class Node(
        val text: String?, val desc: String?, val state: String?, val className: String?,
        val checkable: Boolean, val checked: Boolean, val clickable: Boolean, val heading: Boolean, val editable: Boolean,
        val visible: Boolean, val clickLabel: String?, val bounds: Rect, val depth: Int, val window: Int, val texts: List<String>,
    )

    /**
     * The app's screens through [UiAutomation]: the accessibility nodes of
     * every window of the app (its dropdown menus are windows of their own),
     * clicks and text by node actions, Back by the system's global action.
     */
    private inner class Native(private val ui: UiAutomation, private val pkg: String, private val run: Run) {
        private var shot = 0
        private var flagsBefore: Int? = null
        private var restoring = false

        /** Asks for every window's nodes (the menus' too), for this UiAutomation connection only; [close] restores the flags. */
        fun open() {
            val info = ui.serviceInfo
            flagsBefore = info.flags
            // Owed from here, before the change: a set that throws half way is still undone by close().
            restoring = true
            info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            ui.serviceInfo = info
        }

        /**
         * Restores the flags, tried twice. Restored by either try, they are
         * no longer owed. A failed first try is never hidden: its failure is
         * thrown even when the retry restored them, the retry's carried in it.
         */
        fun close() {
            if (!restoring) return
            val flags = flagsBefore ?: return
            val first = restore(flags)
            if (first == null) {
                restoring = false
                run.note("UiAutomation flags restored: $flags")
                return
            }
            run.note("UiAutomation flags not restored: $first; retried")
            val second = restore(flags)
            if (second == null) restoring = false
            run.note(if (second == null) "UiAutomation flags restored on retry: $flags; the first failure is still thrown" else "UiAutomation flags still owed: $second")
            throw carrying(first, listOfNotNull(second))
        }

        private fun restore(flags: Int): Throwable? = runCatching { ui.serviceInfo = ui.serviceInfo.also { it.flags = flags } }.exceptionOrNull()

        /** Whether the connection's flags are as before [open]. */
        fun restored(): Boolean = !restoring && flagsBefore.let { it == null || ui.serviceInfo.flags == it }

        /** Compose leaves stale nodes in the connection's cache: each read starts from it emptied (API 34+), or nodes refreshed one by one. */
        private fun freshen() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !ui.clearCache()) run.note("UiAutomation.clearCache answered false")
        }

        private fun current(n: AccessibilityNodeInfo): AccessibilityNodeInfo? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE || n.refresh()) n else null

        private fun roots(): List<Pair<Int, AccessibilityNodeInfo>> {
            freshen()
            val fromWindows = ui.windows.mapNotNull { w -> w.root?.let(::current)?.takeIf { it.packageName?.toString() == pkg }?.let { w.id to it } }
            return fromWindows.ifEmpty { listOfNotNull(ui.rootInActiveWindow?.let(::current)?.takeIf { it.packageName?.toString() == pkg }?.let { it.windowId to it }) }
        }

        /** Every node of the app's windows, each after its descendants (so its [Node.texts] are known). */
        private fun walk(visit: (AccessibilityNodeInfo, Node) -> Unit) {
            roots().forEach { (window, root) ->
                fun go(n: AccessibilityNodeInfo, depth: Int): List<String> {
                    val own = listOfNotNull(n.text?.toString(), n.contentDescription?.toString())
                    val below = (0 until n.childCount).mapNotNull { n.getChild(it)?.let(::current) }.flatMap { go(it, depth + 1) }
                    visit(n, read(n, depth, window, own + below))
                    return own + below
                }
                go(root, 0)
            }
        }

        /** Top to bottom on the screen; an outer node before the inner one at the same top. */
        private val order = compareBy<Node>({ it.bounds.top }, { it.depth })

        // isChecked: deprecated from API 36 for a tri-state; the boolean is still set, and is all API 28 has.
        @Suppress("DEPRECATION")
        private fun read(n: AccessibilityNodeInfo, depth: Int, window: Int, texts: List<String>): Node = Node(
            text = n.text?.toString(),
            desc = n.contentDescription?.toString(),
            state = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) n.stateDescription?.toString() else null,
            className = n.className?.toString(),
            checkable = n.isCheckable, checked = n.isChecked, clickable = n.isClickable, heading = n.isHeading, editable = n.isEditable,
            visible = n.isVisibleToUser,
            clickLabel = n.actionList.firstOrNull { it.id == AccessibilityNodeInfo.ACTION_CLICK }?.label?.toString(),
            bounds = Rect().also(n::getBoundsInScreen), depth = depth, window = window, texts = texts,
        )

        fun nodes(): List<Node> = mutableListOf<Node>().also { list -> walk { _, node -> list += node } }.sortedWith(order)

        private fun live(match: (Node) -> Boolean): AccessibilityNodeInfo? {
            var found: AccessibilityNodeInfo? = null
            walk { info, node -> if (found == null && node.visible && match(node)) found = info }
            return found
        }

        fun waitNode(what: String, seconds: Long = 20, match: (Node) -> Boolean): Node = poll(what, seconds) { nodes().firstOrNull(match) }

        fun waitGone(what: String, seconds: Long = 20, match: (Node) -> Boolean) {
            poll("$what gone", seconds) { if (nodes().none { it.visible && match(it) }) Unit else null }
        }

        fun click(what: String, match: (Node) -> Boolean) {
            val acted = poll("$what to click", 20) { live(match)?.performAction(AccessibilityNodeInfo.ACTION_CLICK)?.takeIf { it } }
            run.note("clicked $what: $acted")
        }

        fun setText(what: String, value: String, match: (Node) -> Boolean) {
            val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
            poll("$what to take the text", 20) { live(match)?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)?.takeIf { it } }
            run.note("typed into $what: $value")
        }

        fun back(why: String) {
            setup(ui.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)) { "the system Back was refused ($why)" }
            run.note("system Back: $why")
        }

        /**
         * Each agent row on the screen with its live node, scoped top to
         * bottom: a host heading (a heading whose state is Shown or Folded)
         * naming one of [hosts] starts a host; a sandbox heading (a heading
         * clicked to `Open <sandbox>`) a sandbox; a row is a click target,
         * not a heading, labelled `Open <label>` with that label among its
         * words (which leaves out `Host details →`, labelled `Open <host>`).
         */
        private fun scoped(hosts: Array<out String>): List<Pair<Row, AccessibilityNodeInfo>> {
            val shown = mutableListOf<Pair<AccessibilityNodeInfo, Node>>()
            walk { info, node -> if (node.visible) shown += info to node }
            var host: String? = null
            var sandbox: String? = null
            val rows = mutableListOf<Pair<Row, AccessibilityNodeInfo>>()
            shown.sortedWith(compareBy(order) { it.second }).forEach { (info, n) ->
                val label = n.clickLabel?.takeIf { it.startsWith("Open ") }?.removePrefix("Open ")
                when {
                    n.heading && (n.state == "Shown" || n.state == "Folded") -> {
                        host = hosts.firstOrNull { h -> n.texts.any { it.contains(h) } } ?: "unknown host ${n.texts}"
                        sandbox = null
                    }
                    n.heading && label != null -> sandbox = label
                    !n.heading && n.clickable && label != null && label in n.texts -> rows += Row(host ?: "no host", sandbox ?: "no sandbox", label) to info
                }
            }
            return rows
        }

        /** The agent rows shown, each scoped by the host and sandbox headings above it ([scoped]). */
        fun rows(vararg hosts: String): List<Row> = scoped(hosts).map { it.first }

        fun waitRows(what: String, vararg hosts: String, done: (List<Row>) -> Boolean): List<Row> =
            poll(what, 20) { rows(*hosts).takeIf(done) }.also { run.note("$what: $it") }

        /** Clicks the row scoped as [row]: its own host's and sandbox's, not another row with its label. */
        fun clickRow(row: Row, vararg hosts: String) {
            val acted = poll("the row of $row", 20) {
                val matching = scoped(hosts).filter { it.first == row }
                if (matching.size > 1) throw AssertionError("T31 FAIL: ${matching.size} rows scoped as $row")
                matching.singleOrNull()?.second?.performAction(AccessibilityNodeInfo.ACTION_CLICK)?.takeIf { it }
            }
            run.note("opened $row: $acted")
        }

        /** The screen as a PNG and its hierarchy, labelled with the state, numbered in order. */
        fun capture(state: String) {
            instrumentation.waitForIdleSync()
            val label = "%02d-%s".format(++shot, state.replace(Regex("[^A-Za-z0-9-]"), "-"))
            // Required evidence: a state with no PNG is a failure, never a silent pass.
            val png = File(run.dir, "$label.png")
            val bitmap = ui.takeScreenshot() ?: setupFail("required evidence missing: no screenshot for $label")
            val written = png.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            setup(written && png.length() > 0) { "required evidence missing: $label.png not written" }
            File(run.dir, "$label-hierarchy.txt").writeText(
                nodes().joinToString("\n") { n ->
                    "  ".repeat(n.depth) + listOfNotNull(
                        n.className, n.text?.let { "text=\"$it\"" }, n.desc?.let { "desc=\"$it\"" }, n.state?.let { "state=\"$it\"" },
                        if (n.checkable) "checked=${n.checked}" else null, if (n.clickable) "click=\"${n.clickLabel}\"" else null,
                        if (n.heading) "heading" else null, if (n.editable) "editable" else null, if (!n.visible) "hidden" else null,
                        "w${n.window}", n.bounds.toShortString(),
                    ).joinToString(" ")
                },
            )
            run.note("state $label pid ${Process.myPid()}")
        }

        private fun <T : Any> poll(what: String, seconds: Long, attempt: () -> T?): T {
            val until = SystemClock.uptimeMillis() + seconds * 1000
            var last: Throwable? = null
            while (SystemClock.uptimeMillis() < until) {
                try {
                    attempt()?.let { return it }
                } catch (t: IllegalStateException) {
                    // A node gone between reading and acting: read again.
                    last = t
                }
                SystemClock.sleep(100)
            }
            val timeout = AssertionError("T31 FAIL: not seen within $seconds s: $what${last?.let { " ($it)" }.orEmpty()}")
            // The evidence of the timeout, missing, is carried in it: never hides the timeout itself.
            throw carrying(timeout, listOfNotNull(runCatching { capture("timeout-${what.take(40)}") }.exceptionOrNull()))
        }
    }

    // ---- evidence ------------------------------------------------------------------------------------

    /**
     * One run's evidence: logcat (tag `T31`) from the start; its folder in the
     * target's external files only once [begin] is called, after the target
     * was found empty, so a refusal writes nothing at all.
     *
     * A note never throws: a write that failed is kept ([writesFailed]), so no
     * release, restoration or retry depends on the evidence being written.
     * Every failed write fails the run, carried in whatever is thrown at a
     * boundary ([raise]) and at its end ([conclude]).
     */
    private class Run(private val target: Context, val name: String, val nonce: String) {
        private val pending = mutableListOf<String>()
        private var folder: File? = null
        val dir: File get() = folder ?: throw AssertionError("SETUP: evidence written before the target was found empty")

        private val failedWrites = mutableListOf<Throwable>()

        /** Every note that failed to be written, its own failure, each once, in order. */
        val writesFailed: List<Throwable> get() = failedWrites.toList()

        /** Opens `<external files>/t31/<name>-<nonce>` and writes what was noted so far. */
        fun begin() {
            if (folder != null) return
            val base = target.getExternalFilesDir(null) ?: throw AssertionError("SETUP: no external files directory")
            val made = File(base, "t31/$name-$nonce").apply { mkdirs() }
            folder = made
            File(made, "transcript.txt").appendText(pending.joinToString("") { "$it\n" })
            pending.clear()
            note("evidence ${made.absolutePath}")
        }

        /** Notes [text] in logcat and the transcript; never throws: a failed write is kept ([writesFailed]). */
        fun note(text: String) {
            try {
                val line = "${SystemClock.uptimeMillis()} pid=${Process.myPid()} $text"
                Log.i("T31", line)
                folder?.let { File(it, "transcript.txt").appendText(line + "\n") } ?: pending.add(line)
            } catch (t: Throwable) {
                if (failedWrites.none { it === t }) failedWrites += t
            }
        }

        /** Throws [first], or with none the first of [others], every other one and every failed write carried in it ([throwAll]). */
        fun raise(first: Throwable?, others: List<Throwable>) {
            if (first != null || others.isNotEmpty()) throwAll(first, others + writesFailed)
        }

        /**
         * Ends the run: its outcome noted, then [failure] (the test's own)
         * thrown, every failed write carried in it; with no failure, the
         * first failed write, the others in it. Missing evidence is never a pass.
         */
        fun conclude(failure: Throwable?) {
            // A Carried stands for its cause: a refusal is still one.
            val origin = if (failure is Carried) failure.cause else failure
            val outcome = when {
                origin != null && origin.message.orEmpty().startsWith("REFUSED") -> "REFUSED"
                failure != null -> "FAIL"
                writesFailed.isNotEmpty() -> "FAIL (evidence not written)"
                else -> "PASS"
            }
            note("outcome $outcome; evidence ${folder?.absolutePath ?: "logcat only (tag T31)"}")
            throwAll(failure, writesFailed)
        }

        companion object {
            fun start(target: Context, name: String): Run {
                val nonce = ByteArray(4).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
                return Run(target, name, nonce).also { it.note("run $name-$nonce, ${Build.MODEL} API ${Build.VERSION.SDK_INT}") }
            }
        }
    }

    // ---- helpers -------------------------------------------------------------------------------------

    private fun refuseOccupied(stores: AppStores, run: Run) {
        val reasons = stores.occupancy()
        run.note("occupancy: ${reasons.ifEmpty { listOf("empty") }}")
        if (reasons.isNotEmpty()) {
            // Its outcome, REFUSED, is noted as the run concludes (Run.conclude).
            throw AssertionError("REFUSED (nothing taken, nothing changed): this test runs on an empty disposable emulator only: $reasons")
        }
        // Empty: only now is anything written, the evidence folder first.
        run.begin()
    }

    /**
     * The fixture on [stores] refuses before anything is taken: it owns and
     * holds nothing, a release removes nothing, and the isolated bytes, the
     * app's own, the device keys, the wrapping key and the hooks are as before.
     */
    private fun assertRefused(stores: AppStores, run: Run, what: String) {
        val before = stores.bytes()
        val own = AppStores(target).bytes()
        val aliases = AppStores.deviceAliases()
        val wrapCreated = AppStores.keyStore().run { if (containsAlias(NOISE_WRAP_ALIAS)) getCreationDate(NOISE_WRAP_ALIAS) else null }
        val hooks = Hooks.now()
        val fixture = ReplacementFixture(stores, modelAllowed = false)
        val refused = runCatching { fixture.acquire() }.exceptionOrNull()
        assertTrue("$what not refused by the fixture: $refused", refused is AssertionError && refused.message.orEmpty().startsWith("REFUSED"))
        assertFalse("$what: the fixture owns something", fixture.owned)
        assertTrue("$what: the fixture holds ${fixture.held}", fixture.held.isEmpty())
        fixture.release()
        assertTrue("$what: a release after a refusal removed ${fixture.released}", fixture.released.isEmpty())
        assertEquals("$what: the isolated bytes changed by the refusal", before, stores.bytes())
        assertEquals("$what: the app's own bytes changed by the refusal", own, AppStores(target).bytes())
        assertEquals("$what: the device keys changed by the refusal", aliases, AppStores.deviceAliases())
        assertEquals(
            "$what: the wrapping key changed by the refusal", wrapCreated,
            AppStores.keyStore().run { if (containsAlias(NOISE_WRAP_ALIAS)) getCreationDate(NOISE_WRAP_ALIAS) else null },
        )
        assertSame("$what: the platform hook changed by the refusal", hooks.platform, Platform.get())
        assertSame("$what: the push-token listener changed by the refusal", hooks.push, PushTokens.changed)
        run.note("refused, unchanged: $what (${before.size} paths)")
    }

    /**
     * After teardown: no MainActivity, its model cleared and its Store
     * closed, the hooks the original ones, nothing held, each bridge made
     * closed (not listening, closing, no thread, every accepted socket
     * closed), the synthetic and wrapping keys gone, the target empty.
     */
    private fun assertGivenBack(owner: ActivityOwner, fixture: ReplacementFixture, hooks: Hooks, hosts: List<String>, run: Run, bridges: Int) {
        assertTrue("SETUP: a MainActivity outlived the run", owner.liveActivities().isEmpty())
        assertTrue("SETUP: the Activity's model was not cleared, or its Store not closed", !owner.modelSeen || (owner.modelCleared && owner.storeClosed))
        assertSame("SETUP: OkHttp's platform hook not restored", hooks.platform, Platform.get())
        assertSame("SETUP: the push-token listener not restored", hooks.push, PushTokens.changed)
        assertTrue("SETUP: the fixture still holds ${fixture.held}", fixture.held.isEmpty())
        assertFalse("SETUP: the fixture still owns", fixture.owned)
        assertEquals("SETUP: bridges made", bridges, owner.bridgesMade.size)
        owner.bridgesMade.forEach { b ->
            assertFalse("SETUP: ${b.name} still listening", b.listening)
            assertTrue("SETUP: ${b.name} never closed", b.closing)
            assertTrue("SETUP: ${b.name}'s threads alive: ${b.threadsAlive}", b.threadsAlive.isEmpty())
            val open = b.accepted.filter { !it.socketClosed || it.worker?.isAlive == true }.map { "connection ${it.index} (${it.phase})" }
            assertTrue("SETUP: ${b.name}'s connections not closed: $open", open.isEmpty())
        }
        val left = hosts.map(ReplacementFixture::aliasOf).filter { AppStores.keyStore().containsAlias(it) }
        assertTrue("SETUP: synthetic keys left: $left", left.isEmpty())
        assertFalse("SETUP: the run's wrapping key left", AppStores.keyStore().containsAlias(NOISE_WRAP_ALIAS))
        // Read twice, a second apart: a write the app queued after the fixture's deletion fails here, not as the next run's refusal.
        instrumentation.waitForIdleSync()
        val first = AppStores(target).occupancy()
        SystemClock.sleep(1_000)
        val second = AppStores(target).occupancy()
        run.note("given back: occupancy ${first.ifEmpty { listOf("empty") }}, then ${second.ifEmpty { listOf("empty") }}; released ${fixture.released}")
        assertTrue("SETUP: the run's own data left after teardown: $first, then $second", first.isEmpty() && second.isEmpty())
    }

    /**
     * Runs every one of [steps], each attempted whatever [primary] or the
     * others did; then throws [primary], their failures carried in it, or,
     * with none, the first of them, the others in it ([throwAll]).
     */
    private fun attemptAll(primary: Throwable?, steps: List<() -> Unit>) =
        throwAll(primary, steps.mapNotNull { runCatching(it).exceptionOrNull() })

    private fun awaitSentinel(model: AppModel, agent: String, name: String) {
        val until = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < until) {
            if (onMain { model.commands[agent].orEmpty().any { it.name == name } }) return
            SystemClock.sleep(20)
        }
        setupFail("timed out waiting for $agent's sentinel $name; links ${onMain { model.links.toMap() }}")
    }

    private fun <T> onMain(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    /**
     * The hosts paired on disk, read from the `hosts` preferences' file as it
     * is (its backup first, as SharedPreferences reads it), never through a
     * SharedPreferences instance: a read makes no instance and writes nothing.
     */
    private fun pairedHostNames(): List<String> {
        val file = AppStores(target).preferenceFiles("hosts").let { (main, backup) -> if (backup.exists()) backup else main }
        if (!file.exists()) return emptyList()
        val encoded = file.inputStream().use { input ->
            val parser = Xml.newPullParser().apply { setInput(input, null) }
            var found: String? = null
            while (found == null && parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "string" && parser.getAttributeValue(null, "name") == "hosts") found = parser.nextText()
            }
            found
        }
        return decodeHosts(encoded ?: "[]") { it }.first.map { it.name }
    }

    private fun setup(condition: Boolean, why: () -> String) {
        if (!condition) setupFail(why())
    }

    private fun setupFail(why: String): Nothing = throw AssertionError("SETUP (no product result): $why")
}
