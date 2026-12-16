package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONObject

/** The bridge previews, runs and reports runtime updates for the host's person (enclos ADR 0074). */
internal const val RUNTIME_UPDATE_CAPABILITY = "runtime.update"

/** What updating a sandbox's runtime would interrupt, as its host read it once. */
data class UpdatePreview(
    /** What confirming sends back: opaque, for this device, and good for one update. */
    val token: String,
    val runtime: String,
    val installed: String?,
    val available: String?,
    /** How many agents reported work in progress; null when the host cannot tell, which is not zero. */
    val activity: Int?,
    /** Destinations the runtime uses that the sandbox's policy does not allow. */
    val policyMissing: List<String>,
)

/** A sandbox's services after an update, as its host observed them. */
enum class UpdatedServices { Running, Paused, None, Unknown }

/** Why an update that ended did not finish. */
enum class UpdateFailure { UpdaterFailed, TimedOut, NotCompleted, Unknown }

/** Where a sandbox's runtime update stands on this phone. */
sealed interface RuntimeUpdate {
    /** The host reads what the update would interrupt. */
    data class Reading(val request: String) : RuntimeUpdate

    /** The host could not preview it, and says why. Nothing was changed. */
    data class NoPreview(val why: String) : RuntimeUpdate

    /** The person decides. [error] is set when the phone could not save the update before sending. */
    data class Confirm(val preview: UpdatePreview, val error: String? = null) : RuntimeUpdate

    /** Confirmed; the host has not said it took the update. */
    data class Submitting(val operation: String) : RuntimeUpdate

    /** The host took the update, which has not ended. */
    data class Running(val operation: String) : RuntimeUpdate

    /** [recorded] is whether the host recorded the update's end in its audit log; null when unknown. */
    data class Finished(val version: String?, val services: UpdatedServices, val recorded: Boolean?) : RuntimeUpdate

    data class Failed(val why: UpdateFailure, val services: UpdatedServices) : RuntimeUpdate

    /** A stop on the host cancelled it. */
    data class Cancelled(val services: UpdatedServices) : RuntimeUpdate

    /** Not started, as the sandbox is no longer what the preview showed, or the host no longer holds it. */
    data object PreviewChanged : RuntimeUpdate

    /** Not started, with nothing changed; [why] in the host's words, when it gave some. */
    data class NotStarted(val why: String?) : RuntimeUpdate

    /** It may have run, or still run. [asked]: the host itself cannot say, so asking again tells nothing new. */
    data class Unknown(val operation: String, val asked: Boolean) : RuntimeUpdate
}

/** Whether the host told how it ended: nothing it says later of the same update changes that. */
internal val RuntimeUpdate.ended: Boolean
    get() = this is RuntimeUpdate.Finished || this is RuntimeUpdate.Failed || this is RuntimeUpdate.Cancelled ||
        this is RuntimeUpdate.PreviewChanged || this is RuntimeUpdate.NotStarted

/**
 * Where the id of the update last confirmed for each `host/sandbox` is kept, until the person
 * puts its result away: an app that ends before they read it asks the host again.
 */
internal interface UpdateReceipts {
    fun all(): Map<String, String>
    /** Durably records [operation] for [address] before sending; returns false if it could not be saved. */
    fun keep(address: String, operation: String): Boolean
    fun drop(address: String)

    class InMemory : UpdateReceipts {
        private val kept = mutableMapOf<String, String>()
        override fun all() = kept.toMap()
        override fun keep(address: String, operation: String): Boolean {
            kept[address] = operation
            return true
        }
        override fun drop(address: String) { kept.remove(address) }
    }
}

/** SharedPreferences.commit updates its in-memory map even when its disk write fails. Restore the
 * previous receipt in memory before reporting failure, so an unsent operation cannot replace it. */
internal fun saveUpdateReceipt(operation: String, previous: String?, write: (String?) -> Boolean): Boolean {
    if (write(operation)) return true
    write(previous)
    return false
}

/**
 * Runtime updates asked from this phone: a preview, the person's confirmation,
 * and what the host says became of it. A confirmation is sent once and never
 * again: after a lost connection or a restart of the app, only its status is asked.
 */
internal class RuntimeUpdates(
    private val connected: (String) -> Boolean,
    private val send: (String, JSONObject) -> Boolean,
    private val receipts: UpdateReceipts = UpdateReceipts.InMemory(),
) {
    /** By `host/sandbox`. */
    val states = mutableStateMapOf<String, RuntimeUpdate>()
    private val hostCapabilities = mutableStateMapOf<String, Set<String>>()
    /** The status requests sent on the current connections, with the address each asks of. */
    private val asked = mutableMapOf<String, String>()
    /** Previews the person did not wait for: their late answers are nobody else's. */
    private val abandoned = mutableSetOf<String>()

    init {
        receipts.all().forEach { (address, operation) -> states[address] = RuntimeUpdate.Unknown(operation, asked = false) }
    }

    /** Whether [host] updates runtimes for this device: null while it has not said. */
    fun supported(host: String): Boolean? =
        hostCapabilities[host]?.takeIf { connected(host) }?.let { RUNTIME_UPDATE_CAPABILITY in it }

    fun authenticated(host: String, capabilities: Set<String>) {
        ended(host)
        hostCapabilities[host] = capabilities
        receipts.all().filterKeys { hostOf(it) == host }.forEach { (address, operation) ->
            if (states[address]?.ended == true) return@forEach
            // A host that no longer runs updates for this device cannot say how one ended.
            if (!check(address) && supported(host) == false) states[address] = RuntimeUpdate.Unknown(operation, asked = true)
        }
    }

    /** The connection to [host] ended: a preview goes with it, and an update on its way is not known to have ended. */
    fun ended(host: String) {
        hostCapabilities.remove(host)
        abandoned.clear()
        asked.entries.removeAll { hostOf(it.value) == host }
        states.filterKeys { hostOf(it) == host }.forEach { (address, state) ->
            when (state) {
                is RuntimeUpdate.Reading, is RuntimeUpdate.Confirm -> putAway(address)
                is RuntimeUpdate.Submitting -> states[address] = RuntimeUpdate.Unknown(state.operation, asked = false)
                is RuntimeUpdate.Running -> states[address] = RuntimeUpdate.Unknown(state.operation, asked = false)
                else -> {}
            }
        }
    }

    /** [host] is removed from the phone. */
    fun forget(host: String) {
        ended(host)
        receipts.all().keys.filter { hostOf(it) == host }.forEach(receipts::drop)
        states.keys.filter { hostOf(it) == host }.forEach(states::remove)
    }

    /** Asks what updating the runtime of [address] would interrupt. */
    fun preview(address: String): Boolean {
        val state = states[address]
        val busy = state is RuntimeUpdate.Reading || state is RuntimeUpdate.Submitting || state is RuntimeUpdate.Running ||
            (state is RuntimeUpdate.Unknown && !state.asked)
        if (busy || supported(hostOf(address)) != true) return false
        // Moving on from a result puts it away; an outcome not known stays kept until another update is confirmed.
        if (state?.ended == true) receipts.drop(address)
        val request = message("runtime.update.preview", "sandbox" to sandboxOf(address))
        states[address] = RuntimeUpdate.Reading(request.getString("id"))
        if (send(hostOf(address), request)) return true
        states[address] = RuntimeUpdate.NoPreview("The request could not be sent. Reconnect and try again.")
        return false
    }

    /** The person confirmed the preview shown: sent once. Its id is kept first, so its end can be asked whatever happens here. */
    fun confirm(address: String): Boolean {
        val shown = states[address] as? RuntimeUpdate.Confirm ?: return false
        val request = message("runtime.update", "sandbox" to sandboxOf(address), "preview" to shown.preview.token)
        val operation = request.getString("id")
        if (!receipts.keep(address, operation)) {
            states[address] = shown.copy(error = "Could not save the update on this phone. Nothing was sent. Check storage and try again.")
            return false
        }
        states[address] = RuntimeUpdate.Submitting(operation)
        if (send(hostOf(address), request)) return true
        // A message refused here may still have left: the next connection asks.
        states[address] = RuntimeUpdate.Unknown(operation, asked = false)
        return false
    }

    /** Puts away a preview not confirmed, or a result the person has read. An update on its way stays. */
    fun dismiss(address: String) {
        when (val state = states[address]) {
            is RuntimeUpdate.Submitting, is RuntimeUpdate.Running -> return
            is RuntimeUpdate.Unknown -> if (!state.asked) return
            is RuntimeUpdate.Reading -> { abandoned += state.request; return putAway(address) }
            is RuntimeUpdate.Confirm, is RuntimeUpdate.NoPreview -> return putAway(address)
            else -> {}
        }
        states.remove(address)
        receipts.drop(address)
    }

    /** Ends a preview that came to nothing: an earlier update whose outcome is not known shows again. */
    private fun putAway(address: String) {
        val earlier = receipts.all()[address]
        if (earlier == null) {
            states.remove(address)
            return
        }
        states[address] = RuntimeUpdate.Unknown(earlier, asked = true)
        // Its end may have been told while the preview was in front.
        check(address)
    }

    /** Asks the host what became of the update kept for [address], starting nothing. */
    fun check(address: String): Boolean {
        val operation = receipts.all()[address] ?: return false
        if (supported(hostOf(address)) != true) return false
        val request = message("runtime.update.status", "sandbox" to sandboxOf(address), "operation" to operation)
        asked[request.getString("id")] = address
        return send(hostOf(address), request)
    }

    /** Takes an update's replies, before other requests' handlers see an error. */
    fun received(host: String, m: JSONObject): Boolean {
        when (m.optString("type")) {
            "runtime.update.previewed" -> previewed("$host/${m.optString("sandbox")}", m)
            "runtime.update.state" -> {
                asked.remove(m.optString("of"))
                state("$host/${m.optString("sandbox")}", m)
            }
            "error" -> return refused(host, m)
            else -> return false
        }
        return true
    }

    private fun previewed(address: String, m: JSONObject) {
        val reading = states[address] as? RuntimeUpdate.Reading ?: return
        if (m.optString("of") != reading.request) return
        val token = m.text("preview")
        val runtime = m.text("runtime")
        if (token == null || runtime == null) {
            states[address] = RuntimeUpdate.NoPreview("The host's answer could not be read. Update the app or the host.")
            return
        }
        val missing = m.optJSONArray("policy_missing")
        states[address] = RuntimeUpdate.Confirm(
            UpdatePreview(
                token = token,
                runtime = runtime,
                installed = m.text("runtime_version"),
                available = m.optJSONObject("runtime_release")?.let(::runtimeRelease)?.version,
                activity = (m.opt("activity") as? Number)?.toInt()?.takeIf { it >= 0 },
                policyMissing = (0 until (missing?.length() ?: 0)).mapNotNull { missing?.opt(it) as? String },
            ),
        )
    }

    private fun state(address: String, m: JSONObject) {
        val operation = m.optString("operation")
        // Only of the update kept: an earlier one's says nothing of it.
        if (receipts.all()[address] != operation || states[address]?.ended == true) return
        // Nor over a new preview the person is reading.
        if (states[address] is RuntimeUpdate.Reading || states[address] is RuntimeUpdate.Confirm || states[address] is RuntimeUpdate.NoPreview) return
        val services = when (m.text("services")) {
            "running" -> UpdatedServices.Running
            "paused" -> UpdatedServices.Paused
            "none" -> UpdatedServices.None
            else -> UpdatedServices.Unknown
        }
        val next = when (m.text("state")) {
            "running" -> RuntimeUpdate.Running(operation)
            "finished" -> RuntimeUpdate.Finished(m.text("version_after"), services, m.opt("audit_recorded") as? Boolean)
            "failed" -> RuntimeUpdate.Failed(
                when (m.text("reason")) {
                    "updater_failed" -> UpdateFailure.UpdaterFailed
                    "timed_out" -> UpdateFailure.TimedOut
                    "not_completed" -> UpdateFailure.NotCompleted
                    else -> UpdateFailure.Unknown
                },
                services,
            )
            "cancelled" -> RuntimeUpdate.Cancelled(services)
            "refused" -> when (m.text("reason")) {
                "preview_changed", "preview_expired" -> RuntimeUpdate.PreviewChanged
                "not_started" -> RuntimeUpdate.NotStarted(null)
                else -> RuntimeUpdate.NotStarted("The host gave a reason this app does not know.")
            }
            // A state this app does not know is no end it can tell.
            else -> RuntimeUpdate.Unknown(operation, asked = true)
        }
        states[address] = next
    }

    private fun refused(host: String, m: JSONObject): Boolean {
        val of = m.text("of") ?: return false
        val why = m.text("message")
        if (abandoned.remove(of)) return true
        // A status the host refuses: it cannot say, and the person can move on.
        asked.remove(of)?.let { address ->
            val state = states[address]
            if (state is RuntimeUpdate.Unknown) states[address] = state.copy(asked = true)
            return true
        }
        val (address, state) = states.entries.firstOrNull { (address, state) ->
            hostOf(address) == host && when (state) {
                is RuntimeUpdate.Reading -> state.request == of
                is RuntimeUpdate.Submitting -> state.operation == of
                else -> false
            }
        } ?: return false
        if (state is RuntimeUpdate.Submitting) {
            // The host answers a confirmation with an error only before anything starts.
            receipts.drop(address)
            states[address] = RuntimeUpdate.NotStarted(why)
        } else {
            states[address] = RuntimeUpdate.NoPreview(why ?: "The host could not read this sandbox.")
        }
        return true
    }

    private fun hostOf(address: String) = address.substringBefore('/')
    private fun sandboxOf(address: String) = address.substringAfter('/')
}

private fun JSONObject.text(key: String): String? = (opt(key) as? String)?.takeIf { it.isNotBlank() }
