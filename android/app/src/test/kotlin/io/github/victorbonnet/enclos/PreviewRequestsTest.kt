package io.github.victorbonnet.enclos

import io.github.victorbonnet.enclos.UpdateTrack.Dev
import io.github.victorbonnet.enclos.VerifiedPreview.Archive
import io.github.victorbonnet.enclos.VerifiedPreview.Authenticated
import io.github.victorbonnet.enclos.VerifiedPreview.Connection
import io.github.victorbonnet.enclos.VerifiedPreview.Interrupts
import io.github.victorbonnet.enclos.VerifiedPreview.Reply
import io.github.victorbonnet.enclos.VerifiedPreview.Session
import io.github.victorbonnet.enclos.VerifiedPreview.Target
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict.Matched
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict.Rejected
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PreviewRequestsTest {
    private val connection = Connection()
    private fun authenticated() = Authenticated(
        connection, Session(), "paired-key", setOf("host.update.verified_preview.v1"),
    )
    private val host = authenticated()
    private var now = 500L
    private val requests = PreviewRequests { now }.apply { authenticated(host) }

    private fun start() = checkNotNull(requests.start(Target.Dev, Dev, timeoutMs = 1_000))

    private fun reply(of: String) = Reply(
        "reply", of, Target.Dev, Dev, "dev-498", 497u, 498u, Interrupts(true, emptyList()),
        Archive("a".repeat(64), "b".repeat(40), Dev, "x86_64-unknown-linux-musl"),
    )

    @Test fun concurrent_matching_replies_match_exactly_once() {
        val reply = reply(start())
        val pool = Executors.newFixedThreadPool(2)
        val ready = CyclicBarrier(2)
        try {
            val deliveries = List(2) {
                pool.submit<VerifiedPreview.Verdict> {
                    ready.await(5, SECONDS)
                    requests.receive(host, reply)
                }
            }
            val results = deliveries.map { it.get(10, SECONDS) }
            assertEquals(1, results.count { it == Matched })
            assertEquals(1, results.count { it == Rejected })
        } finally {
            pool.shutdownNow()
        }
    }

    private fun assertFreshAfter(old: String, current: Authenticated = host) {
        val fresh = start()
        assertNotEquals(old, fresh)
        assertEquals(Rejected, requests.receive(host, reply(old)))
        assertEquals(Matched, requests.receive(current, reply(fresh)))
    }

    @Test fun invalidation_discards_the_request_and_allows_another() {
        val old = start()
        requests.invalidate()
        assertEquals(Rejected, requests.receive(host, reply(old)))
        assertFreshAfter(old)
    }

    @Test fun starting_again_supersedes_the_previous_request() {
        assertFreshAfter(start())
    }

    @Test fun disconnect_requires_authentication_before_another_request() {
        val old = start()
        requests.disconnected()
        assertEquals(Rejected, requests.receive(host, reply(old)))
        assertNull(requests.start(Target.Dev, Dev, timeoutMs = 1_000))
        val next = authenticated()
        requests.authenticated(next)
        assertFreshAfter(old, next)
    }

    @Test fun reauthentication_on_the_same_connection_retires_the_old_request() {
        val old = start()
        val next = authenticated()
        requests.authenticated(next)
        assertEquals(Rejected, requests.receive(host, reply(old)))
        assertFreshAfter(old, next)
    }

    @Test fun a_wrong_session_or_inconsistent_reply_leaves_the_request_pending() {
        val reply = reply(start())
        assertEquals(Rejected, requests.receive(authenticated(), reply))
        assertEquals(Rejected, requests.receive(host, reply.copy(tag = "dev-499")))
        assertEquals(Matched, requests.receive(host, reply))
    }

    @Test fun expired_and_late_replies_cannot_consume_the_next_request() {
        val old = start()
        now += 1_000
        assertEquals(Rejected, requests.receive(host, reply(old)))

        val fresh = start()
        assertNotEquals(old, fresh)
        assertEquals(Rejected, requests.receive(host, reply(old)))
        assertEquals(Matched, requests.receive(host, reply(fresh)))
    }

    @Test fun mismatched_target_and_track_do_not_supersede_a_valid_request() {
        val valid = start()
        assertNull(requests.start(Target.Release, Dev, timeoutMs = 1_000))
        assertEquals(Matched, requests.receive(host, reply(valid)))
    }

    @Test fun invalid_deadlines_and_unsupported_sessions_cannot_start_requests() {
        assertNull(requests.start(Target.Dev, Dev, timeoutMs = 0))
        assertNull(requests.start(Target.Dev, Dev, timeoutMs = Long.MAX_VALUE))
        requests.authenticated(Authenticated(connection, Session(), "paired-key", emptySet()))
        assertNull(requests.start(Target.Dev, Dev, timeoutMs = 1_000))
    }

    @Test fun followed_preview_must_cover_the_original_deadline() {
        val id = checkNotNull(requests.start(Target.Followed, Dev, timeoutMs = 2_000))
        val followed = reply(id).copy(target = Target.Followed)
        fun received(seconds: ULong) = followed.copy(confirm = VerifiedPreview.Confirmation("opaque", seconds, now))
        now += 999
        assertEquals(Rejected, requests.receive(host, received(1uL)))
        assertEquals(Matched, requests.receive(host, received(2uL)))
    }
}
