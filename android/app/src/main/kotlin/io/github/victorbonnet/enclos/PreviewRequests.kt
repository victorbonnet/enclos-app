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
    private val receiving = mutableSetOf<String>()
    private var generation = Any()

    /** Each authentication supplies a fresh session, even on the same connection. */
    @Synchronized
    fun authenticated(host: Authenticated) {
        generation = Any()
        pending = null
        current = host.takeIf { it.supportsPreview && it.hostKey.isNotBlank() }
    }

    @Synchronized
    fun disconnected() {
        generation = Any()
        pending = null
        current = null
    }

    @Synchronized
    fun invalidate(): Boolean {
        val hadPending = pending != null
        if (hadPending) generation = Any()
        pending = null
        return hadPending
    }

    /** A successful start supersedes any previous request. Returns the ID to use on the request. */
    @Synchronized
    fun start(target: Target, track: UpdateTrack, timeoutMs: Long): String? {
        val host = current ?: return null
        val generation = this.generation
        val now = elapsedMs()
        if (current !== host || this.generation !== generation || now < 0 || timeoutMs <= 0 || timeoutMs > Long.MAX_VALUE - now ||
            target.namedTrack != null && target.namedTrack != track
        ) return null
        val id = UUID.randomUUID().toString()
        pending = Pending(host, id, target, track, now + timeoutMs)
        this.generation = Any()
        return id
    }

    @Synchronized
    fun hasPending(requestId: String) = pending?.requestId == requestId

    @Synchronized
    fun receive(source: Authenticated, reply: Reply): Verdict {
        val request = pending ?: return Verdict.Rejected
        // Reject stale deliveries before reserving the pending ID: validation may reenter receive,
        // and a stale outer callback must not suppress a valid reply for this request.
        if (current?.matches(source) != true || reply.of != request.requestId) return Verdict.Rejected
        if (!receiving.add(request.requestId)) return Verdict.Rejected
        try {
            val generation = this.generation
            val now = elapsedMs()
            if (pending !== request || this.generation !== generation) return Verdict.Rejected
            val verdict = VerifiedPreview.check(request, current, source, reply, now)
            if (pending !== request || this.generation !== generation) return Verdict.Rejected
            if (verdict == Verdict.Matched || current?.matches(source) == true && reply.of == request.requestId && now >= request.deadlineElapsedMs) {
                pending = null
                this.generation = Any()
            }
            return verdict
        } finally {
            receiving.remove(request.requestId)
        }
    }
}
