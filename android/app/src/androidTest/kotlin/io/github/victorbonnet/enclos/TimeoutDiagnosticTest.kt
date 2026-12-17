package io.github.victorbonnet.enclos

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * #152's timeout diagnostics ([TimeoutDiagnostic], [Bounded],
 * [SessionMilestones], [FakeBridge.diagnostic]), test code testing test code:
 * the timeout stays the failure; a stalled main looper bounds the wait and
 * keeps the fixture's snapshot, taken first; a session never published is
 * told from one published and taken; every cut is marked. No app store, key
 * or Activity is touched: synthetic data only, any emulator.
 */
@RunWith(AndroidJUnit4::class)
class TimeoutDiagnosticTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private class Injected(at: String) : RuntimeException("injected failure at $at")

    /**
     * Holds the main looper in a posted runnable for the length of [body],
     * then lets it go, whatever [body] did (the hold itself is bounded to
     * 30 s), and waits for the main thread to be idle again.
     */
    private fun withMainStalled(body: () -> Unit) {
        val holding = CountDownLatch(1)
        val release = CountDownLatch(1)
        assertTrue("the hold not posted", Handler(Looper.getMainLooper()).post {
            holding.countDown()
            release.await(30, TimeUnit.SECONDS)
        })
        try {
            assertTrue("the main looper not held within 10 s", holding.await(10, TimeUnit.SECONDS))
            body()
        } finally {
            release.countDown()
            instrumentation.waitForIdleSync()
        }
    }

    // ---- the main looper: bounded, after the fixture's snapshot -----------------------------------

    @Test
    fun a_stalled_main_looper_bounds_the_wait_and_keeps_the_fixture_snapshot_taken_first() {
        val steps = mutableListOf<String>()
        val appRead = AtomicBoolean(false)
        withMainStalled {
            val started = SystemClock.uptimeMillis()
            val text = TimeoutDiagnostic.describe(
                fixture = listOf("bridge a" to { "a-state" }, "bridge b" to { "b-state" }),
                app = { appRead.set(true); "app-state" },
                mainMillis = 300,
                onStep = { steps += it },
            )
            val took = SystemClock.uptimeMillis() - started
            assertTrue("the wait not bounded: $took ms", took < 3_000)
            assertEquals("not the fixture's snapshots first, then the app", listOf("bridge a", "bridge b", "app"), steps)
            assertTrue("the fixture's snapshot lost: $text", "bridge a: a-state" in text && "bridge b: b-state" in text)
            assertTrue("the stall not said: $text", "the main looper did not answer within 300 ms (the read never started)" in text)
            assertFalse("an app value while the main looper was stalled: $text", "app-state" in text)
        }
        assertFalse("the abandoned read ran once the main looper was let go", appRead.get())
    }

    @Test
    fun a_read_that_stalls_on_the_main_looper_is_named_under_way() {
        val release = CountDownLatch(1)
        try {
            // An idle main looper starts the read at once; it then waits on the test, past the bound.
            val read = TimeoutDiagnostic.readOnMain(1_000) { release.await(30, TimeUnit.SECONDS); "late" }
            assertEquals(TimeoutDiagnostic.MainRead.NoAnswer(1_000, started = true), read)
            assertEquals(
                "not read: the main looper did not answer within 1000 ms (the read started and is still under way)",
                TimeoutDiagnostic.describe(read),
            )
        } finally {
            release.countDown()
            instrumentation.waitForIdleSync()
        }
    }

    @Test
    fun an_answering_main_looper_is_read_on_the_main_thread() {
        val read = TimeoutDiagnostic.readOnMain(5_000) { Looper.myLooper() == Looper.getMainLooper() }
        assertEquals(TimeoutDiagnostic.MainRead.Read(true), read)
        val steps = mutableListOf<String>()
        val text = TimeoutDiagnostic.describe(listOf("bridge a" to { "a-state" }), app = { steps += "read"; "app-state" }, mainMillis = 5_000, onStep = { steps += it })
        assertEquals(listOf("bridge a", "app", "read"), steps)
        assertEquals("bridge a: a-state; app (main looper, at most 5000 ms): app-state", text)
    }

    @Test
    fun a_failing_snapshot_or_read_is_named_and_the_others_kept() {
        val text = TimeoutDiagnostic.describe(
            fixture = listOf("bridge a" to { throw Injected("snapshot a") }, "bridge b" to { "b-state" }),
            app = { throw Injected("app read") },
            mainMillis = 5_000,
        )
        assertTrue("the failed snapshot not named: $text", "bridge a: snapshot failed: ${Injected("snapshot a")}" in text)
        assertTrue("the next snapshot not taken: $text", "bridge b: b-state" in text)
        assertTrue("the failed read not named: $text", "app (main looper, at most 5000 ms): not read: ${Injected("app read")}" in text)
    }

    // ---- the timeout stays the failure -------------------------------------------------------------

    @Test
    fun the_timeout_is_the_failure_its_diagnostic_appended() {
        val thrown = runCatching { TimeoutDiagnostic.fail("SETUP (no product result): h1's bridge authenticated no connection") { "detail" } }.exceptionOrNull()
        assertTrue("not an AssertionError: $thrown", thrown is AssertionError)
        assertEquals("SETUP (no product result): h1's bridge authenticated no connection; detail", thrown!!.message)
        assertEquals(0, thrown.suppressed.size)
    }

    @Test
    fun a_failed_diagnostic_is_carried_in_the_timeout_never_in_its_place() {
        val injected = Injected("diagnostic")
        val thrown = runCatching { TimeoutDiagnostic.fail("SETUP (no product result): head") { throw injected } }.exceptionOrNull()
        assertTrue("not the timeout: $thrown", thrown is AssertionError && thrown.message.orEmpty().startsWith("SETUP (no product result): head; diagnostic not taken: "))
        assertSame("the diagnostic's failure not carried", injected, thrown!!.suppressed.single())
    }

    @Test
    fun a_stalled_main_looper_still_ends_in_the_timeout() {
        withMainStalled {
            val thrown = runCatching {
                TimeoutDiagnostic.fail("SETUP (no product result): head") {
                    TimeoutDiagnostic.describe(listOf("bridge a" to { "a-state" }), app = { "app-state" }, mainMillis = 200)
                }
            }.exceptionOrNull()
            assertEquals(
                "SETUP (no product result): head; bridge a: a-state; app (main looper, at most 200 ms): " +
                    "not read: the main looper did not answer within 200 ms (the read never started)",
                thrown?.message,
            )
        }
    }

    // ---- truncation, marked ------------------------------------------------------------------------

    @Test
    fun every_cut_is_marked_and_counted() {
        assertEquals("short", Bounded.text("short", 5))
        assertEquals("abc…[truncated 3 chars]", Bounded.text("abcdef", 3))
        assertEquals("[1, 2, 3]", Bounded.first(listOf(1, 2, 3), 3))
        assertEquals("[1, 2] (+3 more, truncated)", Bounded.first(listOf(1, 2, 3, 4, 5), 2))
        assertEquals("[4, 5]", Bounded.last(listOf(4, 5), 2))
        assertEquals("(3 earlier, truncated) [4, 5]", Bounded.last(listOf(1, 2, 3, 4, 5), 2))
        val text = TimeoutDiagnostic.describe(listOf("bridge a" to { "x".repeat(10_000) }), app = { "app-state" }, mainMillis = 5_000)
        assertTrue("the whole not bounded: ${text.length}", text.startsWith("bridge a: x") && text.length < TimeoutDiagnostic.MAX_CHARS + 40)
        assertTrue("the whole's cut not marked: ${text.takeLast(60)}", text.endsWith("…[truncated ${10_000 + "bridge a: ; app (main looper, at most 5000 ms): app-state".length - TimeoutDiagnostic.MAX_CHARS} chars]"))
        val long = TimeoutDiagnostic.describe(TimeoutDiagnostic.MainRead.Read("y".repeat(1_000)))
        assertTrue("an app value's cut not marked: ${long.takeLast(40)}", long.endsWith("…[truncated 400 chars]"))
    }

    // ---- sessions: never published, or published and taken ------------------------------------------

    @Test
    fun each_session_stage_is_told_apart() {
        val m = SessionMilestones()
        assertEquals("not authenticated", m.describe(inQueue = false))
        m.registered = true
        assertEquals("unpublished: registered, its authenticated send not returned", m.describe(inQueue = false))
        val failed = SessionMilestones().apply { registered = true; authenticatedSendFailed = "SocketException: Broken pipe" }
        assertEquals("unpublished: its authenticated send failed (SocketException: Broken pipe)", failed.describe(inQueue = false))
        m.authenticatedSent = true
        assertEquals("unpublished: authenticated sent, not yet in the queue", m.describe(inQueue = false))
        assertEquals("published, not yet taken by nextSession", m.describe(inQueue = true))
        m.published = true
        assertEquals("published, not yet taken by nextSession", m.describe(inQueue = true))
        assertEquals("published; absent from queue snapshot, consumption in progress or queue changed during snapshot", m.describe(inQueue = false))
        m.consumed = true
        assertEquals("consumed (published, then taken by nextSession)", m.describe(inQueue = false))
    }

    @Test
    fun a_bridge_snapshot_keeps_the_latest_connections_and_counts_the_earlier_ones() {
        withAcceptedConnections(5) { bridge ->
            val connections = acceptedSnapshot(bridge, limit = 2)
            assertEquals("5 (3 earlier, truncated) ", connections.substringBefore('['))
            assertEquals(listOf("4", "5"), connectionIndices(connections))
        }
    }

    @Test
    fun a_bridge_snapshot_keeps_all_connections_at_or_below_the_limit() {
        withAcceptedConnections(2) { bridge ->
            for (limit in 2..3) {
                val connections = acceptedSnapshot(bridge, limit)
                assertEquals("2 ", connections.substringBefore('['))
                assertFalse(connections, "truncated" in connections)
                assertEquals(listOf("1", "2"), connectionIndices(connections))
            }
        }
    }

    @Test
    fun auth_rejection_distinguishes_failed_checks_from_skipped_checks() {
        val auth = JSONObject().put("type", "synthetic-wrong-type").put("device", "synthetic-wrong-device")
        val unexpectedSignature = { _: String -> throw AssertionError("signature check should have been skipped") }
        assertEquals(
            "auth rejected: type=false device=skipped signature=skipped",
            authRejection(auth, "synthetic-device", unexpectedSignature),
        )
        auth.put("type", "auth")
        assertEquals(
            "auth rejected: type=true device=false signature=skipped",
            authRejection(auth, "synthetic-device", unexpectedSignature),
        )
        auth.put("device", "synthetic-device").put("sig", "synthetic-sig")
        val checked = mutableListOf<String>()
        assertEquals("auth rejected: type=true device=true signature=false", authRejection(auth, "synthetic-device") { checked += it; false })
        assertNull(authRejection(auth, "synthetic-device") { checked += it; true })
        assertEquals("the signature not passed to the check", listOf("synthetic-sig", "synthetic-sig"), checked)
    }

    @Test
    fun auth_rejection_fails_a_missing_signature_without_checking_it() {
        val unexpectedSignature = { _: String -> throw AssertionError("a missing signature should not be verified") }
        val auth = JSONObject().put("type", "auth").put("device", "synthetic-device")
        assertEquals(
            "auth rejected: type=true device=true signature=false",
            authRejection(auth, "synthetic-device", unexpectedSignature),
        )
        auth.put("sig", JSONObject.NULL)
        assertEquals(
            "auth rejected: type=true device=true signature=false",
            authRejection(auth, "synthetic-device", unexpectedSignature),
        )
    }

    private fun acceptedSnapshot(bridge: FakeBridge, limit: Int): String =
        bridge.diagnostic(limit).substringAfter("; accepted ").substringBefore("; authenticated ")

    private fun connectionIndices(snapshot: String): List<String> =
        Regex("""#(\d+) phase=""").findAll(snapshot).map { it.groupValues[1] }.toList()

    private fun withAcceptedConnections(count: Int, body: (FakeBridge) -> Unit) {
        newBridge().use { bridge ->
            val clients = mutableListOf<Socket>()
            try {
                val address = InetSocketAddress("127.0.0.1", URI(bridge.url).port)
                repeat(count) {
                    val client = Socket()
                    clients += client
                    client.connect(address, 5_000)
                }
                val until = SystemClock.uptimeMillis() + 10_000
                while (bridge.accepted.size < count && SystemClock.uptimeMillis() < until) SystemClock.sleep(20)
                assertEquals("connections registered by the bridge", count, bridge.accepted.size)
                body(bridge)
            } finally {
                clients.forEach(Socket::close)
            }
        }
    }

    private fun newBridge(): FakeBridge {
        fun random() = ByteArray(32).also(SecureRandom()::nextBytes)
        return FakeBridge(
            "c152-${SecureRandom().nextInt(Int.MAX_VALUE)}", random(), random(), "synthetic-device", "synthetic-alias",
            BridgeScript(emptyList(), emptyList(), emptyList<JSONObject>(), "lab/lead"),
        )
    }

    /**
     * A real [FakeBridge] on the loopback address, a plain socket accepted
     * and never upgraded: the snapshot names that connection, unauthenticated,
     * nothing queued, and marks the problems it cut. Synthetic keys, never
     * used: no handshake takes place.
     */
    @Test
    fun a_bridge_snapshot_names_an_unauthenticated_connection_and_marks_its_cuts() {
        val bridge = newBridge()
        val client = Socket()
        try {
            client.connect(InetSocketAddress("127.0.0.1", URI(bridge.url).port), 5_000)
            val until = SystemClock.uptimeMillis() + 10_000
            // Registered first, its thread started after: both seen before the snapshot.
            while (bridge.accepted.firstOrNull()?.worker?.isAlive != true && SystemClock.uptimeMillis() < until) SystemClock.sleep(20)
            assertNull("a session from a connection never upgraded", bridge.nextSession(0))
            repeat(11) { bridge.problems += "problem $it" }
            bridge.problems += "p".repeat(300)
            val text = bridge.diagnostic(limit = 8)
            assertTrue("the connection not named unauthenticated: $text", "accepted 1 [#1 phase=upgrade socketClosed=false worker=alive session=not authenticated]" in text)
            assertTrue("sessions or the queue misreported: $text", "authenticated 0; queued for nextSession 0" in text)
            assertTrue("the problems' cut not marked: $text", "problems 12 (4 earlier, truncated) [problem 4, " in text)
            assertTrue("a long problem's cut not marked: $text", "${"p".repeat(160)}…[truncated 140 chars]]" in text)
        } finally {
            client.close()
            bridge.close()
        }
        assertFalse("the bridge still listening", bridge.listening)
    }
}
