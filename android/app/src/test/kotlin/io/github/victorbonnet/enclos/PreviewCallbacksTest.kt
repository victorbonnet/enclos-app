package io.github.victorbonnet.enclos

import io.github.victorbonnet.enclos.UpdateTrack.Dev
import io.github.victorbonnet.enclos.VerifiedPreview.Archive
import io.github.victorbonnet.enclos.VerifiedPreview.Authenticated
import io.github.victorbonnet.enclos.VerifiedPreview.Confirmation
import io.github.victorbonnet.enclos.VerifiedPreview.Connection
import io.github.victorbonnet.enclos.VerifiedPreview.Interrupts
import io.github.victorbonnet.enclos.VerifiedPreview.Reply
import io.github.victorbonnet.enclos.VerifiedPreview.Target
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict.Matched
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict.Rejected
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewCallbacksTest {
    private val preview = setOf("host.update.verified_preview.v1")

    private fun reply(of: String) = Reply(
        "reply", of, Target.Dev, Dev, "dev-498", 497u, 498u, Interrupts(true, emptyList()),
        Archive("a".repeat(64), "b".repeat(40), Dev, "x86_64-unknown-linux-musl"),
    )

    /** One adapter with a first session and its pending request, [host] and [id]. */
    private inner class Fixture {
        var now = 500L
        var onClock: () -> Unit = {}
        val callbacks = PreviewCallbacks { onClock(); now }
        val host = authenticate(callbacks.opened())
        val id = start(host)

        fun authenticate(connection: Connection, capabilities: Set<String> = preview): Authenticated {
            val session = checkNotNull(callbacks.authenticating(connection))
            return Authenticated(connection, session, "paired-key", capabilities)
                .also { assertTrue(callbacks.authenticated(it)) }
        }

        fun start(source: Authenticated) =
            checkNotNull(callbacks.start(source, Target.Dev, Dev, timeoutMs = 1_000))

        fun assertMatchesOnce(source: Authenticated, id: String, event: String = "") {
            assertEquals(event, Matched, callbacks.receive(source, reply(id)))
            assertEquals(event, Rejected, callbacks.receive(source, reply(id)))
        }
    }

    /** Returns whether the adapter acted on the callback. [newer] is the request made after [Fixture.id]. */
    private class Event(val name: String, val fire: Fixture.(newer: String) -> Boolean)

    private val oldRequestEvents = listOf(
        Event("timeout") { callbacks.timedOut(id) },
        Event("invalidation") { callbacks.invalidated(id) },
        Event("refusal") { callbacks.refused(host, id) },
        Event("reply") { callbacks.receive(host, reply(id)) == Matched },
        Event("repeated authentication") { callbacks.authenticated(host) },
    )
    private val oldSessionEvents = oldRequestEvents + listOf(
        Event("refusal of the newer request") { newer -> callbacks.refused(host, newer) },
        Event("reply to the newer request") { newer -> callbacks.receive(host, reply(newer)) == Matched },
        Event("start") { callbacks.start(host, Target.Dev, Dev, timeoutMs = 1_000) != null },
    )
    private val oldConnectionEvents = oldSessionEvents + listOf(
        Event("disconnect") { callbacks.disconnected(host.connection) },
        Event("authentication start") { callbacks.authenticating(host.connection) != null },
    )

    /** Each event runs alone against newer work, which must then still match exactly once. */
    private fun assertStale(events: List<Event>, replace: Fixture.() -> Authenticated) {
        for (event in events) with(Fixture()) {
            val current = replace()
            val newer = start(current)
            assertNotEquals(id, newer)
            assertFalse(event.name, event.fire(this, newer))
            assertMatchesOnce(current, newer, event.name)
        }
    }

    @Test fun callbacks_of_a_replaced_connection_leave_the_newer_request() {
        assertStale(oldConnectionEvents) { authenticate(callbacks.opened()) }
    }

    @Test fun callbacks_of_a_disconnected_connection_leave_the_newer_request() {
        assertStale(oldConnectionEvents) {
            assertTrue(callbacks.disconnected(host.connection))
            authenticate(callbacks.opened())
        }
    }

    @Test fun callbacks_of_an_old_session_on_the_same_connection_leave_the_newer_request() {
        assertStale(oldSessionEvents) { authenticate(host.connection) }
    }

    @Test fun callbacks_of_a_superseded_request_leave_the_newer_request() {
        assertStale(oldRequestEvents) { host }
    }

    @Test fun callbacks_of_a_matched_request_leave_the_newer_request() {
        assertStale(oldRequestEvents) {
            assertMatchesOnce(host, id)
            host
        }
    }

    @Test fun an_overtaken_authentication_cannot_replace_the_newer_session() = with(Fixture()) {
        val overtaken = Authenticated(
            host.connection, checkNotNull(callbacks.authenticating(host.connection)), "paired-key", preview,
        )
        val currentAttempt = checkNotNull(callbacks.authenticating(host.connection))
        assertFalse(callbacks.authenticated(overtaken))
        val current = Authenticated(host.connection, currentAttempt, "paired-key", preview)
        assertTrue(callbacks.authenticated(current))
        val newer = start(current)
        assertNull(callbacks.start(overtaken, Target.Dev, Dev, timeoutMs = 1_000))
        assertMatchesOnce(current, newer)
    }

    @Test fun an_authentication_that_ends_after_its_connection_was_replaced_is_ignored() = with(Fixture()) {
        val late = Authenticated(
            host.connection, checkNotNull(callbacks.authenticating(host.connection)), "paired-key", preview,
        )
        val current = authenticate(callbacks.opened())
        val newer = start(current)
        assertFalse(callbacks.authenticated(late))
        assertMatchesOnce(current, newer)
    }

    @Test fun starting_an_authentication_keeps_the_session_in_use() = with(Fixture()) {
        checkNotNull(callbacks.authenticating(host.connection))
        assertMatchesOnce(host, id)
    }

    @Test fun authentication_completion_requires_its_connection_as_well_as_its_attempt() = with(Fixture()) {
        val attempt = checkNotNull(callbacks.authenticating(host.connection))
        val otherConnection = Connection()
        assertFalse(callbacks.authenticated(Authenticated(otherConnection, attempt, "paired-key", preview)))
        val current = Authenticated(host.connection, attempt, "paired-key", preview)
        assertTrue(callbacks.authenticated(current))
        assertMatchesOnce(current, start(current))
    }

    @Test fun refusal_requires_the_exact_authenticated_host_identity() = with(Fixture()) {
        assertFalse(callbacks.refused(Authenticated(host.connection, host.session, "other-key", preview), id))
        assertMatchesOnce(host, id)
    }

    @Test fun every_connection_and_authentication_gets_its_own_marker() = with(Fixture()) {
        val again = authenticate(host.connection)
        assertNotSame(host.session, again.session)
        val reconnected = authenticate(callbacks.opened())
        assertNotSame(host.connection, reconnected.connection)
        assertNotSame(again.session, reconnected.session)
    }

    @Test fun each_active_request_callback_cancels_its_request_once() {
        for (event in oldRequestEvents.take(3)) with(Fixture()) {
            assertTrue(event.name, event.fire(this, id))
            assertEquals(event.name, Rejected, callbacks.receive(host, reply(id)))
            assertFalse(event.name, event.fire(this, id))
            assertMatchesOnce(host, start(host), event.name)
        }
    }

    @Test fun an_active_disconnect_ends_the_session_and_its_request() = with(Fixture()) {
        assertTrue(callbacks.disconnected(host.connection))
        assertFalse(callbacks.disconnected(host.connection))
        for (event in oldConnectionEvents) assertFalse(event.name, event.fire(this, id))
        val next = authenticate(callbacks.opened())
        assertEquals(Rejected, callbacks.receive(next, reply(id)))
        assertMatchesOnce(next, start(next))
    }

    @Test fun opening_a_connection_ends_the_old_session_before_the_new_one_is_authenticated() = with(Fixture()) {
        val opened = callbacks.opened()
        for (event in oldConnectionEvents) assertFalse(event.name, event.fire(this, id))
        val next = authenticate(opened)
        assertMatchesOnce(next, start(next))
    }

    @Test fun an_active_reauthentication_cancels_the_old_sessions_request() = with(Fixture()) {
        val next = authenticate(host.connection)
        for (source in listOf(host, next)) assertEquals(Rejected, callbacks.receive(source, reply(id)))
        assertFalse(callbacks.timedOut(id))
        assertMatchesOnce(next, start(next))
    }

    @Test fun a_session_without_the_capability_cancels_the_old_request_and_starts_none() = with(Fixture()) {
        val next = authenticate(host.connection, emptySet())
        for (source in listOf(host, next)) {
            assertEquals(Rejected, callbacks.receive(source, reply(id)))
            assertNull(callbacks.start(source, Target.Dev, Dev, timeoutMs = 1_000))
        }
    }

    @Test fun a_refusal_counts_only_from_the_session_that_made_the_request() = with(Fixture()) {
        val other = Fixture().host
        assertFalse(callbacks.refused(other, id))
        assertFalse(callbacks.refused(host, "another-request"))
        assertMatchesOnce(host, id)
    }

    @Test fun a_rejected_reply_or_start_keeps_the_request() = with(Fixture()) {
        assertEquals(Rejected, callbacks.receive(host, reply(id).copy(tag = "dev-499")))
        assertNull(callbacks.start(host, Target.Release, Dev, timeoutMs = 1_000))
        assertNull(callbacks.start(host, Target.Dev, Dev, timeoutMs = 0))
        assertMatchesOnce(host, id)
    }

    @Test fun stale_callbacks_do_not_move_the_recorded_deadline() {
        for ((at, verdict) in listOf(1_999L to Matched, 2_000L to Rejected)) with(Fixture()) {
            now = 1_000
            val newer = start(host)
            now = 1_500
            for (event in oldRequestEvents) assertFalse(event.name, event.fire(this, newer))
            now = at
            assertEquals("at=$at", verdict, callbacks.receive(host, reply(newer)))
        }
    }

    @Test fun an_old_reply_at_a_new_request_deadline_does_not_clear_its_ownership() = with(Fixture()) {
        now = 1_000
        val newer = start(host)
        now = 2_000
        assertEquals(Rejected, callbacks.receive(host, reply(id)))
        assertTrue(callbacks.timedOut(newer))
    }

    @Test fun an_old_session_reply_at_a_new_request_deadline_does_not_clear_its_ownership() = with(Fixture()) {
        val current = authenticate(host.connection)
        now = 1_000
        val newer = start(current)
        now = 2_000
        assertEquals(Rejected, callbacks.receive(host, reply(newer)))
        assertTrue(callbacks.timedOut(newer))
    }

    @Test fun a_reentrant_start_cannot_overwrite_a_newer_start() = with(Fixture()) {
        var nested: String? = null
        var entered = false
        onClock = {
            if (!entered) {
                entered = true
                nested = callbacks.start(host, Target.Dev, Dev, timeoutMs = 1_000)
            }
        }
        assertNull(callbacks.start(host, Target.Dev, Dev, timeoutMs = 1_000))
        assertMatchesOnce(host, checkNotNull(nested))
    }

    @Test fun reentrant_validation_cannot_consume_a_replacement_request() = with(Fixture()) {
        var nested: String? = null
        var entered = false
        val sandboxes = object : AbstractList<VerifiedPreview.Sandbox>() {
            override val size: Int
                get() {
                    if (!entered) {
                        entered = true
                        nested = start(host)
                    }
                    return 0
                }

            override fun get(index: Int): VerifiedPreview.Sandbox = error("empty")
        }
        assertEquals(Rejected, callbacks.receive(host, reply(id).copy(interrupts = Interrupts(true, sandboxes))))
        assertMatchesOnce(host, checkNotNull(nested))
    }

    @Test fun reentrant_validation_can_match_a_different_replacement_request_once() = with(Fixture()) {
        var nested: String? = null
        var nestedVerdict: VerifiedPreview.Verdict? = null
        var entered = false
        val sandboxes = object : AbstractList<VerifiedPreview.Sandbox>() {
            override val size: Int
                get() {
                    if (!entered) {
                        entered = true
                        nested = start(host)
                        nestedVerdict = callbacks.receive(host, reply(checkNotNull(nested)))
                    }
                    return 0
                }

            override fun get(index: Int): VerifiedPreview.Sandbox = error("empty")
        }
        assertEquals(Rejected, callbacks.receive(host, reply(id).copy(interrupts = Interrupts(true, sandboxes))))
        assertEquals(Matched, nestedVerdict)
        assertEquals(Rejected, callbacks.receive(host, reply(checkNotNull(nested))))
    }

    @Test fun stale_request_delivery_is_rejected_before_clock_or_reservation() = with(Fixture()) {
        val newer = start(host)
        var nested: VerifiedPreview.Verdict? = null
        var entered = false
        onClock = {
            if (!entered) {
                entered = true
                nested = callbacks.receive(host, reply(newer))
            }
        }
        assertEquals(Rejected, callbacks.receive(host, reply(id)))
        assertFalse("stale request must be rejected before the clock callback", entered)
        assertNull(nested)
        onClock = {}
        assertMatchesOnce(host, newer)
    }

    @Test fun stale_session_delivery_is_rejected_before_clock_or_reservation() = with(Fixture()) {
        val current = authenticate(host.connection)
        val newer = start(current)
        var nested: VerifiedPreview.Verdict? = null
        var entered = false
        onClock = {
            if (!entered) {
                entered = true
                nested = callbacks.receive(current, reply(newer))
            }
        }
        assertEquals(Rejected, callbacks.receive(host, reply(newer)))
        assertFalse("stale session must be rejected before the clock callback", entered)
        assertNull(nested)
        onClock = {}
        assertMatchesOnce(current, newer)
    }

    @Test fun reentrant_receive_cannot_match_the_same_request_twice() = with(Fixture()) {
        var nested: VerifiedPreview.Verdict? = null
        var entered = false
        onClock = {
            if (!entered) {
                entered = true
                nested = callbacks.receive(host, reply(id))
            }
        }
        assertEquals(Rejected, callbacks.receive(host, reply(id)))
        assertEquals(Matched, nested)
        assertEquals(Rejected, callbacks.receive(host, reply(id)))
    }

    @Test fun a_valid_reentrant_reply_survives_an_invalid_outer_reply() = with(Fixture()) {
        var nested: VerifiedPreview.Verdict? = null
        var entered = false
        val sandboxes = object : AbstractList<VerifiedPreview.Sandbox>() {
            override val size: Int
                get() {
                    if (!entered) {
                        entered = true
                        nested = callbacks.receive(host, reply(id))
                    }
                    return 257
                }

            override fun get(index: Int): VerifiedPreview.Sandbox = error("oversized list")
        }
        val invalidOuter = reply(id).copy(interrupts = Interrupts(true, sandboxes))
        assertEquals(Rejected, callbacks.receive(host, invalidOuter))
        assertEquals(Matched, nested)
        assertEquals(Rejected, callbacks.receive(host, reply(id)))
    }

    @Test fun a_timer_that_ends_after_a_late_reply_cancels_only_its_own_request() {
        with(Fixture()) {
            now = 1_500
            assertEquals(Rejected, callbacks.receive(host, reply(id)))
            assertFalse(callbacks.timedOut(id))
        }
        with(Fixture()) {
            now = 1_500
            assertEquals(Rejected, callbacks.receive(host, reply(id)))
            assertFalse(callbacks.timedOut(id))
            assertFalse(callbacks.invalidated(id))
            assertFalse(callbacks.refused(host, id))
        }
        with(Fixture()) {
            now = 1_500
            assertEquals(Rejected, callbacks.receive(host, reply(id)))
            val newer = start(host)
            assertFalse(callbacks.timedOut(id))
            assertMatchesOnce(host, newer)
        }
    }

    @Test fun waiting_does_not_renew_a_confirmations_receipt_time() = with(Fixture()) {
        val followed = checkNotNull(callbacks.start(host, Target.Followed, Dev, timeoutMs = 2_000))
        fun received(at: Long) = reply(followed).copy(
            target = Target.Followed, confirm = Confirmation("opaque", 1uL, receivedElapsedMs = at),
        )
        val early = received(at = 500)
        for (time in listOf(500L, 1_499L, 1_500L, 2_499L)) {
            now = time
            assertEquals("now=$time", Rejected, callbacks.receive(host, early))
        }
        assertEquals(Matched, callbacks.receive(host, received(at = 1_500)))
    }

    /**
     * Holds [first] at its clock read, inside the adapter, and runs [second] on another thread until
     * it waits for the lock. So [second] always arrives in the middle of [first].
     */
    private fun <A, B> Fixture.overlap(first: () -> A, second: () -> B): Pair<A, B> {
        val inClock = CountDownLatch(1)
        val release = CountDownLatch(1)
        onClock = {
            inClock.countDown()
            check(release.await(10, SECONDS))
        }
        val a = FutureTask(first)
        val b = FutureTask(second)
        try {
            Thread(a).apply { isDaemon = true }.start()
            assertTrue(inClock.await(10, SECONDS))
            val waiting = Thread(b).apply { isDaemon = true; start() }
            val giveUp = System.nanoTime() + SECONDS.toNanos(5)
            while (waiting.state != Thread.State.BLOCKED) {
                check(!b.isDone) { "the second callback did not wait for the first" }
                check(System.nanoTime() < giveUp) { "the second callback never reached the lock" }
                Thread.sleep(1)
            }
        } finally {
            release.countDown()
        }
        return (a.get(10, SECONDS) to b.get(10, SECONDS)).also { onClock = {} }
    }

    @Test fun a_callback_during_a_start_cannot_cancel_the_request_being_started() {
        for (event in oldRequestEvents) with(Fixture()) {
            val (newer, acted) = overlap({ start(host) }, { event.fire(this, id) })
            assertFalse(event.name, acted)
            assertMatchesOnce(host, newer, event.name)
        }
    }

    @Test fun a_callback_during_a_match_finds_the_request_already_ended() {
        for (event in oldRequestEvents) with(Fixture()) {
            val (verdict, acted) = overlap({ callbacks.receive(host, reply(id)) }, { event.fire(this, id) })
            assertEquals(event.name, Matched, verdict)
            assertFalse(event.name, acted)
            assertMatchesOnce(host, start(host), event.name)
        }
    }

    @Test fun a_disconnect_during_a_match_retires_the_completed_session() = with(Fixture()) {
        val (verdict, disconnected) = overlap(
            { callbacks.receive(host, reply(id)) },
            { callbacks.disconnected(host.connection) },
        )
        assertEquals(Matched, verdict)
        assertTrue(disconnected)
        val next = authenticate(callbacks.opened())
        assertEquals(Rejected, callbacks.receive(next, reply(id)))
        assertMatchesOnce(next, start(next))
    }

    @Test fun reauthentication_waiting_during_a_start_retires_that_request() = with(Fixture()) {
        val next = Authenticated(host.connection, checkNotNull(callbacks.authenticating(host.connection)), "paired-key", preview)
        val (started, accepted) = overlap({ start(host) }, { callbacks.authenticated(next) })
        assertTrue(accepted)
        assertEquals(Rejected, callbacks.receive(next, reply(started)))
        assertMatchesOnce(next, start(next))
    }

    @Test fun reauthentication_waiting_during_a_match_keeps_the_match_one_shot() = with(Fixture()) {
        val next = Authenticated(host.connection, checkNotNull(callbacks.authenticating(host.connection)), "paired-key", preview)
        val (verdict, accepted) = overlap({ callbacks.receive(host, reply(id)) }, { callbacks.authenticated(next) })
        assertEquals(Matched, verdict)
        assertTrue(accepted)
        assertEquals(Rejected, callbacks.receive(next, reply(id)))
        assertMatchesOnce(next, start(next))
    }

    @Test fun a_start_during_a_disconnect_or_replacement_leaves_no_request_behind() = with(Fixture()) {
        for (end in listOf<Fixture.() -> Unit>(
            { assertTrue(callbacks.disconnected(host.connection)) },
            { callbacks.opened() },
        )) with(Fixture()) {
            val (started, _) = overlap({ start(host) }, { end() })
            assertEquals(Rejected, callbacks.receive(host, reply(started)))
            val next = authenticate(callbacks.opened())
            assertEquals(Rejected, callbacks.receive(next, reply(started)))
            assertFalse(callbacks.timedOut(started))
            assertMatchesOnce(next, start(next))
        }
    }
}
