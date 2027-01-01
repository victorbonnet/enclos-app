package io.github.victorbonnet.enclos

import android.os.SystemClock
import io.github.victorbonnet.enclos.VerifiedPreview.Authenticated
import io.github.victorbonnet.enclos.VerifiedPreview.Connection
import io.github.victorbonnet.enclos.VerifiedPreview.Reply
import io.github.victorbonnet.enclos.VerifiedPreview.Session
import io.github.victorbonnet.enclos.VerifiedPreview.Target
import io.github.victorbonnet.enclos.VerifiedPreview.Verdict

/**
 * Applies one host's callbacks to its [PreviewRequests] only when they own the current work.
 * A callback names the connection, session or request it was created for. One that arrives after
 * its owner was replaced changes nothing and returns false or null.
 *
 * This decides ownership only: [VerifiedPreview.check] alone decides whether a reply matches, and
 * a match is no consent. Nothing in the app uses this yet.
 */
internal class PreviewCallbacks(elapsedMs: () -> Long = SystemClock::elapsedRealtime) {
    /** Private, so nothing can change the pending request without passing the ownership checks. */
    private val requests = PreviewRequests(elapsedMs)
    private var connection: Connection? = null
    private var attempt: Session? = null
    private var host: Authenticated? = null
    private var request: String? = null

    /** Call when opening a connection, which replaces any other. Its callbacks keep the returned marker. */
    @Synchronized
    fun opened(): Connection {
        clear()
        return Connection().also { connection = it }
    }

    /**
     * Call when an authentication starts, for the session that [authenticated] must name. It replaces
     * an unfinished attempt. The session in use, if any, stays until the new one is authenticated.
     */
    @Synchronized
    fun authenticating(connection: Connection): Session? {
        if (connection !== this.connection) return null
        return Session().also { attempt = it }
    }

    /** Accepts the latest attempt once, and cancels the previous session's request. */
    @Synchronized
    fun authenticated(host: Authenticated): Boolean {
        if (host.connection !== connection || host.session !== attempt) return false
        attempt = null
        request = null
        this.host = host
        requests.authenticated(host)
        return true
    }

    @Synchronized
    fun disconnected(connection: Connection): Boolean {
        if (connection !== this.connection) return false
        clear()
        return true
    }

    /** Returns the request's ID, which its later callbacks must name. A refused start keeps the current request. */
    @Synchronized
    fun start(source: Authenticated, target: Target, track: UpdateTrack, timeoutMs: Long): String? {
        if (host?.matches(source) != true) return null
        return requests.start(target, track, timeoutMs)?.also { request = it }
    }

    /** [source] is the session that delivered the reply. A match ends the request. */
    @Synchronized
    fun receive(source: Authenticated, reply: Reply): Verdict {
        val verdict = requests.receive(source, reply)
        if (verdict == Verdict.Matched || reply.of == request && !requests.hasPending(reply.of)) request = null
        return verdict
    }

    /** The host refused request [of], in a message that [source] delivered. */
    @Synchronized
    fun refused(source: Authenticated, of: String): Boolean = host?.matches(source) == true && cancel(of)

    /** The caller's timer for request [id] ended. The recorded deadline rejects late replies without it. */
    @Synchronized
    fun timedOut(id: String): Boolean = cancel(id)

    /** What request [id] was made for no longer holds. */
    @Synchronized
    fun invalidated(id: String): Boolean = cancel(id)

    private fun cancel(id: String): Boolean {
        if (id != request) return false
        request = null
        return requests.invalidate()
    }

    private fun clear() {
        connection = null
        attempt = null
        host = null
        request = null
        requests.disconnected()
    }
}
