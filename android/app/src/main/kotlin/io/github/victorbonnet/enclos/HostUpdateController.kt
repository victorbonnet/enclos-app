package io.github.victorbonnet.enclos

// Local simulation boundary only. No wire format, capability announcement or app binding.
internal data class HostUpdateIdentity(val host: String, val device: String, val person: String)
internal data class HostUpdateReceipt(val identity: HostUpdateIdentity, val operationId: String)

internal interface HostUpdateReceiptStore {
    val receipt: HostUpdateReceipt?

    /** Atomically fill the one empty slot. A duplicate or write failure returns false. */
    fun reserve(receipt: HostUpdateReceipt): Boolean

    /** Release only this matching reservation when no confirm was sent or admission was refused. */
    fun releaseIfMatching(receipt: HostUpdateReceipt): Boolean
}

internal enum class HostUpdateOutcome { Unknown, NotStarted, Accepted, Running, Updated, Restored, Interrupted }

internal data class HostUpdatePreview(
    val identity: HostUpdateIdentity,
    val token: String,
    val expiresAtElapsedMs: Long,
    val installed: InstalledBuild,
    val target: InstalledBuild,
    val generation: Long,
    val hostName: String,
    val hostLine: String,
    val notes: String,
    val workflow: String,
    val commit: String,
    val verified: Boolean,
    val affected: String,
    val affectedNow: String,
    val complete: Boolean,
) {
    fun presentation(): HostUpdatePresentation? {
        if (!verified || !complete || generation < 0 || installed.build < 0 || target.build < 0 ||
            !token.fits(256) || !hostName.fits() || !hostLine.fits(256) || !commit.fits() ||
            !installed.version.fits() || !target.version.fits() || !workflow.fits(256) ||
            !notes.fits(4096) || !affected.fits(4096) || !affectedNow.fits(4096)
        ) return null
        return HostUpdatePresentation(
            hostLine, hostName, target.track, installed.line, target.line, target.version,
            notes, workflow, commit, "SHA-256 verified", affected, affectedNow,
        )
    }
}

private fun String.fits(limit: Int = 128) =
    length <= limit && isNotBlank() && none { it.isISOControl() } && encodeToByteArray().size <= limit

internal interface HostUpdateClient {
    // A callback belongs to one request. Null means no usable preview.
    fun preview(identity: HostUpdateIdentity, reply: (HostUpdatePreview?) -> Unit)
    fun confirm(receipt: HostUpdateReceipt, token: String): HostUpdateOutcome
    fun status(receipt: HostUpdateReceipt): HostUpdateOutcome
}

/**
 * One simulated operation, with serialized UI events and preview callbacks.
 * The synchronous results are scoped to their call. A transport would need
 * its own correlation and evidence checks before returning any outcome.
 */
internal class HostUpdateController(
    private val client: HostUpdateClient,
    private val store: HostUpdateReceiptStore,
    private val elapsedMs: () -> Long,
    initialTrack: UpdateTrack,
) {
    private var authenticated: HostUpdateIdentity? = null
    private var pending: Any? = null
    private var offer: HostUpdatePreview? = null
    private var reviewing = false

    var selection = initialTrack
        private set
    var outcome = HostUpdateOutcome.Unknown
        private set

    val presentation: HostUpdatePresentation?
        get() = liveOffer()?.presentation()
    val dialog: HostUpdatePresentation?
        get() = if (reviewing) presentation else null

    fun disconnect() {
        cancel()
        authenticated = null
        outcome = HostUpdateOutcome.Unknown
    }

    fun authenticated(identity: HostUpdateIdentity, supported: Boolean) {
        disconnect()
        if (!supported || !identity.host.fits() || !identity.device.fits() || !identity.person.fits()) return
        authenticated = identity
        store.receipt?.takeIf { it.identity == identity }?.let { receipt ->
            outcome = client.status(receipt)
            if (outcome == HostUpdateOutcome.NotStarted) store.releaseIfMatching(receipt)
        }
    }

    fun select(track: UpdateTrack) {
        if (selection != track) cancel()
        selection = track
    }

    fun cancel() {
        pending = null
        offer = null
        reviewing = false
    }

    fun requestPreview() {
        cancel()
        val identity = authenticated ?: return
        if (store.receipt != null) return
        val request = Any()
        pending = request
        client.preview(identity) { preview ->
            if (pending !== request) return@preview
            pending = null
            if (preview == null || preview.identity != identity || preview.target.track != selection) return@preview
            val now = elapsedMs()
            if (now >= 0 && preview.expiresAtElapsedMs > now &&
                preview.expiresAtElapsedMs - now <= 300_000 && preview.presentation() != null
            ) offer = preview
        }
    }

    private fun liveOffer() = offer?.takeIf {
        it.identity == authenticated && it.target.track == selection &&
            elapsedMs() < it.expiresAtElapsedMs && store.receipt == null
    }

    fun review() {
        reviewing = liveOffer() != null
    }

    fun install(operationId: String) {
        if (!reviewing) return
        val preview = liveOffer()
        cancel()
        if (preview == null || !operationId.fits()) return
        val receipt = HostUpdateReceipt(preview.identity, operationId)
        if (!store.reserve(receipt)) return
        if (elapsedMs() >= preview.expiresAtElapsedMs) {
            store.releaseIfMatching(receipt)
            return
        }
        outcome = client.confirm(receipt, preview.token)
        if (outcome == HostUpdateOutcome.NotStarted) store.releaseIfMatching(receipt)
        if (outcome == HostUpdateOutcome.Unknown) disconnect()
    }
}
