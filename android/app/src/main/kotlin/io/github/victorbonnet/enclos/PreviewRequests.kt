package io.github.victorbonnet.enclos

import android.os.SystemClock
import io.github.victorbonnet.enclos.VerifiedPreview.Authenticated
import io.github.victorbonnet.enclos.VerifiedPreview.Pending
import io.github.victorbonnet.enclos.VerifiedPreview.Reply
import io.github.victorbonnet.enclos.VerifiedPreview.Target
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict
import java.util.UUID

/** One host's pending verified preview. A match only correlates a reply and grants no consent. */
internal class PreviewRequests(private val elapsedMs: () -> Long = SystemClock::elapsedRealtime) {
    private var current: Authenticated? = null
    private var pending: Pending? = null
    private var receiving = false

    /** Each authentication supplies a fresh session, even on the same connection. */
    @Synchronized
    fun authenticated(host: Authenticated) {
        pending = null
        current = host.takeIf { it.supportsPreview && it.hostKey.isNotBlank() }
    }

    @Synchronized
    fun disconnected() {
        pending = null
        current = null
    }

    @Synchronized
    fun invalidate(): Boolean {
        val hadPending = pending != null
        pending = null
        return hadPending
    }

    /** A successful start supersedes any previous request. Returns the ID to use on the request. */
    @Synchronized
    fun start(target: Target, track: UpdateTrack, timeoutMs: Long): String? {
        val host = current ?: return null
        val now = elapsedMs()
        if (now < 0 || timeoutMs <= 0 || timeoutMs > Long.MAX_VALUE - now ||
            target.namedTrack != null && target.namedTrack != track
        ) return null
        val id = UUID.randomUUID().toString()
        pending = Pending(host, id, target, track, now + timeoutMs)
        return id
    }

    @Synchronized
    fun hasPending(requestId: String) = pending?.requestId == requestId

    @Synchronized
    fun receive(source: Authenticated, reply: Reply): Verdict {
        if (receiving) return Verdict.Rejected
        receiving = true
        try {
            val request = pending ?: return Verdict.Rejected
            val now = elapsedMs()
            if (pending !== request) return Verdict.Rejected
            val verdict = VerifiedPreview.check(request, current, source, reply, now)
            if (verdict == Verdict.Matched || reply.of == request.requestId && now >= request.deadlineElapsedMs) pending = null
            return verdict
        } finally {
            receiving = false
        }
    }
}
