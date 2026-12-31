package io.github.victorbonnet.enclos

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.State
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * `host.update.verified_previewed` frames received on a connection the production [AppModel]
 * opened itself ([AppModel.connect], its socket and session replaced by [FakeBridge]): each goes
 * through [BridgeConnection.receivePlain], the connection's own `onMessage` and AppModel's
 * dispatch. The app knows the type by name only ([BRIDGE_TYPES]), so [inbound] accepts such a
 * frame whatever its preview fields say. Text that is not JSON is skipped earlier, as `bad_message`.
 *
 * What is observed after an accepted frame: [FakeBridge] captured no outbound `host.update*` frame,
 * its list of captured outbound frame types is unchanged, and so is a shallow snapshot of the Map,
 * Collection and Compose State fields AppModel itself declares ([state]). Nested objects, other
 * fields (plain nullable ones among them), storage and logs are not covered. The callback does
 * change something: [HostChecks.heard] updates the host's status, which the snapshot leaves out.
 *
 * Nothing here shows that the app checks a preview: it matches no request ID or target and
 * refuses no contradiction. enclos-protocol's reader does the latter (core-ffi's tests). Nor is a
 * transport, a token's expiry, consent, a screen, a real bridge or an update covered.
 *
 * The frames are synthetic, after enclos `docs/protocol.md` (Verified previews) and
 * `crates/enclos-protocol/src/host_update_verified.rs` at 09d40fd3.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class HostUpdatePreviewFramedIngressTest {
    private val host = "mac"
    private lateinit var model: AppModel
    private lateinit var bridge: FakeBridge

    @Before fun start() {
        model = fixtureModel()
        model.paired.add(fixtureHost(host))
        bridge = open()
    }

    @After fun end() { model.endFixture() }

    private fun open(): FakeBridge {
        lateinit var socket: FakeBridge
        model.connect(fixtureHost(host)) { socket = FakeBridge(it) }
        return socket
    }

    /** [plain] as the bridge's decrypted text, then everything it queued. */
    private fun deliver(plain: String) {
        assertNull("the connection goes on", bridge.connection.receivePlain(plain))
        shadowOf(Looper.getMainLooper()).idle()
        model.flushSaving()
    }

    /** The host's `authenticated`, without the field when [capabilities] is null. */
    private fun authenticate(capabilities: List<String>? = listOf("host.update", VERIFIED_PREVIEW)) =
        deliver(message("authenticated", "person" to "fixture-person", "capabilities" to capabilities).toString())

    /** A verified preview as the bridge writes it; the defaults agree with each other. */
    private fun previewed(
        target: String,
        track: String = if (target == "followed") "dev" else target,
        of: String = "req-1",
        tag: String = if (track == "dev") "dev-498" else "v0.9.0",
        installed: Int = 497,
        offered: Int = 498,
        workflow: String = track,
        sha256: String = SHA256,
        confirm: Boolean = target == "followed",
    ) = """{"v":1,"id":"reply-1","type":"host.update.verified_previewed","of":"$of","target":"$target","track":"$track",""" +
        """"tag":"$tag","installed":$installed,"offered":$offered,""" +
        """"interrupts":{"bridge":true,"sandboxes":[{"sandbox":"home","services":3}]},""" +
        """"archive":{"sha256":"$sha256","commit":"$COMMIT","workflow":"$workflow","platform":"x86_64-unknown-linux-musl"}""" +
        (if (confirm) ""","confirm":{"preview":"opaque","expires_in":300}""" else "") + "}"

    /** A shallow snapshot, by field, of the Map, Collection and Compose State fields AppModel itself declares; no other field is in it. */
    private fun state(): Map<String, Any?> = AppModel::class.java.declaredFields.mapNotNull { field ->
        field.isAccessible = true
        when (val value = field.get(model)) {
            is Map<*, *> -> field.name to value.toMap()
            is Collection<*> -> field.name to value.toList()
            is State<*> -> field.name to value.value
            else -> null
        }
    }.toMap()

    private fun assertNoHostUpdateSent(what: String) =
        assertTrue("$what: no outbound host.update* frame captured", bridge.types().none { it.startsWith("host.update") })

    /**
     * [frame] is accepted by the inbound filter and reaches AppModel's callback; the captured
     * outbound frame types and the [state] snapshot are then as before. The callback clears the
     * host's `lost` mark after each frame it dispatches ([HostChecks.heard]), so a mark set here
     * and gone afterwards shows that this frame arrived.
     */
    private fun assertReceivedAndUnhandled(what: String, frame: String) {
        assertTrue("$what: accepted as a known type", inbound(frame) is Inbound.Use)
        val sent = bridge.types()
        val before = state()
        model.hostChecks.lost(host)
        assertTrue(host in model.hostChecks.lost)

        deliver(frame)

        assertFalse("$what: reached AppModel's callback", host in model.hostChecks.lost)
        assertEquals("$what: captured outbound frame types unchanged", sent, bridge.types())
        assertNoHostUpdateSent(what)
        assertEquals("$what: shallow snapshot unchanged", before, state())
        assertTrue(what, model.connected(host))
        assertEquals(what, 0, bridge.closes.get())
    }

    @Test fun control_authenticated_is_handled_and_the_app_s_requests_are_recorded() {
        assertFalse(model.connected(host))
        assertTrue(bridge.types().isEmpty())
        authenticate()
        assertTrue(model.connected(host))
        assertTrue(model.hostSupports(host, VERIFIED_PREVIEW))
        // The state the other tests compare holds what a handled frame changed.
        assertEquals(mapOf(host to setOf("host.update", VERIFIED_PREVIEW)), state()["hostCapabilities"])
        assertEquals(1, bridge.ofType("agents").size)
        assertEquals(1, bridge.ofType("sync").size)
        // No preview request was captured, though this host offers verified previews.
        assertNoHostUpdateSent("authenticated")
    }

    /**
     * Two static checks only: [DEVICE_CAPABILITIES] lacks the capability, and no field AppModel itself
     * declares has a generic type name containing `HostUpdate`. A handler added to the dispatch, or
     * state under another type name, would not fail this.
     */
    @Test fun the_capability_is_not_advertised_and_no_declared_field_type_name_contains_host_update() {
        assertFalse(VERIFIED_PREVIEW in DEVICE_CAPABILITIES)
        assertEquals(emptyList<String>(),
            AppModel::class.java.declaredFields.filter { "HostUpdate" in it.genericType.typeName }.map { it.name })
    }

    @Test fun release_and_dev_facts_are_received_and_unhandled() {
        authenticate()
        for (target in listOf("release", "dev")) {
            val facts = previewed(target)
            assertFalse(JSONObject(facts).has("confirm"))
            assertReceivedAndUnhandled(target, facts)
        }
    }

    /**
     * Only that this fixture captures no outbound `host.update*` frame right after the synthetic reply
     * is delivered. No production consent or confirmation route is exercised.
     */
    @Test fun no_immediate_outbound_host_update_request_is_observed_after_a_followed_reply_with_a_token() {
        authenticate()
        for (track in listOf("release", "dev")) {
            val followed = previewed("followed", track = track)
            assertEquals("opaque", JSONObject(followed).getJSONObject("confirm").getString("preview"))
            assertReceivedAndUnhandled("followed $track reply with a token", followed)
        }
    }

    @Test fun a_host_without_the_capability_gets_the_same_outcome() {
        for (capabilities in listOf(null, emptyList<String>(), listOf("host.update", "host.update.track_preview"))) {
            bridge = open()
            authenticate(capabilities)
            assertTrue(model.connected(host))
            assertFalse(model.hostSupports(host, VERIFIED_PREVIEW))
            for (target in listOf("release", "dev", "followed")) {
                assertReceivedAndUnhandled("$capabilities $target", previewed(target))
            }
        }
    }

    /** The app asked for no preview, so no ID or target is the right one: these name what a match could mistake for it. */
    @Test fun a_reply_to_another_request_or_target_is_received_and_unhandled() {
        authenticate()
        val agents = bridge.ofType("agents").single().getString("id")
        val sync = bridge.ofType("sync").single().getString("id")
        for ((what, of) in listOf("never sent" to "req-never-sent", "the agents request" to agents, "the sync request" to sync)) {
            assertReceivedAndUnhandled(what, previewed("followed", of = of))
        }
        // One ID answered for each target in turn.
        for (target in listOf("followed", "dev", "release")) {
            assertReceivedAndUnhandled("$target for the same ID", previewed(target, of = agents))
        }
    }

    /**
     * A synthetic reply is injected on the replacement connection; the request ID it names is one the
     * replaced connection sent. Neither elapsed time (so no expiry) nor a callback from the replaced
     * connection's socket is tested.
     */
    @Test fun a_reply_on_the_replacement_connection_naming_an_old_request_id_is_received_and_unhandled() {
        authenticate()
        val old = bridge.ofType("agents").single().getString("id")
        bridge = open()
        authenticate()
        assertNotEquals(old, bridge.ofType("agents").single().getString("id"))
        assertReceivedAndUnhandled("a request ID of the replaced connection", previewed("followed", of = old))
    }

    @Test fun malformed_json_is_skipped_before_dispatch_and_the_connection_goes_on() {
        authenticate()
        val whole = previewed("followed")
        for (cut in listOf(whole.dropLast(1), whole.substringBefore("opaque"))) {
            assertTrue(cut, inbound(cut) is Inbound.Skip)
            model.unreadable.remove(host)
            val sent = bridge.types()
            val before = state()
            model.hostChecks.lost(host)

            deliver(cut)

            assertTrue("never reached the dispatch", host in model.hostChecks.lost)
            assertNotNull("said on the host's screens", model.unreadable[host])
            assertEquals("answered once", sent + "error", bridge.types())
            val answer = bridge.ofType("error").last()
            assertEquals("bad_message", answer.getString("code"))
            assertFalse("no ID could be read", answer.has("of"))
            assertNoHostUpdateSent(cut)
            assertEquals("shallow snapshot unchanged but for `unreadable`", before - "unreadable", state() - "unreadable")
        }
        assertReceivedAndUnhandled("the whole frame, after", whole)
    }

    /** enclos-protocol's reader refuses each of these. Here the app accepts them as a known type, with the same observations as above. */
    @Test fun contradictory_facts_are_accepted_as_a_known_type_and_unhandled() {
        authenticate()
        for ((what, frame) in listOf(
            "a track that is not the target's" to previewed("dev", track = "release"),
            "an archive of another track" to previewed("followed", workflow = "release"),
            "a token for a named track" to previewed("dev", confirm = true),
            "no token for the followed track" to previewed("followed", confirm = false),
            "an offered build that is not newer" to previewed("release", installed = 498),
            "a tag of another build" to previewed("followed", tag = "dev-499"),
            "a short digest" to previewed("followed", sha256 = SHA256.drop(1)),
        )) assertReceivedAndUnhandled(what, frame)
    }

    private companion object {
        /** enclos-protocol's `HOST_UPDATE_VERIFIED_PREVIEW_V1`. */
        const val VERIFIED_PREVIEW = "host.update.verified_preview.v1"
        const val SHA256 = "6612aaa38c8211eea884c4b6f40296ce73600597b24a7fbbe81485b87809b721"
        const val COMMIT = "ed08350c91d916e9ebc18cb789b76c59b6cff756"
    }
}
