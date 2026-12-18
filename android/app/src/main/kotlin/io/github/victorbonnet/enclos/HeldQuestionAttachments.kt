package io.github.victorbonnet.enclos

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.victorbonnet.enclos.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Scoped by the caller to one card revision and ask. New asks also close any open viewer. */
@Composable
internal fun HeldQuestionAttachments(
    host: String,
    attachments: List<Attachment>,
    states: Map<AttachmentKey, FileState>,
    offline: Boolean,
    canFetch: Boolean,
    fetch: (Attachment, Boolean) -> Unit,
) {
    val p = palette
    val images = attachments.filter { it.image }
    val metered = rememberMetered()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (images.isNotEmpty()) {
            val pager = rememberPagerState { images.size }
            val scope = rememberCoroutineScope()
            HorizontalPager(pager, key = { images[it].id }) { page ->
                val image = images[page]
                val state = states[AttachmentKey(host, image.id)]
                var enlarged by remember { mutableStateOf(false) }
                key(state) {
                    val preview by produceState<ImagePreview?>(null, state) {
                        if (state is FileState.Ready) value = ImagePreview(decodeAttachmentImage(state.file, 1080))
                    }
                    val actions = buildList {
                        if (page > 0) add(CustomAccessibilityAction("Previous image") {
                            scope.launch { pager.animateScrollToPage(page - 1) }
                            true
                        })
                        if (page < images.lastIndex) add(CustomAccessibilityAction("Next image") {
                            scope.launch { pager.animateScrollToPage(page + 1) }
                            true
                        })
                    }
                    val picture = preview?.bitmap
                    if (picture != null && state is FileState.Ready) {
                        if (enlarged) Viewer(image, state.file, preview = picture) { enlarged = false }
                        Column(
                            Modifier.fillMaxWidth().clip(Shapes.bubble).background(p.surface).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Image(
                                picture.asImageBitmap(), contentDescription = image.shownName,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxWidth().height(152.dp)
                                    .clip(Shapes.control).background(p.bg)
                                    .clickable(onClickLabel = "Open full screen", role = Role.Image) { enlarged = true }
                                    .semantics { customActions = actions },
                            )
                            ImagePosition(page, images.size)
                            Text(image.shownName, style = Type.small, color = p.textMuted)
                        }
                    } else {
                        AttachmentRow(
                            image, state, offline, canFetch, metered, ready = null, opening = state is FileState.Ready && preview == null,
                            modifier = Modifier.semantics { customActions = actions },
                            position = { ImagePosition(page, images.size) },
                            fetch = { fetch(image, state is FileState.Ready) },
                        )
                    }
                }
            }
        }
        attachments.filterNot { it.image }.forEach { file ->
            key(file.id) {
                val state = states[AttachmentKey(host, file.id)]
                val ready by produceState<Boolean?>(null, state) {
                    value = state is FileState.Ready && withContext(Dispatchers.IO) { state.file.isFile }
                }
                var opened by remember(state) { mutableStateOf(false) }
                val context = LocalContext.current
                AttachmentRow(
                    file, state, offline, canFetch, metered, ready = (state as? FileState.Ready)?.takeIf { ready == true },
                    opening = state is FileState.Ready && ready == null,
                    fetch = { fetch(file, false) },
                    fileActions = {
                        if (state is FileState.Ready && ready == true) {
                            if (opened) FileViewer(file, state.file) { opened = false }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                ActionButton("Open", Modifier.semantics { contentDescription = "Open ${file.shownName}" }) {
                                    opened = true
                                }
                                ActionButton("Share", Modifier.semantics { contentDescription = "Share ${file.shownName}" }) {
                                    shareAttachment(context, file, state.file)
                                }
                            }
                        }
                    },
                )
            }
        }
    }
}

private data class ImagePreview(val bitmap: Bitmap?)

@Composable
private fun ImagePosition(page: Int, count: Int) {
    if (count > 1) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text("Image ${page + 1} of $count", style = Type.small, color = palette.textMuted)
        }
    }
}

@Composable
private fun AttachmentRow(
    attachment: Attachment,
    state: FileState?,
    offline: Boolean,
    canFetch: Boolean,
    metered: Boolean,
    ready: FileState.Ready?,
    opening: Boolean,
    fetch: () -> Unit,
    modifier: Modifier = Modifier,
    position: @Composable () -> Unit = {},
    fileActions: @Composable () -> Unit = {},
) {
    val autoFetch = Attachments.fetchesItself(attachment.size, metered)
    LaunchedEffect(attachment.id, state == null, canFetch, autoFetch) {
        if (state == null && (!canFetch || autoFetch)) fetch()
    }
    val p = palette
    Column(
        modifier.fillMaxWidth().clip(Shapes.control).background(p.surface)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(attachment.shownName, style = Type.label, color = p.text)
        position()
        when {
            ready != null -> {
                Text("${attachment.mediaType.uppercase().removePrefix("APPLICATION/")} · ${size(attachment.size)}",
                    style = Type.small, color = p.textMuted)
                fileActions()
            }
            opening || state is FileState.Loading || (state == null && canFetch && autoFetch) ->
                Text("Loading attachment…", style = Type.small, color = p.textMuted)
            else -> {
                val load = state == null && canFetch
                val status = when {
                    load -> size(attachment.size)
                    offline -> "Attachment unavailable offline"
                    else -> "Attachment unavailable"
                }
                Text(status, style = Type.small, color = p.textMuted)
                if (!offline) {
                    val label = if (load) "Load attachment" else "Retry"
                    ActionButton(
                        label, Modifier.fillMaxWidth().semantics { contentDescription = "$label ${attachment.shownName}" },
                        enabled = canFetch, wrap = true, onClick = fetch,
                    )
                }
            }
        }
    }
}
