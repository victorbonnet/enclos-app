package io.github.victorbonnet.enclos

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import io.github.victorbonnet.enclos.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

private const val EMPTY_ARTEFACTS = "Nothing published yet."

internal class ConversationArtefactLinks(
    private val client: SandboxArtefacts,
    private val key: SandboxArtefactScope,
    private val scope: CoroutineScope,
) {
    private var opening: Job? = null
    var notice by mutableStateOf<Pair<Long, String>?>(null)
        private set
    var viewing by mutableStateOf<Pair<PublishedArtefact, File>?>(null)
        private set

    fun open(line: Long, name: String) {
        if (opening?.isActive == true || !client.offered(key)) return
        fun say(text: String) { notice = line to text }
        val offline = "Not connected to ${key.host}: this needs the host."
        if (!client.canAsk(key)) {
            say(offline)
            return
        }
        say("Asking the host for this sandbox’s artefacts…")
        opening = scope.launch {
            try {
                val entry = client.resolve(key, name)
                if (entry == null) {
                    say("$name is not in ${key.sandbox}’s artefacts.")
                    return@launch
                }
                val file = client.fetch(key, entry) { received ->
                    say("Fetching · ${size(received)} of ${size(entry.attachment.size)}")
                }
                notice = null
                viewing = entry to file
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ArtefactRefused) {
                say(if (client.canAsk(key)) "The host refused it. It may have changed on the host." else offline)
            } catch (_: Exception) {
                say(if (client.canAsk(key)) "The transfer stopped. Nothing was saved." else offline)
            }
        }
    }

    fun close() { viewing = null }
}

@Composable
internal fun SandboxArtefactSummary(client: SandboxArtefacts, key: SandboxArtefactScope, open: () -> Unit) {
    val live = client.canAsk(key)
    LaunchedEffect(client, key, live) { if (live) client.refresh(key) }
    if (!client.offered(key)) return

    val state = client.state(key)
    val p = palette
    val description = when {
        !live && state.seen != null -> "${fileCount(state.count)} · last seen ${seenAgo(state.seen)}"
        !live -> "Not connected"
        state.loading -> "Asking the host for this sandbox’s artefacts…"
        state.error != null -> state.error
        state.count == 0 -> EMPTY_ARTEFACTS
        state.files.isNotEmpty() -> "${fileCount(state.count)} · newest ${artefactAge(state.files.first().arrived)}"
        else -> null
    }
    ListHeading(state.count?.let { "Artefacts · $it" } ?: "Artefacts")
    Row(
        Modifier.fillMaxWidth().clickable(onClick = open).heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Artefacts", style = Type.name, color = p.text)
            description?.let { Text(it, style = Type.small, color = p.textMuted) }
        }
        Glyph(Glyphs.chevron, p.textFaint, size = 16.dp)
    }
    Hairline()
}

@Composable
internal fun SandboxArtefactScreen(client: SandboxArtefacts, key: SandboxArtefactScope, back: () -> Unit) {
    val p = palette
    val state = client.state(key)
    val offered = client.offered(key)
    val live = client.canAsk(key)
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val downloads = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val cached = remember(key) { mutableStateMapOf<PublishedArtefact, File>() }
    val saved = remember(key) { mutableStateMapOf<PublishedArtefact, Boolean>() }
    var active by remember(key) { mutableStateOf<PublishedArtefact?>(null) }
    var saving by remember(key) { mutableStateOf(false) }
    var failure by remember(key) { mutableStateOf<Pair<PublishedArtefact, String>?>(null) }
    var progress by remember(key) { mutableLongStateOf(0) }
    var viewing by remember(key) { mutableStateOf<Pair<PublishedArtefact, File>?>(null) }
    var job by remember(key) { mutableStateOf<Job?>(null) }
    var previous by remember(key) { mutableStateOf<List<PublishedArtefact>?>(null) }
    var unpublished by remember(key) { mutableStateOf(emptyList<String>()) }

    LaunchedEffect(client, key, live) {
        if (live) client.refresh(key)
    }
    LaunchedEffect(offered, state.files) {
        if (!offered) {
            job?.cancel()
            cached.clear()
            saved.clear()
        }
        viewing?.let { if (!offered || it.first !in state.files) viewing = null }
    }
    LaunchedEffect(state) {
        if (!state.loading && state.error == null && state.count != null) {
            val files = state.files
            val present = files.mapTo(HashSet()) { it.id }
            unpublished = previous.orEmpty().filterNot { it.id in present }.map { it.name }
            previous = files
            cached.keys.toList().filterNot { it in files }.forEach(cached::remove)
        }
    }

    fun choose(entry: PublishedArtefact, download: Boolean) {
        if (active != null) return
        if (!download) {
            cached[entry]?.takeIf { it.isFile }?.let {
                viewing = entry to it
                return
            }
            cached.remove(entry)
        }
        if (!live) return
        active = entry
        failure = null
        progress = 0
        job = scope.launch {
            try {
                val file = client.fetch(key, entry) { progress = it }
                cached[entry] = file
                if (download && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    saving = true
                    val name = saveArtefactToDownloads(context, file, entry.attachment.mediaType)
                    saved[entry] = true
                    Toast.makeText(context, savedToDownloads(name), Toast.LENGTH_LONG).show()
                } else {
                    viewing = entry to file
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ArtefactRefused) {
                failure = entry to "The host refused it. It may have changed on the host."
            } catch (_: Exception) {
                failure = entry to "The transfer stopped. Nothing was saved."
            } finally {
                saving = false
                active = null
            }
        }
    }

    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
        AppBar {
            IconButton(Glyphs.back, "Back", back)
            Text("Artefacts", style = Type.name, color = p.text, modifier = Modifier.weight(1f))
            TextButton(onClick = { client.refresh(key) }, enabled = live && !state.loading && active == null) {
                Text("Refresh")
            }
        }
        Hairline()
        LazyColumn(Modifier.fillMaxSize()) {
            when {
                !offered && !live -> item { ArtefactNotice("Artefacts are unavailable for this sandbox.") }
                !live -> item {
                    val seen = state.seen?.let { " This is the list you last saw, ${seenAgo(it)}." }.orEmpty()
                    ArtefactNotice("Not connected to ${key.host}.$seen")
                }
                state.loading -> item { ArtefactNotice("Asking the host for this sandbox’s artefacts…") }
                state.count != null && state.files.size < state.count -> item {
                    ArtefactNotice("Showing ${state.files.size} of ${state.count}. The list did not arrive whole. Tap Refresh.")
                }
                state.error != null -> item { ArtefactNotice(state.error) }
                state.count == 0 -> item {
                    ArtefactNotice("$EMPTY_ARTEFACTS\nA file an agent puts in the sandbox’s artefacts folder appears here, and stays after the conversation that mentioned it.")
                }
            }
            if (offered) items(state.files, key = { it.id }) { entry ->
                val working = active == entry
                val local = entry in cached
                val canFetch = live && !state.loading && state.error == null && !client.fetching(key.host) && active == null
                val file = entry.attachment
                val meta = when {
                    working && saving -> "Saving to Downloads…"
                    working -> "Fetching · ${size(progress)} of ${size(file.size)}"
                    failure?.first == entry -> failure?.second.orEmpty()
                    else -> "${artefactType(file)} · ${size(file.size)} · ${artefactAge(entry.arrived)}" +
                        if (local) " · on this phone" else ""
                }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        Modifier.weight(1f).heightIn(min = 56.dp)
                            .clickable(enabled = active == null && (local || canFetch)) { choose(entry, download = false) }
                            .padding(vertical = 10.dp),
                    ) {
                        Text(entry.name, style = Type.name, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(meta, style = Type.meta, color = p.textMuted)
                    }
                    if (working && !saving) {
                        TextButton(
                            onClick = {
                                job?.cancel()
                                failure = entry to "Cancelled. Nothing was saved."
                            },
                        ) { Text("Cancel") }
                    } else if (downloads) {
                        TextButton(onClick = { choose(entry, download = true) }, enabled = canFetch) {
                            Text(if (saved[entry] == true) "Download again" else "Download")
                        }
                    }
                }
                Hairline()
            }
            if (live) items(unpublished) { name -> ArtefactNotice("$name is no longer published.") }
        }
    }
    if (offered) viewing?.let { (entry, file) ->
        PublishedArtefactViewer(entry.attachment, file, downloadsEnabled = live) { viewing = null }
    }
}

@Composable
internal fun PublishedArtefactViewer(attachment: Attachment, file: File, downloadsEnabled: Boolean, close: () -> Unit) {
    val download: (@Composable () -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        { PublishedDownload(attachment, file, downloadsEnabled) }
    } else null
    var imageUnavailable by remember(file) { mutableStateOf(false) }
    when {
        attachment.artefact -> ArtefactViewer(attachment, file, download, close)
        attachment.image && !imageUnavailable -> ImageViewer(
            attachment, file, unavailable = { imageUnavailable = true }, close = close,
        )
        else -> FileViewer(attachment, file, download, close)
    }
}

@Composable
private fun PublishedDownload(attachment: Attachment, file: File, enabled: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember(file) { mutableStateOf(false) }
    ActionButton(if (saving) "Saving…" else "Download", Modifier.heightIn(min = 48.dp), enabled = enabled && !saving) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saving = true
            scope.launch {
                val message = try {
                    val name = saveArtefactToDownloads(context, file, attachment.mediaType)
                    savedToDownloads(name)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    "The transfer stopped. Nothing was saved."
                } finally {
                    saving = false
                }
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }
}

@Composable
private fun ArtefactNotice(text: String) {
    Text(text, color = palette.textMuted, style = Type.body, modifier = Modifier.fillMaxWidth().padding(16.dp))
}

private fun artefactType(file: Attachment) = when {
    file.artefact -> "Page"
    file.pdf -> "PDF"
    file.image -> "Image"
    file.text -> "Text"
    file.mediaType == "application/vnd.android.package-archive" && file.name.endsWith(".apk", ignoreCase = true) -> "APK"
    else -> file.mediaType
}

private fun fileCount(total: Int?) = if (total == 1) "1 file" else "$total files"

private fun seenAgo(seconds: Long) = Times.ago(seconds, System.currentTimeMillis() / 1000)

private fun artefactAge(seconds: Long): String {
    val elapsed = seenAgo(seconds)
    return when {
        elapsed.endsWith(" days ago") -> elapsed
        else -> Times.day(seconds)
    }
}
