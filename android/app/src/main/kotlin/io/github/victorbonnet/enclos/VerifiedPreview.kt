package io.github.victorbonnet.enclos

/** Pure correlation of already decoded v1 host.update.verified_previewed replies. */
internal object VerifiedPreview {
    private const val CAPABILITY = "host.update.verified_preview.v1"

    enum class Target(val namedTrack: UpdateTrack?) {
        Followed(null), Release(UpdateTrack.Release), Dev(UpdateTrack.Dev)
    }

    /** Local identity markers. Allocate a fresh session on every authentication. */
    class Connection
    class Session

    class Authenticated(
        val connection: Connection,
        val session: Session,
        val hostKey: String,
        capabilities: Set<String>,
    ) {
        val supportsPreview = capabilities.any { it == CAPABILITY }

        fun matches(other: Authenticated) =
            supportsPreview && other.supportsPreview && connection === other.connection &&
                session === other.session && hostKey.isNotBlank() && hostKey == other.hostKey
    }

    data class Pending(
        val origin: Authenticated,
        val requestId: String,
        val target: Target,
        val track: UpdateTrack,
        val deadlineElapsedMs: Long,
    )

    data class Archive(val sha256: String, val commit: String, val workflow: UpdateTrack, val platform: String)
    data class Sandbox(val sandbox: String, val services: UInt, val activity: ULong? = null)
    data class Interrupts(val bridge: Boolean, val sandboxes: List<Sandbox>)

    /** Bind expiry once at receipt on the request's monotonic clock. Discard the opaque field. */
    class Confirmation(
        preview: String,
        expiresIn: ULong,
        private val receivedElapsedMs: Long,
    ) {
        private val expiresAtElapsedMs = if (
            preview.isNotBlank() && preview.bounded(256) && expiresIn in 1uL..300uL &&
            receivedElapsedMs >= 0
        ) {
            val lifetimeMs = expiresIn.toLong() * 1_000
            if (receivedElapsedMs <= Long.MAX_VALUE - lifetimeMs) receivedElapsedMs + lifetimeMs else null
        } else null

        fun covers(deadlineElapsedMs: Long, nowElapsedMs: Long): Boolean {
            val expiry = expiresAtElapsedMs ?: return false
            return nowElapsedMs in receivedElapsedMs until expiry &&
                nowElapsedMs < deadlineElapsedMs && deadlineElapsedMs <= expiry
        }
    }

    data class Reply(
        val id: String,
        val of: String,
        val target: Target,
        val track: UpdateTrack,
        val tag: String,
        val installed: UInt,
        val offered: UInt,
        val interrupts: Interrupts,
        val archive: Archive,
        val confirm: Confirmation? = null,
    )

    /** A match describes correlation only. It carries no token, consent or action. */
    enum class Verdict { Matched, Rejected }

    /**
     * Supply only the current pending request (replace with a fresh ID on supersession)
     * and the current authenticated session, or null when disconnected. [source] is
     * the session that delivered the reply. Relative expires_in cannot renew a deadline.
     * The caller must atomically consume [pending] after [Verdict.Matched].
     * This pure check is not one-shot.
     */
    fun check(
        pending: Pending?,
        current: Authenticated?,
        source: Authenticated,
        reply: Reply,
        nowElapsedMs: Long,
    ): Verdict {
        if (pending == null || current == null || !current.matches(source) || !current.matches(pending.origin) ||
            nowElapsedMs < 0 || nowElapsedMs >= pending.deadlineElapsedMs ||
            reply.of != pending.requestId || reply.target != pending.target || reply.track != pending.track ||
            !reply.consistent(pending.deadlineElapsedMs, nowElapsedMs)
        ) return Verdict.Rejected
        return Verdict.Matched
    }

    private fun Reply.consistent(deadlineElapsedMs: Long, nowElapsedMs: Long): Boolean {
        if (!id.bounded(128) || !of.bounded(128) || offered <= installed || interrupts.sandboxes.size > 256) return false
        if (target == Target.Followed) {
            if (confirm?.covers(deadlineElapsedMs, nowElapsedMs) != true) return false
        } else if (confirm != null || target.namedTrack != track) return false

        if (archive.workflow != track || !archive.sha256.hex(64) || !archive.commit.hex(40)) return false
        if (archive.platform != "x86_64-unknown-linux-musl" && archive.platform != "aarch64-unknown-linux-musl") return false
        return when (track) {
            UpdateTrack.Dev -> tag == "dev-$offered"
            UpdateTrack.Release -> tag.startsWith('v') && tag.drop(1).split('.', limit = 4).let { parts ->
                parts.size == 3 && parts.all { it.toULongOrNull()?.toString() == it }
            }
        }
    }

    private fun String.bounded(bytes: Int) =
        isNotEmpty() && length <= bytes && encodeToByteArray().size <= bytes && none { it.isISOControl() }

    private fun String.hex(size: Int) = length == size && all { it in '0'..'9' || it in 'a'..'f' }
}
