package io.github.victorbonnet.enclos

import io.github.victorbonnet.enclos.UpdateTrack.Dev
import io.github.victorbonnet.enclos.UpdateTrack.Release
import io.github.victorbonnet.enclos.VerifiedPreview.Archive
import io.github.victorbonnet.enclos.VerifiedPreview.Authenticated
import io.github.victorbonnet.enclos.VerifiedPreview.Confirmation
import io.github.victorbonnet.enclos.VerifiedPreview.Connection
import io.github.victorbonnet.enclos.VerifiedPreview.Interrupts
import io.github.victorbonnet.enclos.VerifiedPreview.Pending
import io.github.victorbonnet.enclos.VerifiedPreview.Reply
import io.github.victorbonnet.enclos.VerifiedPreview.Sandbox
import io.github.victorbonnet.enclos.VerifiedPreview.Session
import io.github.victorbonnet.enclos.VerifiedPreview.Target
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict.Matched
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict.Rejected
import org.junit.Assert.assertEquals
import org.junit.Test

/** Synthetic decoded frames from enclos 09d40fd3 and core-ffi's verified_previews fixtures. */
class VerifiedPreviewTest {
    private val connection = Connection()
    private val session = Session()
    private fun authenticated(
        connection: Connection = this.connection,
        session: Session = this.session,
        hostKey: String = "paired-key",
        capabilities: Set<String> = setOf("host.update.verified_preview.v1"),
    ) = Authenticated(connection, session, hostKey, capabilities)

    private val host = authenticated()
    private val pending = Pending(host, "req-1", Target.Followed, Dev, deadlineElapsedMs = 10_000)
    private val token = Confirmation("opaque", 300uL, receivedElapsedMs = 0)
    private val dev = Reply(
        "reply-1", "req-1", Target.Followed, Dev, "dev-498", 497u, 498u,
        Interrupts(true, listOf(Sandbox("home", 3u))),
        Archive(
            "6612aaa38c8211eea884c4b6f40296ce73600597b24a7fbbe81485b87809b721",
            "ed08350c91d916e9ebc18cb789b76c59b6cff756", Dev, "x86_64-unknown-linux-musl",
        ),
        token,
    )
    private val release = dev.copy(track = Release, tag = "v0.9.0", archive = dev.archive.copy(workflow = Release))

    private fun check(
        reply: Reply = dev,
        waiting: Pending? = pending,
        current: Authenticated? = host,
        source: Authenticated = host,
        now: Long = 9_999,
    ) = VerifiedPreview.check(waiting, current, source, reply, now)

    @Test fun named_tracks_match_only_before_the_recorded_elapsed_deadline() {
        for (track in listOf(Release, Dev)) {
            val target = if (track == Release) Target.Release else Target.Dev
            val named = (if (track == Release) release else dev).copy(target = target, confirm = null)
            val request = pending.copy(target = target, track = track, deadlineElapsedMs = 10_000)
            assertEquals(track.toString(), Matched, check(named, request, now = 9_999))
            assertEquals(track.toString(), Rejected, check(named, request, now = 10_000))
            assertEquals(track.toString(), Rejected, check(named, request, now = -1))
        }
    }

    @Test fun followed_and_named_previews_match_only_the_requested_target_and_track() {
        for ((target, followed) in listOf(Target.Release to release, Target.Dev to dev)) {
            val request = pending.copy(track = followed.track)
            val named = followed.copy(target = target, confirm = null)
            val namedRequest = request.copy(target = target)
            assertEquals(Matched, check(followed, request))
            assertEquals(Matched, check(named, namedRequest))
            assertEquals(Rejected, check(named, request))
            assertEquals(Rejected, check(followed, namedRequest))
            assertEquals(Rejected, check(named.copy(confirm = token), namedRequest))
            assertEquals(Rejected, check(followed.copy(confirm = null), request))
        }
        assertEquals(Rejected, check(release))
        assertEquals(Rejected, check(dev.copy(target = Target.Release, confirm = null), pending.copy(target = Target.Release)))
    }

    @Test fun only_the_exact_capability_counts_even_when_all_session_fields_agree() {
        assertEquals(Matched, check())
        for (words in listOf(
            emptySet(), setOf("host.update", "host.update.track_preview"),
            setOf("host.update.verified_preview"), setOf("host.update.verified_preview.v2"),
            setOf("host.update.verified_preview.V1"),
        )) {
            val other = authenticated(capabilities = words)
            assertEquals(words.toString(), Rejected, check(dev, pending.copy(origin = other), other, other))
            assertEquals(Rejected, check(waiting = pending.copy(origin = other)))
            assertEquals(Rejected, check(current = other))
            assertEquals(Rejected, check(source = other))
        }
    }

    @Test fun both_request_and_delivery_must_belong_to_the_current_authenticated_host() {
        assertEquals(Matched, check())
        assertEquals(Rejected, check(current = null))
        val blank = authenticated(hostKey = "   ")
        assertEquals(Rejected, check(dev, pending.copy(origin = blank), blank, blank))
        for (other in listOf(
            authenticated(connection = Connection()), authenticated(hostKey = "other-key"),
            authenticated(session = Session()), authenticated(Connection(), Session()),
        )) {
            assertEquals(Rejected, check(source = other))
            assertEquals(Rejected, check(current = other, source = other))
            val fresh = pending.copy(origin = other, requestId = "req-2")
            val reply = dev.copy(of = "req-2")
            assertEquals(Rejected, check(reply, fresh, other, host))
            assertEquals(Matched, check(reply, fresh, other, other))
        }
    }

    @Test fun supersession_replaces_the_only_pending_id() {
        assertEquals(Rejected, check(waiting = null))
        assertEquals(Matched, check())
        val next = pending.copy(requestId = "req-2")
        assertEquals(Rejected, check(dev.copy(id = "req-2"), next))
        assertEquals(Rejected, check(dev, next))
        assertEquals(Matched, check(dev.copy(of = "req-2"), next))
    }

    @Test fun the_same_reply_expires_at_the_recorded_monotonic_deadline() {
        assertEquals(Matched, check(now = 9_999))
        assertEquals(Rejected, check(now = 10_000))
        assertEquals(Rejected, check(now = 10_001))
        assertEquals(Rejected, check(now = -1))
    }

    @Test fun waiting_cannot_make_a_short_confirmation_cover_the_request_deadline() {
        val early = dev.copy(confirm = Confirmation("opaque", 1uL, receivedElapsedMs = 0))
        for (now in listOf(0L, 999L, 1_000L, 8_999L, 9_000L, 9_999L)) {
            assertEquals("now=$now", Rejected, check(early, now = now))
        }
    }

    @Test fun followed_deadline_must_fit_the_receipt_lifetime_up_to_300_seconds() {
        val short = dev.copy(confirm = Confirmation("opaque", 1uL, receivedElapsedMs = 9_000))
        assertEquals(Rejected, check(short, now = 8_999))
        assertEquals(Matched, check(short, now = 9_000))
        assertEquals(Matched, check(short, now = 9_999))
        assertEquals(Rejected, check(short, now = 10_000))
        assertEquals(Rejected, check(short, pending.copy(deadlineElapsedMs = 10_001), now = 9_999))
        val maxToken = dev.copy(confirm = Confirmation("x".repeat(256), 300uL, receivedElapsedMs = 0))
        assertEquals(Matched, check(maxToken, pending.copy(deadlineElapsedMs = 300_000), now = 0))
        val named = release.copy(target = Target.Release, confirm = null)
        assertEquals(Matched, check(named, pending.copy(target = Target.Release, track = Release, deadlineElapsedMs = 300_001), now = 0))
        assertEquals(Rejected, check(dev.copy(confirm = Confirmation("opaque", 0uL, 0))))
        assertEquals(Rejected, check(dev.copy(confirm = Confirmation("opaque", 301uL, 0))))
        assertEquals(Matched, check(waiting = pending.copy(deadlineElapsedMs = 300_000), now = 0))
        assertEquals(Rejected, check(waiting = pending.copy(deadlineElapsedMs = 300_001), now = 0))
    }

    /** Only the receipt differs: 300 s from -1 would still cover the deadline, so only its sign can reject. */
    @Test fun a_negative_receipt_time_is_rejected_even_when_its_lifetime_would_cover_the_deadline() {
        fun received(at: Long) = dev.copy(confirm = Confirmation("opaque", 300uL, receivedElapsedMs = at))
        for (now in listOf(0L, 9_999L)) {
            assertEquals("now=$now", Matched, check(received(0), now = now))
            assertEquals("now=$now", Rejected, check(received(-1), now = now))
        }
    }

    /**
     * The clock is at or after receipt and before the deadline, so neither can cause these rejections.
     * They catch an expiry clamped to Long.MAX_VALUE. They cannot catch plain wrapping addition: a
     * wrapped expiry is always before receipt, which [Confirmation.covers] rejects on its own.
     */
    @Test fun a_receipt_time_whose_expiry_would_overflow_is_rejected() {
        fun received(at: Long) = dev.copy(confirm = Confirmation("opaque", 300uL, receivedElapsedMs = at))
        val request = pending.copy(deadlineElapsedMs = Long.MAX_VALUE)
        val last = Long.MAX_VALUE - 300_000
        for (now in listOf(last + 1, Long.MAX_VALUE - 1)) {
            assertEquals("now=$now", Matched, check(received(last), request, now = now))
            assertEquals("now=$now", Rejected, check(received(last + 1), request, now = now))
        }
        assertEquals(Rejected, check(received(Long.MAX_VALUE - 500), request, now = Long.MAX_VALUE - 500))
        assertEquals(Rejected, check(received(Long.MAX_VALUE - 500), request, now = Long.MAX_VALUE - 1))
    }

    @Test fun both_ids_must_be_bounded_and_free_of_control_characters_even_when_of_matches() {
        val limit = "é".repeat(64)
        assertEquals(Matched, check(dev.copy(id = limit)))
        assertEquals(Matched, check(dev.copy(of = limit), pending.copy(requestId = limit)))
        for (id in listOf("", "reply\n1", "r".repeat(129), limit + "a")) {
            assertEquals(Rejected, check(dev.copy(id = id)))
            assertEquals(Rejected, check(dev.copy(of = id), pending.copy(requestId = id)))
        }
    }

    @Test fun contradictions_are_rejected_even_with_matching_request_and_session() {
        assertEquals(Matched, check())
        assertEquals(
            Matched,
            check(dev.copy(archive = dev.archive.copy(platform = "aarch64-unknown-linux-musl"))),
        )
        assertEquals(
            Matched,
            check(dev.copy(interrupts = Interrupts(true, List(256) { Sandbox("sandbox-$it", 1u) }))),
        )
        for (invalid in listOf(
            dev.copy(installed = 498u),
            dev.copy(offered = 496u, tag = "dev-496"),
            dev.copy(tag = "dev-499"),
            dev.copy(archive = dev.archive.copy(workflow = Release)),
            dev.copy(archive = dev.archive.copy(commit = "A".repeat(40))),
            dev.copy(archive = dev.archive.copy(sha256 = dev.archive.sha256.drop(1))),
            dev.copy(archive = dev.archive.copy(sha256 = "g" + dev.archive.sha256.drop(1))),
            dev.copy(archive = dev.archive.copy(platform = "unknown")),
            dev.copy(interrupts = Interrupts(true, List(257) { Sandbox("sandbox-$it", 1u) })),
            dev.copy(confirm = Confirmation(" ", 300uL, 0)),
            dev.copy(confirm = Confirmation("é".repeat(129), 300uL, 0)),
            dev.copy(confirm = Confirmation("bad\nvalue", 300uL, 0)),
        )) assertEquals(invalid.toString(), Rejected, check(invalid))

        val request = pending.copy(track = Release)
        assertEquals(Matched, check(release, request))
        for (tag in listOf("dev-498", "v0.09.0", "v0.9", "v0.9.18446744073709551616")) {
            assertEquals(tag, Rejected, check(release.copy(tag = tag), request))
        }
    }
}
