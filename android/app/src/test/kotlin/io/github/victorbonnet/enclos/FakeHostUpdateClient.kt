package io.github.victorbonnet.enclos

internal class MemoryUpdateReceipts : HostUpdateReceiptStore {
    var fail = false
    @Volatile
    override var receipt: HostUpdateReceipt? = null
        private set

    @Synchronized
    override fun reserve(receipt: HostUpdateReceipt): Boolean {
        if (fail || this.receipt != null) return false
        this.receipt = receipt
        return true
    }

    @Synchronized
    override fun releaseIfMatching(receipt: HostUpdateReceipt): Boolean {
        if (this.receipt != receipt) return false
        this.receipt = null
        return true
    }
}

/** One scripted offer and admission. No real host, durable evidence or transport. */
internal class FakeHostUpdateClient(
    private val issued: HostUpdatePreview,
    private val now: () -> Long,
) : HostUpdateClient {
    var current = issued
    var response: HostUpdatePreview? = issued
    var defer = false
    val replies = mutableListOf<() -> Unit>()
    val calls = mutableListOf<String>()
    var refuse = false
    var dropReply = false
    var ambiguousBeforeAdmission = false
    var unadmittedStatus = HostUpdateOutcome.Unknown
    private var ambiguous: HostUpdateReceipt? = null
    var evidence: HostUpdateOutcome? = HostUpdateOutcome.Accepted
    private var admitted: HostUpdateReceipt? = null
    var admissions = 0
        private set

    override fun preview(identity: HostUpdateIdentity, reply: (HostUpdatePreview?) -> Unit) {
        calls += "preview"
        val snapshot = response?.takeIf { it == issued }
        if (defer) replies += { reply(snapshot) } else reply(snapshot)
    }

    @Synchronized
    override fun confirm(receipt: HostUpdateReceipt, token: String): HostUpdateOutcome {
        calls += "confirm ${receipt.operationId}"
        if (refuse || receipt.identity != issued.identity || token != issued.token) return HostUpdateOutcome.NotStarted
        if (admitted == receipt) return evidence ?: HostUpdateOutcome.Unknown
        if (admitted != null || current != issued || now() >= issued.expiresAtElapsedMs) {
            return HostUpdateOutcome.NotStarted
        }
        if (ambiguousBeforeAdmission) {
            ambiguous = receipt
            return HostUpdateOutcome.Unknown
        }
        admitted = receipt
        admissions++
        return if (dropReply) HostUpdateOutcome.Unknown else HostUpdateOutcome.Accepted
    }

    override fun status(receipt: HostUpdateReceipt): HostUpdateOutcome {
        calls += "status ${receipt.operationId}"
        return when (receipt) {
            admitted -> evidence ?: HostUpdateOutcome.Unknown
            ambiguous -> unadmittedStatus
            else -> HostUpdateOutcome.Unknown
        }
    }
}
