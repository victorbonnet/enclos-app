package io.github.victorbonnet.enclos

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import java.util.concurrent.TimeUnit

/**
 * [AppModel]'s recovery when the phone's default network becomes another one, driven through the
 * real [DefaultNetwork] that [AppModel.foreground] registers.
 *
 * What is simulated, and nothing more:
 * - The network change is the test calling `onAvailable` on the callback Robolectric's
 *   ConnectivityManager shadow recorded at registration, with a synthetic [ShadowNetwork]. The
 *   Android connectivity service and network event are Robolectric simulations, not device evidence.
 * - "mac" is represented in the model as connected/authenticated through a [FakeBridge]: frames
 *   are recorded in clear, no socket or real handshake exists.
 * - "pi" is a paired host with no connection. Its address is an off-tailnet literal, so
 *   [BridgeConnection.open] ends the attempt synchronously ([OFF_TAILNET]) without opening a
 *   socket or resolving a name: each retry is seen as one more ended attempt, deterministically.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NetworkReturnRecoveryTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val connectivity = app.getSystemService(ConnectivityManager::class.java)
    private val main get() = shadowOf(Looper.getMainLooper())

    /** A synthetic network other than the one active at registration (Robolectric's default). */
    private val otherNetwork: Network = ShadowNetwork.newInstance(9_301)

    private fun disconnectedHost() = Host("pi", "https://192.0.2.1", ByteArray(32), "device", byteArrayOf(), "fixture", byteArrayOf())

    private fun AppModel.failures() = field<MutableMap<String, Int>>("failures")
    private fun AppModel.connections() = field<Map<String, BridgeConnection>>("connections")

    /**
     * Pairs "mac" (connected over [bridge]) and "pi" (not connected) after the model is on screen,
     * so that [AppModel.foreground]'s own checks and attempts have nothing to act on and what
     * follows is the network callback's doing alone. Both have reached a long wait between
     * attempts.
     */
    private fun pairBoth(model: AppModel, bridge: FakeBridge) {
        bridge.attach(model, "mac")
        model.paired.add(fixtureHost("mac"))
        model.paired.add(disconnectedHost())
        model.links["pi"] = HostLink.Ended("an earlier attempt failed")
        model.failures()["mac"] = 3
        model.failures()["pi"] = 6
    }

    @Test fun synthetic_network_change_from_robolectric_callback_on_screen_restarts_backoff_retries_and_probes() {
        val model = fixtureModel()
        try {
            val bridge = FakeBridge()
            model.foreground()
            val callback = shadowOf(connectivity).networkCallbacks.single()
            pairBoth(model, bridge)
            assertTrue("nothing asked before the change", bridge.ofType("agents").isEmpty())

            callback.onAvailable(otherNetwork)

            // The connected host is asked whether it still answers, over the connection it has.
            assertEquals("one liveness probe", 1, bridge.ofType("agents").size)
            assertSame("probed, not replaced", bridge.connection, model.connections()["mac"])
            assertEquals(0, bridge.closes.get())
            assertTrue(model.links["mac"].connected)
            assertFalse("its wait is cleared", "mac" in model.failures())

            // The disconnected host is tried at once: its attempt ends off the tailnet, and the
            // failure count starts again from none instead of going on from 6.
            main.idle()
            val ended = model.links["pi"]
            assertTrue("a new attempt ended: $ended", ended is HostLink.Ended && ended.why == OFF_TAILNET)
            assertEquals("count restarted", 1, model.failures()["pi"])

            // Its next attempt is due after the shortest wait, not the 60 s it had reached.
            main.idleFor(backoff(0), TimeUnit.MILLISECONDS)
            assertEquals("retried after the shortest wait", 2, model.failures()["pi"])
            // Still within the probe's wait: "mac" was neither reopened nor probed again.
            assertSame(bridge.connection, model.connections()["mac"])
            assertEquals(1, bridge.ofType("agents").size)
        } finally {
            model.endFixture()
        }
    }

    @Test fun synthetic_network_change_from_stale_robolectric_callback_off_screen_does_nothing() {
        val model = fixtureModel()
        try {
            val bridge = FakeBridge()
            model.pushOn = { false } // with push off, "mac"'s connection stays up off screen
            model.foreground()
            val callback = shadowOf(connectivity).networkCallbacks.single()
            model.background()
            assertTrue("unregistered off screen", shadowOf(connectivity).networkCallbacks.isEmpty())
            pairBoth(model, bridge)

            // A callback already queued when the watch stopped, delivered late by the test.
            callback.onAvailable(otherNetwork)
            main.idleFor(backoff(0), TimeUnit.MILLISECONDS)

            assertTrue("no probe", bridge.ofType("agents").isEmpty())
            assertSame(bridge.connection, model.connections()["mac"])
            assertEquals(0, bridge.closes.get())
            assertFalse("no attempt", "pi" in model.connections())
            assertEquals(HostLink.Ended("an earlier attempt failed"), model.links["pi"])
            assertEquals("waits kept", mapOf("mac" to 3, "pi" to 6), model.failures().toMap())
        } finally {
            model.endFixture()
        }
    }
}
