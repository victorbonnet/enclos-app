package io.github.victorbonnet.enclos

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Handler
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ConnectionRecoveryTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)

    @Test fun only_another_default_network_is_a_change_and_only_while_watched() {
        var changes = 0
        val watch = DefaultNetwork(app, Handler(Looper.getMainLooper())) { changes++ }
        val wifi: Network = ShadowNetwork.newInstance(901)
        val mobile: Network = ShadowNetwork.newInstance(902)
        watch.available(wifi)
        assertEquals("not watched yet", 0, changes)
        watch.start()
        watch.start()
        assertEquals("registered once", 1, shadowOf(connectivity).networkCallbacks.size)
        watch.available(wifi)
        watch.available(wifi)
        assertEquals(1, changes)
        watch.available(mobile)
        assertEquals(2, changes)
        watch.lost(mobile)
        watch.available(mobile)
        assertEquals("back after none", 3, changes)
        watch.stop()
        assertTrue("nothing is watched in the background", shadowOf(connectivity).networkCallbacks.isEmpty())
        watch.available(wifi)
        assertEquals(3, changes)
    }

    /** One host's connection, and what the check asked, scheduled and decided. */
    private class Fixture {
        var open: Any? = Any()
        var heard = 0L
        var asked = 0
        var sends = true
        var busy = false
        val waits = mutableListOf<() -> Unit>()
        val dead = mutableListOf<String>()
        val liveness = Liveness<Any>(
            connection = { open }, heard = { heard }, ask = { asked++; sends }, busy = { busy },
            later = { _, action -> waits += action }, dead = { dead += it },
        )
    }

    @Test fun a_silent_connection_is_dead_and_one_that_says_anything_is_not() {
        val silent = Fixture()
        silent.liveness.check("mac")
        silent.liveness.check("mac")
        assertEquals("asked once at a time", 1, silent.asked)
        silent.waits.single()()
        assertEquals(listOf("mac"), silent.dead)

        val alive = Fixture()
        alive.liveness.check("mac")
        alive.heard++
        alive.waits.single()()
        assertTrue(alive.dead.isEmpty())
        alive.liveness.check("mac")
        assertEquals("asked again later", 2, alive.asked)
    }

    @Test fun a_replaced_busy_or_closed_connection_is_judged_rightly() {
        val replaced = Fixture()
        replaced.liveness.check("mac")
        replaced.open = Any()
        replaced.waits.single()()
        assertTrue("the new one was not asked", replaced.dead.isEmpty())

        val busy = Fixture().apply { busy = true }
        busy.liveness.check("mac")
        assertEquals(0, busy.asked)

        val closed = Fixture().apply { sends = false }
        closed.liveness.check("mac")
        assertEquals(listOf("mac"), closed.dead)
        assertTrue(closed.waits.isEmpty())
    }

    /** Keep the model's real close callback, but open only synthetic sockets. */
    private fun withAttempts(body: (AppModel, MutableList<FakeBridge>) -> Unit) {
        val model = fixtureModel()
        val attempts = mutableListOf<FakeBridge>()
        try {
            model.openConnection = { attempts += FakeBridge(it) }
            model.paired.add(fixtureHost("mac"))
            model.pushOn = { false }
            model.foreground()
            body(model, attempts)
        } finally {
            model.endFixture()
        }
    }

    @Test fun returning_and_changing_network_replace_pending_attempts_but_check_connected_hosts() {
        withAttempts { model, attempts ->
            val pending = attempts.single()
            val live = FakeBridge()
            live.attach(model, "linux")
            model.paired.add(fixtureHost("linux"))
            model.background()
            model.foreground()
            assertEquals(1, pending.closes.get())
            assertEquals(2, attempts.size)
            assertEquals(1, live.ofType("agents").size)
            model.field<DefaultNetwork>("network").available(ShadowNetwork.newInstance(903))
            assertEquals(1, attempts[1].closes.get())
            assertEquals(3, attempts.size)
            assertEquals(0, live.closes.get())
            assertSame(live.connection, model.field<Map<String, BridgeConnection>>("connections")["linux"])
        }
    }

    private fun checkRetryAfter(reset: (AppModel) -> Unit, delay: Long = 2_000) {
        withAttempts { model, attempts ->
            val main = shadowOf(Looper.getMainLooper())
            attempts.single().connection.close()
            main.idleFor(1_000, TimeUnit.MILLISECONDS)
            reset(model)
            assertEquals(2, attempts.size)
            attempts.last().connection.close()
            main.idleFor(delay - 1, TimeUnit.MILLISECONDS)
            assertEquals("the first wait cannot reopen the host", 2, attempts.size)
            main.idleFor(1, TimeUnit.MILLISECONDS)
            assertEquals("the replacement's own wait expires", 3, attempts.size)
        }
    }

    @Test fun returning_cancels_the_old_wait() = checkRetryAfter({ it.background(); it.foreground() })

    @Test fun changing_network_cancels_the_old_wait() = checkRetryAfter({
        it.field<DefaultNetwork>("network").available(ShadowNetwork.newInstance(904))
    })

    @Test fun manual_reconnect_cancels_the_old_wait() = checkRetryAfter({ it.reconnect("mac") })

    @Test fun a_new_attempt_cancels_the_old_wait_but_keeps_backoff() =
        checkRetryAfter({ it.connect(it.paired.single()) }, delay = 4_000)

    @Test fun only_the_voice_host_retries_in_the_background() {
        withAttempts { model, attempts ->
            val call = attempts.single()
            call.attach(model, "mac")
            val agent = Agent("mac", "box/agent", "hermes", listOf("voice"))
            model.agents.add(agent)
            val id = model.newConversation(agent)
            model.voice.phone = FakeVoicePhone()
            assertNull(model.voice.start(model.conversations.single { it.id == id }))
            model.paired.add(fixtureHost("linux"))
            model.foreground()
            assertTrue(call.ofType("agents").isEmpty())
            val other = attempts.last()
            other.connection.close()
            shadowOf(Looper.getMainLooper()).idle()
            model.background()
            call.connection.close()
            shadowOf(Looper.getMainLooper()).idleFor(2_000, TimeUnit.MILLISECONDS)
            assertEquals(3, attempts.size)
            assertEquals(setOf("mac"), model.field<Map<String, BridgeConnection>>("connections").keys)
        }
    }

    @Test fun back_on_the_screen_a_dead_socket_is_replaced_and_the_wait_starts_again() {
        val model = fixtureModel()
        try {
            model.openConnection = {}
            val bridge = FakeBridge()
            bridge.attach(model, "mac")
            model.paired.add(fixtureHost("mac"))
            model.field<MutableMap<String, Int>>("failures")["mac"] = 6
            model.foreground()
            assertTrue(model.field<Map<String, Int>>("failures").isEmpty())
            assertEquals(1, bridge.ofType("agents").size)
            assertSame(bridge.connection, model.field<Map<String, BridgeConnection>>("connections")["mac"])
            shadowOf(Looper.getMainLooper()).idleFor(ALIVE_WITHIN, TimeUnit.MILLISECONDS)
            assertNotSame(bridge.connection, model.field<Map<String, BridgeConnection>>("connections")["mac"])
            assertEquals(1, bridge.closes.get())
            model.background()
            assertTrue(shadowOf(connectivity).networkCallbacks.isEmpty())
        } finally {
            model.endFixture()
        }
    }

    @Test fun a_check_started_on_screen_does_not_reconnect_after_the_app_leaves() {
        val model = fixtureModel()
        try {
            model.openConnection = {}
            val bridge = FakeBridge()
            bridge.attach(model, "mac")
            model.paired.add(fixtureHost("mac"))
            model.pushOn = { false }
            model.foreground()
            assertEquals(1, bridge.ofType("agents").size)
            assertSame(bridge.connection, model.field<Map<String, BridgeConnection>>("connections")["mac"])
            model.background()
            shadowOf(Looper.getMainLooper()).idleFor(ALIVE_WITHIN, TimeUnit.MILLISECONDS)
            assertSame("kept, not reopened in the background", bridge.connection, model.field<Map<String, BridgeConnection>>("connections")["mac"])
            assertEquals(0, bridge.closes.get())
            model.foreground()
            assertEquals("asked again on the screen", 2, bridge.ofType("agents").size)
            shadowOf(Looper.getMainLooper()).idleFor(ALIVE_WITHIN, TimeUnit.MILLISECONDS)
            assertNotSame(bridge.connection, model.field<Map<String, BridgeConnection>>("connections")["mac"])
            assertEquals(1, bridge.closes.get())
        } finally {
            model.endFixture()
        }
    }
}
