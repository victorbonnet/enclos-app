package io.github.victorbonnet.enclos

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateSetOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE

internal fun artefactCache(cache: File, host: String) =
    File(cache, "attachments/${Attachments.hostFolder(host)}/.published")

private const val RESPONSE_TIMEOUT = 20_000L

internal data class SandboxArtefactScope(val host: String, val sandbox: String)

internal data class SandboxArtefactState(
    val files: List<PublishedArtefact> = emptyList(),
    val count: Int? = null,
    val seen: Long? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

internal class ArtefactRefused : IOException()

/** Runs on the main thread. The bridge holds one fetch copy per connection. */
internal class SandboxArtefacts(
    private val scope: CoroutineScope,
    private val connected: (String) -> Boolean,
    private val send: (String, JSONObject) -> Boolean,
    private val cache: () -> File,
) {
    private val capabilities = mutableStateMapOf<String, Set<String>>()
    private val sandboxes = mutableStateMapOf<String, Set<String>>()
    private val confirmedRoster = mutableStateSetOf<String>()
    private val people = mutableMapOf<String, String>()
    private val lists = mutableStateMapOf<SandboxArtefactScope, SandboxArtefactState>()
    private val pending = mutableMapOf<Pair<String, String>, (JSONObject?) -> Unit>()
    private val epochs = mutableMapOf<String, Long>()
    private val transfers = mutableStateMapOf<String, SandboxArtefactScope>()

    fun offered(key: SandboxArtefactScope) =
        offersSandboxArtefacts(capabilities[key.host].orEmpty(), key.sandbox in sandboxes[key.host].orEmpty())

    fun canAsk(key: SandboxArtefactScope) = connected(key.host) && key.host in confirmedRoster && offered(key)
    fun fetching(host: String) = host in transfers
    fun state(key: SandboxArtefactScope) = lists[key] ?: SandboxArtefactState()
    fun authenticated(host: String, person: String, offered: Set<String>) {
        ended(host)
        if (people.put(host, person) != person || ARTEFACTS_CAPABILITY !in offered) {
            forgetLists(host)
            sandboxes.remove(host)
        }
        capabilities[host] = offered
    }

    fun listed(host: String, visible: Set<String>) {
        sandboxes[host] = visible
        // Retain the last list while offline. A new roster requires fresh file metadata.
        if (confirmedRoster.add(host)) forgetLists(host)
        lists.keys.filter { it.host == host && it.sandbox !in visible }.forEach(lists::remove)
    }

    fun ended(host: String) {
        confirmedRoster.remove(host)
        epochs[host] = (epochs[host] ?: 0) + 1
        pending.keys.filter { it.first == host }.forEach { pending.remove(it)?.invoke(null) }
        lists.keys.filter { it.host == host }.forEach { key ->
            lists[key]?.let { lists[key] = it.copy(loading = false) }
        }
    }

    fun forget(host: String) {
        ended(host)
        forgetLists(host)
        people.remove(host)
        capabilities.remove(host)
        sandboxes.remove(host)
    }

    fun clear() {
        capabilities.keys.toList().forEach(::forget)
    }

    private fun forgetLists(host: String) {
        lists.keys.filter { it.host == host }.forEach(lists::remove)
    }

    fun receive(host: String, frame: JSONObject): Boolean {
        val handler = pending[host to frame.optString("of")] ?: return false
        handler(frame)
        return true
    }

    fun refresh(key: SandboxArtefactScope) {
        scope.launch { loadListing(key) }
    }

    suspend fun resolve(key: SandboxArtefactScope, name: String): PublishedArtefact? {
        require(validArtefactName(name))
        val listed = loadListing(key) ?: throw ArtefactRefused()
        if (listed.error != null) throw ArtefactRefused()
        return listed.files.singleOrNull { it.name == name }
    }

    private suspend fun loadListing(key: SandboxArtefactScope): SandboxArtefactState? {
        if (!canAsk(key) || state(key).loading) return null
        val previous = state(key)
        val loading = previous.copy(loading = true, error = null)
        lists[key] = loading
        val epoch = epochs[key.host]
        val request = message("artefacts", "sandbox" to key.sandbox)
        val correlation = key.host to request.getString("id")
        val result = CompletableDeferred<String?>()
        val listing = ArtefactListing(key.sandbox)
        pending[correlation] = { frame ->
            if (!result.isCompleted) {
                when (frame?.optString("type")) {
                    null -> result.complete("The connection ended.")
                    "artefacts.list" -> try {
                        listing.append(frame)
                        if (listing.complete) result.complete(null)
                    } catch (_: IllegalArgumentException) {
                        result.complete("The list could not be read.")
                    }
                    else -> result.complete("The host would not show this sandbox’s files.")
                }
            }
        }
        val timeout = "The host did not finish sending the list."
        var current: Boolean
        val error = try {
            if (send(key.host, request)) withTimeout(RESPONSE_TIMEOUT) { result.await() }
            else "The connection ended."
        } catch (_: TimeoutCancellationException) {
            timeout
        } finally {
            pending.remove(correlation)
            current = lists[key] === loading
            if (current) lists[key] = previous
        }
        if (!current || !canAsk(key) || epochs[key.host] != epoch) return null
        val received = if (error == null || (error == timeout && listing.count != null)) {
            SandboxArtefactState(listing.files, listing.count, System.currentTimeMillis() / 1000, error = error)
        } else SandboxArtefactState(error = error)
        lists[key] = received
        return received
    }

    /** Only the exact entry in a complete authenticated listing can start a fetch. */
    suspend fun fetch(key: SandboxArtefactScope, entry: PublishedArtefact, progress: (Long) -> Unit): File {
        val list = state(key)
        if (!canAsk(key) || list.loading || list.error != null || entry !in list.files || fetching(key.host)) {
            throw ArtefactRefused()
        }
        val epoch = epochs[key.host]
        fun stillAuthorized() = epochs[key.host] == epoch && canAsk(key) &&
            state(key).error == null && entry in state(key).files
        transfers[key.host] = key
        var directory: File? = null
        var verified = false
        try {
            val file = withContext(Dispatchers.IO) {
                // A new directory per fetch avoids aliases and overwrites, even across features and hosts.
                val base = artefactCache(cache(), key.host)
                check(base.mkdirs() || base.isDirectory)
                val folder = Files.createTempDirectory(base.toPath(), "file-").toFile()
                directory = folder
                val name = Attachments.fileName(entry.name).trimStart('.', ' ').ifEmpty { "file" }
                File(folder, name)
            }
            withContext(Dispatchers.IO) {
                Files.newOutputStream(file.toPath(), CREATE_NEW, WRITE).use { output ->
                    val transfer = ArtefactTransfer(entry.id, entry.attachment.size, output)
                    do {
                        val frame = withContext(Dispatchers.Main) {
                            if (!stillAuthorized()) throw ArtefactRefused()
                            requestPart(key, entry, transfer.offset)
                        }
                        transfer.append(frame)
                        withContext(Dispatchers.Main) { progress(transfer.offset) }
                    } while (!transfer.complete)
                }
            }
            if (!stillAuthorized()) throw ArtefactRefused()
            verified = true
            return file
        } finally {
            transfers.remove(key.host)
            if (!verified) {
                withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { directory?.deleteRecursively() }
            }
        }
    }

    private suspend fun requestPart(key: SandboxArtefactScope, entry: PublishedArtefact, offset: Long): JSONObject {
        val request = message("artefact.get", "sandbox" to key.sandbox, "artefact" to entry.id, "offset" to offset)
        val correlation = key.host to request.getString("id")
        val response = CompletableDeferred<JSONObject>()
        pending[correlation] = { frame ->
            when (frame?.optString("type")) {
                "artefact.data" -> response.complete(frame)
                "error" -> response.completeExceptionally(ArtefactRefused())
                else -> response.completeExceptionally(IOException("The transfer stopped."))
            }
        }
        return try {
            if (!send(key.host, request)) throw IOException("The transfer stopped.")
            withTimeout(RESPONSE_TIMEOUT) { response.await() }
        } catch (_: TimeoutCancellationException) {
            throw IOException("The transfer stopped.")
        } finally {
            pending.remove(correlation)
        }
    }
}
